package com.anir.sonora.core.storage

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.anir.sonora.core.common.isValidTrackId
import com.anir.sonora.core.model.Track
import com.anir.sonora.core.network.AudioEndpointResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/** Offline audio downloader using ranged POST chunks, Content-Range verification, and atomic rename. */
class OfflineManager(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val vault: LibraryVault,
    private val resolver: AudioEndpointResolver,
) {
    private class ActiveTask(val sequence: Long) {
        lateinit var job: Job
        val call = AtomicReference<Call?>(null)
        fun cancel() {
            job.cancel()
            call.get()?.cancel()
        }
    }

    private val folder = File(context.filesDir, "offline_audio").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrency = Semaphore(2)
    private val tasks = ConcurrentHashMap<String, ActiveTask>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val counter = AtomicLong()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress

    init {
        scope.launch { reconcileOnStartup() }
    }

    fun localFile(trackId: String): File? {
        if (!isValidTrackId(trackId)) return null
        return File(folder, trackId).takeIf { it.isFile && it.length() > 0 }
    }

    fun isDownloading(trackId: String): Boolean = tasks.containsKey(trackId)

    fun enqueue(track: Track) {
        if (!isValidTrackId(track.id) || localFile(track.id) != null) return
        val task = ActiveTask(counter.incrementAndGet())
        task.job = scope.launch(start = CoroutineStart.LAZY) { executeDownload(track, task) }
        if (tasks.putIfAbsent(track.id, task) != null) {
            task.job.cancel()
            return
        }
        vault.enqueuePendingDownload(track)
        _progress.update { it + (track.id to 0f) }
        task.job.start()
    }

    fun enqueueAll(tracks: List<Track>) = tracks.forEach(::enqueue)

    fun delete(trackId: String) {
        tasks.remove(trackId)?.cancel()
        vault.removeDownload(trackId)
        scope.launch { synchronized(lockFor(trackId)) { File(folder, trackId).delete() } }
    }

    fun storageUsedBytes(): Long = folder.listFiles().orEmpty().sumOf { it.length() }

    private suspend fun executeDownload(track: Track, task: ActiveTask) {
        val partFile = File(folder, "${track.id}.${task.sequence}.part")
        try {
            concurrency.withPermit { streamToFile(track, partFile, task) }
            coroutineContext.ensureActive()
            synchronized(lockFor(track.id)) {
                if (tasks[track.id] !== task) throw CancellationException("Removed")
                val target = File(folder, track.id)
                target.delete()
                if (!partFile.renameTo(target)) throw IOException("Failed saving ${track.id}")
                vault.markDownloadComplete(track)
            }
        } catch (_: CancellationException) {
            partFile.delete()
        } catch (_: Exception) {
            partFile.delete()
            vault.dropPendingDownload(track.id)
            showToast("التحميل فشل: ${track.title}")
        } finally {
            tasks.remove(track.id, task)
            _progress.update { it - track.id }
        }
    }

    private suspend fun streamToFile(track: Track, partFile: File, task: ActiveTask) {
        val endpoint = resolver.resolve(track.id)
        var totalSize = Regex("""[?&]clen=(\d+)""").find(endpoint.url)?.groupValues?.get(1)?.toLongOrNull()
        var offset = 0L
        var requestIndex = 0

        FileOutputStream(partFile).use { out ->
            while (true) {
                coroutineContext.ensureActive()
                val end = (offset + CHUNK_BYTES - 1).let { e -> totalSize?.let { minOf(e, it - 1) } ?: e }
                val request = Request.Builder()
                    .url("${endpoint.url}&rn=${++requestIndex}")
                    .post(byteArrayOf(0x78, 0).toRequestBody())
                    .header("Range", "bytes=$offset-$end")
                    .apply { endpoint.headers.forEach { (k, v) -> header(k, v) } }
                    .build()
                val call = httpClient.newCall(request)
                task.call.set(call)

                var done = false
                call.execute().use { response ->
                    when {
                        response.code == 416 && offset > 0 && (totalSize == null || offset >= totalSize!!) -> done = true
                        !response.isSuccessful -> throw IOException("HTTP ${response.code}")
                        response.code == 200 -> {
                            out.channel.truncate(0)
                            out.channel.position(0)
                            val body = response.body?.byteStream() ?: throw IOException("Empty body")
                            offset = copyStream(body, out, track.id, totalSize)
                            totalSize = offset
                            done = true
                        }
                        else -> {
                            val parsed = parseContentRange(response.header("Content-Range"))
                                ?: throw IOException("Missing Content-Range header")
                            if (parsed.first != offset) throw IOException("Unexpected range start: ${parsed.first}")
                            if (totalSize == null) totalSize = parsed.third
                            val body = response.body?.byteStream() ?: throw IOException("Empty body")
                            val received = copyStream(body, out, track.id, totalSize, offset)
                            if (received == 0L) throw IOException("Received empty range")
                            offset += received
                        }
                    }
                }
                task.call.set(null)
                if (done || (totalSize != null && offset >= totalSize!!)) break
            }
            out.fd.sync()
        }
        val expected = totalSize
        if (expected != null && partFile.length() != expected) throw IOException("Incomplete download")
        if (partFile.length() == 0L) throw IOException("Empty offline file")
    }

    private suspend fun copyStream(
        input: InputStream,
        out: FileOutputStream,
        trackId: String,
        totalSize: Long?,
        baseOffset: Long = 0L,
    ): Long {
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        input.use {
            while (true) {
                coroutineContext.ensureActive()
                val read = it.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                written += read
                if (totalSize != null && totalSize > 0) {
                    val pct = ((baseOffset + written).toFloat() / totalSize).coerceAtMost(1f)
                    _progress.update { map -> map + (trackId to pct) }
                }
            }
        }
        return written
    }

    private fun parseContentRange(header: String?): Triple<Long, Long, Long?>? {
        val match = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""").find(header ?: return null) ?: return null
        return Triple(match.groupValues[1].toLong(), match.groupValues[2].toLong(), match.groupValues[3].toLongOrNull())
    }

    private fun reconcileOnStartup() {
        val files = folder.listFiles().orEmpty()
        files.filter { it.name.endsWith(".part") }.forEach { it.delete() }

        val validIds = files.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0 }
            .map { it.name }.toSet()
        val snap = vault.snapshot.value
        snap.downloads.filter { it.id !in validIds }.forEach { vault.removeDownload(it.id) }

        if (vault.isCleanLoad) {
            val tracked = snap.downloads.map { it.id }.toSet() + snap.pendingDownloads.map { it.id }
            files.filter { it.isFile && !it.name.endsWith(".part") && it.name !in tracked }.forEach { it.delete() }
        }

        snap.pendingDownloads.forEach { track ->
            if (track.id in validIds) vault.markDownloadComplete(track) else enqueue(track)
        }
    }

    private fun lockFor(id: String) = locks.getOrPut(id) { Any() }

    private fun showToast(text: String) = Handler(Looper.getMainLooper()).post {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val CHUNK_BYTES = 1L shl 20
    }
}

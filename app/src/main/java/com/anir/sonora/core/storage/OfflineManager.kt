package dev.sonora.player.core.storage

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import dev.sonora.player.core.common.isValidTrackId
import dev.sonora.player.core.model.DownloadTarget
import dev.sonora.player.core.model.Track
import dev.sonora.player.core.network.AudioEndpointResolver
import dev.sonora.player.core.network.RangeIgnoredException
import dev.sonora.player.core.network.downloadInParallel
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
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** Offline audio downloader using ranged POST chunks, Content-Range verification, and atomic rename. */
class OfflineManager(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val vault: LibraryVault,
    private val resolver: AudioEndpointResolver,
    private val exporter: Mp3Exporter,
) {
    private class ActiveTask(val sequence: Long) {
        lateinit var job: Job
        val calls: MutableSet<Call> = ConcurrentHashMap.newKeySet()
        fun abortCalls() = calls.forEach { it.cancel() }
        fun cancel() {
            job.cancel()
            abortCalls()
        }
    }

    private val folder = File(context.filesDir, "offline_audio").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrency = Semaphore(3)
    private val tasks = ConcurrentHashMap<String, ActiveTask>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val counter = AtomicLong()
    private val exports = ConcurrentHashMap.newKeySet<String>()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress

    init {
        scope.launch { reconcileOnStartup() }
    }

    fun localFile(trackId: String): File? {
        if (!isValidTrackId(trackId)) return null
        return File(folder, trackId).takeIf { it.isFile && it.length() > 0 }
    }

    /** Where a downloaded track can be played from: app storage or the Music folder. */
    fun localUri(trackId: String): Uri? {
        localFile(trackId)?.let { return Uri.fromFile(it) }
        val uri = vault.snapshot.value.musicDownloads[trackId]?.let(Uri::parse) ?: return null
        return uri.takeIf { exporter.library.size(it) != null }
    }

    fun isDownloading(trackId: String): Boolean = tasks.containsKey(trackId)

    fun enqueue(track: Track) {
        if (!isValidTrackId(track.id) || localUri(track.id) != null) return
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

    /** One-off "Save as MP3": copies a track to Music/Sonora without changing its offline state. */
    fun saveAsMp3(track: Track) {
        if (!isValidTrackId(track.id) || !exports.add(track.id)) return
        showToast("بيحفظ MP3: ${track.title}")
        scope.launch {
            val task = ActiveTask(counter.incrementAndGet())
            task.job = coroutineContext[Job]!!
            val partFile = File(folder, "${track.id}.mp3job.part")
            try {
                concurrency.withPermit {
                    val source = localUri(track.id) ?: run {
                        streamToFile(track, partFile, task)
                        Uri.fromFile(partFile)
                    }
                    exportToMusic(track, source)
                }
                showToast("اتحفظ في Music/Sonora: ${track.title}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast("MP3 فشل: ${e.message ?: track.title}")
            } finally {
                partFile.delete()
                exports.remove(track.id)
            }
        }
    }

    fun delete(trackId: String) {
        tasks.remove(trackId)?.cancel()
        val musicUri = vault.snapshot.value.musicDownloads[trackId]
        vault.removeDownload(trackId)
        scope.launch {
            synchronized(lockFor(trackId)) {
                File(folder, trackId).delete()
                musicUri?.let { exporter.library.delete(Uri.parse(it)) }
            }
        }
    }

    fun storageUsedBytes(): Long = folder.listFiles().orEmpty().sumOf { it.length() } +
        vault.snapshot.value.musicDownloads.values.sumOf { exporter.library.size(Uri.parse(it)) ?: 0L }

    private suspend fun exportToMusic(track: Track, source: Uri, onProgress: (Float) -> Unit = {}): Uri =
        exporter.export(
            source,
            track.title,
            track.artist,
            exporter.fetchCover(track.artworkUrl),
            vault.snapshot.value.mp3BitrateKbps,
            onProgress,
        )

    private suspend fun executeDownload(track: Track, task: ActiveTask) {
        val partFile = File(folder, "${track.id}.${task.sequence}.part")
        val toMusic = vault.snapshot.value.downloadTarget == DownloadTarget.MUSIC
        var published: Uri? = null
        try {
            concurrency.withPermit {
                // Downloading fills the whole bar for app storage; MP3 conversion takes the last 20%.
                streamToFile(track, partFile, task, progressScale = if (toMusic) 0.8f else 1f)
                if (toMusic) {
                    published = exportToMusic(track, Uri.fromFile(partFile)) { done ->
                        _progress.update { it + (track.id to 0.8f + 0.2f * done) }
                    }
                }
            }
            coroutineContext.ensureActive()
            synchronized(lockFor(track.id)) {
                if (tasks[track.id] !== task) throw CancellationException("Removed")
                if (toMusic) {
                    partFile.delete()
                } else {
                    val target = File(folder, track.id)
                    target.delete()
                    if (!partFile.renameTo(target)) throw IOException("Failed saving ${track.id}")
                }
                vault.markDownloadComplete(track, published?.toString())
            }
        } catch (_: CancellationException) {
            partFile.delete()
            published?.let(exporter.library::delete)
        } catch (e: Exception) {
            partFile.delete()
            published?.let(exporter.library::delete)
            vault.dropPendingDownload(track.id)
            showToast("Download failed: ${track.title} (${e.message})")
        } finally {
            tasks.remove(track.id, task)
            _progress.update { it - track.id }
        }
    }

    private suspend fun streamToFile(track: Track, partFile: File, task: ActiveTask, progressScale: Float? = null) {
        val endpoint = resolver.resolve(track.id, vault.snapshot.value.downloadQuality)
        var totalSize = Regex("""[?&]clen=(\d+)""").find(endpoint.url)?.groupValues?.get(1)?.toLongOrNull()
        var offset = 0L
        var requestIndex = 0

        val knownSize = totalSize
        if (knownSize != null && knownSize > 0) {
            try {
                downloadParallel(track.id, endpoint, partFile, knownSize, task, progressScale)
                return
            } catch (e: RangeIgnoredException) {
                // Fall through: the sequential path below handles a full-body response.
            }
        }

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
                task.calls.add(call)

                var done = false
                call.execute().use { response ->
                    when {
                        response.code == 416 && offset > 0 && (totalSize == null || offset >= totalSize!!) -> done = true
                        !response.isSuccessful -> throw IOException("HTTP ${response.code}")
                        response.code == 200 -> {
                            out.channel.truncate(0)
                            out.channel.position(0)
                            val body = response.body?.byteStream() ?: throw IOException("Empty body")
                            offset = copyStream(body, out, track.id, totalSize, progressScale)
                            totalSize = offset
                            done = true
                        }
                        else -> {
                            val parsed = parseContentRange(response.header("Content-Range"))
                                ?: throw IOException("Missing Content-Range header")
                            if (parsed.first != offset) throw IOException("Unexpected range start: ${parsed.first}")
                            if (totalSize == null) totalSize = parsed.third
                            val body = response.body?.byteStream() ?: throw IOException("Empty body")
                            val received = copyStream(body, out, track.id, totalSize, progressScale, offset)
                            if (received == 0L) throw IOException("Received empty range")
                            offset += received
                        }
                    }
                }
                task.calls.remove(call)
                if (done || (totalSize != null && offset >= totalSize!!)) break
            }
            out.fd.sync()
        }
        val expected = totalSize
        if (expected != null && partFile.length() != expected) throw IOException("Incomplete download")
        if (partFile.length() == 0L) throw IOException("Empty offline file")
    }

    private suspend fun downloadParallel(
        trackId: String,
        endpoint: AudioEndpointResolver.Endpoint,
        partFile: File,
        totalSize: Long,
        task: ActiveTask,
        progressScale: Float?,
    ) {
        val requestIndex = AtomicLong()
        val reportedPercent = AtomicLong()
        downloadInParallel(
            target = partFile,
            totalSize = totalSize,
            fetch = { start, end -> openRange(endpoint, start, end, requestIndex.incrementAndGet(), task) },
            abort = task::abortCalls,
            onProgress = { done ->
                if (progressScale != null) {
                    // One UI update per percent, not one per network read.
                    val percent = done * 100 / totalSize
                    if (reportedPercent.getAndSet(percent) != percent) {
                        _progress.update { it + (trackId to percent / 100f * progressScale) }
                    }
                }
            },
        )
    }

    private fun openRange(
        endpoint: AudioEndpointResolver.Endpoint,
        start: Long,
        end: Long,
        requestNumber: Long,
        task: ActiveTask,
    ): InputStream {
        val request = Request.Builder()
            .url("${endpoint.url}&rn=$requestNumber")
            .post(byteArrayOf(0x78, 0).toRequestBody())
            .header("Range", "bytes=$start-$end")
            .apply { endpoint.headers.forEach { (k, v) -> header(k, v) } }
            .build()
        val call = httpClient.newCall(request)
        task.calls.add(call)
        val response = call.execute()
        val problem = when {
            response.code == 200 -> RangeIgnoredException()
            !response.isSuccessful -> IOException("HTTP ${response.code}")
            parseContentRange(response.header("Content-Range"))?.first != start -> IOException("Unexpected Content-Range")
            else -> null
        }
        val body = response.body?.byteStream()
        if (problem != null || body == null) {
            response.close()
            task.calls.remove(call)
            throw problem ?: IOException("Empty body")
        }
        return object : FilterInputStream(body) {
            override fun close() {
                response.close()
                task.calls.remove(call)
            }
        }
    }

    private suspend fun copyStream(
        input: InputStream,
        out: FileOutputStream,
        trackId: String,
        totalSize: Long?,
        progressScale: Float?,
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
                if (progressScale != null && totalSize != null && totalSize > 0) {
                    val pct = ((baseOffset + written).toFloat() / totalSize).coerceAtMost(1f)
                    _progress.update { map -> map + (trackId to pct * progressScale) }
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

        val snap = vault.snapshot.value
        val inApp = files.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0 }.map { it.name }
        val inMusic = snap.musicDownloads.filterValues { exporter.library.size(Uri.parse(it)) != null }.keys
        val validIds = (inApp + inMusic).toSet()
        snap.downloads.filter { it.id !in validIds }.forEach { vault.removeDownload(it.id) }

        if (vault.isCleanLoad) {
            val tracked = snap.downloads.map { it.id }.toSet() + snap.pendingDownloads.map { it.id }
            files.filter { it.isFile && !it.name.endsWith(".part") && it.name !in tracked }.forEach { it.delete() }
        }

        snap.pendingDownloads.forEach { track ->
            if (track.id in validIds) vault.markDownloadComplete(track, snap.musicDownloads[track.id]) else enqueue(track)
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

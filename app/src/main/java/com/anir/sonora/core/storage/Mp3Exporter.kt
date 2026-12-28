package dev.sonora.player.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import dev.sonora.player.core.common.safeFileName
import dev.sonora.player.core.media.Mp3Converter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.coroutineContext

/** Turns audio into a tagged MP3 in Music/Sonora; also owns the converter screen's background job. */
class Mp3Exporter(private val context: Context, private val httpClient: OkHttpClient, val library: MusicLibrary) {

    sealed interface State {
        data object Idle : State
        data class Running(val progress: Float) : State
        data class Done(val fileName: String) : State
        data class Failed(val reason: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    suspend fun export(
        source: Uri,
        title: String,
        artist: String,
        cover: ByteArray?,
        kbps: Int,
        onProgress: (Float) -> Unit,
    ): Uri {
        val temp = File.createTempFile("mp3_", ".mp3", context.cacheDir)
        try {
            Mp3Converter.convert(context, source, temp, kbps, title, artist, cover?.let(::toJpeg), onProgress)
            coroutineContext.ensureActive()
            return library.publish(temp, safeFileName(artist, title))
        } finally {
            temp.delete()
        }
    }

    fun start(source: Uri, title: String, artist: String, cover: ByteArray?, kbps: Int) {
        if (job?.isActive == true) return
        _state.value = State.Running(0f)
        job = scope.launch {
            try {
                export(source, title, artist, cover, kbps) { _state.value = State.Running(it) }
                _state.value = State.Done("${safeFileName(artist, title)}.mp3")
            } catch (e: CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (e: Exception) {
                _state.value = State.Failed(e.message ?: "Conversion failed")
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun reset() {
        if (job?.isActive != true) _state.value = State.Idle
    }

    /** Cover art is optional: a failed fetch yields an MP3 without a picture. */
    fun fetchCover(url: String?): ByteArray? = url?.let {
        runCatching {
            httpClient.newCall(Request.Builder().url(it).build()).execute().use { response ->
                if (response.isSuccessful) response.body?.bytes() else null
            }
        }.getOrNull()
    }

    // Re-encodes WebP/PNG thumbnails to a bounded JPEG, which every player accepts in an ID3 tag.
    private fun toJpeg(image: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1000) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(image, 0, image.size, options) ?: return null
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }
}

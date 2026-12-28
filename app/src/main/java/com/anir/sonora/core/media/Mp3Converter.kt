package com.anir.sonora.core.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

/** Decodes any audio the device can play and re-encodes it to a tagged MP3 file. */
object Mp3Converter {
    private const val TIMEOUT_US = 10_000L

    suspend fun convert(
        context: Context,
        source: Uri,
        target: File,
        kbps: Int,
        title: String,
        artist: String,
        coverJpeg: ByteArray?,
        onProgress: (Float) -> Unit = {},
    ) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, source, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio track found")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L

            BufferedOutputStream(target.outputStream()).use { out ->
                out.write(Id3Tag.build(title, artist, coverJpeg))
                Sink(out, kbps).use { sink ->
                    val progress = { timeUs: Long ->
                        if (durationUs > 0) onProgress((timeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                    }
                    if (format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_RAW) {
                        copyRaw(extractor, format, sink, progress)
                    } else {
                        decode(extractor, format, sink, progress)
                    }
                    sink.finish()
                }
            }
        } finally {
            extractor.release()
        }
    }

    /** Creates the encoder once the decoder has reported its real output format. */
    private class Sink(private val out: OutputStream, private val kbps: Int) : AutoCloseable {
        private var adapter: PcmAdapter? = null
        private var writer: Mp3Writer? = null
        private var shape: Triple<Int, Int, Int>? = null

        fun configure(format: MediaFormat) {
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                PcmAdapter.ENCODING_16BIT
            }
            val next = Triple(rate, channels, encoding)
            if (next == shape) return
            if (writer != null) throw IOException("Audio format changed mid-stream")
            val pcm = PcmAdapter(encoding, channels)
            adapter = pcm
            writer = Mp3Writer(out, rate, pcm.outputChannels, kbps)
            shape = next
        }

        fun write(chunk: ByteArray) {
            val pcm = adapter ?: throw IOException("Decoder produced audio before its format")
            writer!!.write(pcm.convert(chunk))
        }

        fun finish() {
            writer?.finish() ?: throw IOException("No audio could be decoded")
        }

        override fun close() {
            writer?.close()
        }
    }

    private suspend fun copyRaw(extractor: MediaExtractor, format: MediaFormat, sink: Sink, progress: (Long) -> Unit) {
        sink.configure(format)
        val buffer = ByteBuffer.allocate(1 shl 18)
        while (true) {
            coroutineContext.ensureActive()
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) return
            val chunk = ByteArray(size)
            buffer.position(0)
            buffer.get(chunk)
            sink.write(chunk)
            progress(extractor.sampleTime)
            extractor.advance()
        }
    }

    private suspend fun decode(extractor: MediaExtractor, format: MediaFormat, sink: Sink, progress: (Long) -> Unit) {
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idleRounds = 0
            while (true) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    sink.configure(codec.outputFormat)
                } else if (index >= 0) {
                    idleRounds = 0
                    if (info.size > 0) {
                        sink.configure(codec.getOutputFormat(index))
                        val buffer = codec.getOutputBuffer(index)!!
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val chunk = ByteArray(info.size)
                        buffer.get(chunk)
                        sink.write(chunk)
                        progress(info.presentationTimeUs)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } else if (inputDone && ++idleRounds > 500) {
                    throw IOException("Decoder stalled")
                }
            }
        } finally {
            codec.release()
        }
    }
}

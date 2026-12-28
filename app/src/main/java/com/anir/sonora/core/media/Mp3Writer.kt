package com.anir.sonora.core.media

import java.io.Closeable
import java.io.IOException
import java.io.OutputStream

/** Streams interleaved 16-bit PCM (mono or stereo) into [out] as constant-bitrate MP3. */
class Mp3Writer(private val out: OutputStream, sampleRate: Int, private val channels: Int, kbps: Int) : Closeable {
    private var handle = NativeLame.open(sampleRate, channels, kbps)
    private var buffer = ByteArray(16 * 1024)

    init {
        if (handle == 0L) throw IOException("MP3 encoder rejected ${sampleRate}Hz/$channels ch/${kbps}kbps")
    }

    fun write(pcm: ShortArray) {
        val frames = pcm.size / channels
        val needed = frames + frames / 4 + 7200
        if (buffer.size < needed) buffer = ByteArray(needed)
        emit(NativeLame.encode(handle, pcm, frames, buffer))
    }

    fun finish() = emit(NativeLame.flush(handle, buffer))

    private fun emit(count: Int) {
        if (count < 0) throw IOException("MP3 encoding failed ($count)")
        out.write(buffer, 0, count)
    }

    override fun close() {
        if (handle != 0L) NativeLame.close(handle)
        handle = 0L
    }
}

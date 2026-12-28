package com.anir.sonora.core.media

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Converts decoder output to interleaved 16-bit mono/stereo, carrying partial frames between buffers. */
class PcmAdapter(private val encoding: Int, private val channels: Int) {
    val outputChannels = if (channels == 1) 1 else 2
    private val bytesPerSample = when (encoding) {
        ENCODING_8BIT -> 1
        ENCODING_16BIT -> 2
        ENCODING_24BIT -> 3
        ENCODING_32BIT, ENCODING_FLOAT -> 4
        else -> throw IllegalArgumentException("Unsupported PCM encoding $encoding")
    }
    private var carry = ByteArray(0)

    init {
        require(channels in 1..8) { "Unsupported channel count $channels" }
    }

    fun convert(chunk: ByteArray): ShortArray {
        val data = if (carry.isEmpty()) chunk else carry + chunk
        val frameBytes = bytesPerSample * channels
        val frames = data.size / frameBytes
        carry = data.copyOfRange(frames * frameBytes, data.size)
        val input = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val out = ShortArray(frames * outputChannels)
        val frame = FloatArray(channels)
        for (f in 0 until frames) {
            for (c in 0 until channels) frame[c] = sample(input, f * frameBytes + c * bytesPerSample)
            if (channels <= 2) {
                for (c in 0 until channels) out[f * outputChannels + c] = clamp(frame[c])
            } else {
                // Fold the centre channel into both sides so vocals survive the downmix.
                val centre = 0.7071f * frame[2]
                out[f * 2] = clamp((frame[0] + centre) / 1.7071f)
                out[f * 2 + 1] = clamp((frame[1] + centre) / 1.7071f)
            }
        }
        return out
    }

    private fun sample(b: ByteBuffer, at: Int): Float = when (encoding) {
        ENCODING_8BIT -> ((b.get(at).toInt() and 0xFF) - 128) * 256f
        ENCODING_16BIT -> b.getShort(at).toFloat()
        ENCODING_24BIT -> ((b.get(at + 2).toInt() shl 8) or (b.get(at + 1).toInt() and 0xFF)).toFloat()
        ENCODING_32BIT -> (b.getInt(at) shr 16).toFloat()
        else -> b.getFloat(at).let { if (it.isFinite()) it * 32767f else 0f }
    }

    private fun clamp(value: Float): Short = value.coerceIn(-32768f, 32767f).toInt().toShort()

    // Values of android.media.AudioFormat.ENCODING_PCM_*, repeated here to keep this class JVM-testable.
    companion object {
        const val ENCODING_16BIT = 2
        const val ENCODING_8BIT = 3
        const val ENCODING_FLOAT = 4
        const val ENCODING_24BIT = 21
        const val ENCODING_32BIT = 22
    }
}

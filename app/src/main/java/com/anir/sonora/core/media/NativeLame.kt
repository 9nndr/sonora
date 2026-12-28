package com.anir.sonora.core.media

/** JNI surface of cpp/sonora_mp3.c (LAME 3.99.5). */
object NativeLame {
    init {
        System.loadLibrary("sonora_mp3")
    }

    external fun open(sampleRate: Int, channels: Int, kbps: Int): Long
    external fun encode(handle: Long, pcm: ShortArray, frames: Int, out: ByteArray): Int
    external fun flush(handle: Long, out: ByteArray): Int
    external fun close(handle: Long)
}

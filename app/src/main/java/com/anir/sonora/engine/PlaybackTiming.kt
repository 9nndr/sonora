package com.anir.sonora.engine

/** Time from the user's press to the first ready frame, for the error report. */
object PlaybackTiming {
    @Volatile private var requestAtMs = 0L

    fun mark() {
        requestAtMs = System.currentTimeMillis()
    }

    fun consume(): Long {
        val value = requestAtMs
        requestAtMs = 0L
        return value
    }
}

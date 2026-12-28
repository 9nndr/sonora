package com.anir.sonora.engine

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

@OptIn(UnstableApi::class)
object SleepScheduler {
    sealed interface Status {
        data object Off : Status
        data class Countdown(val endsAtMs: Long) : Status
        data object EndOfTrack : Status
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _status = MutableStateFlow<Status>(Status.Off)
    val status: StateFlow<Status> = _status

    private val pauseTask = Runnable {
        AudioEngineService.activePlayer?.pause()
        _status.value = Status.Off
    }

    fun startMinutes(minutes: Int) {
        cancel()
        val target = System.currentTimeMillis() + minutes * 60_000L
        _status.value = Status.Countdown(target)
        mainHandler.postDelayed(pauseTask, minutes * 60_000L)
    }

    fun stopAfterCurrentTrack() {
        cancel()
        _status.value = Status.EndOfTrack
        AudioEngineService.activePlayer?.pauseAtEndOfMediaItems = true
    }

    fun cancel() {
        mainHandler.removeCallbacks(pauseTask)
        if (_status.value == Status.EndOfTrack) {
            AudioEngineService.activePlayer?.pauseAtEndOfMediaItems = false
        }
        _status.value = Status.Off
    }

    internal fun onTrackBoundaryPaused() {
        if (_status.value == Status.EndOfTrack) {
            AudioEngineService.activePlayer?.pauseAtEndOfMediaItems = false
            _status.value = Status.Off
        }
    }
}

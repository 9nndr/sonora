package com.anir.sonora.engine

import com.anir.sonora.core.model.Track

/**
 * A fixed list that outlives the screen that started it.
 *
 * When ms gta vi plays its list, the player asks here for the next song instead of asking the
 * radio, so the queue stays exactly that list, in that order, to its end. It is cleared whenever
 * anything else starts playing, which is what keeps the radio and the fixed list from ever mixing.
 */
object QueueFeeder {
    @Volatile
    var next: (suspend () -> Track?)? = null

    fun clear() {
        next = null
    }

    val active: Boolean get() = next != null
}

package com.anir.sonora.engine

/**
 * The radio switch, shared by the queue screen and the player in one process.
 * Off means a queue never grows beyond what it was handed.
 */
object RadioSwitch {
    @Volatile var enabled: Boolean = true
}

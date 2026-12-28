package com.anir.sonora.core.model

import kotlinx.serialization.Serializable

/**
 * Source rendition preference. The server only offers a few renditions per track, so neighbouring
 * levels can resolve to the same one; the player badge shows what was actually picked.
 */
@Serializable
enum class AudioQuality(val label: String, val targetKbps: Int) {
    LOWEST("Very low", 0),
    LOW("Low", 50),
    MEDIUM("Medium", 70),
    HIGH("High", 128),
    HIGHEST("Very high", Int.MAX_VALUE),
}

@Serializable
enum class DownloadTarget(val label: String) {
    APP("Inside app"),
    MUSIC("Music folder (MP3)"),
}

val MP3_BITRATES_KBPS = listOf(32, 64, 96, 128, 192, 256, 320)

fun <T> selectByQuality(items: List<T>, quality: AudioQuality, kbps: (T) -> Int, isOpus: (T) -> Boolean): T? {
    val ascending = compareBy<T>({ kbps(it) }, { if (isOpus(it)) 1 else 0 })
    return when (quality) {
        AudioQuality.LOWEST -> items.minWithOrNull(ascending)
        AudioQuality.HIGHEST -> items.maxWithOrNull(ascending)
        else -> items.minWithOrNull(
            compareBy<T>({ kotlin.math.abs(kbps(it) - quality.targetKbps) }, { if (isOpus(it)) 0 else 1 })
        )
    }
}

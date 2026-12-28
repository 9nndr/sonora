package dev.sonora.player.engine

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.util.Log
import dev.sonora.player.core.model.EqualizerProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.ln

/**
 * Manages optional hardware/platform audio effects: Equalizer, BassBoost, 3D Virtualizer,
 * LoudnessEnhancer, and the signature one-tap SpatialBoost curve.
 */
class SoundProcessor {

    data class DeviceBands(val centersHz: List<Int>, val minMb: Int, val maxMb: Int)

    private val _deviceBands = MutableStateFlow<DeviceBands?>(null)
    val deviceBands: StateFlow<DeviceBands?> = _deviceBands

    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudness: LoudnessEnhancer? = null
    private var activeProfile = EqualizerProfile()

    @Synchronized
    fun attach(sessionId: Int) {
        release()
        if (sessionId <= 0) return
        eq = runCatching { Equalizer(0, sessionId) }.getOrNull()
        bass = runCatching { BassBoost(0, sessionId) }.getOrNull()
        virtualizer = runCatching { Virtualizer(0, sessionId) }.getOrNull()
        loudness = runCatching { LoudnessEnhancer(sessionId) }.getOrNull()

        _deviceBands.value = eq?.let { engine ->
            runCatching {
                val range = engine.bandLevelRange
                DeviceBands(
                    centersHz = (0 until engine.numberOfBands).map { engine.getCenterFreq(it.toShort()) / 1000 },
                    minMb = range[0].toInt(),
                    maxMb = range[1].toInt(),
                )
            }.onFailure { err ->
                Log.w(TAG, "Hardware EQ unavailable on device", err)
                runCatching { engine.release() }
                eq = null
            }.getOrNull()
        }
        apply(activeProfile)
    }

    @Synchronized
    fun release() {
        listOfNotNull(eq, bass, virtualizer, loudness).forEach { runCatching { it.release() } }
        eq = null
        bass = null
        virtualizer = null
        loudness = null
        _deviceBands.value = null
    }

    @Synchronized
    fun apply(profile: EqualizerProfile) {
        activeProfile = profile
        val enabled = profile.enabled || profile.spatialBoost
        val bands = _deviceBands.value

        runCatching {
            eq?.let { engine ->
                val targetLevels = if (profile.spatialBoost && bands != null) {
                    presetCurve(PRESET_SPATIAL_BOOST, bands)
                } else {
                    profile.bandsMb
                }
                for (index in 0 until engine.numberOfBands) {
                    val level = targetLevels.getOrElse(index) { 0 }
                        .coerceIn(bands?.minMb ?: -1500, bands?.maxMb ?: 1500)
                    engine.setBandLevel(index.toShort(), level.toShort())
                }
                engine.enabled = enabled
            }
        }

        val bassTarget = if (profile.spatialBoost) SPATIAL_BASS else profile.bassStrength
        val virtTarget = if (profile.spatialBoost) SPATIAL_STAGE else profile.virtualizerStrength
        val gainTarget = if (profile.spatialBoost) SPATIAL_LOUDNESS else profile.loudnessGainMb

        runCatching {
            bass?.let {
                if (it.strengthSupported) it.setStrength(bassTarget.coerceIn(0, 1000).toShort())
                it.enabled = enabled && bassTarget > 0
            }
        }
        runCatching {
            virtualizer?.let {
                if (it.strengthSupported) it.setStrength(virtTarget.coerceIn(0, 1000).toShort())
                it.enabled = enabled && virtTarget > 0
            }
        }
        runCatching {
            loudness?.let {
                it.setTargetGain(gainTarget.coerceIn(0, 2000))
                it.enabled = enabled && gainTarget > 0
            }
        }
    }

    companion object {
        private const val TAG = "SoundProcessor"
        const val PRESET_SPATIAL_BOOST = "SpatialBoost"
        val PRESETS = listOf("Flat", "Bass boost", "Vocal", "Treble", "Rock", "Pop", "Acoustic")

        private const val SPATIAL_BASS = 850
        private const val SPATIAL_STAGE = 700
        private const val SPATIAL_LOUDNESS = 450

        fun presetCurve(name: String, bands: DeviceBands): List<Int> = bands.centersHz.map { hz ->
            val db = when (name) {
                PRESET_SPATIAL_BOOST -> interpolate(hz, 9.0, -1.5, 1.0, 5.0, 7.0)
                "Bass boost" -> interpolate(hz, 8.0, 3.0, 0.0, 0.0, 0.0)
                "Vocal" -> interpolate(hz, -2.0, 0.0, 4.0, 5.0, 2.0)
                "Treble" -> interpolate(hz, 0.0, 0.0, 0.0, 4.0, 8.0)
                "Rock" -> interpolate(hz, 5.0, -1.0, -2.0, 3.0, 5.0)
                "Pop" -> interpolate(hz, 2.0, 3.0, 4.0, 2.0, 1.0)
                "Acoustic" -> interpolate(hz, 3.0, 1.0, 2.0, 3.0, 3.0)
                else -> 0.0
            }
            (db * 100).toInt().coerceIn(bands.minMb, bands.maxMb)
        }

        private fun interpolate(hz: Int, bass: Double, lowMid: Double, mid: Double, presence: Double, treble: Double): Double {
            val logFreq = ln(hz.coerceAtLeast(20).toDouble())
            return when {
                logFreq < ln(150.0) -> bass
                logFreq < ln(500.0) -> lowMid
                logFreq < ln(2000.0) -> mid
                logFreq < ln(6000.0) -> presence
                else -> treble
            }
        }
    }
}

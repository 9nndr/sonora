package com.anir.sonora.feature.sound

import com.anir.sonora.designsystem.LocalDockPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anir.sonora.designsystem.ActionPillButton
import com.anir.sonora.designsystem.LevelMeterBar
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.SonoraHeader
import com.anir.sonora.designsystem.ValueBadge
import com.anir.sonora.designsystem.glassCard
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.engine.SoundProcessor
import java.text.NumberFormat

@Composable
fun SoundStudioScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    val bands by container.soundProcessor.deviceBands.collectAsStateWithLifecycle()
    val eq = snapshot.equalizer
    val formatter = remember { NumberFormat.getNumberInstance() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = LocalDockPadding.current)) {
        SonoraHeader("استوديو الصوت", onBack)

        Column(
            Modifier
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .fillMaxWidth()
                .glassCard(RoundedCornerShape(22.dp), fill = sonoraPalette.raised)
                .toggleable(value = eq.spatialBoost, role = Role.Switch) { on ->
                    container.vault.updateEqualizer { it.copy(spatialBoost = on) }
                }
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("سبيشال بوست", style = MaterialTheme.typography.headlineSmall)
                    Text("باس غامق وتريبل نضيف ومجال 3D واسع بدوسة واحدة.", style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary)
                }
                Switch(
                    checked = eq.spatialBoost,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(checkedTrackColor = sonoraPalette.accent, checkedThumbColor = sonoraPalette.onAccent),
                )
            }
            LevelMeterBar(if (eq.spatialBoost) 1f else 0f, Modifier.fillMaxWidth())
        }

        val manualAllowed = !eq.spatialBoost
        Column(
            Modifier.padding(20.dp).fillMaxWidth().glassCard().padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("الإيكولايزر", style = MaterialTheme.typography.titleLarge)
                    if (!manualAllowed) Text("اقفل سبيشال بوست علشان تظبط بإيدك.", style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary)
                }
                Switch(
                    checked = eq.enabled,
                    enabled = manualAllowed,
                    onCheckedChange = { on -> container.vault.updateEqualizer { it.copy(enabled = on) } },
                    colors = SwitchDefaults.colors(checkedTrackColor = sonoraPalette.accent, checkedThumbColor = sonoraPalette.onAccent),
                )
            }

            val info = bands
            if (info == null) {
                Text(
                    "شغّل أغنية مرة واحدة علشان تفتح ترددات الإيكولايزر بتاعت جهازك.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = sonoraPalette.textSecondary,
                    modifier = Modifier.padding(top = 12.dp),
                )
            } else {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SoundProcessor.PRESETS.forEach { preset ->
                        ActionPillButton(presetLabel(preset), primary = eq.preset == preset, enabled = manualAllowed) {
                            container.vault.updateEqualizer {
                                it.copy(preset = preset, enabled = true, bandsMb = SoundProcessor.presetCurve(preset, info))
                            }
                        }
                    }
                }
                info.centersHz.forEachIndexed { idx, hz ->
                    val mb = eq.bandsMb.getOrElse(idx) { 0 }
                    StudioSlider(
                        label = if (hz >= 1000) "${formatter.format(hz / 1000.0)} kHz" else "$hz Hz",
                        value = mb.toFloat(),
                        range = info.minMb.toFloat()..info.maxMb.toFloat(),
                        readout = "%+.1f dB".format(mb / 100f),
                        enabled = manualAllowed && eq.enabled,
                    ) { updated ->
                        container.vault.updateEqualizer { current ->
                            val list = List(info.centersHz.size) { j -> current.bandsMb.getOrElse(j) { 0 } }.toMutableList()
                            list[idx] = updated.toInt()
                            current.copy(bandsMb = list, preset = "مخصص")
                        }
                    }
                }
            }
        }

        Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().glassCard().padding(18.dp)) {
            Text("مؤثرات الصوت", style = MaterialTheme.typography.titleLarge)
            val active = manualAllowed && eq.enabled
            StudioSlider("تقوية الباس", eq.bassStrength.toFloat(), 0f..1000f, "${eq.bassStrength / 10}%", active) {
                container.vault.updateEqualizer { s -> s.copy(bassStrength = it.toInt()) }
            }
            StudioSlider("مجال 3D", eq.virtualizerStrength.toFloat(), 0f..1000f, "${eq.virtualizerStrength / 10}%", active) {
                container.vault.updateEqualizer { s -> s.copy(virtualizerStrength = it.toInt()) }
            }
            StudioSlider("اللَودنس", eq.loudnessGainMb.toFloat(), 0f..1500f, "+%.1f dB".format(eq.loudnessGainMb / 100f), active) {
                container.vault.updateEqualizer { s -> s.copy(loudnessGainMb = it.toInt()) }
            }
        }
        Text(
            "المؤثرات شغالة جوه سونورا. دعم الجهاز بيختلف من موبايل للتاني.",
            style = MaterialTheme.typography.bodySmall,
            color = sonoraPalette.textSecondary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    readout: String,
    enabled: Boolean,
    onChange: (Float) -> Unit,
) {
    val clamped = value.coerceIn(range)
    val span = range.endInclusive - range.start
    val pct = if (span > 0f) (clamped - range.start) / span else 0f
    val zero = if (span > 0f) (0f.coerceIn(range) - range.start) / span else 0f

    Column(Modifier.padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            ValueBadge(readout, Modifier.widthIn(min = 78.dp))
        }
        Slider(
            value = clamped,
            onValueChange = onChange,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                stateDescription = readout
            },
            thumb = {
                Box(Modifier.size(14.dp, 22.dp).background(if (enabled) sonoraPalette.accent else sonoraPalette.trackBg, RoundedCornerShape(4.dp)))
            },
            track = { LevelMeterBar(pct, Modifier.fillMaxWidth(), origin = zero, enabled = enabled) },
        )
    }
}

private fun presetLabel(name: String): String = when (name) {
    "Flat" -> "مسطّح"
    "Bass boost" -> "تقوية الباس"
    "Vocal" -> "صوت"
    "Treble" -> "تريبل"
    "Rock" -> "روك"
    "Pop" -> "بوب"
    "Acoustic" -> "أكوستيك"
    "Custom" -> "مخصص"
    else -> name
}

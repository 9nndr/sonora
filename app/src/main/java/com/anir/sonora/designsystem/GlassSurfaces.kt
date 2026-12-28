package com.anir.sonora.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

@Composable
fun AmbientBackdrop(tint: Color = sonoraPalette.accentSecondary) {
    val palette = sonoraPalette
    Box(Modifier.fillMaxSize().background(palette.canvas)) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(tint.copy(alpha = if (palette.isDark) 0.16f else 0.08f), Color.Transparent),
                    center = Offset(120f, 180f),
                    radius = 950f,
                )
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(palette.accent.copy(alpha = if (palette.isDark) 0.10f else 0.05f), Color.Transparent),
                    center = Offset(900f, 1200f),
                    radius = 900f,
                )
            )
        )
    }
}

@Composable
fun Modifier.glassCard(
    shape: Shape = RoundedCornerShape(18.dp),
    fill: Color = sonoraPalette.surface,
    stroke: Color = sonoraPalette.border.copy(alpha = if (sonoraPalette.isDark) 0.65f else 0.8f),
): Modifier = this
    .clip(shape)
    .background(fill)
    .border(1.dp, stroke, shape)

@Composable
fun GlassIconButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    tint: Color = sonoraPalette.textPrimary,
    fill: Color = sonoraPalette.surface,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .glassCard(CircleShape, fill = fill)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun PrimaryPlayButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    enabled: Boolean = true,
    content: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val palette = sonoraPalette
    val bg = if (enabled) {
        Brush.linearGradient(listOf(palette.accent, palette.accentSecondary))
    } else {
        Brush.linearGradient(listOf(palette.trackBg, palette.trackBg))
    }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (content != null) content()
        else Icon(icon, description, tint = palette.onAccent, modifier = Modifier.size((size.value * 0.45f).dp))
    }
}

@Composable
fun SonoraPill(
    label: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = sonoraPalette
    val fill by animateColorAsState(if (selected) palette.accent else palette.surface, tween(150), label = "pillFill")
    val ink by animateColorAsState(if (selected) palette.onAccent else palette.textPrimary, tween(150), label = "pillInk")
    val stroke = if (selected) Color.Transparent else palette.border.copy(alpha = 0.7f)
    Box(
        modifier
            .glassCard(CircleShape, fill = fill, stroke = stroke)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
    }
}

@Composable
fun ActionPillButton(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = sonoraPalette
    val fill = when {
        !enabled -> palette.raised
        primary -> palette.accent
        else -> palette.surface
    }
    val ink = when {
        !enabled -> palette.textSecondary
        primary -> palette.onAccent
        else -> palette.textPrimary
    }
    Box(
        modifier
            .height(46.dp)
            .glassCard(RoundedCornerShape(14.dp), fill = fill, stroke = if (primary) Color.Transparent else palette.border)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
    }
}

@Composable
fun SonoraHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = onBack)
        Text(title, style = MaterialTheme.typography.headlineMedium, maxLines = 1)
    }
}

@Composable
fun ValueBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(sonoraPalette.raised)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = sonoraPalette.accentText)
    }
}

@Composable
fun LevelMeterBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    origin: Float = 0f,
    enabled: Boolean = true,
) {
    val palette = sonoraPalette
    val activeBrush = if (enabled) {
        Brush.horizontalGradient(listOf(palette.accent, palette.accentSecondary))
    } else {
        Brush.horizontalGradient(listOf(palette.trackBg, palette.trackBg))
    }
    Canvas(modifier.height(8.dp)) {
        drawRoundRect(
            color = palette.trackBg,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = CornerRadius(size.height / 2, size.height / 2),
        )
        val startX = (minOf(origin, fraction).coerceIn(0f, 1f)) * size.width
        val endX = (maxOf(origin, fraction).coerceIn(0f, 1f)) * size.width
        val barWidth = (endX - startX).coerceAtLeast(if (fraction > 0f) 4f else 0f)
        if (barWidth > 0f) {
            drawRoundRect(
                brush = activeBrush,
                topLeft = Offset(startX, 0f),
                size = Size(barWidth, size.height),
                cornerRadius = CornerRadius(size.height / 2, size.height / 2),
            )
        }
    }
}

/** Deterministic waveform seek bar — swipe or tap anywhere to scrub playback position. */
@Composable
fun WaveformSeekBar(
    trackId: String,
    progress: Float,
    modifier: Modifier = Modifier,
    onSeek: (Float) -> Unit,
    onPreview: (Float?) -> Unit = {},
) {
    val palette = sonoraPalette
    val bars = remember(trackId) {
        val seed = trackId.hashCode()
        List(44) { idx ->
            val v = abs(((seed * (idx + 7)) xor (idx * 31)) % 100) / 100f
            0.22f + v * 0.78f
        }
    }
    Box(
        modifier
            .pointerInput(trackId) {
                detectTapGestures { offset ->
                    val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                    onSeek(fraction)
                }
            }
            .pointerInput(trackId) {
                var latest = progress
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        latest = (offset.x / size.width).coerceIn(0f, 1f)
                        onPreview(latest)
                    },
                    onDragEnd = {
                        onPreview(null)
                        onSeek(latest)
                    },
                    onDragCancel = { onPreview(null) },
                ) { change, _ ->
                    change.consume()
                    latest = (change.position.x / size.width).coerceIn(0f, 1f)
                    onPreview(latest)
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val count = bars.size
            val step = size.width / count
            val barWidth = (step * 0.56f).coerceAtLeast(3f)
            val clamped = progress.coerceIn(0f, 1f)
            bars.forEachIndexed { i, amp ->
                val centerFrac = (i + 0.5f) / count
                val barHeight = size.height * amp
                val top = (size.height - barHeight) / 2f
                val left = i * step + (step - barWidth) / 2f
                val color = when {
                    centerFrac <= clamped -> palette.accent
                    else -> palette.trackBg
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, top),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                )
            }
        }
    }
}

package com.anir.sonora.feature.player

import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.graphics.vector.ImageVector
import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.anir.sonora.core.common.formatTimecode
import com.anir.sonora.core.model.AudioQuality
import com.anir.sonora.core.model.ArtistSummary
import com.anir.sonora.core.model.Track
import com.anir.sonora.designsystem.AmbientBackdrop
import com.anir.sonora.designsystem.ArtworkImage
import com.anir.sonora.designsystem.GlassIconButton
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.LocalTrackMenu
import com.anir.sonora.designsystem.PrimaryPlayButton
import com.anir.sonora.designsystem.SonoraIcons
import com.anir.sonora.designsystem.TrackMenuRequest
import com.anir.sonora.designsystem.ValueBadge
import com.anir.sonora.designsystem.WaveformSeekBar
import com.anir.sonora.designsystem.glassCard
import com.anir.sonora.designsystem.rememberArtworkAccent
import com.anir.sonora.designsystem.shareTrackLink
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.engine.RadioSwitch
import com.anir.sonora.engine.StreamCache
import com.anir.sonora.navigation.Destination
import com.anir.sonora.navigation.LocalRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val SWIPE_SKIP_PX = 140f

@Composable
private fun rememberPlaybackPosition(intervalMs: Long = 500): Long {
    val engine = LocalEngine.current
    var position by remember { mutableLongStateOf(engine.currentPositionMs()) }
    LaunchedEffect(engine.controller, intervalMs) {
        while (true) {
            position = engine.currentPositionMs()
            delay(intervalMs)
        }
    }
    return position
}

private fun Modifier.horizontalSkipGesture(
    getOffset: () -> Float,
    setOffset: (Float) -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
): Modifier = pointerInput(Unit) {
    detectHorizontalDragGestures(
        onDragEnd = {
            val dx = getOffset()
            if (dx < -SWIPE_SKIP_PX) onNext() else if (dx > SWIPE_SKIP_PX) onPrev()
            setOffset(0f)
        },
        onDragCancel = { setOffset(0f) },
    ) { change, delta ->
        change.consume()
        setOffset(getOffset() + delta)
    }
}

/** Swiping past a third of the width, either way, dismisses; anything shorter springs back. */
private fun Modifier.swipeToDismiss(
    getOffset: () -> Float,
    setOffset: (Float) -> Unit,
    onDismiss: () -> Unit,
): Modifier = pointerInput(Unit) {
    detectHorizontalDragGestures(
        onDragEnd = {
            if (abs(getOffset()) > size.width / 3f) onDismiss()
            setOffset(0f)
        },
        onDragCancel = { setOffset(0f) },
    ) { change, delta ->
        change.consume()
        setOffset(getOffset() + delta)
    }
}

@Composable
fun FloatingMiniPlayer(onExpand: () -> Unit, modifier: Modifier = Modifier) {
    val engine = LocalEngine.current
    val track = engine.activeTrack ?: return
    val posMs = rememberPlaybackPosition()
    val duration = engine.durationMs
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val progress = if (duration > 0) (posMs.toFloat() / duration).coerceIn(0f, 1f) else 0f

    Column(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            // The gesture sits outside the layer so the moving card doesn't skew drag distances.
            .swipeToDismiss({ dragOffset }, { dragOffset = it }, engine::closePlayer)
            .graphicsLayer {
                translationX = dragOffset
                alpha = 1f - (abs(dragOffset) / size.width).coerceIn(0f, 0.8f)
            }
            .glassCard(RoundedCornerShape(20.dp), fill = sonoraPalette.raised.copy(alpha = 0.97f))
            .clickable(role = Role.Button, onClick = onExpand)
            .semantics { contentDescription = "افتح المشغّل الكامل" },
    ) {
        Row(
            Modifier.padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtworkImage(track.artworkUrl, 44.dp, corner = 12.dp)
            Crossfade(
                targetState = track,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                animationSpec = tween(160),
                label = "miniTrack",
            ) { item ->
                Column {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.artist, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(SonoraIcons.Previous, "السابق", tint = sonoraPalette.textSecondary, modifier = Modifier.size(36.dp).clip(CircleShape).clickable(onClick = engine::skipPrevious).padding(8.dp))
                    PrimaryPlayButton(
                        icon = if (engine.isPlaying) SonoraIcons.Pause else SonoraIcons.Play,
                        description = if (engine.isPlaying) "إيقاف مؤقت" else "تشغيل",
                        size = 42.dp,
                        content = if (engine.isBuffering) {
                            { CircularProgressIndicator(Modifier.size(18.dp), color = sonoraPalette.onAccent, strokeWidth = 2.dp) }
                        } else null,
                        onClick = engine::togglePlayPause,
                    )
                    Icon(SonoraIcons.Next, "التالي", tint = sonoraPalette.textSecondary, modifier = Modifier.size(36.dp).clip(CircleShape).clickable(onClick = engine::skipNext).padding(8.dp))
                }
            }
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.padding(horizontal = 14.dp).padding(bottom = 5.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(sonoraPalette.trackBg)) {
                Box(Modifier.fillMaxWidth(progress).height(3.dp).background(Brush.horizontalGradient(listOf(sonoraPalette.accent, sonoraPalette.accentSecondary))))
            }
        }
    }
}

@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun rememberQualityBadge(track: Track, quality: AudioQuality): String? {
    val container = LocalContainer.current
    val context = LocalContext.current
    return produceState<String?>(null, track.id, quality) {
        value = null
        repeat(30) {
            if (container.offlineManager.localUri(track.id) != null) {
                value = "محفوظ"
                return@produceState
            }
            if (withContext(Dispatchers.IO) { StreamCache.completeKey(context, track.id) } != null) {
                value = "محفوظ"
                return@produceState
            }
            container.resolver.peek(track.id)?.let {
                value = it.badgeLabel
                return@produceState
            }
            delay(1000)
        }
    }.value
}

@Composable
fun FullPlayerOverlay(onCollapse: () -> Unit) {
    val engine = LocalEngine.current
    val container = LocalContainer.current
    val router = LocalRouter.current
    val openMenu = LocalTrackMenu.current
    val context = LocalContext.current

    val track = engine.activeTrack
    if (track == null) {
        LaunchedEffect(Unit) { onCollapse() }
        return
    }

    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    val likedIds by container.vault.likedIds.collectAsStateWithLifecycle()
    val isLiked = track.id in likedIds
    val quality = snapshot.effectiveStreamQuality()
    val spatialBoost = snapshot.equalizer.spatialBoost
    val badge = rememberQualityBadge(track, quality)
    val accent = rememberArtworkAccent(track.artworkUrl)
    val positionMs = rememberPlaybackPosition(250)
    val durationMs = engine.durationMs

    var scrubPreview by remember(track.id) { mutableStateOf<Float?>(null) }
    var showQueue by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var artDrag by remember { mutableFloatStateOf(0f) }

    val progress = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    CompositionLocalProvider(LocalContentColor provides sonoraPalette.textPrimary) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
            AmbientBackdrop(tint = accent)
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 22.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassIconButton(Icons.Default.KeyboardArrowDown, "اقفل المشغّل", onClick = onCollapse)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        ValueBadge(badge ?: "بث")
                    }
                    GlassIconButton(Icons.Default.MoreVert, "خيارات أكتر") { openMenu(TrackMenuRequest(track, null)) }
                }

                Spacer(Modifier.height(14.dp))
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val coverSize = minOf(maxWidth, maxHeight, 300.dp)
                    if (coverSize > 20.dp) {
                        Box(
                            Modifier
                                .graphicsLayer {
                                    translationX = artDrag
                                    alpha = 1f - (abs(artDrag) / 900f).coerceAtMost(0.45f)
                                }
                                .horizontalSkipGesture({ artDrag }, { artDrag = it }, engine::skipNext, engine::skipPrevious)
                                .shadow(20.dp, RoundedCornerShape(28.dp))
                                .clip(RoundedCornerShape(28.dp)),
                        ) {
                            ArtworkImage(track.artworkUrl, coverSize, corner = 28.dp)
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(track.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            track.artist,
                            style = MaterialTheme.typography.bodyLarge,
                            color = sonoraPalette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = track.artistUrl?.let { url ->
                                Modifier.clickable { router.push(Destination.Artist(ArtistSummary(url, track.artist))) }
                            } ?: Modifier,
                        )
                    }
                    GlassIconButton(
                        icon = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        description = if (isLiked) "شيل الإعجاب" else "إعجاب",
                        size = 48.dp,
                        tint = if (isLiked) sonoraPalette.danger else sonoraPalette.textPrimary,
                    ) { container.vault.toggleLike(track) }
                }

                Spacer(Modifier.height(16.dp))
                // Media timeline always runs left to right, also on RTL devices
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    WaveformSeekBar(
                        trackId = track.id,
                        progress = scrubPreview ?: progress,
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        onSeek = { frac -> if (durationMs > 0) engine.seekTo((frac * durationMs).toLong()) },
                        onPreview = { scrubPreview = it },
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Text(formatTimecode((scrubPreview?.let { (it * durationMs).toLong() } ?: positionMs) / 1000), style = MaterialTheme.typography.labelSmall, color = sonoraPalette.accentText)
                        Spacer(Modifier.weight(1f))
                        Text(formatTimecode(durationMs / 1000), style = MaterialTheme.typography.labelSmall, color = sonoraPalette.textSecondary)
                    }
                }

                Spacer(Modifier.height(12.dp))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            SonoraIcons.Shuffle, "عشوائي",
                            tint = if (engine.shuffleEnabled) sonoraPalette.accentText else sonoraPalette.textSecondary,
                            modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = engine::toggleShuffle).padding(10.dp),
                        )
                        Icon(
                            SonoraIcons.Previous, "السابق",
                            tint = sonoraPalette.textPrimary,
                            modifier = Modifier.size(52.dp).clip(CircleShape).clickable(onClick = engine::skipPrevious).padding(10.dp),
                        )
                        PrimaryPlayButton(
                            icon = if (engine.isPlaying) SonoraIcons.Pause else SonoraIcons.Play,
                            description = if (engine.isPlaying) "إيقاف مؤقت" else "تشغيل",
                            size = 68.dp,
                            content = if (engine.isBuffering) {
                                { CircularProgressIndicator(Modifier.size(28.dp), color = sonoraPalette.onAccent, strokeWidth = 3.dp) }
                            } else null,
                            onClick = engine::togglePlayPause,
                        )
                        Icon(
                            SonoraIcons.Next, "التالي",
                            tint = sonoraPalette.textPrimary,
                            modifier = Modifier.size(52.dp).clip(CircleShape).clickable(onClick = engine::skipNext).padding(10.dp),
                        )
                        Icon(
                            if (engine.repeatMode == Player.REPEAT_MODE_ONE) SonoraIcons.RepeatOne else SonoraIcons.Repeat,
                            "تكرار",
                            tint = if (engine.repeatMode == Player.REPEAT_MODE_OFF) sonoraPalette.textSecondary else sonoraPalette.accentText,
                            modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = engine::cycleRepeatMode).padding(10.dp),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                // Modern bottom utility capsule row: Quality, SpatialBoost, Queue, Share
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        UtilityChip(quality.label, active = quality >= AudioQuality.HIGH, modifier = Modifier.fillMaxWidth()) { showQualityMenu = true }
                        DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                            AudioQuality.entries.forEach { level ->
                                DropdownMenuItem(
                                    text = { Text(level.label) },
                                    trailingIcon = { if (level == quality) Icon(Icons.Default.Check, null) },
                                    onClick = { showQualityMenu = false; if (level != quality) engine.setStreamQuality(level) },
                                )
                            }
                        }
                    }
                    UtilityChip("سبيشال بوست", active = spatialBoost, modifier = Modifier.weight(1f)) {
                        container.vault.updateEqualizer { it.copy(spatialBoost = !it.spatialBoost) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UtilityChip("قائمة التشغيل", active = false, modifier = Modifier.weight(1f)) { showQueue = true }
                    UtilityChip("مشاركة", active = false, modifier = Modifier.weight(1f)) { shareTrackLink(context, track) }
                }
                Spacer(Modifier.height(8.dp))
            }

        }

        BackHandler(enabled = showQueue) { showQueue = false }
        AnimatedVisibility(
            showQueue,
            enter = slideInVertically(tween(240)) { it },
            exit = slideOutVertically(tween(180)) { it },
        ) {
            QueueScreen(accent) { showQueue = false }
        }
    }
}

@Composable
private fun UtilityChip(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val palette = sonoraPalette
    val bg by animateColorAsState(if (active) palette.accent.copy(alpha = 0.2f) else palette.surface, tween(150), label = "chipBg")
    val ink by animateColorAsState(if (active) palette.accentText else palette.textPrimary, tween(150), label = "chipInk")
    Box(
        modifier
            .height(44.dp)
            .glassCard(RoundedCornerShape(14.dp), fill = bg, stroke = if (active) palette.accent.copy(alpha = 0.5f) else palette.border.copy(alpha = 0.6f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun QueueScreen(accent: Color, onBack: () -> Unit) {
    val engine = LocalEngine.current
    val queue = engine.queue
    val current = engine.currentIndex
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))

    // The pointerInput stops touches from reaching the player underneath.
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { } }
            // Keeps swipes on the queue from dragging the whole player down.
            .pointerInput(Unit) { detectVerticalDragGestures { change, _ -> change.consume() } },
    ) {
        AmbientBackdrop(tint = accent)
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", onClick = onBack)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("قائمة التشغيل", style = MaterialTheme.typography.headlineSmall)
                    Text("${queue.size} أغنية", style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary)
                }
                RadioToggleChip()
                if (current < queue.size - 1) {
                    TextButton(onClick = engine::clearUpcoming) { Text("مسح اللي جاي", color = sonoraPalette.accentText) }
                }
            }

            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(queue, key = { i, t -> "$i-${t.id}" }) { idx, track ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (idx == current) sonoraPalette.accent.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { engine.jumpToIndex(idx) }
                            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArtworkImage(track.artworkUrl, 52.dp, corner = 10.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(
                                track.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (idx == current) sonoraPalette.accentText else sonoraPalette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (idx == current) "بيتشغّل دلوقتي" else track.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = sonoraPalette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (idx != current) {
                            QueueRowButton(Icons.Default.KeyboardArrowUp, "طلّع لفوق", enabled = idx > 0) { engine.moveItem(idx, idx - 1) }
                            QueueRowButton(Icons.Default.KeyboardArrowDown, "نزّل لتحت", enabled = idx < queue.lastIndex) { engine.moveItem(idx, idx + 1) }
                            QueueRowButton(Icons.Default.Close, "حذف", enabled = true) { engine.removeAtIndex(idx) }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    SonoraIcons.Shuffle, "عشوائي",
                    tint = if (engine.shuffleEnabled) sonoraPalette.accentText else sonoraPalette.textSecondary,
                    modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = engine::toggleShuffle).padding(10.dp),
                )
                Icon(
                    SonoraIcons.Previous, "السابق",
                    modifier = Modifier.size(52.dp).clip(CircleShape).clickable(onClick = engine::skipPrevious).padding(10.dp),
                )
                PrimaryPlayButton(
                    icon = if (engine.isPlaying) SonoraIcons.Pause else SonoraIcons.Play,
                    description = if (engine.isPlaying) "إيقاف مؤقت" else "تشغيل",
                    size = 60.dp,
                    onClick = engine::togglePlayPause,
                )
                Icon(
                    SonoraIcons.Next, "التالي",
                    modifier = Modifier.size(52.dp).clip(CircleShape).clickable(onClick = engine::skipNext).padding(10.dp),
                )
                Icon(
                    if (engine.repeatMode == Player.REPEAT_MODE_ONE) SonoraIcons.RepeatOne else SonoraIcons.Repeat,
                    "تكرار",
                    tint = if (engine.repeatMode == Player.REPEAT_MODE_OFF) sonoraPalette.textSecondary else sonoraPalette.accentText,
                    modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = engine::cycleRepeatMode).padding(10.dp),
                )
            }
        }
    }
}

@Composable
private fun QueueRowButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    Icon(
        icon, description,
        tint = sonoraPalette.textSecondary.copy(alpha = if (enabled) 1f else 0.3f),
        modifier = Modifier.size(36.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick).padding(6.dp),
    )
}

/** Radio on/off: on lets the queue grow with related songs, off keeps it exactly as it is. */
@Composable
private fun RadioToggleChip() {
    val engine = LocalEngine.current
    val palette = sonoraPalette
    var on by remember { mutableStateOf(RadioSwitch.enabled) }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (on) palette.accent.copy(alpha = 0.18f) else palette.surface)
            .clickable {
                on = !on
                RadioSwitch.enabled = on
                engine.setRadioEnabled(on)
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (on) "راديو شغال" else "راديو مقفول",
            style = MaterialTheme.typography.labelMedium,
            color = if (on) palette.accentText else palette.textSecondary,
        )
    }
}

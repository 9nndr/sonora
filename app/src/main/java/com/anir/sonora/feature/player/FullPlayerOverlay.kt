package com.anir.sonora.feature.player

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.anir.sonora.core.common.formatTimecode
import com.anir.sonora.core.model.ArtistSummary
import com.anir.sonora.core.model.Track
import com.anir.sonora.core.network.LyricsClient
import com.anir.sonora.designsystem.AmbientBackdrop
import com.anir.sonora.designsystem.ArtworkImage
import com.anir.sonora.designsystem.EmptyMessage
import com.anir.sonora.designsystem.ErrorPanel
import com.anir.sonora.designsystem.GlassIconButton
import com.anir.sonora.designsystem.LoadingIndicator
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
import com.anir.sonora.engine.SleepScheduler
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

@Composable
fun FloatingMiniPlayer(onExpand: () -> Unit) {
    val engine = LocalEngine.current
    val track = engine.activeTrack ?: return
    val posMs = rememberPlaybackPosition()
    val duration = engine.durationMs
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val progress = if (duration > 0) (posMs.toFloat() / duration).coerceIn(0f, 1f) else 0f

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(20.dp), fill = sonoraPalette.raised.copy(alpha = 0.97f))
            .clickable(role = Role.Button, onClick = onExpand)
            .semantics { contentDescription = "افتح المشغّل الكامل" }
            .horizontalSkipGesture({ dragOffset }, { dragOffset = it }, engine::skipNext, engine::skipPrevious),
    ) {
        Row(
            Modifier.padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 6.dp).graphicsLayer { translationX = dragOffset / 2f },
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
        Box(Modifier.padding(horizontal = 14.dp).padding(bottom = 5.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(sonoraPalette.trackBg)) {
            Box(Modifier.fillMaxWidth(progress).height(3.dp).background(Brush.horizontalGradient(listOf(sonoraPalette.accent, sonoraPalette.accentSecondary))))
        }
    }
}

private sealed interface LyricsUiState {
    data object Idle : LyricsUiState
    data object Loading : LyricsUiState
    data object NotFound : LyricsUiState
    data object Error : LyricsUiState
    data class Loaded(val payload: LyricsClient.LyricsPayload) : LyricsUiState
}

@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun rememberTrackLyrics(track: Track, autoLookup: Boolean, retryToken: Int): LyricsUiState {
    val container = LocalContainer.current
    return produceState<LyricsUiState>(LyricsUiState.Loading, track.id, autoLookup, retryToken) {
        if (!autoLookup && retryToken == 0) {
            value = LyricsUiState.Idle
            return@produceState
        }
        value = LyricsUiState.Loading
        value = withContext(Dispatchers.IO) {
            runCatching { container.lyricsClient.lookup(track) }
                .fold(
                    onSuccess = { payload -> if (payload != null) LyricsUiState.Loaded(payload) else LyricsUiState.NotFound },
                    onFailure = { LyricsUiState.Error },
                )
        }
    }.value
}

@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun rememberQualityBadge(track: Track, hiRes: Boolean): String? {
    val container = LocalContainer.current
    return produceState<String?>(null, track.id, hiRes) {
        value = null
        repeat(30) {
            if (container.offlineManager.localFile(track.id) != null) {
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
    val sleepStatus by SleepScheduler.status.collectAsStateWithLifecycle()
    val isLiked = track.id in likedIds
    val hiRes = !snapshot.dataSaver
    val spatialBoost = snapshot.equalizer.spatialBoost
    val badge = rememberQualityBadge(track, hiRes)
    val accent = rememberArtworkAccent(track.artworkUrl)
    val positionMs = rememberPlaybackPosition(250)
    val durationMs = engine.durationMs

    var lyricsAttempt by remember(track.id) { mutableIntStateOf(0) }
    val lyricsState = key(track.id) { rememberTrackLyrics(track, snapshot.autoLyrics, lyricsAttempt) }
    var scrubPreview by remember(track.id) { mutableStateOf<Float?>(null) }
    var showQueue by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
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
                    Column(Modifier.weight(1f)) {
                        Text(track.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
                        description = if (isLiked) "شيل من المفضلة" else "أضف للمفضلة",
                        size = 48.dp,
                        tint = if (isLiked) sonoraPalette.danger else sonoraPalette.textPrimary,
                    ) { container.vault.toggleLike(track) }
                }

                Spacer(Modifier.height(16.dp))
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

                Spacer(Modifier.height(12.dp))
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

                Spacer(Modifier.height(16.dp))
                // Modern bottom utility capsule row: Quality, SpatialBoost, Lyrics, Sleep, Queue, Share
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        UtilityChip(if (hiRes) "جودة عالية" else "توفير", active = hiRes, modifier = Modifier.fillMaxWidth()) { showQualityMenu = true }
                        DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("جودة عالية (أفضل Opus)") },
                                trailingIcon = { if (hiRes) Icon(Icons.Default.Check, null) },
                                onClick = { showQualityMenu = false; if (!hiRes) engine.setHiResEnabled(true) },
                            )
                            DropdownMenuItem(
                                text = { Text("توفير البيانات") },
                                trailingIcon = { if (!hiRes) Icon(Icons.Default.Check, null) },
                                onClick = { showQualityMenu = false; if (hiRes) engine.setHiResEnabled(false) },
                            )
                        }
                    }
                    UtilityChip("سبيشال بوست", active = spatialBoost, modifier = Modifier.weight(1.25f)) {
                        container.vault.updateEqualizer { it.copy(spatialBoost = !it.spatialBoost) }
                    }
                    UtilityChip("الكلمات", active = showLyrics, modifier = Modifier.weight(1f)) {
                        showLyrics = true
                        if (lyricsState == LyricsUiState.Idle || lyricsState == LyricsUiState.Error) lyricsAttempt++
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UtilityChip("قائمة التشغيل", active = false, modifier = Modifier.weight(1f)) { showQueue = true }
                    UtilityChip(sleepText(sleepStatus), active = sleepStatus != SleepScheduler.Status.Off, modifier = Modifier.weight(1f)) { showSleep = true }
                    GlassIconButton(Icons.Default.Share, "مشاركة", size = 44.dp) { shareTrackLink(context, track) }
                }
                Spacer(Modifier.height(8.dp))
            }

            BackHandler(enabled = showLyrics) { showLyrics = false }
            AnimatedVisibility(showLyrics, enter = fadeIn(tween(180)), exit = fadeOut(tween(120))) {
                LyricsOverlay(
                    track = track,
                    state = lyricsState,
                    positionMs = positionMs,
                    onRequest = { lyricsAttempt++ },
                    onClose = { showLyrics = false },
                )
            }
        }

        if (showQueue) QueueBottomSheet { showQueue = false }
        if (showSleep) SleepBottomSheet { showSleep = false }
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
private fun sleepText(status: SleepScheduler.Status): String = when (status) {
    is SleepScheduler.Status.Countdown -> {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(status) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1000)
            }
        }
        formatTimecode(((status.endsAtMs - now) / 1000).coerceAtLeast(0))
    }
    SleepScheduler.Status.EndOfTrack -> "آخر الأغنية"
    SleepScheduler.Status.Off -> "نوم"
}

@Composable
private fun LyricsOverlay(
    track: Track,
    state: LyricsUiState,
    positionMs: Long,
    onRequest: () -> Unit,
    onClose: () -> Unit,
) {
    val engine = LocalEngine.current
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        AmbientBackdrop()
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(Icons.Default.Close, "اقفل الكلمات", onClick = onClose)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("كلمات متزامنة", style = MaterialTheme.typography.headlineSmall)
                    Text(track.title, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            when (state) {
                LyricsUiState.Loading -> LoadingIndicator(Modifier.fillMaxSize())
                LyricsUiState.NotFound -> EmptyMessage("مفيش كلمات للأغنية دي.")
                LyricsUiState.Error -> ErrorPanel("مش قادر أوصل لـ LRCLIB دلوقتي.", onRetry = onRequest)
                LyricsUiState.Idle -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = onRequest) { Text("حمّل الكلمات من LRCLIB", color = sonoraPalette.accentText) }
                }
                is LyricsUiState.Loaded -> {
                    val payload = state.payload
                    if (payload.isSynced) {
                        val listState = rememberLazyListState()
                        val activeIdx = payload.lines.indexOfLast { it.timeMs <= positionMs + 300 }
                        LaunchedEffect(activeIdx) {
                            if (activeIdx >= 0) listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
                        }
                        LazyColumn(state = listState, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp)) {
                            itemsIndexed(payload.lines) { idx, line ->
                                val color by animateColorAsState(
                                    if (idx == activeIdx) sonoraPalette.accentText else sonoraPalette.textSecondary.copy(alpha = 0.65f),
                                    tween(160),
                                    label = "lyricColor",
                                )
                                Text(
                                    line.text.ifBlank { "♪" },
                                    fontSize = 24.sp,
                                    lineHeight = 34.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = color,
                                    modifier = Modifier.fillMaxWidth().clickable { engine.seekTo(line.timeMs) }.padding(vertical = 8.dp),
                                )
                            }
                        }
                    } else {
                        Text(
                            payload.plainText,
                            fontSize = 20.sp,
                            lineHeight = 30.sp,
                            modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepBottomSheet(onDismiss: () -> Unit) {
    val status by SleepScheduler.status.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = sonoraPalette.surface) {
        Text("مؤقت النوم", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 22.dp, bottom = 10.dp))
        listOf(5, 15, 30, 45, 60).forEach { mins ->
            Text(
                "$mins دقيقة",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth().clickable { SleepScheduler.startMinutes(mins); onDismiss() }.padding(horizontal = 22.dp, vertical = 14.dp),
            )
        }
        Text(
            "آخر الأغنية الحالية",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth().clickable { SleepScheduler.stopAfterCurrentTrack(); onDismiss() }.padding(horizontal = 22.dp, vertical = 14.dp),
        )
        if (status != SleepScheduler.Status.Off) {
            Text(
                "اقفل المؤقت",
                style = MaterialTheme.typography.titleMedium,
                color = sonoraPalette.danger,
                modifier = Modifier.fillMaxWidth().clickable { SleepScheduler.cancel(); onDismiss() }.padding(horizontal = 22.dp, vertical = 14.dp),
            )
        }
        Spacer(Modifier.height(22.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueBottomSheet(onDismiss: () -> Unit) {
    val engine = LocalEngine.current
    val queue = engine.queue
    val current = engine.currentIndex
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = sonoraPalette.surface) {
        Row(Modifier.padding(start = 22.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("بعد كده", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (current < queue.size - 1) {
                TextButton(onClick = engine::clearUpcoming) { Text("مسح اللي جاي", color = sonoraPalette.accentText) }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.padding(bottom = 18.dp)) {
            itemsIndexed(queue, key = { i, t -> "$i-${t.id}" }) { idx, track ->
                Row(
                    Modifier.fillMaxWidth().clickable { engine.jumpToIndex(idx) }.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtworkImage(track.artworkUrl, 44.dp, corner = 10.dp)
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
                    if (idx > current) {
                        if (idx > current + 1) {
                            Icon(
                                Icons.Default.KeyboardArrowUp, "طلّع لفوق",
                                tint = sonoraPalette.textSecondary,
                                modifier = Modifier.size(36.dp).clip(CircleShape).clickable { engine.moveItem(idx, idx - 1) }.padding(6.dp),
                            )
                        }
                        Icon(
                            Icons.Default.Close, "حذف",
                            tint = sonoraPalette.textSecondary,
                            modifier = Modifier.size(36.dp).clip(CircleShape).clickable { engine.removeAtIndex(idx) }.padding(6.dp),
                        )
                    }
                }
            }
        }
    }
}

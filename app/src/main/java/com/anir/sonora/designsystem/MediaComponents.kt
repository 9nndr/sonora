package com.anir.sonora.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.window.Dialog
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import com.anir.sonora.core.common.LruMemoryCache
import com.anir.sonora.core.common.formatTimecode
import com.anir.sonora.core.common.artworkCandidates
import com.anir.sonora.core.common.sizedArtworkUrl
import com.anir.sonora.core.model.DownloadTarget
import com.anir.sonora.core.model.ArtistSummary
import com.anir.sonora.core.model.CollectionSummary
import com.anir.sonora.core.model.Track
import com.anir.sonora.di.SonoraContainer
import com.anir.sonora.engine.EngineBridge
import com.anir.sonora.navigation.Destination
import com.anir.sonora.navigation.LocalRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class TrackMenuRequest(val track: Track, val playlistId: String? = null)
data class ConfirmPrompt(val title: String, val message: String, val confirmLabel: String, val onConfirm: () -> Unit)

val LocalTrackMenu = staticCompositionLocalOf<(TrackMenuRequest) -> Unit> { {} }
val LocalContainer = staticCompositionLocalOf<SonoraContainer> { error("SonoraContainer not provided") }
val LocalEngine = staticCompositionLocalOf<EngineBridge> { error("EngineBridge not provided") }

private val colorCache = LruMemoryCache<String, Color>(150)

@Composable
fun rememberArtworkAccent(url: String?): Color {
    val fallback = sonoraPalette.accent
    val context = LocalContext.current
    val resolved by produceState(initialValue = url?.let { colorCache[it] } ?: fallback, url) {
        if (url == null) { value = fallback; return@produceState }
        colorCache[url]?.let { value = it; return@produceState }
        val extracted = withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(sizedArtworkUrl(url, 120))
                    .allowHardware(false)
                    .build()
                val bitmap = context.imageLoader.execute(request).drawable?.toBitmap() ?: return@runCatching null
                val swatch = Palette.from(bitmap).generate().let { it.vibrantSwatch ?: it.dominantSwatch }
                swatch?.rgb?.let { Color(it) }
            }.getOrNull()
        }
        if (extracted != null) {
            colorCache[url] = extracted
            value = extracted
        }
    }
    return resolved
}

@Composable
fun Modifier.prefetchTrackOnTouch(trackId: String): Modifier {
    val container = LocalContainer.current
    return pointerInput(trackId) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            container.resolver.prefetch(trackId)
        }
    }
}

@Composable
fun ArtworkImage(
    url: String?,
    sizeDp: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    placeholder: ImageVector = SonoraIcons.MusicNote,
) {
    val px = with(LocalDensity.current) { sizeDp.roundToPx() }
    val candidates = remember(url, px) { artworkCandidates(url, px) }
    var attempt by remember(candidates) { mutableIntStateOf(0) }
    val sized = candidates.getOrNull(attempt)
    val shape = RoundedCornerShape(corner)
    Box(
        modifier.size(sizeDp).clip(shape).background(sonoraPalette.raised),
        contentAlignment = Alignment.Center,
    ) {
        Icon(placeholder, null, tint = sonoraPalette.textSecondary.copy(alpha = 0.55f), modifier = Modifier.size(sizeDp * 0.42f))
        if (sized != null) {
            AsyncImage(
                model = sized,
                contentDescription = null,
                onError = { if (attempt < candidates.lastIndex) attempt++ },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun LikedTileCover(size: Dp, corner: Dp = 14.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(corner)).background(
            Brush.linearGradient(listOf(Color(0xFFE11D48), Color(0xFF7C3AED)))
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Favorite, null, tint = Color.White, modifier = Modifier.size(size * 0.46f))
    }
}

@Composable
fun RecentTileCover(size: Dp, corner: Dp = 14.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(corner)).background(
            Brush.linearGradient(listOf(Color(0xFF0E7490), Color(0xFF22D3EE)))
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(SonoraIcons.History, null, tint = Color.White, modifier = Modifier.size(size * 0.46f))
    }
}

@Composable
fun DownloadsTileCover(size: Dp, corner: Dp = 14.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(corner)).background(
            Brush.linearGradient(listOf(Color(0xFF059669), Color(0xFF34D399)))
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(SonoraIcons.Download, null, tint = Color.White, modifier = Modifier.size(size * 0.46f))
    }
}

@Composable
fun PlaylistCollageCover(tracks: List<Track>, size: Dp, corner: Dp = 14.dp) {
    val distinct = tracks.mapNotNull { it.artworkUrl }.distinct()
    if (distinct.size < 4) {
        ArtworkImage(distinct.firstOrNull(), size, corner = corner)
    } else {
        val half = size / 2
        Column(Modifier.size(size).clip(RoundedCornerShape(corner))) {
            Row {
                ArtworkImage(distinct[0], half, corner = 0.dp)
                ArtworkImage(distinct[1], half, corner = 0.dp)
            }
            Row {
                ArtworkImage(distinct[2], half, corner = 0.dp)
                ArtworkImage(distinct[3], half, corner = 0.dp)
            }
        }
    }
}

@Composable
fun SectionHeading(title: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (actionLabel != null && onAction != null) {
            Text(
                actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = sonoraPalette.accentText,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    trackNumber: Int? = null,
    showArtwork: Boolean = true,
    playlistId: String? = null,
) {
    val openMenu = LocalTrackMenu.current
    val engine = LocalEngine.current
    val isCurrent = engine.activeTrack?.id == track.id
    val downloadedIds by LocalContainer.current.vault.downloadedIds.collectAsStateWithLifecycle()
    val isDownloaded = track.id in downloadedIds

    Row(
        Modifier
            .fillMaxWidth()
            .prefetchTrackOnTouch(track.id)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { openMenu(TrackMenuRequest(track, playlistId)) },
            )
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (trackNumber != null) {
            Text(
                trackNumber.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (isCurrent) sonoraPalette.accentText else sonoraPalette.textSecondary,
                modifier = Modifier.width(26.dp),
            )
        }
        if (showArtwork) {
            ArtworkImage(track.artworkUrl, 52.dp, corner = 10.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isCurrent) sonoraPalette.accentText else sonoraPalette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isDownloaded) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(sonoraPalette.success))
                }
                Text(
                    listOf(track.artist, formatTimecode(track.durationSec)).filter { it.isNotBlank() }.joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = sonoraPalette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = { openMenu(TrackMenuRequest(track, playlistId)) }) {
            Icon(Icons.Default.MoreVert, "More actions", tint = sonoraPalette.textSecondary)
        }
    }
}

@Composable
fun CollectionListRow(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    circular: Boolean = false,
    placeholder: ImageVector = SonoraIcons.Album,
    customArt: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (customArt != null) customArt()
        else ArtworkImage(artworkUrl, 56.dp, corner = if (circular) 28.dp else 12.dp, placeholder = placeholder)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (showChevron) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = sonoraPalette.textSecondary)
        }
    }
}

@Composable
fun CollectionCard(summary: CollectionSummary, size: Dp = 144.dp, onClick: () -> Unit) {
    Column(
        Modifier.width(size).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ArtworkImage(summary.artworkUrl, size, corner = 14.dp, placeholder = SonoraIcons.Album)
        Text(summary.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (summary.subtitle.isNotBlank()) {
            Text(summary.subtitle, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ArtistBubble(artist: ArtistSummary, size: Dp = 104.dp, onClick: () -> Unit) {
    Column(
        Modifier.width(size).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ArtworkImage(artist.artworkUrl, size, corner = size / 2, placeholder = Icons.Default.Person)
        Text(
            artist.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun DetailScaffold(
    onBack: () -> Unit,
    heading: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 64.dp, bottom = 24.dp + LocalDockPadding.current)) {
            if (heading != null) item { heading() }
            content()
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = onBack)
        }
    }
}

@Composable
fun CollectionHeroHeader(
    title: String,
    subtitle: String,
    meta: String,
    tint: Color,
    artwork: @Composable () -> Unit,
    playEnabled: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onSubtitleClick: (() -> Unit)? = null,
    trailingActions: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(tint.copy(alpha = if (sonoraPalette.isDark) 0.16f else 0.08f), Color.Transparent)))
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        artwork()
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        if (subtitle.isNotBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.titleSmall,
                color = sonoraPalette.accentText,
                modifier = if (onSubtitleClick != null) Modifier.clickable(onClick = onSubtitleClick).padding(top = 2.dp) else Modifier.padding(top = 2.dp),
            )
        }
        if (meta.isNotBlank()) {
            Text(meta, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            trailingActions?.invoke()
            GlassIconButton(SonoraIcons.Shuffle, "Shuffle", size = 48.dp, onClick = onShuffle)
            PrimaryPlayButton(SonoraIcons.Play, "Play", size = 56.dp, enabled = playEnabled, onClick = onPlay)
        }
    }
}

@Composable
fun DownloadAllIconButton(tracks: List<Track>) {
    val container = LocalContainer.current
    val downloadedIds by container.vault.downloadedIds.collectAsStateWithLifecycle()
    val allSaved = tracks.isNotEmpty() && tracks.all { it.id in downloadedIds }
    GlassIconButton(
        icon = if (allSaved) Icons.Default.Check else SonoraIcons.Download,
        description = if (allSaved) "All downloaded" else "Download all",
        size = 48.dp,
        tint = if (allSaved) sonoraPalette.success else sonoraPalette.textPrimary,
    ) {
        if (!allSaved) container.offlineManager.enqueueAll(tracks)
    }
}

@Composable
fun LoadingIndicator(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = sonoraPalette.accent, strokeWidth = 2.5.dp)
    }
}

@Composable
fun ErrorPanel(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp).glassCard().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = sonoraPalette.textSecondary, textAlign = TextAlign.Center)
        ActionPillButton("Retry", primary = true, onClick = onRetry)
    }
}

@Composable
fun EmptyMessage(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = sonoraPalette.textSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
    )
}

@Composable
fun PlaylistNameDialog(
    title: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = sonoraPalette.surface,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                placeholder = { Text("اسم القائمة") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(enabled = value.isNotBlank(), onClick = { onConfirm(value.trim()); onDismiss() }) {
                Text("حفظ", color = sonoraPalette.accentText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        },
    )
}

@Composable
fun ConfirmationDialog(prompt: ConfirmPrompt?, onDismiss: () -> Unit) {
    prompt ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = sonoraPalette.surface,
        title = { Text(prompt.title) },
        text = { Text(prompt.message) },
        confirmButton = {
            TextButton(onClick = { prompt.onConfirm(); onDismiss() }) {
                Text(prompt.confirmLabel, color = sonoraPalette.danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        },
    )
}

fun shareTrackLink(context: Context, track: Track) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, "${track.title} — ${track.artist}\nhttps://music.youtube.com/watch?v=${track.id}")
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share track")) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackActionsSheet(request: TrackMenuRequest, onDismiss: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val router = LocalRouter.current
    val context = LocalContext.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    val track = request.track
    val isLiked = snapshot.liked.any { it.id == track.id }
    val isDownloaded = snapshot.downloads.any { it.id == track.id }
    var pickingPlaylist by remember { mutableStateOf(false) }
    val withMusicAccess = rememberMusicWriteAccess()

    FloatingPanel(onDismiss) {
        Row(Modifier.padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ArtworkImage(track.artworkUrl, 48.dp, corner = 10.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close", tint = sonoraPalette.textSecondary) }
        }
        Spacer(Modifier.height(6.dp))
        if (!pickingPlaylist) {
            SheetMenuItem(if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (isLiked) "Remove from Liked" else "Like track") {
                container.vault.toggleLike(track); onDismiss()
            }
            SheetMenuItem(Icons.Default.Add, "Add to playlist") { pickingPlaylist = true }
            SheetMenuItem(SonoraIcons.Play, "Play next") { engine.playNext(track); onDismiss() }
            SheetMenuItem(SonoraIcons.Queue, "Add to queue") { engine.addToQueue(track); onDismiss() }
            SheetMenuItem(SonoraIcons.Radio, "Start song radio") { engine.startRadio(track); onDismiss() }
            SheetMenuItem(
                if (isDownloaded) Icons.Default.Delete else SonoraIcons.Download,
                if (isDownloaded) "Remove download" else "Download offline",
            ) {
                if (isDownloaded) {
                    container.offlineManager.delete(track.id)
                    onDismiss()
                } else if (snapshot.downloadTarget == DownloadTarget.MUSIC) {
                    withMusicAccess { container.offlineManager.enqueue(track); onDismiss() }
                } else {
                    container.offlineManager.enqueue(track)
                    onDismiss()
                }
            }
            SheetMenuItem(SonoraIcons.MusicNote, "Save as MP3 (${snapshot.mp3BitrateKbps} kbps)") {
                withMusicAccess { container.offlineManager.saveAsMp3(track); onDismiss() }
            }
            track.artistUrl?.let { artistUrl ->
                SheetMenuItem(Icons.Default.Person, "Go to artist") {
                    router.push(Destination.Artist(ArtistSummary(artistUrl, track.artist)))
                    onDismiss()
                }
            }
            SheetMenuItem(Icons.Default.Share, "Share link") { shareTrackLink(context, track); onDismiss() }
            request.playlistId?.let { pid ->
                SheetMenuItem(Icons.Default.Delete, "Remove from this playlist") {
                    container.vault.removeTrackFromPlaylist(pid, track.id); onDismiss()
                }
            }
        } else {
            Text("اختار قائمة", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            if (snapshot.playlists.isEmpty()) {
                EmptyMessage("مفيش قوائم لسه. اعمل واحدة من المكتبة.")
            } else {
                snapshot.playlists.forEach { playlist ->
                    SheetMenuItem(SonoraIcons.MusicNote, playlist.name) {
                        container.vault.addTrackToPlaylist(playlist.id, track); onDismiss()
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** A centred floating window; it scrolls when the items don't fit. */
@Composable
private fun FloatingPanel(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.82f).dp
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = sonoraPalette.surface,
            contentColor = sonoraPalette.textPrimary,
            border = BorderStroke(1.dp, sonoraPalette.border),
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()), content = content)
        }
    }
}

@Composable
private fun SheetMenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, tint = sonoraPalette.textPrimary, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = sonoraPalette.accentText,
        modifier = Modifier.padding(start = 22.dp, top = 20.dp, bottom = 8.dp),
    )
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().glassCard().padding(vertical = 4.dp),
        content = content,
    )
}

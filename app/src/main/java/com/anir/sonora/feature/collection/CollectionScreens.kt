package dev.sonora.player.feature.collection

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.sonora.player.core.common.formatTotalDuration
import dev.sonora.player.core.common.trackCountLabel
import dev.sonora.player.core.model.ArtistSummary
import dev.sonora.player.core.model.CollectionSummary
import dev.sonora.player.core.model.Track
import dev.sonora.player.core.network.MusicCatalog
import dev.sonora.player.designsystem.ArtworkImage
import dev.sonora.player.designsystem.CollectionHeroHeader
import dev.sonora.player.designsystem.ConfirmPrompt
import dev.sonora.player.designsystem.ConfirmationDialog
import dev.sonora.player.designsystem.DetailScaffold
import dev.sonora.player.designsystem.DownloadAllIconButton
import dev.sonora.player.designsystem.DownloadsTileCover
import dev.sonora.player.designsystem.EmptyMessage
import dev.sonora.player.designsystem.ErrorPanel
import dev.sonora.player.designsystem.GlassIconButton
import dev.sonora.player.designsystem.LikedTileCover
import dev.sonora.player.designsystem.LoadingIndicator
import dev.sonora.player.designsystem.LocalContainer
import dev.sonora.player.designsystem.LocalEngine
import dev.sonora.player.designsystem.PlaylistCollageCover
import dev.sonora.player.designsystem.PlaylistNameDialog
import dev.sonora.player.designsystem.SonoraIcons
import dev.sonora.player.designsystem.TrackRow
import dev.sonora.player.designsystem.rememberArtworkAccent
import dev.sonora.player.designsystem.sonoraPalette
import dev.sonora.player.navigation.Destination
import dev.sonora.player.navigation.LocalRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun metaSummary(tracks: List<Track>): String =
    listOf(trackCountLabel(tracks.size), formatTotalDuration(tracks)).filter { it.isNotBlank() }.joinToString(" • ")

class CollectionViewModel : ViewModel() {
    var detail by mutableStateOf<MusicCatalog.CollectionDetail?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var loadedUrl: String? = null

    fun load(summary: CollectionSummary, force: Boolean = false) {
        if (!force && loadedUrl == summary.url) return
        loadedUrl = summary.url
        error = null
        viewModelScope.launch {
            try {
                detail = MusicCatalog.loadCollection(summary.url, summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Failed loading collection"
            }
        }
    }
}

@Composable
fun CollectionDetailScreen(summary: CollectionSummary, onBack: () -> Unit) {
    val vm: CollectionViewModel = viewModel(key = "col-${summary.url}")
    LaunchedEffect(summary.url) { vm.load(summary) }
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val router = LocalRouter.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()

    val info = vm.detail?.summary ?: summary
    val tracks = vm.detail?.tracks.orEmpty()
    val saved = snapshot.savedCollections.any { it.url == summary.url }
    val accent = rememberArtworkAccent(info.artworkUrl)

    DetailScaffold(onBack) {
        item {
            CollectionHeroHeader(
                title = info.title,
                subtitle = info.subtitle,
                meta = listOf(if (info.isAlbum) "Album" else "Playlist", metaSummary(tracks)).filter { it.isNotBlank() }.joinToString(" • "),
                tint = accent,
                artwork = { ArtworkImage(info.artworkUrl, 210.dp, corner = 24.dp, placeholder = SonoraIcons.Album) },
                playEnabled = tracks.isNotEmpty(),
                onPlay = { engine.playTracks(tracks) },
                onShuffle = { if (tracks.isNotEmpty()) engine.playTracks(tracks, tracks.indices.random(), shuffled = true) },
                onSubtitleClick = tracks.firstOrNull()?.artistUrl?.takeIf { info.isAlbum }?.let { url ->
                    { router.push(Destination.Artist(ArtistSummary(url, info.subtitle))) }
                },
                trailingActions = {
                    GlassIconButton(
                        icon = if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        description = if (saved) "Remove from library" else "Save to library",
                        size = 48.dp,
                        tint = if (saved) sonoraPalette.danger else sonoraPalette.textPrimary,
                    ) { container.vault.toggleSavedCollection(info) }
                    DownloadAllIconButton(tracks)
                },
            )
        }
        when {
            vm.detail == null && vm.error != null -> item { ErrorPanel(vm.error.orEmpty()) { vm.load(summary, force = true) } }
            vm.detail == null -> item { LoadingIndicator() }
            tracks.isEmpty() -> item { EmptyMessage("مفيش أغاني في المجموعة دي.") }
            else -> itemsIndexed(tracks, key = { _, t -> t.id }) { idx, track ->
                TrackRow(
                    track = track,
                    onClick = { engine.playTracks(tracks, idx) },
                    trackNumber = if (info.isAlbum) idx + 1 else null,
                    showArtwork = !info.isAlbum,
                )
            }
        }
    }
}

@Composable
fun LikedTracksScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    val tracks = snapshot.liked

    DetailScaffold(onBack) {
        item {
            CollectionHeroHeader(
                title = "الأغاني المفضلة",
                subtitle = "",
                meta = metaSummary(tracks),
                tint = sonoraPalette.danger,
                artwork = { LikedTileCover(200.dp, corner = 24.dp) },
                playEnabled = tracks.isNotEmpty(),
                onPlay = { engine.playTracks(tracks) },
                onShuffle = { if (tracks.isNotEmpty()) engine.playTracks(tracks, tracks.indices.random(), shuffled = true) },
                trailingActions = { DownloadAllIconButton(tracks) },
            )
        }
        if (tracks.isEmpty()) item { EmptyMessage("دوس على القلب في أي أغنية علشان تتحفظ هنا.") }
        itemsIndexed(tracks, key = { _, t -> t.id }) { idx, track ->
            TrackRow(track, onClick = { engine.playTracks(tracks, idx) })
        }
    }
}

@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    val tracks = snapshot.recentTracks.take(50)

    DetailScaffold(
        onBack = onBack,
        heading = {
            Text(
                "اتشغّلت حديثًا",
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        },
    ) {
        if (tracks.isEmpty()) item { EmptyMessage("الأغاني اللي بتشغّلها هتظهر هنا.") }
        itemsIndexed(tracks, key = { _, t -> t.id }) { idx, track ->
            TrackRow(track, onClick = { engine.playTracks(tracks, idx) })
        }
    }
}

@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    val progress by container.offlineManager.progress.collectAsStateWithLifecycle()
    val tracks = snapshot.downloads

    DetailScaffold(onBack) {
        item {
            CollectionHeroHeader(
                title = "التحميلات",
                subtitle = "",
                meta = metaSummary(tracks) + if (progress.isNotEmpty()) " • ${progress.size} downloading" else "",
                tint = sonoraPalette.success,
                artwork = { DownloadsTileCover(200.dp, corner = 24.dp) },
                playEnabled = tracks.isNotEmpty(),
                onPlay = { engine.playTracks(tracks) },
                onShuffle = { if (tracks.isNotEmpty()) engine.playTracks(tracks, tracks.indices.random(), shuffled = true) },
            )
        }
        if (progress.isNotEmpty()) {
            item {
                LinearProgressIndicator(
                    progress = { progress.values.average().toFloat() },
                    modifier = Modifier.fillParentMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    color = sonoraPalette.accent,
                )
            }
        }
        if (tracks.isEmpty() && progress.isEmpty()) {
            item { EmptyMessage("حمّل أغاني أو قوائم علشان تشغّلها بدون إنترنت في أي وقت.") }
        }
        itemsIndexed(tracks, key = { _, t -> t.id }) { idx, track ->
            TrackRow(track, onClick = { engine.playTracks(tracks, idx) })
        }
    }
}

@Composable
fun LocalPlaylistScreen(playlistId: String, onBack: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    var showRename by remember { mutableStateOf(false) }
    var promptDelete by remember { mutableStateOf<ConfirmPrompt?>(null) }
    ConfirmationDialog(promptDelete) { promptDelete = null }

    val playlist = snapshot.playlists.find { it.id == playlistId }
    if (playlist == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val tracks = playlist.tracks

    DetailScaffold(onBack) {
        item {
            CollectionHeroHeader(
                title = playlist.name,
                subtitle = "",
                meta = "Playlist • ${metaSummary(tracks)}",
                tint = rememberArtworkAccent(tracks.firstOrNull()?.artworkUrl),
                artwork = { PlaylistCollageCover(tracks, 200.dp, corner = 24.dp) },
                playEnabled = tracks.isNotEmpty(),
                onPlay = { engine.playTracks(tracks, playlistId = playlistId) },
                onShuffle = { if (tracks.isNotEmpty()) engine.playTracks(tracks, tracks.indices.random(), shuffled = true, playlistId = playlistId) },
                trailingActions = {
                    GlassIconButton(Icons.Default.Edit, "Rename", size = 48.dp) { showRename = true }
                    GlassIconButton(Icons.Default.Delete, "Delete", size = 48.dp, tint = sonoraPalette.danger) {
                        promptDelete = ConfirmPrompt(
                            "Delete \"${playlist.name}\"?",
                            "This removes the playlist and its ${tracks.size} tracks from your library.",
                            "حذف",
                        ) { container.vault.deletePlaylist(playlistId) }
                    }
                    DownloadAllIconButton(tracks)
                },
            )
        }
        if (tracks.isEmpty()) item { EmptyMessage("استخدم قائمة ⋮ في أي أغنية علشان تضيفها للقائمة دي.") }
        itemsIndexed(tracks, key = { _, t -> t.id }) { idx, track ->
            TrackRow(track, onClick = { engine.playTracks(tracks, idx, playlistId = playlistId) }, playlistId = playlistId)
        }
    }

    if (showRename) {
        PlaylistNameDialog("Rename playlist", initial = playlist.name, onDismiss = { showRename = false }) { newName ->
            container.vault.renamePlaylist(playlistId, newName)
        }
    }
}

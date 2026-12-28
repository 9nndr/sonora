package dev.sonora.player.feature.library

import dev.sonora.player.designsystem.LocalDockPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sonora.player.core.common.trackCountLabel
import dev.sonora.player.designsystem.ActionPillButton
import dev.sonora.player.designsystem.ArtworkImage
import dev.sonora.player.designsystem.CollectionListRow
import dev.sonora.player.designsystem.DownloadsTileCover
import dev.sonora.player.designsystem.EmptyMessage
import dev.sonora.player.designsystem.GlassIconButton
import dev.sonora.player.designsystem.LikedTileCover
import dev.sonora.player.designsystem.LocalContainer
import dev.sonora.player.designsystem.PlaylistCollageCover
import dev.sonora.player.designsystem.PlaylistNameDialog
import dev.sonora.player.designsystem.RecentTileCover
import dev.sonora.player.designsystem.SonoraIcons
import dev.sonora.player.designsystem.SonoraPill
import dev.sonora.player.designsystem.glassCard
import dev.sonora.player.designsystem.sonoraPalette
import dev.sonora.player.navigation.Destination
import dev.sonora.player.navigation.LocalRouter

private enum class LibraryFilter(val label: String) {
    Playlists("Playlists"),
    Albums("Albums"),
    Artists("Artists"),
    Downloaded("Downloaded"),
}

private enum class SortOrder(val label: String) {
    Recent("Recently added"),
    Alphabetical("A – Z"),
}

private data class LibraryRowModel(
    val key: String,
    val title: String,
    val subtitle: String,
    val category: LibraryFilter?,
    val addedAt: Long,
    val art: @Composable () -> Unit,
    val open: () -> Unit,
)

@Composable
fun LibraryScreen() {
    val container = LocalContainer.current
    val router = LocalRouter.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()

    var filter by rememberSaveable { mutableStateOf<LibraryFilter?>(null) }
    var sort by rememberSaveable { mutableStateOf(SortOrder.Recent) }
    var showCreate by remember { mutableStateOf(false) }

    val pinned = buildList {
        if (filter == null || filter == LibraryFilter.Playlists) {
            add(LibraryRowModel("liked", "Liked Songs", "Playlist • ${trackCountLabel(snapshot.liked.size)}", null, Long.MAX_VALUE, { LikedTileCover(56.dp) }) {
                router.push(Destination.LikedTracks)
            })
        }
        if (filter == null || filter == LibraryFilter.Downloaded) {
            add(LibraryRowModel("cached", "Cached songs", "Played songs, ready offline", null, Long.MAX_VALUE, { DownloadsTileCover(56.dp) }) {
                router.push(Destination.CachedSongs)
            })
        }
        if (filter == null) {
            add(LibraryRowModel("history", "History", trackCountLabel(snapshot.recentTracks.size), null, Long.MAX_VALUE, { RecentTileCover(56.dp) }) {
                router.push(Destination.History)
            })
        }
        if (filter == null || filter == LibraryFilter.Downloaded) {
            add(LibraryRowModel("downloads", "Downloads", trackCountLabel(snapshot.downloads.size), null, Long.MAX_VALUE, { DownloadsTileCover(56.dp) }) {
                router.push(Destination.Downloads)
            })
        }
    }

    val rows = buildList {
        snapshot.playlists.forEach { p ->
            add(LibraryRowModel("p-${p.id}", p.name, "Playlist • ${trackCountLabel(p.tracks.size)}", LibraryFilter.Playlists, p.addedAt, { PlaylistCollageCover(p.tracks, 56.dp) }) {
                router.push(Destination.LocalPlaylist(p.id))
            })
        }
        snapshot.savedCollections.forEach { c ->
            add(LibraryRowModel("c-${c.url}", c.title, "${if (c.isAlbum) "ألبوم" else "قائمة تشغيل"} • ${c.subtitle}", LibraryFilter.Albums, c.addedAt, { ArtworkImage(c.artworkUrl, 56.dp, placeholder = SonoraIcons.Album) }) {
                router.push(Destination.Collection(c))
            })
        }
        snapshot.followedArtists.forEach { a ->
            add(LibraryRowModel("a-${a.url}", a.name, "فنان", LibraryFilter.Artists, a.addedAt, { ArtworkImage(a.artworkUrl, 56.dp, corner = 28.dp, placeholder = Icons.Default.Person) }) {
                router.push(Destination.Artist(a))
            })
        }
    }.filter { filter == null || it.category == filter }
        .let { list -> if (sort == SortOrder.Alphabetical) list.sortedBy { it.title.lowercase() } else list.sortedByDescending { it.addedAt } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp + LocalDockPadding.current)) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("على الجهاز", style = MaterialTheme.typography.labelSmall, color = sonoraPalette.accentText)
                    Text("المكتبة", style = MaterialTheme.typography.displaySmall)
                }
                GlassIconButton(SonoraIcons.Download, "Import playlist") { router.push(Destination.PlaylistImport) }
                Spacer(Modifier.width(8.dp))
                GlassIconButton(Icons.Default.Add, "New playlist") { showCreate = true }
            }
        }

        item {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SonoraPill("الكل", selected = filter == null) { filter = null }
                LibraryFilter.entries.forEach { f -> SonoraPill(f.label, selected = filter == f) { filter = f } }
            }
        }

        items(pinned, key = { it.key }) { row ->
            CollectionListRow(row.title, row.subtitle, null, customArt = row.art, showChevron = true, onClick = row.open)
        }

        if (rows.isNotEmpty()) {
            item {
                Row(
                    Modifier
                        .clickable { sort = if (sort == SortOrder.Recent) SortOrder.Alphabetical else SortOrder.Recent }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(SonoraIcons.Sort, null, tint = sonoraPalette.accentText, modifier = Modifier.size(16.dp))
                    Text(sort.label, style = MaterialTheme.typography.labelLarge, color = sonoraPalette.accentText, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }

        items(rows, key = { it.key }) { row ->
            CollectionListRow(row.title, row.subtitle, null, customArt = row.art, showChevron = true, onClick = row.open)
        }

        if (rows.isEmpty() && filter == null && snapshot.liked.isEmpty() && snapshot.downloads.isEmpty()) {
            item {
                Column(
                    Modifier.padding(20.dp).fillMaxWidth().glassCard(RoundedCornerShape(18.dp)).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("استورد قوائمك", style = MaterialTheme.typography.titleLarge)
                    Text("هات قوائمك من سبوتيفاي أو يوتيوب ميوزيك أو ملف CSV أو نص.", style = MaterialTheme.typography.bodyMedium, color = sonoraPalette.textSecondary)
                    ActionPillButton("Import playlist", primary = true) { router.push(Destination.PlaylistImport) }
                }
            }
        } else if (rows.isEmpty() && filter != null && filter != LibraryFilter.Downloaded) {
            item {
                EmptyMessage(
                    when (filter) {
                        LibraryFilter.Playlists -> "Tap + to create your first playlist."
                        LibraryFilter.Albums -> "Heart an album or playlist to save it here."
                        else -> "Follow artists to see them in your library."
                    }
                )
            }
        }
    }

    if (showCreate) {
        PlaylistNameDialog("New playlist", onDismiss = { showCreate = false }) { name ->
            val id = container.vault.createPlaylist(name)
            router.push(Destination.LocalPlaylist(id))
        }
    }
}

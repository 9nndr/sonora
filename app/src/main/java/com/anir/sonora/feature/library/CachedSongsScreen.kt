package dev.sonora.player.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sonora.player.designsystem.ActionPillButton
import dev.sonora.player.designsystem.ArtworkImage
import dev.sonora.player.designsystem.ConfirmPrompt
import dev.sonora.player.designsystem.ConfirmationDialog
import dev.sonora.player.designsystem.EmptyMessage
import dev.sonora.player.designsystem.LocalContainer
import dev.sonora.player.designsystem.LocalDockPadding
import dev.sonora.player.designsystem.LocalEngine
import dev.sonora.player.designsystem.SonoraHeader
import dev.sonora.player.designsystem.sonoraPalette
import dev.sonora.player.engine.StreamCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun CachedSongsScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()

    var songs by remember { mutableStateOf<List<StreamCache.CachedSong>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var prompt by remember { mutableStateOf<ConfirmPrompt?>(null) }
    ConfirmationDialog(prompt) { prompt = null }

    // The playing song keeps filling the cache, so refresh when the track changes too.
    LaunchedEffect(reload, engine.activeTrack?.id) {
        val known = snapshot.recentTracks + snapshot.liked + snapshot.playlists.flatMap { it.tracks }
        songs = withContext(Dispatchers.IO) { StreamCache.songs(context, known) }
    }

    val list = songs.orEmpty()
    val playable = list.filter { it.complete }.map { it.track }
    val totalMb = list.sumOf { it.bytes } / (1024.0 * 1024.0)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp + LocalDockPadding.current)) {
        item { SonoraHeader("Cached songs", onBack) }
        item {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    String.format(Locale.US, "%d songs • %.1f MB • %d play offline", list.size, totalMb, playable.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = sonoraPalette.textSecondary,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionPillButton("Play offline", Modifier.weight(1f), primary = true, enabled = playable.isNotEmpty()) {
                        engine.playTracks(playable)
                    }
                    ActionPillButton("Delete all", Modifier.weight(1f), enabled = list.isNotEmpty()) {
                        prompt = ConfirmPrompt("أحذف كل الأغاني المحفوظة؟", "التحميلات مش هتتأثر.", "حذف") {
                            scope.launch {
                                withContext(Dispatchers.IO) { StreamCache.clear(context) }
                                reload++
                            }
                        }
                    }
                }
            }
        }
        if (songs != null && list.isEmpty()) {
            item { EmptyMessage("الأغاني اللي بتشغّلها بتتحفظ هنا تلقائيًا.") }
        }
        items(list, key = { it.track.id }) { song ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) {
                        if (song.complete) engine.playTracks(playable, playable.indexOfFirst { it.id == song.track.id }.coerceAtLeast(0))
                        else engine.playTracks(listOf(song.track))
                    }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ArtworkImage(song.track.artworkUrl, 52.dp, corner = 12.dp)
                Column(Modifier.weight(1f)) {
                    Text(song.track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        String.format(Locale.US, "%.1f MB • %s", song.bytes / (1024.0 * 1024.0), if (song.complete) "Offline ready" else "Partly saved"),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (song.complete) sonoraPalette.accentText else sonoraPalette.textSecondary,
                        maxLines = 1,
                    )
                }
                Icon(
                    Icons.Default.Delete, "Delete from cache",
                    tint = sonoraPalette.textSecondary,
                    modifier = Modifier.size(40.dp).clip(CircleShape).clickable {
                        scope.launch {
                            withContext(Dispatchers.IO) { StreamCache.remove(context, song.track.id) }
                            reload++
                        }
                    }.padding(9.dp),
                )
            }
        }
    }
}

package com.anir.sonora.feature.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.anir.sonora.core.common.formatCompactCount
import com.anir.sonora.core.model.ArtistSummary
import com.anir.sonora.core.network.MusicCatalog
import com.anir.sonora.designsystem.ArtworkImage
import com.anir.sonora.designsystem.CollectionCard
import com.anir.sonora.designsystem.DetailScaffold
import com.anir.sonora.designsystem.EmptyMessage
import com.anir.sonora.designsystem.ErrorPanel
import com.anir.sonora.designsystem.GlassIconButton
import com.anir.sonora.designsystem.LoadingIndicator
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.PrimaryPlayButton
import com.anir.sonora.designsystem.SectionHeading
import com.anir.sonora.designsystem.SonoraIcons
import com.anir.sonora.designsystem.SonoraPill
import com.anir.sonora.designsystem.TrackRow
import com.anir.sonora.designsystem.rememberArtworkAccent
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.navigation.Destination
import com.anir.sonora.navigation.LocalRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class ArtistProfileViewModel : ViewModel() {
    var profile by mutableStateOf<MusicCatalog.ArtistProfile?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var loadedUrl: String? = null

    fun load(artist: ArtistSummary, force: Boolean = false) {
        if (!force && loadedUrl == artist.url) return
        loadedUrl = artist.url
        error = null
        viewModelScope.launch {
            try {
                profile = MusicCatalog.loadArtistProfile(artist.url, artist.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Unable to load artist"
            }
        }
    }
}

@Composable
fun ArtistProfileScreen(artist: ArtistSummary, onBack: () -> Unit) {
    val vm: ArtistProfileViewModel = viewModel(key = "artist-${artist.url}")
    LaunchedEffect(artist.url) { vm.load(artist) }
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val router = LocalRouter.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()

    val loaded = vm.profile
    val summary = loaded?.artist ?: artist
    val isFollowing = snapshot.followedArtists.any { it.url == artist.url }
    val accent = rememberArtworkAccent(summary.artworkUrl)

    DetailScaffold(onBack) {
        item {
            Box(Modifier.fillMaxWidth().height(280.dp)) {
                loaded?.bannerUrl?.let { banner ->
                    AsyncImage(
                        model = banner,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().height(190.dp),
                    )
                }
                Box(
                    Modifier.fillMaxWidth().height(190.dp).background(
                        Brush.verticalGradient(listOf(Color.Transparent, sonoraPalette.canvas))
                    )
                )
                Box(
                    Modifier.align(Alignment.BottomCenter).size(260.dp).background(
                        Brush.radialGradient(listOf(accent.copy(alpha = 0.16f), Color.Transparent))
                    )
                )
                Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(144.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(sonoraPalette.accent, sonoraPalette.accentSecondary)))
                            .padding(3.dp),
                    ) {
                        ArtworkImage(summary.artworkUrl, 138.dp, corner = 69.dp, placeholder = Icons.Default.Person)
                    }
                    Text(summary.name, style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }

        item {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SonoraPill(if (isFollowing) "متابع" else "تابع", selected = isFollowing) {
                    container.vault.toggleFollowArtist(summary)
                }
                if (summary.subscribers > 0) {
                    Text("${formatCompactCount(summary.subscribers)} مشترك", style = MaterialTheme.typography.bodyMedium, color = sonoraPalette.textSecondary)
                }
                Spacer(Modifier.weight(1f))
                val popular = loaded?.popularTracks.orEmpty()
                GlassIconButton(SonoraIcons.Shuffle, "Shuffle", size = 46.dp) {
                    if (popular.isNotEmpty()) engine.playTracks(popular, popular.indices.random(), shuffled = true)
                }
                PrimaryPlayButton(SonoraIcons.Play, "Play", size = 52.dp, enabled = popular.isNotEmpty()) {
                    engine.playTracks(popular)
                }
            }
        }

        when {
            loaded == null && vm.error != null -> item { ErrorPanel(vm.error.orEmpty()) { vm.load(artist, force = true) } }
            loaded == null -> item { LoadingIndicator() }
            else -> {
                if (loaded.popularTracks.isNotEmpty()) {
                    item { SectionHeading("أشهر الأغاني") }
                    itemsIndexed(loaded.popularTracks, key = { _, t -> "pop-${t.id}" }) { idx, track ->
                        TrackRow(track, onClick = { engine.playTracks(loaded.popularTracks, idx) }, trackNumber = idx + 1)
                    }
                }
                if (loaded.discography.isNotEmpty()) {
                    item { SectionHeading("أعماله") }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(loaded.discography, key = { it.url }) { album ->
                                CollectionCard(album, 148.dp) { router.push(Destination.Collection(album)) }
                            }
                        }
                    }
                }
                if (loaded.videos.isNotEmpty()) {
                    item { SectionHeading("فيديوهات") }
                    itemsIndexed(loaded.videos, key = { _, t -> "vid-${t.id}" }) { idx, track ->
                        TrackRow(track, onClick = { engine.playTracks(loaded.videos, idx) })
                    }
                }
                if (loaded.popularTracks.isEmpty() && loaded.discography.isEmpty() && loaded.videos.isEmpty()) {
                    item { EmptyMessage("مفيش إصدارات للفنان ده.") }
                }
            }
        }
    }
}

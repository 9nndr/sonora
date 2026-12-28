package com.anir.sonora.feature.discover

import com.anir.sonora.designsystem.LocalDockPadding
import android.app.Application
import android.content.Context
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.anir.sonora.core.model.ArtistSummary
import com.anir.sonora.core.model.CatalogEntry
import com.anir.sonora.core.model.VaultSnapshot
import com.anir.sonora.core.model.Track
import com.anir.sonora.core.network.MusicCatalog
import com.anir.sonora.designsystem.ArtistBubble
import com.anir.sonora.designsystem.ArtworkImage
import com.anir.sonora.designsystem.LoadingIndicator
import com.anir.sonora.designsystem.SonoraPill
import com.anir.sonora.designsystem.GlassIconButton
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.PrimaryPlayButton
import com.anir.sonora.designsystem.SectionHeading
import com.anir.sonora.designsystem.SonoraIcons
import com.anir.sonora.designsystem.glassCard
import com.anir.sonora.designsystem.prefetchTrackOnTouch
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.navigation.Destination
import com.anir.sonora.navigation.LocalRouter
import com.anir.sonora.engine.fetchEndlessTracks
import com.anir.sonora.engine.searchSongs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.concurrent.TimeUnit

private val DEFAULT_ARTISTS = listOf(
    "عمرو دياب", "رامي صبري", "ماجد المهندس", "حسين الجسمي", "شيرين", "تامر حسني", "أصالة",
    "محمد حماقي", "إليسا", "نانسي عجرم", "أنغام", "وائل جسار", "حكيم", "أحمد سعد",
)

private val MOODS = listOf(
    "Workout" to "أغاني حماسية للتمرين",
    "Energy" to "أغاني تحفيزية",
    "Relax" to "أغاني هادية للاسترخاء",
    "Party" to "أغاني أفراح",
    "Commute" to "أغاني للسفر والطريق",
    "Romance" to "أغاني رومانسية",
    "Shaabi" to "مهرجانات وشعبي",
    "Tarab" to "أغاني طرب",
)

class ArtistMix(val artist: String, val tracks: List<Track>)

class DiscoverViewModel(application: Application) : AndroidViewModel(application) {
    var quickPlay by mutableStateOf<List<Track>>(emptyList())
        private set
    var quickPicks by mutableStateOf<List<Track>>(emptyList())
        private set
    var mixes by mutableStateOf<List<ArtistMix>>(emptyList())
        private set
    var suggestedArtists by mutableStateOf<List<ArtistSummary>>(emptyList())
        private set
    var loadingFeed by mutableStateOf(false)
        private set
    var trending by mutableStateOf<List<Track>>(emptyList())
        private set

    private var feedJob: Job? = null

    init {
        viewModelScope.launch {
            val localeTag = Locale.getDefault().toLanguageTag()
            val prefs = withContext(Dispatchers.IO) {
                application.getSharedPreferences("sonora_trending_cache", Context.MODE_PRIVATE)
            }
            val (cached, timestamp) = withContext(Dispatchers.IO) {
                val all = prefs.all
                val items = if (all["locale"] == localeTag) {
                    (all["tracks"] as? String)?.let { raw ->
                        runCatching { json.decodeFromString(trackListSerializer, raw) }.getOrNull()
                    }.orEmpty()
                } else {
                    emptyList()
                }
                items to (all["updated_at"] as? Long ?: 0L)
            }
            trending = cached
            val age = System.currentTimeMillis() - timestamp
            if (cached.isNotEmpty() && age in 0 until CACHE_TTL_MS) return@launch

            val fresh = withContext(Dispatchers.IO) {
                val fetched = runCatching {
                    MusicCatalog.fetchTrending().distinctBy { it.id }.sortedByDescending { it.officialSource }.take(20)
                }.getOrDefault(emptyList())
                if (fetched.isNotEmpty()) {
                    prefs.edit()
                        .putString("locale", localeTag)
                        .putString("tracks", json.encodeToString(trackListSerializer, fetched))
                        .putLong("updated_at", System.currentTimeMillis())
                        .apply()
                }
                fetched
            }
            if (fresh.isNotEmpty()) trending = fresh
        }
    }

    /** Builds a random home feed; keeps the current one unless [force] is set. */
    fun loadFeed(snapshot: VaultSnapshot, force: Boolean = false) {
        if (feedJob?.isActive == true) return
        if (!force && quickPlay.isNotEmpty()) return
        loadingFeed = true
        val taste = (snapshot.liked + snapshot.recentTracks)
            .map { it.artist.substringBefore(" and ").trim() }
            .filter { it.isNotBlank() }
            .distinct()
        val names = (taste.shuffled().take(4) + DEFAULT_ARTISTS.shuffled()).distinct().take(10)

        feedJob = viewModelScope.launch {
            val first = async(Dispatchers.IO) { fetchEndlessTracks(snapshot, null, emptySet()) }
            val second = async(Dispatchers.IO) { fetchEndlessTracks(snapshot, null, emptySet()) }
            launch {
                val play = first.await()
                if (play.isNotEmpty()) quickPlay = play
                val taken = play.map { it.id }.toSet()
                val picks = second.await().filter { it.id !in taken }
                if (picks.isNotEmpty()) quickPicks = picks
                loadingFeed = false
            }
            launch {
                val built = names.shuffled().take(3).map { name ->
                    async(Dispatchers.IO) {
                        val tracks = runCatching { searchSongs(name) }.getOrDefault(emptyList())
                        ArtistMix(name, tracks.distinctBy { it.id }.shuffled().take(10))
                    }
                }.awaitAll().filter { it.tracks.isNotEmpty() }
                if (built.isNotEmpty()) mixes = built
            }
            launch {
                val found = names.map { name ->
                    async(Dispatchers.IO) {
                        runCatching {
                            MusicCatalog.PagedSearch(name, MusicCatalog.FILTER_ARTISTS).next()
                                .filterIsInstance<CatalogEntry.ArtistEntry>()
                                .firstOrNull()?.artist
                        }.getOrNull()
                    }
                }.awaitAll().filterNotNull().distinctBy { it.url }
                if (found.isNotEmpty()) suggestedArtists = found
            }
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val trackListSerializer = ListSerializer(Track.serializer())
        private val CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(30)
    }
}

@Composable
fun DiscoverScreen(vm: DiscoverViewModel) {
    val router = LocalRouter.current
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { vm.loadFeed(snapshot) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp + LocalDockPadding.current)) {
        item(key = "header") {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("سونورا", style = MaterialTheme.typography.labelSmall, color = sonoraPalette.accentText)
                    Text("الرئيسية", style = MaterialTheme.typography.displaySmall)
                }
                GlassIconButton(Icons.Default.Refresh, "Shuffle the home page") { vm.loadFeed(snapshot, force = true) }
                Spacer(Modifier.width(8.dp))
                GlassIconButton(Icons.Default.Settings, "Settings") { router.push(Destination.Settings) }
            }
        }

        item(key = "moods") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(MOODS, key = { it.first }) { (label, query) ->
                    SonoraPill(label) { engine.startEndlessMix(query) }
                }
            }
        }

        item(key = "quickPlayTitle") { SectionHeading("تشغيل سريع") }
        item(key = "quickPlay") {
            // The first tile starts an endless shuffle; the rest are random songs, three per column.
            val columns = (listOf<Track?>(null) + vm.quickPlay).chunked(3)
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(columns) { column ->
                    Column(Modifier.width(184.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        column.forEach { track ->
                            if (track == null) ShuffleTile(engine.startingMix) { engine.startEndlessMix() }
                            else QuickTile(track) { engine.startRadio(track) }
                        }
                    }
                }
            }
        }

        if (vm.loadingFeed && vm.quickPlay.isEmpty()) {
            item(key = "loading") { LoadingIndicator(Modifier.fillMaxWidth().height(160.dp)) }
        }

        if (vm.quickPicks.isNotEmpty()) {
            item(key = "picksTitle") { SectionHeading("اختيارات سريعة", "شغّل الكل") { engine.playTracks(vm.quickPicks) } }
            item(key = "picks") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(vm.quickPicks.chunked(4)) { page ->
                        Column(Modifier.width(300.dp).glassCard(RoundedCornerShape(18.dp))) {
                            page.forEach { track ->
                                PickRow(track) { engine.playTracks(vm.quickPicks, vm.quickPicks.indexOf(track)) }
                            }
                        }
                    }
                }
            }
        }

        vm.mixes.forEach { mix ->
            item(key = "mixTitle-${mix.artist}") {
                SectionHeading("${mix.artist} Mix", "شغّل الكل") { engine.playTracks(mix.tracks) }
            }
            item(key = "mix-${mix.artist}") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(mix.tracks, key = { _, t -> t.id }) { idx, track ->
                        Column(
                            Modifier
                                .width(260.dp)
                                .prefetchTrackOnTouch(track.id)
                                .clickable(role = Role.Button) { engine.playTracks(mix.tracks, idx) },
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ArtworkImage(track.artworkUrl, 260.dp, corner = 24.dp)
                            Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(track.artist, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (vm.suggestedArtists.isNotEmpty()) {
            item(key = "suggestedTitle") { SectionHeading("فنانون مقترحون لك") }
            item(key = "suggested") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(vm.suggestedArtists, key = { it.url }) { artist ->
                        ArtistBubble(artist, 96.dp) { router.push(Destination.Artist(artist)) }
                    }
                }
            }
        }

        if (vm.trending.isNotEmpty()) {
            item { SectionHeading("الأكثر رواجًا") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(vm.trending.chunked(3), key = { _, group -> "tr-${group.first().id}" }) { pageIdx, group ->
                        Column(Modifier.width(282.dp).glassCard(RoundedCornerShape(18.dp))) {
                            group.forEachIndexed { offset, track ->
                                val idx = pageIdx * 3 + offset
                                if (offset > 0) HorizontalDivider(Modifier.padding(start = 66.dp, end = 12.dp), color = sonoraPalette.border.copy(alpha = 0.45f))
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .prefetchTrackOnTouch(track.id)
                                        .clickable { engine.playTracks(vm.trending, idx) }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    ArtworkImage(track.artworkUrl, 46.dp, corner = 10.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(track.artist, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(SonoraIcons.Play, null, tint = sonoraPalette.accentText, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (snapshot.followedArtists.isNotEmpty()) {
            item { SectionHeading("فنانينك") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(snapshot.followedArtists, key = { it.url }) { artist ->
                        ArtistBubble(artist, 108.dp) { router.push(Destination.Artist(artist)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShuffleTile(loading: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .glassCard(RoundedCornerShape(14.dp), fill = sonoraPalette.accent.copy(alpha = 0.2f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(SonoraIcons.Shuffle, null, tint = sonoraPalette.accentText, modifier = Modifier.size(24.dp))
        Text(if (loading) "بيحمّل…" else "تشغيل عشوائي", style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun QuickTile(track: Track, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .glassCard(RoundedCornerShape(14.dp))
            .prefetchTrackOnTouch(track.id)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkImage(track.artworkUrl, 60.dp, corner = 0.dp)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PickRow(track: Track, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .prefetchTrackOnTouch(track.id)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ArtworkImage(track.artworkUrl, 46.dp, corner = 10.dp)
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

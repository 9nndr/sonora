package com.anir.sonora.feature.discover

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
import com.anir.sonora.core.model.CatalogEntry
import com.anir.sonora.core.model.Track
import com.anir.sonora.core.model.featuredPlaylists
import com.anir.sonora.core.network.MusicCatalog
import com.anir.sonora.designsystem.ArtistBubble
import com.anir.sonora.designsystem.ArtworkImage
import com.anir.sonora.designsystem.GlassIconButton
import com.anir.sonora.designsystem.LikedTileCover
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.PlaylistCollageCover
import com.anir.sonora.designsystem.PrimaryPlayButton
import com.anir.sonora.designsystem.RecentTileCover
import com.anir.sonora.designsystem.SectionHeading
import com.anir.sonora.designsystem.SonoraIcons
import com.anir.sonora.designsystem.glassCard
import com.anir.sonora.designsystem.prefetchTrackOnTouch
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.navigation.Destination
import com.anir.sonora.navigation.LocalRouter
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

class DiscoverViewModel(application: Application) : AndroidViewModel(application) {
    var quickPicks by mutableStateOf<List<Track>>(emptyList())
        private set
    var trending by mutableStateOf<List<Track>>(emptyList())
        private set

    private var lastSeedIds = emptyList<String>()
    private var picksJob: Job? = null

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

    fun refreshQuickPicks(recent: List<Track>) {
        val ids = recent.map { it.id }
        if (ids == lastSeedIds) return
        lastSeedIds = ids
        picksJob?.cancel()
        if (recent.isEmpty()) {
            quickPicks = emptyList()
            return
        }
        val heardSet = ids.toSet()
        quickPicks = quickPicks.filterNot { it.id in heardSet }
        val artistSeeds = recent.asSequence()
            .filter { it.artist.isNotBlank() }
            .distinctBy { it.artist.trim().lowercase(Locale.ROOT) }
            .take(3)
            .toList()
        picksJob = viewModelScope.launch {
            val buckets = artistSeeds.map { seed ->
                async(Dispatchers.IO) {
                    val artistName = seed.artist.trim()
                    runCatching { MusicCatalog.PagedSearch(artistName, MusicCatalog.FILTER_SONGS).next() }
                        .getOrDefault(emptyList())
                        .filterIsInstance<CatalogEntry.TrackEntry>()
                        .map { it.track }
                        .filter { t ->
                            t.id !in heardSet && (t.artist.equals(artistName, ignoreCase = true) ||
                                t.artist.startsWith("$artistName and ", ignoreCase = true) ||
                                (seed.artistUrl != null && t.artistUrl == seed.artistUrl))
                        }
                }
            }.awaitAll()

            quickPicks = buildList {
                repeat(buckets.maxOfOrNull { it.size } ?: 0) { rank ->
                    buckets.mapNotNullTo(this) { it.getOrNull(rank) }
                }
            }.distinctBy { it.id }.take(10)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val trackListSerializer = ListSerializer(Track.serializer())
        private val CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(30)
    }
}

private data class QuickShortcut(val label: String, val icon: @Composable () -> Unit, val onClick: () -> Unit)

@Composable
fun DiscoverScreen(vm: DiscoverViewModel) {
    val router = LocalRouter.current
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()

    LaunchedEffect(snapshot.recentTracks) { vm.refreshQuickPicks(snapshot.recentTracks) }

    val shortcuts = buildList {
        add(QuickShortcut("المفضلة", { LikedTileCover(50.dp, 14.dp) }) { router.push(Destination.LikedTracks) })
        add(QuickShortcut("السجل", { RecentTileCover(50.dp, 14.dp) }) { router.push(Destination.History) })
        snapshot.playlists.featuredPlaylists().forEach { playlist ->
            add(QuickShortcut(playlist.name, { PlaylistCollageCover(playlist.tracks, 50.dp, 14.dp) }) {
                router.push(Destination.LocalPlaylist(playlist.id))
            })
        }
    }

    val radioMixes = (snapshot.recentTracks + snapshot.liked).distinctBy { it.artist.lowercase() }.take(8)
    val noHistory = snapshot.recentTracks.isEmpty() && engine.activeTrack == null
    val spotlightQueue = if (noHistory) vm.trending else snapshot.recentTracks
    val heroTrack = engine.activeTrack ?: spotlightQueue.firstOrNull()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "header") {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("سونورا", style = MaterialTheme.typography.labelSmall, color = sonoraPalette.accentText)
                    Text("الرئيسية", style = MaterialTheme.typography.displaySmall)
                }
                GlassIconButton(Icons.Default.Settings, "الإعدادات") { router.push(Destination.Settings) }
            }
        }

        item(key = "shortcuts") {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                shortcuts.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { sc ->
                            Row(
                                Modifier
                                    .weight(1f)
                                    .height(64.dp)
                                    .glassCard(RoundedCornerShape(18.dp))
                                    .clickable(onClick = sc.onClick)
                                    .padding(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                sc.icon()
                                Text(
                                    sc.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (heroTrack != null) {
            item(key = "spotlight") {
                Box(Modifier.animateItem(fadeInSpec = tween(180)).padding(top = 18.dp)) {
                    HeroSpotlightCard(heroTrack, spotlightQueue, isTrending = noHistory)
                }
            }
        }

        if (radioMixes.isNotEmpty()) {
            item { SectionHeading("ميكسات من فنانينك") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(radioMixes, key = { "mix-${it.id}" }) { seed ->
                        Box(
                            Modifier
                                .width(196.dp)
                                .height(124.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(role = Role.Button) { engine.startRadio(seed) },
                        ) {
                            ArtworkImage(seed.artworkUrl, 196.dp, Modifier.matchParentSize(), corner = 18.dp)
                            Box(
                                Modifier.matchParentSize().background(
                                    Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE0B0F17)))
                                )
                            )
                            Row(
                                Modifier.align(Alignment.BottomStart).padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(SonoraIcons.Radio, null, tint = Color(0xFF22D3EE), modifier = Modifier.size(16.dp))
                                Text(
                                    "ميكس ${seed.artist}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (vm.quickPicks.isNotEmpty()) {
            item { SectionHeading("اختيارات سريعة") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(vm.quickPicks, key = { _, t -> "qp-${t.id}" }) { _, track ->
                        Column(
                            Modifier
                                .width(142.dp)
                                .prefetchTrackOnTouch(track.id)
                                .clickable(role = Role.Button) { engine.startRadio(track) },
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ArtworkImage(track.artworkUrl, 142.dp, corner = 14.dp)
                            Text(track.title, style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(track.artist, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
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
private fun HeroSpotlightCard(track: Track, queue: List<Track>, isTrending: Boolean) {
    val engine = LocalEngine.current
    val isCurrent = engine.activeTrack?.id == track.id
    var posMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isCurrent) {
        while (isCurrent) {
            posMs = engine.currentPositionMs()
            delay(1000)
        }
    }
    val progress = if (isCurrent && engine.durationMs > 0) (posMs.toFloat() / engine.durationMs).coerceIn(0f, 1f) else 0f

    Column(
        Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(22.dp), fill = sonoraPalette.raised)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            when {
                isCurrent -> "شغّال دلوقتي"
                isTrending -> "الأكثر رواجًا"
                else -> "كمّل استماعك"
            },
            style = MaterialTheme.typography.labelSmall,
            color = sonoraPalette.accentText,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            ArtworkImage(track.artworkUrl, 82.dp, corner = 14.dp)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(track.title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = sonoraPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(
                    Modifier
                        .padding(top = 10.dp)
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(sonoraPalette.trackBg),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress)
                            .height(4.dp)
                            .background(Brush.horizontalGradient(listOf(sonoraPalette.accent, sonoraPalette.accentSecondary))),
                    )
                }
            }
            PrimaryPlayButton(
                icon = if (isCurrent && engine.isPlaying) SonoraIcons.Pause else SonoraIcons.Play,
                description = if (isCurrent && engine.isPlaying) "إيقاف مؤقت" else "تشغيل",
                size = 54.dp,
            ) {
                if (isCurrent) engine.togglePlayPause()
                else engine.playTracks(queue.take(50), queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0))
            }
        }
    }
}

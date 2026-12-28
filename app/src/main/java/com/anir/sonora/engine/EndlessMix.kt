package dev.sonora.player.engine

import dev.sonora.player.core.model.Track
import dev.sonora.player.core.model.VaultSnapshot
import dev.sonora.player.core.network.AudioEndpointResolver
import dev.sonora.player.core.network.MusicCatalog
import dev.sonora.player.core.model.CatalogEntry
import dev.sonora.player.report.ErrorReporter

private const val BATCH_SIZE = 10
private const val FROM_CURRENT = 4
private const val PER_SOURCE = 4
private val SONG_LENGTH_SEC = 60L..720L

private val DISCOVERY_QUERIES = listOf(
    "أغاني عربية", "أغاني مصرية جديدة", "أغاني رومانسية", "أغاني خليجية", "أغاني طرب",
    "أغاني شبابية", "مهرجانات", "top hits", "pop hits", "chill songs", "new songs",
)

/**
 * A random batch for endless playback: a few songs related to the current one, mixed with
 * songs from the listener's own taste, trending music and random searches.
 * Blocking; must run on IO. Returns an empty list when every source fails.
 */
internal fun fetchEndlessTracks(snapshot: VaultSnapshot, currentId: String?, exclude: Set<String>): List<Track> {
    val picked = LinkedHashMap<String, Track>()

    fun take(limit: Int, source: () -> List<Track>) {
        if (picked.size >= BATCH_SIZE) return
        runCatching(source)
            .onFailure { ErrorReporter.log("feed", "A song source failed", it) }
            .getOrDefault(emptyList())
            .filter { it.id !in exclude && it.id !in picked }
            .filter { it.durationSec <= 0 || it.durationSec in SONG_LENGTH_SEC }
            .shuffled()
            .take(minOf(limit, BATCH_SIZE - picked.size))
            .forEach { picked[it.id] = it }
    }

    if (currentId != null) take(FROM_CURRENT) { AudioEndpointResolver.relatedTracks(currentId) }

    val taste = (snapshot.liked + snapshot.recentTracks).distinctBy { it.id }
    val sources = mutableListOf<() -> List<Track>>(
        { MusicCatalog.fetchTrending() },
        { searchSongs(DISCOVERY_QUERIES.random()) },
    )
    if (taste.isNotEmpty()) {
        sources += { AudioEndpointResolver.relatedTracks(taste.random().id) }
        sources += { searchSongs(taste.random().artist) }
    }
    sources.shuffled().forEach { take(PER_SOURCE, it) }

    // Last resort so playback never runs dry.
    repeat(3) { take(BATCH_SIZE) { searchSongs(DISCOVERY_QUERIES.random()) } }

    return picked.values.shuffled()
}

internal fun searchSongs(query: String): List<Track> =
    MusicCatalog.PagedSearch(query, MusicCatalog.FILTER_SONGS).next()
        .filterIsInstance<CatalogEntry.TrackEntry>()
        .map { it.track }

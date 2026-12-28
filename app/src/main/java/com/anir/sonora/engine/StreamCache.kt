package dev.sonora.player.engine

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.sonora.player.core.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The cache of streamed audio, plus an index naming what is in it so songs can be listed,
 * played without a connection and deleted. Blocking; call off the main thread.
 */
@OptIn(UnstableApi::class)
object StreamCache {
    const val SCHEMA = "v2"

    data class CachedSong(val track: Track, val bytes: Long, val complete: Boolean)

    @Serializable
    private data class Entry(val track: Track, val playedAt: Long)

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Entry.serializer())
    private var cache: SimpleCache? = null
    private var entries: MutableMap<String, Entry>? = null

    @Synchronized
    fun get(context: Context): SimpleCache = cache ?: SimpleCache(
        File(context.applicationContext.cacheDir, "sonora_stream_cache"),
        NoOpCacheEvictor(), // Size is enforced by [trim], so the limit can change at runtime.
        StandaloneDatabaseProvider(context.applicationContext),
    ).also { cache = it }

    private fun indexFile(context: Context) = File(context.applicationContext.filesDir, "stream_cache_index.json")

    private fun index(context: Context): MutableMap<String, Entry> = entries ?: runCatching {
        json.decodeFromString(serializer, indexFile(context).readText())
    }.getOrDefault(emptyList()).associateByTo(LinkedHashMap()) { it.track.id }.also { entries = it }

    private fun save(context: Context) {
        runCatching { indexFile(context).writeText(json.encodeToString(serializer, index(context).values.toList())) }
    }

    private fun keysByTrack(context: Context): Map<String, List<String>> =
        get(context).keys.toList()
            .filter { it.startsWith("$SCHEMA:") }
            .groupBy { it.split(':').getOrElse(1) { "" } }

    private fun isComplete(context: Context, key: String): Boolean {
        val cache = get(context)
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length > 0 && cache.isCached(key, 0, length)
    }

    private fun bytesOf(context: Context, key: String): Long =
        get(context).getCachedSpans(key).sumOf { it.length }

    /** Cache key of a fully saved copy of the song, or null if it still needs the network. */
    @Synchronized
    fun completeKey(context: Context, trackId: String): String? =
        keysByTrack(context)[trackId]?.firstOrNull { isComplete(context, it) }

    @Synchronized
    fun remember(context: Context, track: Track) {
        index(context)[track.id] = Entry(track, System.currentTimeMillis())
        save(context)
    }

    /** Saved songs, most recently played first. [known] names songs cached before the index existed. */
    @Synchronized
    fun songs(context: Context, known: List<Track>): List<CachedSong> {
        val index = index(context)
        val fallback = known.associateBy { it.id }
        return keysByTrack(context).mapNotNull { (id, keys) ->
            val track = index[id]?.track ?: fallback[id] ?: return@mapNotNull null
            val bytes = keys.sumOf { bytesOf(context, it) }
            if (bytes <= 0) null else CachedSong(track, bytes, keys.any { isComplete(context, it) })
        }.sortedByDescending { index[it.track.id]?.playedAt ?: 0L }
    }

    @Synchronized
    fun totalBytes(context: Context): Long = get(context).cacheSpace

    @Synchronized
    fun remove(context: Context, trackId: String) {
        keysByTrack(context)[trackId]?.forEach { get(context).removeResource(it) }
        index(context).remove(trackId)
        save(context)
    }

    @Synchronized
    fun clear(context: Context) {
        val cache = get(context)
        cache.keys.toList().forEach { cache.removeResource(it) }
        index(context).clear()
        save(context)
    }

    /** Deletes the least recently played songs until the cache fits, sparing [keepId]. */
    @Synchronized
    fun trim(context: Context, limitBytes: Long, keepId: String?) {
        if (totalBytes(context) <= limitBytes) return
        val index = index(context)
        val oldestFirst = keysByTrack(context).keys.sortedBy { index[it]?.playedAt ?: 0L }
        for (id in oldestFirst) {
            if (totalBytes(context) <= limitBytes) break
            if (id != keepId) remove(context, id)
        }
    }
}

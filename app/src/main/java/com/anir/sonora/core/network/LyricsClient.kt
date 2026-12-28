package com.anir.sonora.core.network

import com.anir.sonora.core.common.LruMemoryCache
import com.anir.sonora.core.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import kotlin.math.abs

/** Keyless time-synced and plain lyrics client backed by LRCLIB (lrclib.net). */
class LyricsClient(private val httpClient: OkHttpClient) {

    data class SyncedLine(val timeMs: Long, val text: String)

    data class LyricsPayload(val lines: List<SyncedLine>, val plainText: String) {
        val isSynced: Boolean get() = lines.isNotEmpty()
    }

    @Serializable
    private data class LrcRecord(
        val trackName: String? = null,
        val artistName: String? = null,
        val duration: Double? = null,
        val instrumental: Boolean = false,
        val plainLyrics: String? = null,
        val syncedLyrics: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val cache = LruMemoryCache<String, LyricsPayload>(200)
    private val missCache = LruMemoryCache<String, Long>(500)

    fun lookup(track: Track): LyricsPayload? {
        cache[track.id]?.let { return it }
        missCache[track.id]?.let { if (System.currentTimeMillis() - it < MISS_TTL_MS) return null }

        val cleaned = sanitizeTitle(track.title, track.artist)
        val match = selectBest(queryApi(cleaned, track.artist), cleaned, track.durationSec)
            ?: selectBest(queryApi(cleaned, null), cleaned, track.durationSec)

        if (match == null) {
            missCache[track.id] = System.currentTimeMillis()
            return null
        }

        val payload = LyricsPayload(
            lines = match.syncedLyrics?.let(::parseLrc).orEmpty(),
            plainText = match.plainLyrics
                ?: match.syncedLyrics.orEmpty().replace(Regex("""\[\d+:\d+(?:\.\d+)?]\s?"""), ""),
        )
        cache[track.id] = payload
        return payload
    }

    private fun selectBest(candidates: List<LrcRecord>, title: String, durationSec: Long): LrcRecord? = candidates
        .filter { !it.instrumental && (it.syncedLyrics != null || it.plainLyrics != null) }
        .filter { PlaylistImporter.titlesMatch(title, it.trackName.orEmpty()) }
        .sortedWith(
            compareBy<LrcRecord> { if (it.syncedLyrics != null) 0 else 1 }
                .thenBy { abs((it.duration ?: 0.0) - durationSec) }
        )
        .firstOrNull { durationSec <= 0 || abs((it.duration ?: 0.0) - durationSec) < 15 }

    private fun queryApi(title: String, artist: String?): List<LrcRecord> {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .apply { if (artist != null) addQueryParameter("artist_name", artist) }
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Sonora (Android music player)")
            .build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("LRCLIB HTTP ${response.code}")
            val body = response.body?.string() ?: return emptyList()
            json.decodeFromString<List<LrcRecord>>(body)
        }
    }

    companion object {
        private const val MISS_TTL_MS = 30 * 60_000L

        internal fun sanitizeTitle(title: String, artist: String): String {
            var value = title.replace(Regex("""\(.*?\)|\[.*?]"""), "")
            val separator = value.indexOf(" - ")
            if (separator > 0 && value.substring(0, separator).contains(artist, ignoreCase = true)) {
                value = value.substring(separator + 3)
            }
            value = value.replace(Regex("""(?i)\b(official|lyrics?|audio|video|music video|hd|4k)\b"""), "")
            value = value.split(Regex("""(?i)\s+(ft\.?|feat\.?)\s+""")).first()
            return value.replace(Regex("""\s+"""), " ").trim(' ', '-', '|').ifBlank { title }
        }

        internal fun parseLrc(rawLrc: String): List<SyncedLine> {
            val timestamp = Regex("""\[(\d+):(\d+(?:\.\d+)?)]""")
            return rawLrc.lines().flatMap { line ->
                val matches = timestamp.findAll(line).toList()
                if (matches.isEmpty()) return@flatMap emptyList()
                val text = line.substring(matches.last().range.last + 1).trim()
                matches.map { match ->
                    val ms = match.groupValues[1].toLong() * 60_000 +
                        (match.groupValues[2].toDouble() * 1000).toLong()
                    SyncedLine(ms, text)
                }
            }.sortedBy { it.timeMs }
        }
    }
}

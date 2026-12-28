package dev.sonora.player.core.network

import dev.sonora.player.core.model.CatalogEntry
import dev.sonora.player.core.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Imports playlists from Spotify public embeds, YouTube Music links, CSV exports, or plain text lists. */
class PlaylistImporter(private val httpClient: OkHttpClient) {

    data class IncomingTrack(val title: String, val artist: String, val durationSec: Long = -1)
    data class ImportSource(val name: String, val items: List<IncomingTrack>, val prematched: List<Track>? = null)
    data class MatchResult(val source: IncomingTrack, val track: Track?, val highConfidence: Boolean)

    suspend fun loadFromUrl(rawUrl: String): ImportSource = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        when {
            isSpotifyUrl(url) -> fetchSpotifyEmbed(url)
            url.contains("list=") && (url.contains("youtube.com") || url.contains("youtu.be")) -> {
                val detail = MusicCatalog.loadCollection(url, null)
                ImportSource(
                    name = detail.summary.title,
                    items = detail.tracks.map { IncomingTrack(it.title, it.artist, it.durationSec) },
                    prematched = detail.tracks,
                )
            }
            else -> throw IOException("Enter a valid Spotify or YouTube Music playlist link")
        }
    }

    private fun fetchSpotifyEmbed(link: String): ImportSource {
        val found = SPOTIFY_ID_REGEX.find(link)
            ?: throw IOException("Invalid Spotify playlist or album link")
        val (kind, id) = found.destructured
        val request = Request.Builder()
            .url("https://open.spotify.com/embed/$kind/$id")
            .header("User-Agent", HttpBridge.DESKTOP_USER_AGENT)
            .build()
        val html = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Spotify returned HTTP ${response.code}. Make sure the playlist is public.")
            response.body?.string().orEmpty()
        }
        return parseSpotifyHtml(html)
    }

    fun loadFromText(rawText: String, fallbackName: String): ImportSource {
        val rows = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (rows.isEmpty()) throw IOException("The selected file is empty")
        val headers = splitCsvLine(rows.first()).map { it.lowercase() }
        val titleIdx = headers.indexOfFirst { it in TITLE_HEADERS }
        val artistIdx = headers.indexOfFirst { it.startsWith("artist") }
        val tracks = if (titleIdx >= 0 && artistIdx >= 0) {
            rows.drop(1).mapNotNull { line ->
                val cols = splitCsvLine(line)
                val title = cols.getOrNull(titleIdx)?.trim().orEmpty()
                if (title.isEmpty()) null else IncomingTrack(title, cols.getOrNull(artistIdx)?.trim().orEmpty())
            }
        } else {
            rows.map { line ->
                val parts = line.split(" - ", " – ", " — ", " by ", limit = 2)
                if (parts.size == 2) IncomingTrack(parts[0].trim(), parts[1].trim())
                else IncomingTrack(line, "")
            }
        }
        if (tracks.isEmpty()) throw IOException("No tracks found in that text or CSV file")
        return ImportSource(fallbackName, tracks)
    }

    suspend fun matchAll(items: List<IncomingTrack>, onProgress: (Int, Int) -> Unit): List<MatchResult> = coroutineScope {
        val limiter = Semaphore(4)
        val completed = AtomicInteger()
        items.map { entry ->
            async(Dispatchers.IO) {
                limiter.withPermit {
                    val result = runCatching { matchSingle(entry) }.getOrElse { MatchResult(entry, null, false) }
                    onProgress(completed.incrementAndGet(), items.size)
                    result
                }
            }
        }.awaitAll()
    }

    private fun matchSingle(entry: IncomingTrack): MatchResult {
        val leadArtist = entry.artist.split(",", "&", " feat").first().trim()
        val candidates = MusicCatalog.PagedSearch("${entry.title} $leadArtist".trim(), MusicCatalog.FILTER_SONGS)
            .next()
            .filterIsInstance<CatalogEntry.TrackEntry>()
            .map { it.track }
        val exact = candidates.firstOrNull {
            titlesMatch(entry.title, it.title) && (leadArtist.isEmpty() || overlap(leadArtist, it.artist))
        }
        if (exact != null) return MatchResult(entry, exact, highConfidence = true)
        val titleOnly = candidates.firstOrNull { titlesMatch(entry.title, it.title) }
        return MatchResult(entry, titleOnly ?: candidates.firstOrNull(), highConfidence = false)
    }

    companion object {
        private val SPOTIFY_ID_REGEX = Regex("""(track|playlist|album)[/:]([A-Za-z0-9]{22})""")
        private val TITLE_HEADERS = setOf("track name", "title", "track", "song", "name")
        private val json = Json { ignoreUnknownKeys = true }

        fun isSpotifyUrl(text: String) = text.contains("spotify") && SPOTIFY_ID_REGEX.containsMatchIn(text)

        internal fun parseSpotifyHtml(html: String): ImportSource {
            val payload = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
                .find(html)?.groupValues?.get(1) ?: throw IOException("Unable to parse Spotify embed page")
            val entity = json.parseToJsonElement(payload)
                .navigate("props", "pageProps", "state", "data", "entity") as? JsonObject
                ?: throw IOException("Spotify embed data missing entity")
            val name = entity.str("name") ?: entity.str("title") ?: "Imported playlist"
            val trackList = entity["trackList"] as? JsonArray
            val tracks = if (trackList != null) {
                trackList.mapNotNull { node ->
                    val obj = node as? JsonObject ?: return@mapNotNull null
                    val title = obj.str("title") ?: return@mapNotNull null
                    IncomingTrack(
                        title = title,
                        artist = obj.str("subtitle").orEmpty(),
                        durationSec = (obj["duration"]?.jsonPrimitive?.longOrNull ?: -1000L) / 1000L,
                    )
                }
            } else {
                // A single /embed/track/<id> page: the entity itself is the track, no trackList.
                listOfNotNull(singleTrackFrom(entity, name))
            }
            if (tracks.isEmpty()) throw IOException("That Spotify link appears empty or private")
            return ImportSource(name, tracks)
        }

        private fun singleTrackFrom(entity: JsonObject, fallbackTitle: String): IncomingTrack? {
            val title = entity.str("name") ?: entity.str("title") ?: fallbackTitle.takeIf { it.isNotBlank() } ?: return null
            val artist = (entity["artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.str("name") }
                ?.filter { it.isNotBlank() }
                ?.joinToString(", ")
                ?.takeIf { it.isNotBlank() }
                ?: entity.str("subtitle").orEmpty()
            val durationMs = entity["duration"]?.jsonPrimitive?.longOrNull
                ?: (entity["duration_ms"])?.jsonPrimitive?.longOrNull
            return IncomingTrack(title = title, artist = artist, durationSec = (durationMs ?: -1000L) / 1000L)
        }

        fun titlesMatch(a: String, b: String): Boolean {
            val x = normalize(a)
            val y = normalize(b)
            return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.contains(y) || y.contains(x))
        }

        private fun overlap(a: String, b: String): Boolean {
            val x = normalize(a)
            val y = normalize(b)
            return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
        }

        internal fun normalize(raw: String): String = raw.lowercase()
            .replace(Regex("""\(.*?\)|\[.*?]"""), "")
            .replace(Regex("""['’`]"""), "")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()

        internal fun splitCsvLine(line: String): List<String> {
            val out = mutableListOf<String>()
            val current = StringBuilder()
            var insideQuotes = false
            var i = 0
            while (i < line.length) {
                val ch = line[i]
                when {
                    insideQuotes && ch == '"' && line.getOrNull(i + 1) == '"' -> {
                        current.append('"')
                        i++
                    }
                    ch == '"' -> insideQuotes = !insideQuotes
                    ch == ',' && !insideQuotes -> {
                        out += current.toString()
                        current.clear()
                    }
                    else -> current.append(ch)
                }
                i++
            }
            out += current.toString()
            return out
        }

        private fun JsonElement.navigate(vararg keys: String): JsonElement? =
            keys.fold(this as JsonElement?) { acc, key -> (acc as? JsonObject)?.get(key) }

        private fun JsonObject.str(key: String): String? =
            runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
    }
}

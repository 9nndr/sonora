package com.anir.sonora.feature.library

import android.content.Context
import com.anir.sonora.core.model.Track
import com.anir.sonora.core.network.MusicCatalog
import com.anir.sonora.report.ErrorReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Matching for the bundled radio list. Old tracks are credited differently in the catalogue than
 * in the list, so a single exact search is not enough: every entry is tried through a few queries
 * and a result is only accepted when its title matches and its artist shares a word with the listed
 * artist. A resolved id is remembered, so the next press of the same song starts instantly.
 */
object GtaMatcher {

    private const val CACHE_FILE = "gta_resolved.json"
    private val cache = HashMap<String, String>()
    private var loaded = false

    private val NOISE = listOf(
        "official video", "official music video", "official audio", "official lyric video", "lyrics",
        "lyric video", "audio", "video", "visualizer", "hd", "hq", "4k", "mv", "m/v",
    )

    private fun clean(raw: String): String {
        var s = raw
            .replace('\u2019', '\'').replace('\u2018', '\'')
            .replace('\u201c', '"').replace('\u201d', '"')
            .replace('\u00a0', ' ')
        // bracketed extras: (Remastered), [2009], (Official Video), (feat. X)
        s = Regex("[\\(\\[][^\\)\\]]*[\\)\\]]").replace(s, " ")
        s = Regex("\\s+-\\s+.*(remaster|remastered|live|version|edit).*$", RegexOption.IGNORE_CASE).replace(s, " ")
        s = Regex("\\s+(feat\\.?|ft\\.?)\\s+.*$", RegexOption.IGNORE_CASE).replace(s, " ")
        s = Regex("\\s*-\\s*topic$", RegexOption.IGNORE_CASE).replace(s, " ")
        for (n in NOISE) s = Regex("\\b${Regex.escape(n)}\\b", RegexOption.IGNORE_CASE).replace(s, " ")
        return s.replace(Regex("\\s+"), " ").trim().trim('-', '–', '—', ':', ',').trim()
    }

    private fun primaryArtist(artist: String): String =
        artist.split(",", "&", " x ", " X ", " feat", " ft", " featuring", "/")
            .firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    private fun tokens(text: String): Set<String> =
        clean(text).lowercase()
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(" ")
            .filter { it.length > 1 }
            .toSet()

    private fun titleMatches(wanted: String, found: String): Boolean {
        val a = tokens(wanted)
        val b = tokens(found)
        // Very short titles ("I", "X", "B.M.F.") carry no usable tokens: compare the text itself.
        if (a.isEmpty()) {
            val w = clean(wanted).lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
            val f = clean(found).lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
            return w.isNotEmpty() && (f == w || f.startsWith(w))
        }
        if (b.isEmpty()) return false
        if (clean(wanted).equals(clean(found), ignoreCase = true)) return true
        val overlap = a.intersect(b).size
        return overlap >= maxOf(1, (a.size * 0.6).toInt())
    }

    private fun artistMatches(wanted: String, found: String): Boolean {
        val a = tokens(wanted)
        if (a.isEmpty()) return true
        val b = tokens(found)
        if (a.intersect(b).isNotEmpty()) return true
        // Catalogue credits often add or reorder names: accept a substring hit on the whole credit.
        val haystack = found.lowercase()
        return a.any { it.length > 2 && haystack.contains(it) }
    }

    private fun queriesFor(song: RadioSong): List<String> {
        val title = clean(song.title)
        val artist = clean(song.artist)
        val primary = clean(primaryArtist(song.artist))
        val out = LinkedHashSet<String>()
        if (artist.isNotBlank() && title.isNotBlank()) out.add("$artist $title")
        if (primary.isNotBlank() && title.isNotBlank()) out.add("$primary $title")
        if (title.isNotBlank()) out.add(title)
        return out.toList()
    }

    private fun load(context: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val f = context.filesDir.resolve(CACHE_FILE)
            if (!f.exists()) return@runCatching
            val json = JSONObject(f.readText())
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                cache[k] = json.getString(k)
            }
        }
    }

    private fun persist(context: Context) {
        runCatching {
            val json = JSONObject()
            synchronized(cache) { cache.forEach { (k, v) -> json.put(k, v) } }
            context.filesDir.resolve(CACHE_FILE).writeText(json.toString())
        }
    }

    fun cachedId(context: Context, song: RadioSong): String? {
        load(context)
        return synchronized(cache) { cache[song.key] }
    }

    /** Returns a playable track, or null with the reason recorded in the error report. */
    suspend fun resolve(context: Context, catalog: MusicCatalog, song: RadioSong): Track? =
        withContext(Dispatchers.IO) {
            load(context)
            synchronized(cache) { cache[song.key] }?.let { id ->
                return@withContext Track(
                    id = id,
                    title = song.title,
                    artist = song.artist,
                    artworkUrl = null,
                )
            }
            val wantedTitle = clean(song.title)
            for (query in queriesFor(song)) {
                val results = runCatching { catalog.searchCombined(query).tracks }.getOrDefault(emptyList())
                val pick = results.firstOrNull { titleMatches(wantedTitle, it.title) && artistMatches(song.artist, it.artist) }
                    ?: results.firstOrNull { titleMatches(wantedTitle, it.title) && song.artist.isBlank() }
                if (pick != null) {
                    synchronized(cache) { cache[song.key] = pick.id }
                    persist(context)
                    return@withContext pick
                }
            }
            ErrorReporter.log(
                "GtaRadio",
                "unresolved: ${song.artist} - ${song.title} [${song.station}]",
            )
            null
        }

    private val warmGate = kotlinx.coroutines.sync.Semaphore(2)

    /**
     * Gets a row ready before it is pressed: resolves the catalogue entry and then the stream URL,
     * so a press is a cache hit. Two at a time, in the background, never on the press path.
     */
    suspend fun warm(
        context: Context,
        catalog: MusicCatalog,
        resolver: com.anir.sonora.core.network.AudioEndpointResolver,
        song: RadioSong,
    ) {
        warmGate.withPermit {
            val track = resolve(context, catalog, song) ?: return@withPermit
            runCatching { resolver.resolve(track.id) }
        }
    }

    /** Resolves a cover for a row without blocking anything. */
    suspend fun coverFor(catalog: MusicCatalog, song: RadioSong): String? = withContext(Dispatchers.IO) {
        val wantedTitle = clean(song.title)
        for (query in queriesFor(song)) {
            val results = runCatching { catalog.searchCombined(query).tracks }.getOrDefault(emptyList())
            val pick = results.firstOrNull { titleMatches(wantedTitle, it.title) } ?: results.firstOrNull()
            if (pick?.artworkUrl != null) return@withContext pick.artworkUrl
        }
        // Last try: the bare title, so an obscure credit still gets a cover when the song exists.
        runCatching {
            catalog.searchCombined(wantedTitle).tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl
        }.getOrNull()
    }
}

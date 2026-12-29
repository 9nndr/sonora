package com.anir.sonora.feature.library

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anir.sonora.core.model.Track
import com.anir.sonora.designsystem.ActionPillButton
import com.anir.sonora.designsystem.ArtworkImage
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalDockPadding
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.SonoraHeader
import com.anir.sonora.designsystem.SonoraPill
import com.anir.sonora.designsystem.sonoraPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One row of the shipped radio list. */
data class RadioSong(val artist: String, val title: String, val station: String) {
    val key: String get() = "$station|$artist|$title"
}

data class RadioStation(val name: String, val songs: List<RadioSong>)

private object GtaRadioData {
    @Volatile
    private var cache: List<RadioStation>? = null

    fun load(context: Context): List<RadioStation> {
        cache?.let { return it }
        val raw = context.assets.open("gta_radio.json").bufferedReader().use { it.readText() }
        val root = JSONObject(raw)
        val stationsJson = root.getJSONArray("stations")
        val out = ArrayList<RadioStation>(stationsJson.length())
        for (i in 0 until stationsJson.length()) {
            val st = stationsJson.getJSONObject(i)
            val name = st.getString("name")
            val tracks = st.getJSONArray("tracks")
            val songs = ArrayList<RadioSong>(tracks.length())
            for (j in 0 until tracks.length()) {
                val tr = tracks.getJSONObject(j)
                songs.add(RadioSong(tr.optString("artist"), tr.optString("title"), name))
            }
            out.add(RadioStation(name, songs))
        }
        cache = out
        return out
    }

    /** The "most famous" ranking shipped with the data: his picks first, then the rest. */
    fun loadTop(context: Context): List<RadioSong> {
        runCatching {
            val raw = context.assets.open("gta_radio.json").bufferedReader().use { it.readText() }
            val arr = JSONObject(raw).optJSONArray("top") ?: return emptyList()
            val out = ArrayList<RadioSong>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(RadioSong(o.optString("artist"), o.optString("title"), o.optString("station")))
            }
            return out
        }
        return emptyList()
    }
}

/**
 * Covers for the radio list. Each cover is the artwork of the catalogue result the app already
 * searches for that song, fetched only when a row is shown and kept on disk afterwards so a cover
 * is never fetched twice. Nothing here blocks a row or playback: a row draws a neutral tile until
 * its cover arrives.
 */
private object GtaCoverCache {
    private const val FILE = "gta_covers.json"
    private val gate = Semaphore(3)
    private val mem = HashMap<String, String>()
    private var loaded = false
    private var dirty = 0

    fun peek(key: String): String? = synchronized(mem) { mem[key] }

    /** Everything on disk, so the first frame of the section already has its covers. */
    fun all(): Map<String, String> = synchronized(mem) { HashMap(mem) }

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val f = context.filesDir.resolve(FILE)
            if (!f.exists()) return@runCatching
            val json = JSONObject(f.readText())
            val keys = json.keys()
            synchronized(mem) {
                while (keys.hasNext()) {
                    val k = keys.next()
                    mem[k] = json.getString(k)
                }
            }
        }
    }

    suspend fun coverFor(context: Context, song: RadioSong, search: suspend (String) -> List<Track>): String? {
        load(context)
        peek(song.key)?.let { return it }
        return gate.withPermit {
            peek(song.key)?.let { return@withPermit it }
            val query = if (song.artist.isBlank()) song.title else "${song.artist} ${song.title}"
            val url = runCatching { search(query).firstOrNull()?.artworkUrl }.getOrNull()
            if (!url.isNullOrBlank()) {
                synchronized(mem) { mem[song.key] = url }
                synchronized(this) {
                    dirty++
                    if (dirty % 10 == 0) persist(context)
                }
            }
            url
        }
    }

    fun persist(context: Context) {
        runCatching {
            val json = JSONObject()
            synchronized(mem) { mem.forEach { (k, v) -> json.put(k, v) } }
            context.filesDir.resolve(FILE).writeText(json.toString())
        }
    }
}

/** Survives leaving the screen: the filter, the mode and the scroll position come back as they were. */
private object GtaUiState {
    var filter: String? = null
    var topOnly: Boolean = false
    var scrollIndex: Int = 0
    val covers = androidx.compose.runtime.mutableStateMapOf<String, String>()
    var warmed: Boolean = false
}

@Composable
fun GtaRadioScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val stations = remember { GtaRadioData.load(context) }
    val all = remember(stations) { stations.flatMap { it.songs } }
    val top = remember { GtaRadioData.loadTop(context) }
    var topOnly by remember { mutableStateOf(GtaUiState.topOnly) }
    var menuOpen by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(GtaUiState.filter) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = GtaUiState.scrollIndex,
    )
    var resolving by remember { mutableStateOf<String?>(null) }
    var queued by remember { mutableStateOf(0) }
    val covers = GtaUiState.covers

    // Read the cover cache before the first frame: entering the section must never show empty
    // tiles and then start searching again. The disk read is a small JSON, done once per process.
    remember {
        GtaCoverCache.load(context)
        GtaCoverCache.all().forEach { (key, url) -> if (!covers.containsKey(key)) covers[key] = url }
    }
    // Keep the filter, the mode and the position for the next visit.
    LaunchedEffect(filter, topOnly) {
        GtaUiState.filter = filter
        GtaUiState.topOnly = topOnly
        GtaUiState.scrollIndex = 0
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { GtaUiState.scrollIndex = it }
    }

    val shown = remember(stations, filter, topOnly, top) {
        when {
            topOnly -> top
            filter == null -> all
            else -> stations.firstOrNull { it.name == filter }?.songs.orEmpty()
        }
    }

    suspend fun resolve(song: RadioSong): Track? {
        val track = GtaMatcher.resolve(context, container.catalog, song)
        return track?.let { if (it.artworkUrl.isNullOrBlank()) it.copy(artworkUrl = covers[song.key] ?: GtaCoverCache.peek(song.key)) else it }
    }

    fun coverOf(song: RadioSong) {
        if (covers.containsKey(song.key)) return
        GtaCoverCache.peek(song.key)?.let { covers[song.key] = it; return }
        scope.launch {
            val url = GtaMatcher.coverFor(container.catalog, song)
            if (!url.isNullOrBlank()) covers[song.key] = url
        }
    }

    fun playOne(song: RadioSong) {
        if (resolving != null) return
        // A row that was warmed starts from cache with no network call at all.
        val ready = GtaMatcher.cachedId(context, song)
        if (ready != null) {
            engine.setRadioEnabled(false)
            engine.startRadio(
                Track(
                    id = ready,
                    title = song.title,
                    artist = song.artist,
                    artworkUrl = covers[song.key] ?: GtaCoverCache.peek(song.key),
                ),
            )
            return
        }
        resolving = song.key
        scope.launch {
            engine.setRadioEnabled(false)
            val track = resolve(song)
            resolving = null
            if (track == null) {
                Toast.makeText(context, "مش لاقي الأغنية دي على يوتيوب ميوزيك", Toast.LENGTH_SHORT).show()
            } else {
                engine.startRadio(track)
            }
        }
    }

    fun playAll(shuffle: Boolean) {
        if (resolving != null) return
        val list = shown.toMutableList()
        if (list.isEmpty()) return
        if (shuffle) list.shuffle()
        engine.setRadioEnabled(false)
        resolving = "queue"
        queued = 0
        scope.launch {
            var started = false
            for (song in list) {
                val track = resolve(song) ?: continue
                if (!started) {
                    engine.playTracks(listOf(track), asRadio = false)
                    started = true
                } else {
                    engine.addToQueue(track)
                }
                queued++
                if (queued >= 40) break
            }
            resolving = null
            GtaCoverCache.persist(context)
            if (!started) Toast.makeText(context, "مش لاقي أغاني في القسم ده", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        SonoraHeader("ms gta vi", onBack)

        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${all.size} أغنية · ${stations.size} محطة",
                style = MaterialTheme.typography.bodyMedium,
                color = sonoraPalette.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionPillButton("شغّل الكل", primary = true, enabled = resolving == null) { playAll(false) }
                ActionPillButton("عشوائي", enabled = resolving == null) { playAll(true) }
                if (resolving == "queue") {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = sonoraPalette.accent,
                        strokeWidth = 2.dp,
                    )
                    Text(
                        "$queued جاهزة",
                        style = MaterialTheme.typography.labelMedium,
                        color = sonoraPalette.textSecondary,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "الأشهر",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            ActionPillButton(if (topOnly) "رجوع للكل" else "شوف الكل") {
                topOnly = !topOnly
                filter = null
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(top) { idx, song ->
                LaunchedEffect(song.key) { coverOf(song) }
                Column(
                    Modifier.width(104.dp).clickable { playOne(song) },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ArtworkImage(
                        url = covers[song.key] ?: GtaCoverCache.peek(song.key),
                        sizeDp = 104.dp,
                        corner = 12.dp,
                    )
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = sonoraPalette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                SonoraPill(
                    label = filter ?: "الكل",
                    selected = true,
                    modifier = Modifier.widthIn(max = 220.dp),
                ) { menuOpen = true }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                "الكل",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        leadingIcon = {
                            if (filter == null) Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                        },
                        onClick = { filter = null; topOnly = false; menuOpen = false },
                    )
                    stations.forEach { st ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    st.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            },
                            leadingIcon = {
                                if (filter == st.name) Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                            },
                            onClick = { filter = st.name; topOnly = false; menuOpen = false },
                        )
                    }
                }
            }
        }

        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 24.dp + LocalDockPadding.current)) {
            itemsIndexed(shown, key = { idx, song -> "${song.key}|$idx" }) { idx, song ->
                LaunchedEffect(song.key) {
                    coverOf(song)
                    GtaMatcher.warm(context, container.catalog, container.resolver, song)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { playOne(song) }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtworkImage(
                        url = covers[song.key] ?: GtaCoverCache.peek(song.key),
                        sizeDp = 48.dp,
                        modifier = Modifier.padding(end = 12.dp),
                        corner = 8.dp,
                    )
                    Text(
                        "${idx + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = sonoraPalette.textSecondary,
                        modifier = Modifier.padding(end = 10.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            song.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (song.artist.isBlank()) song.station else "${song.artist} · ${song.station}",
                            style = MaterialTheme.typography.bodySmall,
                            color = sonoraPalette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (resolving == song.key) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = sonoraPalette.accent,
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }
        }
    }
}

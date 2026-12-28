package com.anir.sonora.feature.library

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anir.sonora.designsystem.ActionPillButton
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.SonoraHeader
import com.anir.sonora.designsystem.SonoraPill
import com.anir.sonora.designsystem.sonoraPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One row of the shipped radio list. */
data class RadioSong(val artist: String, val title: String, val station: String)

data class RadioStation(val name: String, val songs: List<RadioSong>)

private object GtaRadioData {
    @Volatile
    private var cache: List<RadioStation>? = null

    fun load(context: android.content.Context): List<RadioStation> {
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
}

private fun searchQuery(song: RadioSong): String =
    if (song.artist.isBlank()) song.title else "${song.artist} ${song.title}"

@Composable
fun GtaRadioScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val stations = remember { GtaRadioData.load(context) }
    val all = remember(stations) { stations.flatMap { it.songs } }
    var filter by remember { mutableStateOf<String?>(null) }
    var resolving by remember { mutableStateOf<String?>(null) }
    var queued by remember { mutableStateOf(0) }

    val shown = remember(stations, filter) {
        if (filter == null) all else stations.firstOrNull { it.name == filter }?.songs.orEmpty()
    }

    suspend fun resolve(song: RadioSong): com.anir.sonora.core.model.Track? = withContext(Dispatchers.IO) {
        runCatching {
            val results = container.catalog.searchCombined(searchQuery(song))
            results.tracks.firstOrNull()
        }.getOrNull()
    }

    fun playOne(song: RadioSong) {
        if (resolving != null) return
        resolving = song.title
        scope.launch {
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
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SonoraPill("الكل", selected = filter == null) { filter = null }
            stations.forEach { st ->
                SonoraPill(st.name, selected = filter == st.name) { filter = st.name }
            }
        }

        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(shown, key = { idx, song -> "${song.station}|${song.artist}|${song.title}|$idx" }) { idx, song ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { playOne(song) }
                        .padding(horizontal = 20.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${idx + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = sonoraPalette.textSecondary,
                        modifier = Modifier.padding(end = 12.dp),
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
                    if (resolving == song.title) {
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

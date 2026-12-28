package com.anir.sonora.feature.explore

import com.anir.sonora.designsystem.LocalDockPadding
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.anir.sonora.core.model.ArtistSummary
import com.anir.sonora.core.model.CatalogEntry
import com.anir.sonora.core.model.Track
import com.anir.sonora.core.network.MusicCatalog
import com.anir.sonora.core.network.PlaylistImporter
import com.anir.sonora.designsystem.ArtistBubble
import com.anir.sonora.designsystem.ArtworkImage
import com.anir.sonora.designsystem.CollectionCard
import com.anir.sonora.designsystem.CollectionListRow
import com.anir.sonora.designsystem.ConfirmPrompt
import com.anir.sonora.designsystem.ConfirmationDialog
import com.anir.sonora.designsystem.EmptyMessage
import com.anir.sonora.designsystem.ErrorPanel
import com.anir.sonora.designsystem.LoadingIndicator
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.SectionHeading
import com.anir.sonora.designsystem.SonoraHeader
import com.anir.sonora.designsystem.SonoraIcons
import com.anir.sonora.designsystem.SonoraPill
import com.anir.sonora.designsystem.TrackRow
import com.anir.sonora.designsystem.glassCard
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.navigation.Destination
import com.anir.sonora.navigation.LocalRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ExploreFilter(val label: String, val filterKey: String?) {
    All("All", null),
    Songs("Songs", MusicCatalog.FILTER_SONGS),
    Artists("Artists", MusicCatalog.FILTER_ARTISTS),
    Albums("Albums", MusicCatalog.FILTER_ALBUMS),
    Playlists("Playlists", MusicCatalog.FILTER_PLAYLISTS),
    Videos("Videos", MusicCatalog.FILTER_VIDEOS),
}

class ExploreViewModel : ViewModel() {
    var query by mutableStateOf("")
        private set
    var filter by mutableStateOf(ExploreFilter.All)
        private set
    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set
    var combined by mutableStateOf<MusicCatalog.CombinedResults?>(null)
        private set
    var entries by mutableStateOf<List<CatalogEntry>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var showResults by mutableStateOf(false)
        private set

    private var paged: MusicCatalog.PagedSearch? = null
    private var suggestJob: Job? = null
    private var searchJob: Job? = null

    fun updateQuery(input: String) {
        query = input
        showResults = false
        suggestJob?.cancel()
        if (input.isBlank()) {
            suggestions = emptyList()
            return
        }
        suggestJob = viewModelScope.launch {
            delay(250)
            suggestions = withContext(Dispatchers.IO) {
                runCatching { MusicCatalog.autocomplete(input) }.getOrDefault(emptyList())
            }
        }
    }

    fun execute(text: String = query, record: Boolean = true, onRecord: (String) -> Unit = {}) {
        if (text.isBlank()) return
        query = text
        showResults = true
        if (record) onRecord(text)
        suggestJob?.cancel()
        suggestions = emptyList()
        combined = null
        entries = emptyList()
        error = null
        paged = null
        searchJob?.cancel()
        val selected = filter
        searchJob = viewModelScope.launch {
            loading = true
            try {
                if (selected.filterKey == null) {
                    val result = MusicCatalog.searchCombined(text)
                    combined = result
                    if (result.tracks.isEmpty() && result.artists.isEmpty() && result.albums.isEmpty()) {
                        error = "No matches found. Check your connection and try again."
                    }
                } else {
                    val searcher = withContext(Dispatchers.IO) { MusicCatalog.PagedSearch(text, selected.filterKey) }
                    paged = searcher
                    entries = withContext(Dispatchers.IO) { searcher.next() }.distinctBy(::entryKey)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Search failed"
            } finally {
                if (isActive) loading = false
            }
        }
    }

    fun fetchNextPage() {
        val searcher = paged ?: return
        if (loading || !searcher.hasMore) return
        searchJob = viewModelScope.launch {
            loading = true
            try {
                val more = withContext(Dispatchers.IO) { searcher.next() }
                val seen = entries.map(::entryKey).toSet()
                entries = entries + more.filter { entryKey(it) !in seen }.distinctBy(::entryKey)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                if (isActive) loading = false
            }
        }
    }

    fun chooseFilter(next: ExploreFilter) {
        if (next == filter) return
        filter = next
        if (showResults) execute(record = false)
    }

    fun clear() {
        updateQuery("")
        combined = null
        entries = emptyList()
    }
}

private fun entryKey(entry: CatalogEntry): String = when (entry) {
    is CatalogEntry.TrackEntry -> "t-${entry.track.id}"
    is CatalogEntry.ArtistEntry -> "a-${entry.artist.url}"
    is CatalogEntry.CollectionEntry -> "c-${entry.collection.url}"
}

@Composable
fun ExploreScreen(vm: ExploreViewModel) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val router = LocalRouter.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hideKb = { keyboard?.hide(); focus.clearFocus() }
    var resolvingLink by remember { mutableStateOf(false) }

    // A pasted YouTube / YouTube Music video link skips search entirely: resolve it straight to
    // its audio-only track and jump into playback, instead of running it as a text query.
    // A Spotify track/album/playlist link or a YouTube Music playlist link is matched to its
    // equivalent audio on YouTube Music and played the same way.
    fun submit(text: String) {
        if (text.isBlank()) return
        hideKb()
        val videoId = MusicCatalog.extractVideoId(text)
        val looksLikePlaylistLink = videoId == null &&
            (PlaylistImporter.isSpotifyUrl(text) || (text.contains("list=") && (text.contains("youtube.com") || text.contains("youtu.be"))))
        if (videoId == null && !looksLikePlaylistLink) {
            vm.execute(text, onRecord = container.vault::recordSearch)
            return
        }
        container.vault.recordSearch(text)
        scope.launch {
            resolvingLink = true
            val tracks = withContext(Dispatchers.IO) {
                try {
                    if (videoId != null) {
                        listOfNotNull(MusicCatalog.trackFromStreamInfo(MusicCatalog.fetchStreamInfo(videoId)))
                    } else {
                        val source = container.importer.loadFromUrl(text)
                        source.prematched ?: container.importer.matchAll(source.items) { _, _ -> }.mapNotNull { it.track }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
            }
            resolvingLink = false
            when {
                tracks.isEmpty() -> Toast.makeText(context, "مش قادر أفتح الرابط ده", Toast.LENGTH_SHORT).show()
                tracks.size == 1 -> {
                    vm.clear()
                    engine.startRadio(tracks.first())
                }
                else -> {
                    vm.clear()
                    engine.playTracks(tracks)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 12.dp)) {
            Text("المكتبة", style = MaterialTheme.typography.labelSmall, color = sonoraPalette.accentText)
            Text("البحث", style = MaterialTheme.typography.displaySmall)
        }

        TextField(
            value = vm.query,
            onValueChange = vm::updateQuery,
            placeholder = { Text("أغنية، فنان، ألبوم، أو مود…") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (vm.query.isNotEmpty()) {
                    IconButton(onClick = vm::clear) { Icon(Icons.Default.Clear, "Clear") }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = sonoraPalette.raised,
                unfocusedContainerColor = sonoraPalette.surface,
                focusedTextColor = sonoraPalette.textPrimary,
                unfocusedTextColor = sonoraPalette.textPrimary,
                focusedPlaceholderColor = sonoraPalette.textSecondary,
                unfocusedPlaceholderColor = sonoraPalette.textSecondary,
                focusedLeadingIconColor = sonoraPalette.accentText,
                unfocusedLeadingIconColor = sonoraPalette.textSecondary,
                cursorColor = sonoraPalette.accentText,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit(vm.query) }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        )

        when {
            resolvingLink -> LoadingIndicator()
            !vm.showResults && vm.suggestions.isNotEmpty() -> {
                LazyColumn(contentPadding = PaddingValues(bottom = LocalDockPadding.current)) {
                    items(vm.suggestions) { suggestion ->
                        Row(
                            Modifier.fillMaxWidth().clickable { submit(suggestion) }.padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Search, null, tint = sonoraPalette.textSecondary, modifier = Modifier.size(18.dp))
                            Text(suggestion, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 14.dp))
                        }
                    }
                }
            }
            !vm.showResults -> ExploreLanding(onSearch = ::submit)
            else -> {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ExploreFilter.entries.forEach { f ->
                        SonoraPill(f.label, selected = vm.filter == f) { vm.chooseFilter(f) }
                    }
                }
                ExploreResultsList(vm)
            }
        }
    }
}

@Composable
private fun ExploreLanding(onSearch: (String) -> Unit) {
    val container = LocalContainer.current
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf<ConfirmPrompt?>(null) }
    ConfirmationDialog(confirmClear) { confirmClear = null }

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp + LocalDockPadding.current)) {
        if (snapshot.searchHistory.isNotEmpty()) {
            item {
                SectionHeading("بحث حديث", actionLabel = "مسح") {
                    confirmClear = ConfirmPrompt("أمسح سجل البحث؟", "يشيل كل عمليات البحث المحفوظة من الجهاز.", "مسح") {
                        container.vault.clearSearchHistory()
                    }
                }
            }
            items(snapshot.searchHistory, key = { "hist-$it" }) { item ->
                Row(
                    Modifier.fillMaxWidth().clickable { onSearch(item) }.padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(SonoraIcons.History, null, tint = sonoraPalette.textSecondary, modifier = Modifier.size(18.dp))
                    Text(item, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 14.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { container.vault.removeSearch(item) }) {
                        Icon(Icons.Default.Close, "Remove", tint = sonoraPalette.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreResultsList(vm: ExploreViewModel) {
    val listState = rememberLazyListState()
    val engine = LocalEngine.current
    val router = LocalRouter.current

    LaunchedEffect(listState, vm.filter, vm.query) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (vm.filter != ExploreFilter.All && last >= vm.entries.size - 5) vm.fetchNextPage() }
    }

    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 24.dp + LocalDockPadding.current)) {
        val combined = vm.combined
        when {
            vm.error != null && combined == null && vm.entries.isEmpty() ->
                item { ErrorPanel(vm.error.orEmpty()) { vm.execute(record = false) } }
            vm.filter == ExploreFilter.All && combined != null ->
                combinedResultsSections(combined, vm.query, onSeeAll = vm::chooseFilter)
            else -> {
                items(vm.entries, key = ::entryKey) { entry ->
                    when (entry) {
                        is CatalogEntry.TrackEntry -> TrackRow(entry.track, onClick = { engine.startRadio(entry.track) })
                        is CatalogEntry.ArtistEntry -> CollectionListRow(
                            title = entry.artist.name,
                            subtitle = "فنان",
                            artworkUrl = entry.artist.artworkUrl,
                            circular = true,
                            placeholder = Icons.Default.Person,
                            showChevron = true,
                        ) { router.push(Destination.Artist(entry.artist)) }
                        is CatalogEntry.CollectionEntry -> CollectionListRow(
                            title = entry.collection.title,
                            subtitle = listOf(if (entry.collection.isAlbum) "ألبوم" else "قائمة تشغيل", entry.collection.subtitle)
                                .filter { it.isNotBlank() }.joinToString(" • "),
                            artworkUrl = entry.collection.artworkUrl,
                            showChevron = true,
                        ) { router.push(Destination.Collection(entry.collection)) }
                    }
                }
                if (!vm.loading && vm.entries.isEmpty() && vm.error == null) item { EmptyMessage("مفيش نتايج") }
            }
        }
        if (vm.loading) item { LoadingIndicator() }
    }
}

fun LazyListScope.combinedResultsSections(
    results: MusicCatalog.CombinedResults,
    query: String,
    onSeeAll: ((ExploreFilter) -> Unit)?,
) {
    val topArtist = results.artists.firstOrNull()?.takeIf { it.name.equals(query.trim(), ignoreCase = true) }
    val topTrack = results.tracks.firstOrNull()
    val seeAll = if (onSeeAll != null) "See all" else null

    if (topArtist != null || topTrack != null) {
        item { SectionHeading("أقرب نتيجة") }
        item { TopMatchCard(topArtist, if (topArtist == null) topTrack else null) }
    }
    if (results.tracks.isNotEmpty()) {
        item { SectionHeading("أغاني", seeAll) { onSeeAll?.invoke(ExploreFilter.Songs) } }
        items(results.tracks.take(5), key = { "ct-${it.id}" }) { track ->
            val engine = LocalEngine.current
            TrackRow(track, onClick = { engine.startRadio(track) })
        }
    }
    if (results.artists.isNotEmpty()) {
        item { SectionHeading("فنانون", seeAll) { onSeeAll?.invoke(ExploreFilter.Artists) } }
        item {
            val router = LocalRouter.current
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(results.artists.take(10), key = { it.url }) { a -> ArtistBubble(a) { router.push(Destination.Artist(a)) } }
            }
        }
    }
    if (results.albums.isNotEmpty()) {
        item { SectionHeading("ألبومات", seeAll) { onSeeAll?.invoke(ExploreFilter.Albums) } }
        item {
            val router = LocalRouter.current
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(results.albums.take(10), key = { it.url }) { c -> CollectionCard(c) { router.push(Destination.Collection(c)) } }
            }
        }
    }
    if (results.playlists.isNotEmpty()) {
        item { SectionHeading("قوائم", seeAll) { onSeeAll?.invoke(ExploreFilter.Playlists) } }
        item {
            val router = LocalRouter.current
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(results.playlists.take(10), key = { it.url }) { c -> CollectionCard(c) { router.push(Destination.Collection(c)) } }
            }
        }
    }
}

@Composable
private fun TopMatchCard(artist: ArtistSummary?, track: Track?) {
    val router = LocalRouter.current
    val engine = LocalEngine.current
    val title = artist?.name ?: track?.title ?: return
    val subtitle = if (artist != null) "فنان" else "أغنية • ${track?.artist}"
    val art = artist?.artworkUrl ?: track?.artworkUrl

    Row(
        Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(18.dp), fill = sonoraPalette.raised)
            .clickable {
                if (artist != null) router.push(Destination.Artist(artist)) else track?.let(engine::startRadio)
            }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkImage(art, 68.dp, corner = if (artist != null) 34.dp else 12.dp, placeholder = if (artist != null) Icons.Default.Person else SonoraIcons.MusicNote)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = sonoraPalette.textSecondary)
        }
        Icon(if (artist == null) SonoraIcons.Play else Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = sonoraPalette.accentText)
    }
}

@Composable
fun GenreBrowseScreen(label: String, onBack: () -> Unit) {
    val vm: ExploreViewModel = viewModel(key = "genre-$label")
    LaunchedEffect(label) { if (!vm.showResults) vm.execute("$label songs", record = false) }
    Column(Modifier.fillMaxSize()) {
        SonoraHeader(label, onBack)
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp + LocalDockPadding.current)) {
            val res = vm.combined
            if (res != null) combinedResultsSections(res, "", onSeeAll = null)
            else if (vm.loading) item { LoadingIndicator() }
            vm.error?.let { msg -> if (res == null) item { ErrorPanel(msg) { vm.execute("أغاني $label", record = false) } } }
        }
    }
}

package dev.sonora.player.feature.importer

import dev.sonora.player.designsystem.LocalDockPadding
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.sonora.player.core.network.PlaylistImporter
import dev.sonora.player.designsystem.ActionPillButton
import dev.sonora.player.designsystem.ArtworkImage
import dev.sonora.player.designsystem.LevelMeterBar
import dev.sonora.player.designsystem.LoadingIndicator
import dev.sonora.player.designsystem.LocalContainer
import dev.sonora.player.designsystem.SonoraHeader
import dev.sonora.player.designsystem.ValueBadge
import dev.sonora.player.designsystem.glassCard
import dev.sonora.player.designsystem.sonoraPalette
import dev.sonora.player.navigation.Destination
import dev.sonora.player.navigation.LocalRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ImporterViewModel : ViewModel() {
    sealed interface Phase {
        data object Input : Phase
        data class Processing(val status: String, val done: Int = 0, val total: Int = 0) : Phase
        data object Review : Phase
    }

    var phase by mutableStateOf<Phase>(Phase.Input)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var playlistName by mutableStateOf("")
    val results = mutableStateListOf<PlaylistImporter.MatchResult>()
    val checked = mutableStateListOf<Boolean>()

    fun importUrl(importer: PlaylistImporter, url: String) = execute("Reading playlist link…", importer) {
        importer.loadFromUrl(url)
    }

    fun importFileText(importer: PlaylistImporter, text: String, filename: String) = execute("بيقرا الملف…", importer) {
        importer.loadFromText(text, filename.substringBeforeLast('.').ifBlank { "قائمة مستوردة" })
    }

    private fun execute(
        initialStatus: String,
        importer: PlaylistImporter,
        loader: suspend () -> PlaylistImporter.ImportSource,
    ) {
        error = null
        phase = Phase.Processing(initialStatus)
        viewModelScope.launch {
            try {
                val source = loader()
                playlistName = source.name
                val matched = source.prematched?.let { tracks ->
                    tracks.map { PlaylistImporter.MatchResult(PlaylistImporter.IncomingTrack(it.title, it.artist), it, true) }
                } ?: importer.matchAll(source.items) { done, total ->
                    phase = Phase.Processing("Matching on YouTube Music…", done, total)
                }
                results.clear()
                results += matched
                checked.clear()
                checked += matched.map { it.track != null }
                phase = Phase.Review
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Import failed"
                phase = Phase.Input
            }
        }
    }

    fun reset() {
        phase = Phase.Input
        results.clear()
        checked.clear()
    }
}

@Composable
fun PlaylistImportScreen(onBack: () -> Unit) {
    val vm: ImporterViewModel = viewModel(key = "importer")
    val container = LocalContainer.current
    val router = LocalRouter.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    var urlInput by remember { mutableStateOf("") }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
            }
            if (content == null) Toast.makeText(context, "مش قادر أقرا الملف المختار", Toast.LENGTH_SHORT).show()
            else vm.importFileText(container.importer, content, queryDisplayName(context, uri))
        }
    }

    Column(Modifier.fillMaxSize().padding(bottom = LocalDockPadding.current)) {
        SonoraHeader("Import Playlist", onBack)

        when (val phase = vm.phase) {
            ImporterViewModel.Phase.Input -> Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ImportSectionCard("From a link") {
                    Text("الصق رابط قائمة سبوتيفاي أو يوتيوب ميوزيك عامة.", style = MaterialTheme.typography.bodyMedium, color = sonoraPalette.textSecondary)
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("رابط القائمة") },
                        placeholder = { Text("https://…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionPillButton("لصق", Modifier.weight(1f)) { clipboard.getText()?.text?.let { urlInput = it } }
                        ActionPillButton("Import link", Modifier.weight(1.4f), primary = true, enabled = urlInput.isNotBlank()) {
                            focus.clearFocus()
                            vm.importUrl(container.importer, urlInput.trim())
                        }
                    }
                }
                vm.error?.let { Text(it, color = sonoraPalette.danger, style = MaterialTheme.typography.bodyMedium) }

                ImportSectionCard("From a CSV or text file") {
                    Text("Choose a CSV export (TuneMyMusic, Soundiiz, Exportify) or a plain text list with \"Song - Artist\" per line.", style = MaterialTheme.typography.bodyMedium, color = sonoraPalette.textSecondary)
                    ActionPillButton("Choose file", Modifier.fillMaxWidth()) {
                        filePicker.launch(arrayOf("text/*", "application/csv", "application/octet-stream"))
                    }
                }
            }

            is ImporterViewModel.Phase.Processing -> Column(Modifier.padding(20.dp)) {
                ImportSectionCard(phase.status) {
                    if (phase.total > 0) {
                        LevelMeterBar((phase.done.toFloat() / phase.total).coerceIn(0f, 1f), Modifier.fillMaxWidth())
                        ValueBadge("${phase.done} / ${phase.total}", Modifier.align(Alignment.End))
                    } else {
                        LoadingIndicator()
                    }
                }
            }

            ImporterViewModel.Phase.Review -> {
                val foundCount = vm.results.count { it.track != null }
                val unsureCount = vm.results.count { it.track != null && !it.highConfidence }
                val selectedCount = vm.checked.count { it }
                Column(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
                        item {
                            ImportSectionCard("$foundCount of ${vm.results.size} matched") {
                                OutlinedTextField(
                                    value = vm.playlistName,
                                    onValueChange = { vm.playlistName = it },
                                    label = { Text("اسم القائمة") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (unsureCount > 0) {
                                    Text("$unsureCount marked \"check\" might be a different version.", style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary)
                                }
                            }
                        }
                        itemsIndexed(vm.results) { idx, item ->
                            val track = item.track
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .toggleable(value = vm.checked.getOrElse(idx) { false }, enabled = track != null, role = Role.Checkbox) { vm.checked[idx] = it }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                ArtworkImage(track?.artworkUrl, 44.dp, corner = 10.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        track?.title ?: item.source.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (track == null) sonoraPalette.textSecondary else sonoraPalette.textPrimary,
                                    )
                                    Text(
                                        when {
                                            track == null -> "Not found • ${item.source.artist}"
                                            item.highConfidence -> track.artist
                                            else -> "Check: ${track.artist} (wanted ${item.source.title})"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (track != null && !item.highConfidence) sonoraPalette.accentText else sonoraPalette.textSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Checkbox(
                                    checked = vm.checked.getOrElse(idx) { false },
                                    onCheckedChange = null,
                                    enabled = track != null,
                                    colors = CheckboxDefaults.colors(checkedColor = sonoraPalette.accent, checkmarkColor = sonoraPalette.onAccent),
                                )
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = sonoraPalette.border)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionPillButton("Reset", Modifier.weight(1f)) { vm.reset() }
                        ActionPillButton("Save ($selectedCount)", Modifier.weight(1.5f), primary = true, enabled = selectedCount > 0) {
                            val tracks = vm.results.indices.filter { vm.checked[it] }.mapNotNull { vm.results[it].track }
                            if (tracks.isEmpty()) {
                                Toast.makeText(context, "اختار أغنية واحدة على الأقل", Toast.LENGTH_SHORT).show()
                            } else {
                                val id = container.vault.importPlaylist(vm.playlistName.ifBlank { "Imported playlist" }, tracks)
                                vm.reset()
                                onBack()
                                router.push(Destination.LocalPlaylist(id))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportSectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().glassCard(RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull() ?: "Imported playlist"

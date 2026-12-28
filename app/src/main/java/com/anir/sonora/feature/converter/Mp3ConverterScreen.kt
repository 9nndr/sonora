package com.anir.sonora.feature.converter

import com.anir.sonora.designsystem.LocalDockPadding
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anir.sonora.core.model.MP3_BITRATES_KBPS
import com.anir.sonora.core.storage.Mp3Exporter
import com.anir.sonora.designsystem.ActionPillButton
import com.anir.sonora.designsystem.ChoiceRow
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.SonoraHeader
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.designsystem.rememberMusicWriteAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class SourceInfo(val title: String, val artist: String, val cover: ByteArray?)

private fun readSourceInfo(context: Context, uri: Uri): SourceInfo {
    val fileName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
        ?.substringBeforeLast('.')
        .orEmpty()
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        SourceInfo(
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: fileName,
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
            retriever.embeddedPicture,
        )
    } catch (_: RuntimeException) {
        SourceInfo(fileName, "", null)
    } finally {
        retriever.release()
    }
}

@Composable
fun Mp3ConverterScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exporter = container.mp3Exporter
    val state by exporter.state.collectAsStateWithLifecycle()
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    val withMusicAccess = rememberMusicWriteAccess()

    var source by rememberSaveable { mutableStateOf<Uri?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var artist by rememberSaveable { mutableStateOf("") }
    var cover by remember { mutableStateOf<ByteArray?>(null) }

    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        exporter.reset()
        title = ""
        artist = ""
        cover = null
        source = uri
    }
    // Also runs after the activity is recreated, so embedded art comes back with the saved source.
    LaunchedEffect(source) {
        val uri = source ?: return@LaunchedEffect
        val info = withContext(Dispatchers.IO) { readSourceInfo(context, uri) }
        if (title.isEmpty()) title = info.title
        if (artist.isEmpty()) artist = info.artist
        cover = info.cover
    }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            cover = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
        }
    }
    DisposableEffect(Unit) { onDispose { exporter.reset() } }

    val preview = remember(cover) {
        cover?.let { bytes ->
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inSampleSize = (maxOf(options.outWidth, options.outHeight) / 400).coerceAtLeast(1)
            options.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        }
    }
    val running = state as? Mp3Exporter.State.Running

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = LocalDockPadding.current)) {
        SonoraHeader("MP3 converter", onBack)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ActionPillButton(if (source == null) "Choose audio file" else "Choose another file", primary = source == null) {
                if (running == null) pickAudio.launch(arrayOf("audio/*"))
            }
            if (source != null) {
                preview?.let { Image(it, "Cover", Modifier.size(160.dp)) }
                ActionPillButton("Choose cover", primary = false) { pickCover.launch("image/*") }
                OutlinedTextField(title, { title = it }, label = { Text("اسم الأغنية") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(artist, { artist = it }, label = { Text("فنان") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        if (source != null) {
            ChoiceRow("MP3 bitrate", MP3_BITRATES_KBPS, snapshot.mp3BitrateKbps, { "$it kbps" }, container.vault::setMp3Bitrate)
            Column(
                Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (running != null) {
                    LinearProgressIndicator(progress = { running.progress }, modifier = Modifier.fillMaxWidth(), color = sonoraPalette.accent)
                    ActionPillButton("Cancel", primary = false) { exporter.cancel() }
                } else {
                    ActionPillButton("Convert to MP3", primary = true) {
                        val input = source ?: return@ActionPillButton
                        withMusicAccess { exporter.start(input, title.trim(), artist.trim(), cover, snapshot.mp3BitrateKbps) }
                    }
                }
                when (val result = state) {
                    is Mp3Exporter.State.Done -> Text("اتحفظ: Music/Sonora/${result.fileName}", style = MaterialTheme.typography.bodyMedium)
                    is Mp3Exporter.State.Failed -> Text(result.reason, color = sonoraPalette.danger)
                    else -> Unit
                }
            }
        }
    }
}

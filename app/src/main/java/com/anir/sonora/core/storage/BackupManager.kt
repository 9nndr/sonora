package dev.sonora.player.core.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import dev.sonora.player.core.model.VaultSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

@Serializable
data class SonoraBackupEnvelope(
    val app: String = "Sonora",
    val formatVersion: Int = 1,
    val exportedAt: Long = 0L,
    val vault: VaultSnapshot = VaultSnapshot(),
)

object SonoraBackupCodec {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun encode(snapshot: VaultSnapshot, nowMs: Long = System.currentTimeMillis()): String =
        json.encodeToString(
            SonoraBackupEnvelope.serializer(),
            SonoraBackupEnvelope(
                exportedAt = nowMs,
                vault = snapshot.copy(downloads = emptyList(), pendingDownloads = emptyList(), musicDownloads = emptyMap()),
            ),
        )

    fun decode(rawJson: String): VaultSnapshot {
        val envelope = runCatching { json.decodeFromString(SonoraBackupEnvelope.serializer(), rawJson) }
            .getOrElse { throw IOException("Not a valid Sonora backup file") }
        if (envelope.app != "Sonora") throw IOException("Not a valid Sonora backup file")
        return envelope.vault
    }
}

fun mergeVaults(existing: VaultSnapshot, incoming: VaultSnapshot): VaultSnapshot {
    fun <T, K> mergeDistinct(first: List<T>, second: List<T>, key: (T) -> K) = (first + second).distinctBy(key)
    val mergedPlaylists = (existing.playlists + incoming.playlists)
        .groupBy { it.id }
        .map { (_, versions) ->
            versions.maxBy { it.updatedAt }.copy(
                playCount = versions.maxOf { it.playCount },
                lastPlayedAt = versions.maxOf { it.lastPlayedAt },
            )
        }
    return existing.copy(
        liked = mergeDistinct(existing.liked, incoming.liked) { it.id },
        playlists = mergedPlaylists,
        savedCollections = mergeDistinct(existing.savedCollections, incoming.savedCollections) { it.url },
        followedArtists = mergeDistinct(existing.followedArtists, incoming.followedArtists) { it.url },
        recentTracks = mergeDistinct(existing.recentTracks, incoming.recentTracks) { it.id }.take(100),
        searchHistory = mergeDistinct(existing.searchHistory, incoming.searchHistory) { it.lowercase() }.take(15),
        autoplay = incoming.autoplay,
        dataSaver = incoming.dataSaver,
        autoBackup = incoming.autoBackup,
        blockAiGeneratedSongs = incoming.blockAiGeneratedSongs,
        equalizer = incoming.equalizer,
        streamQuality = incoming.streamQuality,
        downloadQuality = incoming.downloadQuality,
        mp3BitrateKbps = incoming.mp3BitrateKbps,
        downloadTarget = incoming.downloadTarget,
    )
}

@OptIn(FlowPreview::class)
class BackupManager(private val context: Context, private val vault: LibraryVault) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val markerFile = File(context.filesDir, "backup_doc_uri.txt")

    private val _lastSavedAt = MutableStateFlow(0L)
    val lastSavedAt: StateFlow<Long> = _lastSavedAt

    val autoBackupSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    init {
        scope.launch {
            vault.snapshot.drop(1).debounce(3_000L).collect { snap ->
                if (autoBackupSupported && snap.autoBackup && !snap.isEmpty()) {
                    runCatching { writeAutoBackup(SonoraBackupCodec.encode(snap)) }
                        .onSuccess { _lastSavedAt.value = System.currentTimeMillis() }
                }
            }
        }
    }

    fun exportToUri(uri: Uri) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
            stream.write(SonoraBackupCodec.encode(vault.snapshot.value).toByteArray())
        } ?: throw IOException("Couldn't open destination file")
    }

    fun restoreFromUri(uri: Uri): Int {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            ?: throw IOException("Couldn't read backup file")
        val incoming = SonoraBackupCodec.decode(text)
        vault.mergeFromBackup(incoming)
        return incoming.playlists.size
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeAutoBackup(payload: String) {
        val resolver = context.contentResolver
        val existing = runCatching { Uri.parse(markerFile.readText()) }.getOrNull()
        if (existing != null) {
            val updated = runCatching {
                resolver.openOutputStream(existing, "wt")?.use { it.write(payload.toByteArray()) } != null
            }.getOrDefault(false)
            if (updated) return
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "sonora-backup.json")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Sonora")
        }
        val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Unable to create backup in Downloads/Sonora")
        resolver.openOutputStream(target, "wt")?.use { it.write(payload.toByteArray()) }
            ?: throw IOException("Unable to write auto backup")
        markerFile.writeText(target.toString())
    }
}

package dev.sonora.player.core.storage

import dev.sonora.player.core.model.VaultSnapshot
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

sealed interface VaultLoadState {
    data object FirstRun : VaultLoadState
    data class Ready(val snapshot: VaultSnapshot, val recoveredFromBackup: Boolean) : VaultLoadState
    data class Corrupted(val quarantinedFile: File?, val reason: String) : VaultLoadState
}

/** Durable JSON persistence with temp-file fsync, atomic rename, backup fallback, and corruption quarantine. */
class VaultStore(private val directory: File) {
    private val primary = File(directory, "sonora_vault.json")
    private val fallback = File(directory, "sonora_vault.json.bak")
    private val json = Json { ignoreUnknownKeys = true }

    fun read(): VaultLoadState {
        if (!primary.exists()) {
            return parseFile(fallback)?.let { VaultLoadState.Ready(it, recoveredFromBackup = true) }
                ?: VaultLoadState.FirstRun
        }
        val main = parseFile(primary)
        if (main != null) {
            runCatching { primary.copyTo(fallback, overwrite = true) }
            return VaultLoadState.Ready(main, recoveredFromBackup = false)
        }
        val quarantine = runCatching {
            File(directory, "sonora_vault.corrupt-${System.currentTimeMillis()}").also { primary.copyTo(it) }
        }.getOrNull()
        val backup = parseFile(fallback)
        return if (backup != null) VaultLoadState.Ready(backup, recoveredFromBackup = true)
        else VaultLoadState.Corrupted(quarantine, "sonora_vault.json could not be parsed")
    }

    fun write(snapshot: VaultSnapshot) {
        val temp = File(directory, "sonora_vault.tmp")
        FileOutputStream(temp).use { out ->
            out.write(json.encodeToString(VaultSnapshot.serializer(), snapshot).toByteArray())
            out.fd.sync()
        }
        if (!temp.renameTo(primary)) {
            primary.delete()
            if (!temp.renameTo(primary)) throw IOException("Unable to commit sonora_vault.json")
        }
    }

    private fun parseFile(file: File): VaultSnapshot? = runCatching {
        if (!file.exists()) return null
        migrate(json.decodeFromString<VaultSnapshot>(file.readText()))
    }.getOrNull()

    private fun migrate(data: VaultSnapshot): VaultSnapshot =
        if (data.schemaVersion < VaultSnapshot.CURRENT_SCHEMA) {
            data.copy(schemaVersion = VaultSnapshot.CURRENT_SCHEMA)
        } else {
            data
        }
}

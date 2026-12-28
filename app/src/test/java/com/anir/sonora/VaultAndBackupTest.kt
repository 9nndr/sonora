package com.anir.sonora

import com.anir.sonora.core.model.Track
import com.anir.sonora.core.model.UserPlaylist
import com.anir.sonora.core.model.VaultSnapshot
import com.anir.sonora.core.storage.SonoraBackupCodec
import com.anir.sonora.core.storage.VaultLoadState
import com.anir.sonora.core.storage.VaultStore
import com.anir.sonora.core.storage.mergeVaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VaultAndBackupTest {
    @Test
    fun storeWritesAtomicallyAndRecoversFromBackup() {
        val dir = Files.createTempDirectory("sonora-vault").toFile()
        try {
            val store = VaultStore(dir)
            val snap = VaultSnapshot(liked = listOf(Track("abcdefghijk", "Test", "Artist", 200)))
            store.write(snap)

            val loaded = store.read()
            assertTrue(loaded is VaultLoadState.Ready)
            assertEquals(1, (loaded as VaultLoadState.Ready).snapshot.liked.size)

            // Corrupt primary file; store should quarantine and recover from .bak
            File(dir, "sonora_vault.json").writeText("{corrupted")
            val recovered = store.read()
            assertTrue(recovered is VaultLoadState.Ready && recovered.recoveredFromBackup)
            assertEquals("abcdefghijk", (recovered as VaultLoadState.Ready).snapshot.liked.first().id)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun backupCodecAndMergePreserveBothSides() {
        val existing = VaultSnapshot(
            liked = listOf(Track("11111111111", "One", "A")),
            playlists = listOf(UserPlaylist("p1", "Mix", listOf(Track("11111111111", "One", "A")), updatedAt = 10, playCount = 3)),
        )
        val incoming = VaultSnapshot(
            liked = listOf(Track("22222222222", "Two", "B")),
            playlists = listOf(UserPlaylist("p1", "Mix Updated", listOf(Track("22222222222", "Two", "B")), updatedAt = 20, playCount = 1)),
            downloads = listOf(Track("33333333333", "Offline", "C")),
        )
        val encoded = SonoraBackupCodec.encode(incoming, nowMs = 100L)
        val decoded = SonoraBackupCodec.decode(encoded)
        assertTrue(decoded.downloads.isEmpty())

        val merged = mergeVaults(existing, decoded)
        assertEquals(2, merged.liked.size)
        assertEquals("Mix Updated", merged.playlists.first().name)
        assertEquals(3, merged.playlists.first().playCount)
    }
}

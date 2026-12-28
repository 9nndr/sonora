package com.anir.sonora

import com.anir.sonora.core.network.PlaylistImporter
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistImportTest {
    @Test
    fun parsesCsvAndPlainTextPlaylists() {
        val importer = PlaylistImporter(OkHttpClient())
        val csv = """
            Track Name,Artist Name
            "Hello, World","Artist, A"
            Midnight City,M83
        """.trimIndent()
        val parsed = importer.loadFromText(csv, "Test")
        assertEquals(2, parsed.items.size)
        assertEquals("Hello, World", parsed.items[0].title)
        assertEquals("Artist, A", parsed.items[0].artist)

        val plain = importer.loadFromText("Song One - Artist One\nSong Two by Artist Two", "Plain")
        assertEquals("Song One", plain.items[0].title)
        assertEquals("Artist Two", plain.items[1].artist)
    }

    @Test
    fun matchesTitlesIgnoringSuffixes() {
        assertTrue(PlaylistImporter.titlesMatch("Midnight City (Remix)", "midnight city"))
    }
}

package com.anir.sonora

import com.anir.sonora.core.common.LruMemoryCache
import com.anir.sonora.core.common.formatCompactCount
import com.anir.sonora.core.common.formatTimecode
import com.anir.sonora.core.common.formatTotalDuration
import com.anir.sonora.core.common.isValidTrackId
import com.anir.sonora.core.common.sizedArtworkUrl
import com.anir.sonora.core.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormattersAndCacheTest {
    @Test
    fun validatesYouTubeVideoIds() {
        assertTrue(isValidTrackId("dQw4w9WgXcQ"))
        assertTrue(isValidTrackId("abc_DEF-123"))
        assertFalse(isValidTrackId("short"))
        assertFalse(isValidTrackId("too_long_id_12345"))
        assertFalse(isValidTrackId("bad/chars!!"))
        assertFalse(isValidTrackId(null))
    }

    @Test
    fun formatsDurationsAndCounts() {
        assertEquals("0:00", formatTimecode(0))
        assertEquals("3:05", formatTimecode(185))
        assertEquals("1:01:02", formatTimecode(3662))
        assertEquals("", formatTimecode(-1))
        assertEquals("1.5K", formatCompactCount(1500))
        assertEquals("2M", formatCompactCount(2_000_000))
        assertEquals("5 min", formatTotalDuration(listOf(Track("1", "A", "B", 180), Track("2", "C", "D", 120))))
    }

    @Test
    fun resizesArtworkUrls() {
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj",
            sizedArtworkUrl("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj", 120),
        )
        assertEquals(
            "https://i.ytimg.com/vi/abc/mqdefault.jpg",
            sizedArtworkUrl("https://i.ytimg.com/vi/abc/hqdefault.jpg", 120),
        )
    }

    @Test
    fun lruCacheEvictsOldest() {
        val cache = LruMemoryCache<String, Int>(2)
        cache["a"] = 1
        cache["b"] = 2
        cache["a"] // refresh "a"
        cache["c"] = 3
        assertEquals(1, cache["a"])
        assertNull(cache["b"])
        assertEquals(3, cache["c"])
    }
}

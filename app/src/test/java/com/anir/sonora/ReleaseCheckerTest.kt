package com.anir.sonora

import com.anir.sonora.core.network.ReleaseChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseCheckerTest {
    @Test
    fun evaluatesNewerAndCurrentBuilds() {
        val newer = ReleaseChecker.evaluate("""{"tag_name":"build-12","html_url":"https://example.com/r12"}""", 10, "https://fallback")
        assertTrue(newer.hasUpdate)
        assertEquals("build-12", newer.latestTag)
        assertEquals("https://example.com/r12", newer.releaseUrl)

        val same = ReleaseChecker.evaluate("""{"tag_name":"build-10"}""", 10, "https://fallback")
        assertFalse(same.hasUpdate)
        assertEquals("https://fallback", same.releaseUrl)
    }
}

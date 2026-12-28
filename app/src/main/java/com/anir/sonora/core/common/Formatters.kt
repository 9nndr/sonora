package com.anir.sonora.core.common

import com.anir.sonora.core.model.Track

private val YOUTUBE_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
private val SIZE_WH_REGEX = Regex("""=w\d+-h\d+[^/]*$""")
private val SIZE_S_REGEX = Regex("""=s\d+[^/]*$""")

fun isValidTrackId(id: String?): Boolean = id != null && YOUTUBE_VIDEO_ID.matches(id)

fun formatTimecode(seconds: Long): String {
    if (seconds < 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatCompactCount(n: Long): String = when {
    n < 0 -> ""
    n >= 1_000_000_000 -> "%.1fB".format(n / 1e9).replace(".0B", "B")
    n >= 1_000_000 -> "%.1fM".format(n / 1e6).replace(".0M", "M")
    n >= 1_000 -> "%.1fK".format(n / 1e3).replace(".0K", "K")
    else -> n.toString()
}

fun formatTotalDuration(tracks: List<Track>): String {
    val total = tracks.sumOf { it.durationSec.coerceAtLeast(0) }
    if (total <= 0) return ""
    val h = total / 3600
    val m = (total % 3600) / 60
    return if (h > 0) "$h hr $m min" else "$m min"
}

fun trackCountLabel(count: Int): String = if (count == 1) "1 track" else "$count tracks"

/** Downscales YouTube / googleusercontent artwork URLs to match the rendered view size. */
fun sizedArtworkUrl(url: String?, targetPx: Int): String? {
    if (url == null) return null
    val clamped = targetPx.coerceIn(60, 1080)
    return when {
        SIZE_WH_REGEX.containsMatchIn(url) -> url.replace(SIZE_WH_REGEX, "=w$clamped-h$clamped-l90-rj")
        SIZE_S_REGEX.containsMatchIn(url) -> url.replace(SIZE_S_REGEX, "=s$clamped")
        clamped <= 200 && url.contains("i.ytimg.com") && url.contains("/hqdefault") ->
            url.replace("/hqdefault", "/mqdefault")
        else -> url
    }
}

private val YTIMG_VIDEO_REGEX = Regex("""^https?://i\d*\.ytimg\.com/vi(?:_webp)?/([^/?]+)/""")

/**
 * URLs to try in order, sharpest first. Large YouTube video covers ask for the HD thumbnails,
 * which not every video has, so the original URL stays last as the fallback.
 */
fun artworkCandidates(url: String?, targetPx: Int): List<String> {
    val sized = sizedArtworkUrl(url, targetPx) ?: return emptyList()
    val videoId = YTIMG_VIDEO_REGEX.find(sized)?.groupValues?.get(1)
    if (videoId == null || targetPx <= 360) return listOf(sized)
    val base = "https://i.ytimg.com/vi/$videoId"
    return listOf("$base/maxresdefault.jpg", "$base/hq720.jpg", sized).distinct()
}

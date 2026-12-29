package com.anir.sonora.core.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * YouTube's own API, called the way Music Lite calls it.
 *
 * NewPipeExtractor answered Sonora's search with an HTML page and its player with a 403, while the
 * same phone and network stream fine through Music Lite. The difference is the client identity:
 * each request carries a real client (WEB_REMIX for search, the visionOS and Android VR clients for
 * the player), that client's own version and user agent, and the minted visitor id. Nothing here
 * adds headers on top of the extractor - search and stream resolution stop going through it.
 */
object InnerTubeApi {

    private const val MUSIC_API = "https://music.youtube.com/youtubei/v1"
    private const val MUSIC_ORIGIN = "https://music.youtube.com"
    private const val MUSIC_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    /**
     * The player lives on the main site, not on the music site.
     *
     * Music Lite learned this the hard way: music.youtube.com answers these clients with
     * SABR-only responses, which carry no direct audio URL at all, while www.youtube.com serves
     * them plain adaptive URLs a plain HTTP player can fetch. Same clients, same body.
     */
    private const val PLAYER_API = "https://www.youtube.com/youtubei/v1/player"
    private const val YOUTUBE_ORIGIN = "https://www.youtube.com"

    /** A playable audio URL, with the identity it was minted for. */
    data class AudioLink(
        val url: String,
        val headers: Map<String, String>,
        val kbps: Int,
        val isOpus: Boolean,
        val isM4a: Boolean,
        val itag: Int,
        val expiresInSec: Long,
        /** The InnerTube client that minted this URL: `VISIONOS`, `ANDROID_VR`, ... */
        val client: String,
    )

    /** One search result. */
    data class Hit(
        val id: String,
        val title: String,
        val artist: String,
        val durationSec: Int,
        val artworkUrl: String?,
    )

    private data class Client(
        val name: String,
        val id: String,
        val version: String,
        val userAgent: String,
        val osName: String? = null,
        val osVersion: String? = null,
        val sdk: String? = null,
        val make: String? = null,
        val model: String? = null,
        val build: String? = null,
        val packageName: String? = null,
        /**
         * The user agent a `googlevideo` request made for this client's URL must carry. Music Lite's
         * request policy maps every ANDROID_VR URL to the 1.61.48 agent whichever build minted it.
         */
        val mediaUserAgent: String? = null,
    )

    private val webRemix get() = Client(
        name = "WEB_REMIX",
        id = "67",
        version = InnerTubeSession.liveClientVersion(),
        userAgent = InnerTubeSession.USER_AGENT,
    )

    /**
     * The player ladder, in Music Lite's order.
     *
     * VISIONOS leads because it is the one client YouTube still serves direct adaptive audio URLs
     * to without a PO Token and without an `n` parameter: no attestation, no player-script
     * transform, so a plain HTTP player can use the URL as it comes. The Android VR builds follow,
     * then the two app clients YouTube has been serving unattested the longest.
     *
     * The web clients are deliberately absent: they only stream over SABR sessions, which this
     * player cannot open, and their URLs need a BotGuard token that only a WebView can mint.
     */
    private val playerLadder: List<Client>
        get() = listOf(
            Client(
                name = "VISIONOS", id = "101", version = "1.02",
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
                    "(KHTML, like Gecko) Version/26.0 Safari/605.1.15",
                osName = "visionOS", osVersion = "26.5.23O471",
                make = "Apple", model = "RealityDevice17,1",
            ),
            Client(
                name = "ANDROID_VR", id = "28", version = "1.65.10",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 " +
                    "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                osName = "Android", osVersion = "12L", sdk = "32",
                make = "Oculus", model = "Quest 3", build = "SQ3A.220605.009.A1",
                packageName = "com.google.android.apps.youtube.vr.oculus",
                mediaUserAgent = VR_STREAM_USER_AGENT,
            ),
            Client(
                name = "ANDROID_VR", id = "28", version = "1.61.48",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 " +
                    "(Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)",
                osName = "Android", osVersion = "12", sdk = "32",
                make = "Oculus", model = "Quest 3", build = "SQ3A.220605.009.A1",
                packageName = "com.google.android.apps.youtube.vr.oculus",
                mediaUserAgent = VR_STREAM_USER_AGENT,
            ),
            Client(
                name = "IOS", id = "5", version = "21.03.1",
                userAgent = "com.google.ios.youtube/21.03.1 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)",
                osName = "iPhone", osVersion = "18.2.22C152", sdk = null,
                make = "Apple", model = "iPhone16,2", build = "22C152",
                packageName = "com.google.ios.youtube",
            ),
            Client(
                name = "ANDROID", id = "3", version = "21.03.38",
                userAgent = "com.google.android.youtube/21.03.38 (Linux; U; Android 14) gzip",
                osName = "Android", osVersion = "14", sdk = "34",
                packageName = "com.google.android.youtube",
            ),
        )

    // ---------------------------------------------------------------- search

    /** Songs for a query, or an empty list when YouTube answers with something unusable. */
    fun searchSongs(query: String, limit: Int = 25): List<Hit> {
        val client = webRemix
        val body = JSONObject()
            .put("context", context(client, "ar", "EG"))
            .put("query", query)
            .toString()
        val text = post("$MUSIC_API/search?key=$MUSIC_KEY&prettyPrint=false", body, client)
            ?: return emptyList()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val hits = ArrayList<Hit>()
        collectRenderers(root) { renderer ->
            if (hits.size < limit) renderer.toHit()?.let { hits.add(it) }
        }
        return hits.distinctBy { it.id }
    }

    private fun collectRenderers(node: Any?, visit: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                if (node.has("musicResponsiveListItemRenderer")) {
                    node.optJSONObject("musicResponsiveListItemRenderer")?.let(visit)
                }
                val keys = node.keys()
                while (keys.hasNext()) collectRenderers(node.opt(keys.next()), visit)
            }
            is JSONArray -> for (i in 0 until node.length()) collectRenderers(node.opt(i), visit)
        }
    }

    private fun JSONObject.toHit(): Hit? {
        val id = firstString(this, "videoId") ?: return null
        val columns = optJSONArray("flexColumns") ?: return null
        val texts = ArrayList<String>()
        for (i in 0 until columns.length()) {
            val runs = columns.optJSONObject(i)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.optJSONArray("runs") ?: continue
            val first = runs.optJSONObject(0)?.optString("text").orEmpty()
            if (first.isNotBlank()) texts.add(first)
        }
        // The duration sits in a fixed column, not a flex one.
        val fixed = optJSONArray("fixedColumns")
        if (fixed != null) {
            for (i in 0 until fixed.length()) {
                val runs = fixed.optJSONObject(i)
                    ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
                    ?.optJSONObject("text")
                    ?.optJSONArray("runs") ?: continue
                val text = runs.optJSONObject(0)?.optString("text").orEmpty()
                if (text.isNotBlank()) texts.add(text)
            }
        }
        val title = texts.firstOrNull() ?: return null
        val artist = texts.getOrNull(1).orEmpty()
        val durationText = texts.drop(2).firstOrNull { DURATION.matches(it) }
            ?: firstString(this, "lengthText") ?: ""
        return Hit(
            id = id,
            title = title,
            artist = artist,
            durationSec = parseDuration(durationText),
            artworkUrl = lastThumbnail(this),
        )
    }

    private fun lastThumbnail(node: Any?): String? {
        var found: String? = null
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key == "thumbnails") {
                        val arr = node.optJSONArray(key)
                        if (arr != null && arr.length() > 0) {
                            val url = arr.optJSONObject(arr.length() - 1)?.optString("url").orEmpty()
                            if (url.startsWith("http")) found = url
                        }
                    } else {
                        found = found ?: lastThumbnail(node.opt(key))
                    }
                }
            }
            is JSONArray -> for (i in 0 until node.length()) found = found ?: lastThumbnail(node.opt(i))
        }
        return found
    }

    private fun firstString(node: Any?, key: String): String? {
        when (node) {
            is JSONObject -> {
                node.optString(key).takeIf { it.isNotBlank() && it != "null" }?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k == key) continue
                    firstString(node.opt(k), key)?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until node.length()) firstString(node.opt(i), key)?.let { return it }
        }
        return null
    }

    private val DURATION = Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$")

    private fun parseDuration(text: String): Int {
        val parts = text.split(":").mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    // ---------------------------------------------------------------- player

    /** An audio URL for [videoId], asked of each client in turn until one answers with a plain URL. */
    fun playerLink(videoId: String): AudioLink? = playerLinks(videoId).firstOrNull()

    /** Every audio URL the first answering client offered, best first. */
    fun playerLinks(videoId: String): List<AudioLink> {
        val first = askLadder(videoId)
        if (first.links.isNotEmpty()) return first.links
        if (first.walled) {
            // A wall at /player issues no stream URLs, so nothing else would ever ask again with a
            // different identity: every request would repeat the same refusal until the cached
            // visitor expired. One fresh visitor, one more pass - that is Music Lite's way past it.
            val fresh = InnerTubeSession.rerollVisitor()
            if (fresh != null) {
                com.anir.sonora.report.ErrorReporter.log(
                    "innertube",
                    "bot wall on $videoId (${first.lastFailure}), retrying with a fresh visitor",
                )
                val second = askLadder(videoId)
                if (second.links.isNotEmpty()) return second.links
                com.anir.sonora.report.ErrorReporter.log(
                    "innertube",
                    "player failed for $videoId after a fresh visitor: ${second.lastFailure}",
                )
                return emptyList()
            }
            com.anir.sonora.report.ErrorReporter.log(
                "innertube",
                "bot wall on $videoId (${first.lastFailure}), no fresh visitor to try",
            )
            return emptyList()
        }
        com.anir.sonora.report.ErrorReporter.log("innertube", "player failed for $videoId: ${first.lastFailure}")
        return emptyList()
    }

    private class Attempt(
        val links: List<AudioLink>,
        val walled: Boolean,
        val lastFailure: String,
    )

    /** One pass over [playerLadder]: the first client that answers with direct audio URLs wins. */
    private fun askLadder(videoId: String): Attempt {
        var lastFailure = "no client answered"
        var walled = false
        for (client in playerLadder) {
            val label = "${client.name} ${client.version}"
            val body = JSONObject()
                .put("context", context(client, "ar", "EG"))
                .put("videoId", videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)
                .toString()
            var text: String? = null
            try {
                text = post("$PLAYER_API?prettyPrint=false", body, client)
            } catch (error: Exception) {
                lastFailure = "$label ${error.message ?: "failed"}"
                continue
            }
            if (text == null) {
                lastFailure = "$label no response"
                continue
            }
            val payload = text
            val root = try {
                JSONObject(payload)
            } catch (_: Exception) {
                null
            }
            if (root == null) {
                lastFailure = "$label not JSON"
                continue
            }
            val playability = root.optJSONObject("playabilityStatus")
            val status = playability?.optString("status").orEmpty()
            if (status.isNotEmpty() && !status.equals("OK", ignoreCase = true)) {
                lastFailure = "$label $status"
                if (isWall(status, playability)) walled = true
                com.anir.sonora.report.ErrorReporter.log("innertube", "$label -> $status")
                continue
            }
            val streaming = root.optJSONObject("streamingData")
            val formats = streaming?.optJSONArray("adaptiveFormats")
            if (streaming == null || formats == null) {
                lastFailure = "$label no streaming data"
                continue
            }
            val audio = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }
                .filter { it.optString("mimeType").startsWith("audio/") }
                .filter { it.optString("url").isNotBlank() }
                .filter { f -> f.optJSONObject("audioTrack")?.optBoolean("audioIsDefault", true) != false }
            val usable = audio.filterNot { it.optBoolean("isDrc", false) }.ifEmpty { audio }
            if (usable.isEmpty()) {
                val sabr = streaming.optString("serverAbrStreamingUrl").isNotBlank()
                lastFailure = "$label " + if (sabr) "SABR only" else "no direct audio url"
                com.anir.sonora.report.ErrorReporter.log("innertube", lastFailure)
                continue
            }
            // An `n` parameter throttles the URL until the player script transforms it, and that
            // transform needs the extractor's machinery. A client that serves URLs without it wins.
            val untransformed = usable.filterNot { N_PARAM.containsMatchIn(it.optString("url")) }
            val picked = untransformed.ifEmpty { usable }
            val headers = streamHeaders(client)
            val expires = streaming.optLong("expiresInSeconds", 21_600L)
            val links = picked.map { f ->
                val mime = f.optString("mimeType")
                AudioLink(
                    url = f.optString("url"),
                    headers = headers,
                    kbps = maxOf(f.optInt("averageBitrate", 0), f.optInt("bitrate", 0)) / 1000,
                    isOpus = mime.contains("opus", ignoreCase = true),
                    isM4a = mime.startsWith("audio/mp4"),
                    itag = f.optInt("itag", 0),
                    expiresInSec = expires,
                    client = client.name,
                )
            }
            com.anir.sonora.report.ErrorReporter.log(
                "innertube",
                "$label OK: ${links.size} audio urls, best ${links.maxOfOrNull { it.kbps } ?: 0}k " +
                    "n=${picked.size != usable.size}",
            )
            return Attempt(links, walled, lastFailure)
        }
        return Attempt(emptyList(), walled, lastFailure)
    }

    private val N_PARAM = Regex("[?&]n=")

    /** A refusal that is about the visitor rather than about the song. */
    private val BOT_WALL = Regex(
        "not a bot|confirm you.re|sign in to confirm|لست روبوت|تأكيد أنّك",
        RegexOption.IGNORE_CASE,
    )

    private fun isWall(status: String, playability: JSONObject?): Boolean {
        if (status.equals("LOGIN_REQUIRED", ignoreCase = true)) return true
        val reason = playability?.optString("reason").orEmpty()
        return BOT_WALL.containsMatchIn(reason)
    }

    // ---------------------------------------------------------------- plumbing

    private fun context(client: Client, hl: String, gl: String): JSONObject {
        val c = JSONObject()
            .put("clientName", client.name)
            .put("clientVersion", client.version)
            .put("hl", hl)
            .put("gl", gl)
        client.osName?.let { c.put("osName", it) }
        client.osVersion?.let { c.put("osVersion", it) }
        client.sdk?.let { c.put("androidSdkVersion", it.toInt()) }
        client.make?.let { c.put("deviceMake", it) }
        client.model?.let { c.put("deviceModel", it) }
        client.build?.let { c.put("buildId", it) }
        client.packageName?.let { c.put("androidPackageName", it) }
        InnerTubeSession.visitorData()?.let { c.put("visitorData", it) }
        return JSONObject().put("client", c)
    }

    private fun post(url: String, body: String, client: Client): String? {
        val http = InnerTubeSession.http() ?: throw IOException("no http client")
        // The player runs on the main site, search on the music site; each request carries its own
        // site's origin, which is what a real client of that site sends.
        val origin = if (url.startsWith(PLAYER_API)) YOUTUBE_ORIGIN else MUSIC_ORIGIN
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .addHeader("Content-Type", "application/json")
            .addHeader("X-Goog-Api-Format-Version", "1")
            .addHeader("X-YouTube-Client-Name", client.id)
            .addHeader("X-YouTube-Client-Version", client.version)
            .addHeader("X-Origin", origin)
            .addHeader("Referer", "$origin/")
            .addHeader("User-Agent", client.userAgent)
        if (origin == MUSIC_ORIGIN) {
            // Search still goes to the music site, where the consent cookie is what keeps YouTube
            // from answering with its consent page. An app client sends no cookie at all, so the
            // player request carries none: a browser's consent cookie on an ANDROID_VR request is a
            // fingerprint no real client has.
            builder.addHeader("Accept", "application/json")
            builder.addHeader("Accept-Language", "ar-EG,ar;q=0.9,en;q=0.8")
            builder.addHeader("Cookie", "SOCS=CAI; CONSENT=YES+cb")
        }
        InnerTubeSession.visitorData()?.let { builder.addHeader("X-Goog-Visitor-Id", it) }
        http.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                com.anir.sonora.report.ErrorReporter.log(
                    "innertube",
                    "${client.name} ${response.code} for ${url.substringAfter("youtubei/v1/")}: " +
                        text.take(200).replace("\n", " "),
                )
                throw IOException("HTTP ${response.code}")
            }
            return text
        }
    }

    /**
     * The headers a `googlevideo` request must carry for the client that minted its URL.
     *
     * A real visionOS or Android VR client sends no Origin, no Referer and no Sec-Fetch triple -
     * those are browser-only. Sending them on a URL an app client minted is the known cause of a
     * 403, and Music Lite's own request policy says the same.
     */
    private fun streamHeaders(client: Client): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        out["User-Agent"] = client.mediaUserAgent ?: client.userAgent
        out["Accept"] = "*/*"
        // Media is already compressed and served in byte ranges; identity keeps the ranges exact.
        out["Accept-Encoding"] = "identity"
        return out
    }

    private const val VR_STREAM_USER_AGENT =
        "com.google.android.apps.youtube.vr.oculus/1.61.48 " +
            "(Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)"
}

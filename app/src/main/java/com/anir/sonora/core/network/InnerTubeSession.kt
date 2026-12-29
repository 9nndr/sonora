package com.anir.sonora.core.network

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * The shape of the request YouTube answers with JSON instead of its consent/bot page.
 *
 * Music Lite on this same phone gets JSON where Sonora got HTML, and the difference is not the
 * extractor: it is the client version, the visitor data and the headers that go with them. This
 * keeps the same three things for the whole app: a live client version read from the site's own
 * service worker, a minted visitor id, and the headers a WEB_REMIX request carries.
 */
object InnerTubeSession {

    private const val PREFS = "innertube_session"
    private const val KEY_VISITOR = "visitor"
    private const val KEY_VISITOR_AT = "visitor_at"
    private const val KEY_VERSION = "client_version"
    private const val KEY_VERSION_AT = "version_at"

    private const val MUSIC_ORIGIN = "https://music.youtube.com"
    private const val WWW_ORIGIN = "https://www.youtube.com"
    private const val WEB_REMIX_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val VISITOR_TTL_MS = 12 * 60 * 60 * 1000L
    private const val VERSION_TTL_MS = 3 * 60 * 60 * 1000L

    val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    @Volatile private var client: OkHttpClient? = null
    @Volatile private var prefs: android.content.SharedPreferences? = null
    @Volatile private var visitor: String? = null
    @Volatile private var clientVersion: String? = null
    @Volatile private var minting = false

    /** How often the identity may be replaced after a bot wall, and when it last was. */
    private const val REROLL_SETTLE_MS = 3 * 60 * 1000L
    private val rerollLock = Any()
    @Volatile private var lastRerollMs = 0L

    fun install(context: Context, httpClient: OkHttpClient) {
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        client = httpClient
        visitor = prefs?.getString(KEY_VISITOR, null)
        clientVersion = prefs?.getString(KEY_VERSION, null)
    }

    /** Headers for every request the extractor or the player makes. */
    fun headers(url: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        out["User-Agent"] = USER_AGENT
        out["Accept-Language"] = "ar-EG,ar;q=0.9,en;q=0.8"
        val v = visitorData()
        if (!v.isNullOrBlank()) {
            out["X-Goog-Visitor-Id"] = v
            out["X-Goog-Api-Format-Version"] = "2"
        }
        if (url.contains("youtube.com") || url.contains("youtu.be") || url.contains("ytimg.com")) {
            out["Origin"] = MUSIC_ORIGIN
            out["Referer"] = "$MUSIC_ORIGIN/"
            // Consent state: without it YouTube serves the consent page instead of JSON.
            val cookie = buildString {
                append("SOCS=CAI; CONSENT=YES+cb; PREF=hl=ar&gl=EG")
                if (!v.isNullOrBlank()) append("; VISITOR_INFO1_LIVE=$v")
            }
            out["Cookie"] = cookie
        }
        return out
    }

    fun visitorData(): String? {
        val p = prefs ?: return null
        val cached = visitor
        val at = p.getLong(KEY_VISITOR_AT, 0L)
        if (!cached.isNullOrBlank() && System.currentTimeMillis() - at < VISITOR_TTL_MS) return cached
        if (minting) return cached
        minting = true
        try {
            val fresh = mintVisitor() ?: cached
            if (!fresh.isNullOrBlank()) {
                visitor = fresh
                p.edit().putString(KEY_VISITOR, fresh).putLong(KEY_VISITOR_AT, System.currentTimeMillis()).apply()
            }
            return fresh
        } finally {
            minting = false
        }
    }

    /**
     * Replaces the visitor identity with one this install has never used, and keeps it.
     *
     * A bot wall is bound to the visitor, not to the phone or the network: the same phone streams
     * fine on one visitor and is refused with LOGIN_REQUIRED on another. Music Lite meets the same
     * wall and gets past it by minting a fresh visitor and asking again, so this does the same. The
     * old value is only dropped once a new one is in hand, and a wall that survives a fresh visitor
     * is the network's, so the reroll is budgeted to one every few minutes.
     *
     * @return the new visitor, or null when it could not be minted or the budget is spent.
     */
    fun rerollVisitor(): String? = synchronized(rerollLock) {
        val now = System.currentTimeMillis()
        if (now - lastRerollMs < REROLL_SETTLE_MS) return null
        lastRerollMs = now
        val fresh = mintVisitor() ?: return null
        visitor = fresh
        prefs?.edit()
            ?.putString(KEY_VISITOR, fresh)
            ?.putLong(KEY_VISITOR_AT, now)
            ?.apply()
        fresh
    }

    /** The client version music.youtube.com is serving right now, else the last one seen. */
    fun liveClientVersion(): String {
        val p = prefs
        val cached = clientVersion
        val at = p?.getLong(KEY_VERSION_AT, 0L) ?: 0L
        if (!cached.isNullOrBlank() && System.currentTimeMillis() - at < VERSION_TTL_MS) return cached
        val fresh = runCatching { readSwVersion() }.getOrNull()
        if (!fresh.isNullOrBlank()) {
            clientVersion = fresh
            p?.edit()?.putString(KEY_VERSION, fresh)?.putLong(KEY_VERSION_AT, System.currentTimeMillis())?.apply()
            return fresh
        }
        return cached ?: "1.20241201.01.00"
    }

    internal fun http(): OkHttpClient? = client

    private fun mintVisitor(): String? {
        val c = http() ?: return null
        // 1. visitor_id: a context-only POST that answers with responseContext.visitorData.
        runCatching {
            val body = JSONObject()
                .put("context", JSONObject().put("client", JSONObject()
                    .put("clientName", "WEB_REMIX")
                    .put("clientVersion", liveClientVersion())
                    .put("hl", "ar").put("gl", "EG")))
                .toString()
            val request = Request.Builder()
                .url("$MUSIC_ORIGIN/youtubei/v1/visitor_id?key=$WEB_REMIX_KEY&prettyPrint=false")
                .post(body.toRequestBody("application/json".toMediaType()))
                .addHeader("User-Agent", USER_AGENT)
                .addHeader("Origin", MUSIC_ORIGIN)
                .addHeader("Referer", "$MUSIC_ORIGIN/")
                .build()
            c.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.code == 200) {
                    val json = JSONObject(text)
                    val value = json.optJSONObject("responseContext")?.optString("visitorData").orEmpty()
                    if (VISITOR.matches(value)) return value
                }
            }
        }
        // 2. sw.js_data: the service worker payload carries it as well.
        runCatching {
            val request = Request.Builder().url("$WWW_ORIGIN/sw.js_data")
                .addHeader("User-Agent", USER_AGENT).build()
            c.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                VISITOR.find(text)?.value?.let { return it }
            }
        }
        return null
    }

    private fun readSwVersion(): String? {
        val c = http() ?: return null
        val request = Request.Builder().url("$MUSIC_ORIGIN/sw.js")
            .addHeader("User-Agent", USER_AGENT).build()
        c.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            VERSION.find(text)?.groupValues?.get(1)?.let { return it }
        }
        return null
    }

    private val VISITOR = Regex("Cg[ts][A-Za-z0-9_%\\-]{10,}")
    private val VERSION = Regex("\"INNERTUBE_CLIENT_VERSION\"\\s*:\\s*\"([0-9.]+)\"")
}

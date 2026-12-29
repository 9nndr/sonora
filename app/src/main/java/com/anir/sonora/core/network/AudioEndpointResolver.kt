package com.anir.sonora.core.network

import com.grack.nanojson.JsonObject
import com.anir.sonora.core.common.LruMemoryCache
import com.anir.sonora.core.common.isValidTrackId
import com.anir.sonora.core.model.AudioQuality
import com.anir.sonora.core.model.selectByQuality
import com.anir.sonora.core.model.Track
import com.anir.sonora.core.network.MusicCatalog.toTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.YoutubeStreamHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Resolves a track ID into a direct audio stream URL + client-matched headers.
 * Uses a single fast visionOS player lookup with automatic fallback to full StreamInfo extraction.
 */
object AudioEndpointResolver {

    data class Endpoint(
        val url: String,
        val headers: Map<String, String>,
        val expiresAtMs: Long,
        val badgeLabel: String,
        val renditionKey: String,
        val usedFastPath: Boolean = false,
        /** The InnerTube client that minted the URL, when the InnerTube path minted it. */
        val mintedBy: String? = null,
    )

    private data class CandidateStream(
        val url: String,
        val kbps: Int,
        val isOpus: Boolean,
        val isM4a: Boolean,
        val itag: Int,
        val isDrc: Boolean,
    )

    private val endpointCache = LruMemoryCache<String, Endpoint>(300)
    private val keyLocks = LruMemoryCache<String, Any>(300)
    private val relatedCache = LruMemoryCache<String, List<Track>>(100)
    private val fullExtractorOnly = LruMemoryCache<String, Boolean>(500)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val fastPlaybackErrors = AtomicInteger()
    private val fastLookupErrors = AtomicInteger()

    @Volatile
    private var fastPathPausedUntilMs = 0L

    @Volatile
    var quality = AudioQuality.HIGHEST

    private const val PAUSE_DURATION_MS = 10 * 60_000L

    private fun slotKey(trackId: String, level: AudioQuality) = "$trackId|${level.name}"

    fun peek(trackId: String): Endpoint? = peek(trackId, quality)

    private fun peek(trackId: String, level: AudioQuality): Endpoint? =
        endpointCache[slotKey(trackId, level)]?.takeIf { it.expiresAtMs > System.currentTimeMillis() }

    fun prefetch(trackId: String) {
        if (!isValidTrackId(trackId) || peek(trackId) != null) return
        scope.launch { runCatching { resolve(trackId) } }
    }

    fun resolve(trackId: String, level: AudioQuality = quality): Endpoint {
        if (!isValidTrackId(trackId)) throw IOException("معرّف الأغنية غلط")
        peek(trackId, level)?.let { return it }
        val key = slotKey(trackId, level)
        synchronized(keyLocks.getOrCreate(key) { Any() }) {
            peek(trackId, level)?.let { return it }
            val endpoint = resolveInnerTube(trackId, level)
                ?: (if (canUseFastPath(trackId)) resolveFastOrNull(trackId, level) else null)
                ?: resolveFull(trackId, level)
            endpointCache[key] = endpoint
            return endpoint
        }
    }

    fun relatedTracks(trackId: String): List<Track> {
        if (!isValidTrackId(trackId)) return emptyList()
        relatedCache[trackId]?.let { return it }
        synchronized(keyLocks.getOrCreate("rel|$trackId") { Any() }) {
            relatedCache[trackId]?.let { return it }
            val info = MusicCatalog.fetchStreamInfo(trackId)
            val list = info.relatedItems
                .mapNotNull { (it as? StreamInfoItem)?.toTrack() }
                .filter { it.id != trackId }
            relatedCache[trackId] = list
            return list
        }
    }

    fun invalidate(trackId: String) {
        val evicted = AudioQuality.entries.mapNotNull { endpointCache.remove(slotKey(trackId, it)) }
        if (evicted.any { it.usedFastPath } && fullExtractorOnly[trackId] == null) {
            fullExtractorOnly[trackId] = true
            if (fastPlaybackErrors.incrementAndGet() >= 2) pauseFastPath()
        }
        // GVS walls a visitor on the app clients: their URLs are refused mid-file while the same
        // visitor still gets URLs at /player, so re-resolving with the same identity would only
        // mint another refused URL. Music Lite replaces the identity in exactly this case.
        if (evicted.any { it.mintedBy in VISITOR_WALLED_CLIENTS }) InnerTubeSession.rerollVisitor()
    }

    /** Clients whose media GVS walls per visitor rather than per client. */
    private val VISITOR_WALLED_CLIENTS = setOf("VISIONOS", "ANDROID_VR")

    private fun canUseFastPath(trackId: String): Boolean =
        fullExtractorOnly[trackId] == null && System.currentTimeMillis() >= fastPathPausedUntilMs

    private fun pauseFastPath() {
        fastPathPausedUntilMs = System.currentTimeMillis() + PAUSE_DURATION_MS
        fastPlaybackErrors.set(0)
        fastLookupErrors.set(0)
    }

    /**
     * The stream, minted by YouTube's own player endpoint on the main site, visionOS first: that is
     * the one client still served plain adaptive audio URLs with no PO Token and no `n` parameter.
     * This runs before the extractor, which is what was returning 403 on his phone; the extractor
     * stays only as the fallback when every client here refuses, so a change on YouTube's side
     * degrades instead of silencing playback.
     */
    private fun resolveInnerTube(trackId: String, level: AudioQuality): Endpoint? = try {
        val links = InnerTubeApi.playerLinks(trackId)
        if (links.isEmpty()) {
            null
        } else {
            val candidates = links.map { link ->
                Triple(
                    CandidateStream(
                        url = deobfuscate(trackId, link.url),
                        kbps = link.kbps,
                        isOpus = link.isOpus,
                        isM4a = link.isM4a,
                        itag = link.itag,
                        isDrc = false,
                    ),
                    link.headers,
                    link.client,
                )
            }
            val chosen = selectByQuality(candidates.map { it.first }, level, { it.kbps }, { it.isOpus })
            val picked = candidates.firstOrNull { it.first.url == chosen?.url }
            // Only the minting client's own headers: adding the extractor's browser headers to a URL
            // an app client minted is the known 403, so this path does not merge them.
            if (chosen != null && picked != null) {
                toEndpoint(chosen, picked.second, usedFastPath = true, mintedBy = picked.third)
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    /** The `n` throttling parameter is only solvable by the extractor's own player machinery. */
    private fun deobfuscate(trackId: String, url: String): String = runCatching {
        if (Regex("[?&]n=").containsMatchIn(url)) {
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(trackId, url)
        } else {
            url
        }
    }.getOrDefault(url)

    private fun resolveFastOrNull(trackId: String, level: AudioQuality): Endpoint? = try {
        resolveFast(trackId, level).also { fastLookupErrors.set(0) }
    } catch (_: Exception) {
        if (fastLookupErrors.incrementAndGet() >= 3) pauseFastPath()
        null
    }

    private fun resolveFast(trackId: String, level: AudioQuality): Endpoint {
        val nonce = YoutubeParsingHelper.generateContentPlaybackNonce()
        val response = YoutubeStreamHelper.getVisionOsPlayerResponse(
            NewPipe.getPreferredContentCountry(),
            NewPipe.getPreferredLocalization(),
            trackId,
            nonce,
        )
        val status = response.getObject("playabilityStatus").getString("status")
        if (status != null && !status.equals("OK", ignoreCase = true)) {
            throw IOException("مش قابل للتشغيل: $status")
        }
        if (response.getObject("videoDetails").getString("videoId") != trackId) {
            throw IOException("معرّف الأغنية مش متطابق")
        }
        val formats = response.getObject("streamingData").getArray("adaptiveFormats")
        val audioOnly = (0 until formats.size).mapNotNull { formats.getObject(it) }
            .filter { it.getString("mimeType", "").startsWith("audio/") && it.has("url") }
            .filter { !it.has("audioTrack") || it.getObject("audioTrack").getBoolean("audioIsDefault", true) }
        val nonDrc = audioOnly.filterNot { it.getBoolean("isDrc", false) }.ifEmpty { audioOnly }
        val candidates = nonDrc.mapNotNull { runCatching { buildCandidate(trackId, it, nonce) }.getOrNull() }
        val chosen = selectByQuality(candidates, level, { it.kbps }, { it.isOpus })
            ?: throw IOException("مفيش مسار صوت مناسب")
        return toEndpoint(chosen, usedFastPath = true)
    }

    private fun buildCandidate(trackId: String, format: JsonObject, nonce: String): CandidateStream {
        val mime = format.getString("mimeType", "")
        val deobfuscated = YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(
            trackId,
            format.getString("url"),
        ) + "&" + YoutubeParsingHelper.CPN + "=" + nonce
        val bitrate = maxOf(format.getInt("averageBitrate", 0), format.getInt("bitrate", 0))
        return CandidateStream(
            url = deobfuscated,
            kbps = bitrate / 1000,
            isOpus = mime.contains("opus"),
            isM4a = mime.startsWith("audio/mp4"),
            itag = format.getInt("itag", 0),
            isDrc = format.getBoolean("isDrc", false),
        )
    }

    private fun resolveFull(trackId: String, level: AudioQuality): Endpoint {
        val info = MusicCatalog.fetchStreamInfo(trackId)
        relatedCache[trackId] = info.relatedItems
            .mapNotNull { (it as? StreamInfoItem)?.toTrack() }
            .filter { it.id != trackId }
        val progressive = info.audioStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl
        }
        val original = progressive
            .filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
            .ifEmpty { progressive }
        val candidates = original.filterNot { isDrcStream(it) }.ifEmpty { original }.map {
            CandidateStream(
                url = it.content,
                kbps = maxOf(it.averageBitrate, it.bitrate) / 1000,
                isOpus = it.codec?.contains("opus", ignoreCase = true) == true,
                isM4a = it.format == MediaFormat.M4A,
                itag = it.itag,
                isDrc = isDrcStream(it),
            )
        }
        val chosen = selectByQuality(candidates, level, { it.kbps }, { it.isOpus })
            ?: throw IOException("مفيش مسار صوت قابل للتشغيل لـ $trackId")
        return toEndpoint(chosen, usedFastPath = false)
    }

    private fun isDrcStream(stream: AudioStream): Boolean =
        stream.itagItem?.isDrc == true || stream.content.contains("drc%3D1") || stream.content.contains("drc=1")

    private fun toEndpoint(c: CandidateStream, usedFastPath: Boolean) =
        toEndpoint(c, headersForUrl(c.url), usedFastPath)

    private fun toEndpoint(
        c: CandidateStream,
        headers: Map<String, String>,
        usedFastPath: Boolean,
        mintedBy: String? = null,
    ) = Endpoint(
        url = c.url,
        headers = headers,
        expiresAtMs = parseExpiryMs(c.url),
        badgeLabel = formatBadge(c),
        renditionKey = "${c.itag}${if (c.isDrc) "d" else ""}",
        usedFastPath = usedFastPath,
        mintedBy = mintedBy,
    )

    private fun formatBadge(c: CandidateStream): String {
        val codec = when {
            c.isOpus -> "OPUS"
            c.isM4a -> "AAC"
            else -> "AUDIO"
        }
        return if (c.kbps > 0) "$codec ${c.kbps}K" else codec
    }

    private fun headersForUrl(url: String): Map<String, String> {
        val base = when {
            YoutubeParsingHelper.isVisionOsStreamingUrl(url) ->
                mapOf("User-Agent" to YoutubeParsingHelper.getVisionOsUserAgent(null))
            YoutubeParsingHelper.isWebStreamingUrl(url) -> mapOf(
                "User-Agent" to HttpBridge.DESKTOP_USER_AGENT,
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/",
            )
            else -> mapOf("User-Agent" to HttpBridge.DESKTOP_USER_AGENT)
        }
        // The stream request carries the same session identity as the search request: a URL minted
        // for one visitor and opened by another is refused with 403.
        return base + InnerTubeSession.headers(url)
    }

    private fun parseExpiryMs(url: String): Long {
        val expireSec = Regex("""[?&]expire=(\d+)""").find(url)?.groupValues?.get(1)?.toLongOrNull()
        val now = System.currentTimeMillis()
        return if (expireSec != null) expireSec * 1000 - 5 * 60_000 else now + 3 * 3600_000
    }
}

package com.anir.sonora.core.network

import com.grack.nanojson.JsonObject
import com.anir.sonora.core.common.LruMemoryCache
import com.anir.sonora.core.common.isValidTrackId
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
 * Uses a single fast Android reel lookup with automatic fallback to full StreamInfo extraction.
 */
object AudioEndpointResolver {

    data class Endpoint(
        val url: String,
        val headers: Map<String, String>,
        val expiresAtMs: Long,
        val badgeLabel: String,
        val renditionKey: String,
        val usedFastPath: Boolean = false,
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
    var dataSaver = false

    private const val PAUSE_DURATION_MS = 10 * 60_000L

    private fun slotKey(trackId: String, saver: Boolean) = "$trackId|${if (saver) "lo" else "hi"}"

    fun peek(trackId: String): Endpoint? = peek(trackId, dataSaver)

    private fun peek(trackId: String, saver: Boolean): Endpoint? =
        endpointCache[slotKey(trackId, saver)]?.takeIf { it.expiresAtMs > System.currentTimeMillis() }

    fun prefetch(trackId: String) {
        if (!isValidTrackId(trackId) || peek(trackId) != null) return
        scope.launch { runCatching { resolve(trackId) } }
    }

    fun resolve(trackId: String): Endpoint {
        if (!isValidTrackId(trackId)) throw IOException("معرّف الأغنية غلط")
        val saverSnapshot = dataSaver
        peek(trackId, saverSnapshot)?.let { return it }
        val key = slotKey(trackId, saverSnapshot)
        synchronized(keyLocks.getOrCreate(key) { Any() }) {
            peek(trackId, saverSnapshot)?.let { return it }
            val endpoint = (if (canUseFastPath(trackId)) resolveFastOrNull(trackId, saverSnapshot) else null)
                ?: resolveFull(trackId, saverSnapshot)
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
        val evicted = listOfNotNull(
            endpointCache.remove(slotKey(trackId, false)),
            endpointCache.remove(slotKey(trackId, true)),
        )
        if (evicted.any { it.usedFastPath } && fullExtractorOnly[trackId] == null) {
            fullExtractorOnly[trackId] = true
            if (fastPlaybackErrors.incrementAndGet() >= 2) pauseFastPath()
        }
    }

    private fun canUseFastPath(trackId: String): Boolean =
        fullExtractorOnly[trackId] == null && System.currentTimeMillis() >= fastPathPausedUntilMs

    private fun pauseFastPath() {
        fastPathPausedUntilMs = System.currentTimeMillis() + PAUSE_DURATION_MS
        fastPlaybackErrors.set(0)
        fastLookupErrors.set(0)
    }

    private fun resolveFastOrNull(trackId: String, saver: Boolean): Endpoint? = try {
        resolveFast(trackId, saver).also { fastLookupErrors.set(0) }
    } catch (_: Exception) {
        if (fastLookupErrors.incrementAndGet() >= 3) pauseFastPath()
        null
    }

    private fun resolveFast(trackId: String, saver: Boolean): Endpoint {
        val nonce = YoutubeParsingHelper.generateContentPlaybackNonce()
        val response = YoutubeStreamHelper.getAndroidReelPlayerResponse(
            NewPipe.getPreferredContentCountry(),
            NewPipe.getPreferredLocalization(),
            trackId,
            nonce,
        )
        val status = response.getObject("playabilityStatus").getString("status")
        if (status != null && !status.equals("OK", ignoreCase = true)) {
            throw IOException("Unplayable: $status")
        }
        if (response.getObject("videoDetails").getString("videoId") != trackId) {
            throw IOException("Mismatched track id")
        }
        val formats = response.getObject("streamingData").getArray("adaptiveFormats")
        val audioOnly = (0 until formats.size).mapNotNull { formats.getObject(it) }
            .filter { it.getString("mimeType", "").startsWith("audio/") && it.has("url") }
            .filter { !it.has("audioTrack") || it.getObject("audioTrack").getBoolean("audioIsDefault", true) }
        val nonDrc = audioOnly.filterNot { it.getBoolean("isDrc", false) }.ifEmpty { audioOnly }
        val candidates = nonDrc.mapNotNull { runCatching { buildCandidate(trackId, it, nonce) }.getOrNull() }
        val chosen = selectBest(candidates, saver, { it.kbps }, { it.isOpus })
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

    private fun resolveFull(trackId: String, saver: Boolean): Endpoint {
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
        val chosen = selectBest(candidates, saver, { it.kbps }, { it.isOpus })
            ?: throw IOException("مفيش مسار صوت قابل للتشغيل لـ $trackId")
        return toEndpoint(chosen, usedFastPath = false)
    }

    private fun isDrcStream(stream: AudioStream): Boolean =
        stream.itagItem?.isDrc == true || stream.content.contains("drc%3D1") || stream.content.contains("drc=1")

    private fun toEndpoint(c: CandidateStream, usedFastPath: Boolean) = Endpoint(
        url = c.url,
        headers = headersForUrl(c.url),
        expiresAtMs = parseExpiryMs(c.url),
        badgeLabel = formatBadge(c),
        renditionKey = "${c.itag}${if (c.isDrc) "d" else ""}",
        usedFastPath = usedFastPath,
    )

    internal fun <T> selectBest(items: List<T>, saver: Boolean, kbps: (T) -> Int, isOpus: (T) -> Boolean): T? {
        val comparator = compareBy<T>({ kbps(it) }, { if (isOpus(it)) 1 else 0 })
        return if (saver) items.minWithOrNull(comparator) else items.maxWithOrNull(comparator)
    }

    private fun formatBadge(c: CandidateStream): String {
        val codec = when {
            c.isOpus -> "OPUS"
            c.isM4a -> "AAC"
            else -> "AUDIO"
        }
        return if (c.kbps > 0) "$codec ${c.kbps}K" else codec
    }

    private fun headersForUrl(url: String): Map<String, String> = when {
        YoutubeParsingHelper.isAndroidStreamingUrl(url) ->
            mapOf("User-Agent" to YoutubeParsingHelper.getAndroidUserAgent(null))
        YoutubeParsingHelper.isIosStreamingUrl(url) ->
            mapOf("User-Agent" to YoutubeParsingHelper.getIosUserAgent(null))
        YoutubeParsingHelper.isVisionOsStreamingUrl(url) ->
            mapOf("User-Agent" to YoutubeParsingHelper.getVisionOsUserAgent(null))
        YoutubeParsingHelper.isWebStreamingUrl(url) ||
            YoutubeParsingHelper.isWebEmbeddedPlayerStreamingUrl(url) -> mapOf(
            "User-Agent" to HttpBridge.DESKTOP_USER_AGENT,
            "Origin" to "https://www.youtube.com",
            "Referer" to "https://www.youtube.com/",
        )
        else -> mapOf("User-Agent" to HttpBridge.DESKTOP_USER_AGENT)
    }

    private fun parseExpiryMs(url: String): Long {
        val expireSec = Regex("""[?&]expire=(\d+)""").find(url)?.groupValues?.get(1)?.toLongOrNull()
        val now = System.currentTimeMillis()
        return if (expireSec != null) expireSec * 1000 - 5 * 60_000 else now + 3 * 3600_000
    }
}

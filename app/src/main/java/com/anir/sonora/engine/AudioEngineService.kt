package com.anir.sonora.engine

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import okhttp3.Request
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.anir.sonora.MainActivity
import com.anir.sonora.R
import com.anir.sonora.SonoraApplication
import com.anir.sonora.core.common.isValidTrackId
import com.anir.sonora.core.network.AudioEndpointResolver
import com.anir.sonora.core.model.Track
import com.anir.sonora.report.ErrorReporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong

/** Background Media3 service owning ExoPlayer, 512MB rendition-keyed cache, radio queue, and audio effects. */
@OptIn(UnstableApi::class)
class AudioEngineService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var exo: ExoPlayer
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val requestCounter = AtomicLong()

    private var retryTrackId: String? = null
    private var trackRetries = 0
    private var lastFailurePositionMs = 0L
    private var trackRetryJob: Job? = null
    private var stallJob: Job? = null
    private var stalledTrackId: String? = null
    private var extendJob: Job? = null
    private val playedIds = LinkedHashSet<String>()
    private var consecutiveFailures = 0
    private var endlessFailures = 0
    @Volatile private var endlessCooldownUntil = 0L
    private var broadcastSessionId = C.AUDIO_SESSION_ID_UNSET
    private var queueEpoch = 0
    private var networkRetries = 0
    private var feederJob: Job? = null
    /** How many times the stream link for the current track had to be minted again. */
    private val invalidations = HashMap<String, Int>()

    private fun noteInvalidation(trackId: String) {
        invalidations[trackId] = (invalidations[trackId] ?: 0) + 1
    }

    private fun invalidationsFor(trackId: String): Int = invalidations[trackId] ?: 0
    private var networkRetryJob: Job? = null

    private val container get() = (application as SonoraApplication).container

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply {
                setSmallIcon(R.drawable.ic_sonora_mono)
            }
        )

        val cacheFactory = CacheDataSource.Factory()
            .setCache(StreamCache.get(this))
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(container.httpClient))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val routedFactory = DefaultDataSource.Factory(this, cacheFactory)
        val resolvingFactory = ResolvingDataSource.Factory(routedFactory) { spec -> resolveDataSpec(spec) }

        exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(resolvingFactory)
                    .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(LOAD_RETRY_COUNT))
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                // No audio focus: other apps, videos and live streams must never pause or duck playback.
                false,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // Audio is small: buffering minutes ahead rides out network gaps for a few MB of RAM.
                    .setBufferDurationsMs(60_000, 300_000, 1_000, 3_000)
                    .build()
            )
            .build()
        exo.addListener(playerListener)
        activePlayer = exo
        bindAudioSession(exo.audioSessionId)

        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        mediaSession = MediaSession.Builder(this, exo)
            .setCallback(sessionCallback)
            .setSessionActivity(launchIntent)
            .build()
        observeNotificationButtons()
    }

    /** Keeps the like and download buttons in step with the library and running downloads. */
    private fun observeNotificationButtons() {
        serviceScope.launch {
            combine(
                container.vault.snapshot.map { it.liked to it.downloads }.distinctUntilChanged(),
                container.offlineManager.progress.map { it.keys }.distinctUntilChanged(),
            ) { _, _ -> }.collect { updateNotificationButtons() }
        }
    }

    private fun updateNotificationButtons() {
        val session = mediaSession ?: return
        val trackId = exo.currentMediaItem?.mediaId ?: return
        val snapshot = container.vault.snapshot.value
        val liked = snapshot.liked.any { it.id == trackId }
        val downloaded = snapshot.downloads.any { it.id == trackId }
        val downloading = container.offlineManager.isDownloading(trackId)
        session.setCustomLayout(
            listOf(
                notificationButton(
                    if (liked) "شيل الإعجاب" else "إعجاب",
                    if (liked) R.drawable.ic_action_liked else R.drawable.ic_action_like,
                    ACTION_LIKE,
                ),
                notificationButton(
                    when {
                        downloaded -> "محمّل"
                        downloading -> "بيتحمّل"
                        else -> "تحميل"
                    },
                    when {
                        downloaded -> R.drawable.ic_action_downloaded
                        downloading -> R.drawable.ic_action_downloading
                        else -> R.drawable.ic_action_download
                    },
                    ACTION_DOWNLOAD,
                ),
            )
        )
    }

    private fun notificationButton(label: String, icon: Int, action: String) = CommandButton.Builder()
        .setDisplayName(label)
        .setIconResId(icon)
        .setSessionCommand(SessionCommand(action, Bundle.EMPTY))
        .build()

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!exo.playWhenReady || exo.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        container.soundProcessor.release()
        sendEffectBroadcast(broadcastSessionId, open = false)
        activePlayer = null
        mediaSession?.run {
            exo.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun bindAudioSession(sessionId: Int) {
        if (sessionId == broadcastSessionId) return
        sendEffectBroadcast(broadcastSessionId, open = false)
        if (sessionId != C.AUDIO_SESSION_ID_UNSET) {
            sendEffectBroadcast(sessionId, open = true)
            container.soundProcessor.attach(sessionId)
        }
        broadcastSessionId = sessionId
    }

    private fun sendEffectBroadcast(sessionId: Int, open: Boolean) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET) return
        val action = if (open) {
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION
        } else {
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION
        }
        runCatching {
            sendBroadcast(
                Intent(action)
                    .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                    .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            )
        }
    }


    /** Cheap reachability probe: a one-byte range request against the resolved stream. */
    private fun isReachable(endpoint: AudioEndpointResolver.Endpoint): Boolean = runCatching {
        val request = Request.Builder()
            .url(endpoint.url)
            .header("Range", "bytes=0-0")
            .apply { endpoint.headers.forEach { (k, v) -> header(k, v) } }
            .build()
        container.httpClient.newCall(request).execute().use { response ->
            response.code in 200..399
        }
    }.getOrDefault(false)

    private fun resolveDataSpec(spec: DataSpec): DataSpec {
        if (spec.uri.scheme != SONORA_URI_SCHEME) return spec
        val trackId = spec.uri.lastPathSegment?.takeIf(::isValidTrackId) ?: throw IOException("معرّف الأغنية غلط")

        container.offlineManager.localUri(trackId)?.let { local ->
            return spec.buildUpon().setUri(local).build()
        }

        // A fully saved song plays straight from the cache: no connection or data needed.
        StreamCache.completeKey(this, trackId)?.let { key ->
            return spec.buildUpon().setKey(key).build()
        }

        var endpoint = try {
            container.resolver.resolve(trackId)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("مش قادر أجيب مسار الصوت لـ $trackId", e)
        }

        // No pre-flight probe here: a blocking round trip on the playback path cost seconds per
        // press. A URL the server refuses is handled by the re-resolve in recoverFromError.

        return spec.buildUpon()
            .setUri("${endpoint.url}&rn=${requestCounter.incrementAndGet()}")
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(POST_PAYLOAD)
            .setHttpRequestHeaders(spec.httpRequestHeaders + endpoint.headers)
            .setKey("${StreamCache.SCHEMA}:$trackId:${endpoint.renditionKey}")
            .build()
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(ACTION_LIKE, Bundle.EMPTY))
                .add(SessionCommand(ACTION_DOWNLOAD, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val track = exo.currentMediaItem?.toTrack()
            if (track != null) {
                when (customCommand.customAction) {
                    ACTION_LIKE -> container.vault.toggleLike(track)
                    // Never removes: a stray tap in the notification must not delete a saved song.
                    ACTION_DOWNLOAD -> container.offlineManager.enqueue(track)
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.filter { isValidTrackId(it.mediaId) }
                .map { it.buildUpon().setUri(sonoraTrackUri(it.mediaId)).build() }
                .toMutableList()
        )
    }

    private val playerListener = object : Player.Listener {
        private var lastCountedToken: String? = null

        override fun onEvents(player: Player, events: Player.Events) {
            if (!player.isPlaying) return
            val tag = player.currentMediaItem?.playlistTag() ?: return
            if (tag.token == lastCountedToken) return
            lastCountedToken = tag.token
            container.vault.recordPlaylistPlay(tag.playlistId)
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) = bindAudioSession(audioSessionId)

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem ?: return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                queueEpoch++
                extendJob?.cancel()
                extendJob = null
            }
            if (mediaItem.mediaId != retryTrackId) {
                retryTrackId = null
                trackRetries = 0
                trackRetryJob?.cancel()
            }
            fillFromFeeder()
            ErrorReporter.log("track", "${mediaItem.mediaId} ${mediaItem.mediaMetadata.title}")
            container.vault.recordRecent(mediaItem.toTrack())
            updateNotificationButtons()
            updateCache(mediaItem.toTrack())
            playedIds.add(mediaItem.mediaId)
            if (playedIds.size > PLAYED_MEMORY) playedIds.remove(playedIds.first())
            pruneHistory()
            prefetchUpcoming()
            extendRadioIfNeeded()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) = extendRadioIfNeeded()

        override fun onRepeatModeChanged(repeatMode: Int) = extendRadioIfNeeded()

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = extendRadioIfNeeded()

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                val id = exo.currentMediaItem?.mediaId
                val started = PlaybackTiming.consume()
                if (started > 0L && id != null) {
                    ErrorReporter.log("timing", "ready in ${System.currentTimeMillis() - started} ms for $id")
                }
            }
            if (playbackState == Player.STATE_ENDED) extendRadioIfNeeded()
            watchForStall(playbackState)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                consecutiveFailures = 0
                networkRetries = 0
            }
        }

        override fun onPlayerError(error: PlaybackException) = recoverFromError(error)
    }

    /**
     * Network trouble waits and retries the same song. Other failures get a few fresh stream
     * links first, and only a song that still fails (or is unavailable) is skipped.
     */
    private fun recoverFromError(error: PlaybackException) {
        val trackId = exo.currentMediaItem?.mediaId ?: return
        ErrorReporter.log("playback", "${error.errorCodeName} on track $trackId", error)

        if (isTransientFailure(error)) {
            if (networkRetries == 0) {
                val message = if (isConnectionError(error)) "مفيش اتصال بالإنترنت" else "يوتيوب مش بيرد دلوقتي"
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
            scheduleNetworkRetry()
            return
        }

        // A song that played well since the last failure starts with a fresh set of attempts.
        val position = exo.currentPosition
        if (retryTrackId != trackId || position > lastFailurePositionMs + RETRY_RESET_MS) trackRetries = 0
        retryTrackId = trackId
        lastFailurePositionMs = position

        val unavailable = causesOf(error).any { it is ContentNotAvailableException }
        if (!unavailable && trackRetries < MAX_TRACK_RETRIES) {
            trackRetries++
            // First retry keeps the URL it already has: re-resolving mid-play is itself a stall of
            // several seconds. Only a second failure invalidates and mints a new one.
            if (trackRetries > 1) {
                noteInvalidation(trackId)
                container.resolver.invalidate(trackId)
                StreamCache.remove(this, trackId) // A damaged saved copy must not be replayed.
            }
            trackRetryJob?.cancel()
            trackRetryJob = serviceScope.launch {
                delay(1_000L * trackRetries)
                if (exo.currentMediaItem?.mediaId == trackId && exo.playerError != null) {
                    reprepareQueue(exo, resume = exo.playWhenReady)
                }
            }
            return
        }

        consecutiveFailures++
        val errorLimit = if (shouldExtendRadio()) MAX_ENDLESS_ERRORS else MAX_CONSECUTIVE_ERRORS
        if (consecutiveFailures >= errorLimit) {
            exo.pause()
            Toast.makeText(this, "التشغيل فشل أكتر من مرة. اتأكد من النت ودوس تشغيل.", Toast.LENGTH_SHORT).show()
            consecutiveFailures = 0
            return
        }
        val title = exo.currentMediaItem?.mediaMetadata?.title ?: "track"
        Toast.makeText(this, "مش قادر أشغّل $title", Toast.LENGTH_SHORT).show()
        if (exo.hasNextMediaItem()) {
            exo.seekToNextMediaItem()
            exo.prepare()
            exo.play()
        } else {
            extendRadioIfNeeded()
        }
    }

    /** A song stuck loading gets one fresh stream link instead of spinning forever. */
    private fun watchForStall(playbackState: Int) {
        stallJob?.cancel()
        if (playbackState != Player.STATE_BUFFERING) return
        val trackId = exo.currentMediaItem?.mediaId ?: return
        if (trackId == stalledTrackId) return
        stallJob = serviceScope.launch {
            delay(STALL_TIMEOUT_MS)
            val stuck = exo.currentMediaItem?.mediaId == trackId && exo.playWhenReady &&
                exo.playbackState == Player.STATE_BUFFERING
            if (stuck) {
                stalledTrackId = trackId
                // Everything needed to tell a slow network from a bad link: how much was buffered,
                // how many times this track was retried or re-resolved, and the byte rate in use.
                val audio = exo.currentTracks.groups
                    .firstOrNull { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO }
                val format = if (audio != null && audio.length > 0) audio.getTrackFormat(0) else null
                ErrorReporter.log(
                    "stall",
                    "stalled on track $trackId buffered=${exo.totalBufferedDuration}ms " +
                        "retries=$networkRetries invalidations=${invalidationsFor(trackId)} " +
                        "bitrate=${format?.bitrate} codec=${format?.sampleMimeType} " +
                        "position=${exo.currentPosition}ms",
                )
                noteInvalidation(trackId)
                noteInvalidation(trackId)
                container.resolver.invalidate(trackId)
                reprepareQueue(exo, resume = true)
            }
        }
    }

    private fun causesOf(error: PlaybackException) = generateSequence(error.cause) { it.cause }

    /** Resumes from the same position once the network returns, backing off up to 30 seconds. */
    private fun scheduleNetworkRetry() {
        // Endless playback never gives up waiting for the network.
        if (networkRetries >= MAX_NETWORK_RETRIES && !shouldExtendRadio()) return
        val wait = (2_000L shl networkRetries.coerceAtMost(4)).coerceAtMost(30_000L)
        networkRetries++
        networkRetryJob?.cancel()
        networkRetryJob = serviceScope.launch {
            delay(wait)
            if (exo.playerError != null && exo.playWhenReady) exo.prepare()
        }
    }

    private fun isConnectionError(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT

    private fun isTransientFailure(error: PlaybackException): Boolean {
        if (isConnectionError(error)) return true
        // Failures while looking up the stream link arrive wrapped in a generic I/O error.
        val lostConnection = causesOf(error).any {
            it is UnknownHostException || it is SocketException || it is SocketTimeoutException ||
                it is ReCaptchaException
        }
        if (lostConnection) return true
        val httpError = causesOf(error)
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()
        return httpError != null && (httpError.responseCode == 429 || httpError.responseCode >= 500)
    }

    private fun prefetchUpcoming() {
        // Warm several links ahead, not just the next one: starting a song then costs no network
        // call at all, which is what makes the start feel instant instead of merely quick.
        val nextIdx = exo.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET } ?: return
        val last = (nextIdx + TRACKS_AHEAD - 1).coerceAtMost(exo.mediaItemCount - 1)
        for (i in nextIdx..last) {
            if (i < 0 || i >= exo.mediaItemCount) continue
            val id = exo.getMediaItemAt(i).mediaId
            if (container.offlineManager.localUri(id) != null) continue
            container.resolver.prefetch(id)
        }
    }

    /**
     * Keeps a fixed list playing to its end without the radio: when few songs are left, the next
     * ones are taken from [QueueFeeder] in order. Never runs while the radio is on, and the feeder
     * is empty for every other queue, so this cannot pull a song from outside a list.
     */
    private fun fillFromFeeder() {
        if (RadioSwitch.enabled) return
        val feeder = QueueFeeder.next ?: return
        val remaining = exo.mediaItemCount - exo.currentMediaItemIndex - 1
        if (remaining > FEEDER_LOW_WATER) return
        if (feederJob?.isActive == true) return
        feederJob = serviceScope.launch {
            var added = 0
            while (added < FEEDER_BATCH) {
                val track = runCatching { feeder() }.getOrNull() ?: break
                exo.addMediaItem(track.toMediaItem())
                added++
            }
        }
    }

    private fun updateCache(track: Track) {
        val limit = container.vault.snapshot.value.cacheLimitMb * 1024L * 1024
        serviceScope.launch(Dispatchers.IO) {
            StreamCache.remember(this@AudioEngineService, track)
            StreamCache.trim(this@AudioEngineService, limit, keepId = track.id)
        }
    }

    private fun pruneHistory() {
        val idx = exo.currentMediaItemIndex
        if (idx > HISTORY_LIMIT + 10) exo.removeMediaItems(0, idx - HISTORY_LIMIT)
    }

    /** Keeps songs queued ahead of the current one, retrying until new ones arrive. */
    private fun extendRadioIfNeeded() {
        if (!needsMoreTracks() || extendJob?.isActive == true) return
        // A blocked catalogue must not be hammered: after a failure the next attempt waits.
        if (System.currentTimeMillis() < endlessCooldownUntil) return
        extendJob = serviceScope.launch {
            var attempt = 0
            while (needsMoreTracks()) {
                val epoch = queueEpoch
                val currentId = exo.currentMediaItem?.mediaId
                val queued = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it).mediaId }.toSet()
                val played = playedIds.toSet()
                val snapshot = container.vault.snapshot.value
                val fresh = withContext(Dispatchers.IO) {
                    runCatching {
                        fetchEndlessTracks(snapshot, currentId, queued + played)
                            // Everything found was heard already: allow repeats rather than stop.
                            .ifEmpty { fetchEndlessTracks(snapshot, currentId, queued) }
                    }.getOrElse { error ->
                        endlessFailures++
                        ErrorReporter.log("endless", "fetch failed (${endlessFailures})", error)
                        emptyList()
                    }
                }
                if (fresh.isEmpty() && endlessFailures >= MAX_ENDLESS_FETCH_FAILURES) {
                    // Give up quietly: the catalogue is unreachable, not the song.
                    endlessCooldownUntil = System.currentTimeMillis() + ENDLESS_COOLDOWN_MS
                    endlessFailures = 0
                    break
                }
                if (epoch != queueEpoch) continue
                if (fresh.isNotEmpty() && needsMoreTracks()) {
                    appendAndResume(fresh.map { it.toMediaItem() })
                    break
                }
                delay((2_000L shl attempt.coerceAtMost(4)).coerceAtMost(30_000L))
                attempt++
                if (attempt > 6) {
                    endlessCooldownUntil = System.currentTimeMillis() + ENDLESS_COOLDOWN_MS
                    endlessFailures = 0
                    break
                }
            }
        }
    }

    private fun appendAndResume(items: List<MediaItem>) {
        val firstNew = exo.mediaItemCount
        val stalled = exo.playWhenReady && (exo.playbackState == Player.STATE_ENDED || exo.playerError != null)
        exo.addMediaItems(items)
        if (stalled) {
            exo.seekTo(firstNew, 0L)
            exo.prepare()
            exo.play()
        }
    }

    /** True when fewer than [TRACKS_AHEAD] songs are left in play order (shuffle-aware). */
    private fun needsMoreTracks(): Boolean {
        if (exo.repeatMode != Player.REPEAT_MODE_OFF || exo.mediaItemCount == 0 || !shouldExtendRadio()) return false
        var index = exo.currentMediaItemIndex
        repeat(TRACKS_AHEAD) {
            index = exo.currentTimeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, exo.shuffleModeEnabled)
            if (index == C.INDEX_UNSET) return true
        }
        return false
    }

    private fun shouldExtendRadio(): Boolean =
        RadioSwitch.enabled &&
            (container.vault.snapshot.value.autoplay || (exo.mediaItemCount > 0 && exo.getMediaItemAt(0).isRadioSeed()))

    companion object {
        private val POST_PAYLOAD = byteArrayOf(0x78, 0)
        private const val ACTION_LIKE = "com.anir.sonora.LIKE"
        private const val ACTION_DOWNLOAD = "com.anir.sonora.DOWNLOAD"
        private const val TRACKS_AHEAD = 3
        private const val PLAYED_MEMORY = 500
        private const val FEEDER_LOW_WATER = 3
        private const val FEEDER_BATCH = 6
        private const val MAX_ENDLESS_ERRORS = 15
        private const val HISTORY_LIMIT = 50
        private const val MAX_CONSECUTIVE_ERRORS = 3
        private const val MAX_NETWORK_RETRIES = 12
        private const val LOAD_RETRY_COUNT = 8
        private const val MAX_TRACK_RETRIES = 3
        private const val MAX_ENDLESS_FETCH_FAILURES = 4
        private const val ENDLESS_COOLDOWN_MS = 5 * 60_000L
        private const val RETRY_RESET_MS = 30_000L
        private const val STALL_TIMEOUT_MS = 30_000L

        var activePlayer: ExoPlayer? = null
            private set

        fun reloadActiveQueue() {
            val p = activePlayer ?: return
            reprepareQueue(p, resume = p.playWhenReady)
        }

        private fun reprepareQueue(player: ExoPlayer, resume: Boolean) {
            if (player.mediaItemCount == 0) return
            val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
            val currentIndex = player.currentMediaItemIndex
            val currentPos = player.currentPosition
            player.setMediaItems(items, currentIndex, currentPos)
            player.prepare()
            player.playWhenReady = resume
        }
    }
}

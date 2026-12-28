package com.anir.sonora.engine

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.anir.sonora.MainActivity
import com.anir.sonora.R
import com.anir.sonora.SonoraApplication
import com.anir.sonora.core.common.isValidTrackId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** Background Media3 service owning ExoPlayer, 512MB rendition-keyed cache, radio queue, and audio effects. */
@OptIn(UnstableApi::class)
class AudioEngineService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var exo: ExoPlayer
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val requestCounter = AtomicLong()

    private var retriedTrackId: String? = null
    private var radioSeedTrackId: String? = null
    private var consecutiveFailures = 0
    private var broadcastSessionId = C.AUDIO_SESSION_ID_UNSET
    private var queueEpoch = 0

    private val container get() = (application as SonoraApplication).container

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply {
                setSmallIcon(R.drawable.ic_sonora_mono)
            }
        )

        val cacheFactory = CacheDataSource.Factory()
            .setCache(sharedMediaCache(this))
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(container.httpClient))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val routedFactory = DefaultDataSource.Factory(this, cacheFactory)
        val resolvingFactory = ResolvingDataSource.Factory(routedFactory) { spec -> resolveDataSpec(spec) }

        exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolvingFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 60_000, 500, 2_000)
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
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!exo.playWhenReady || exo.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        container.soundProcessor.release()
        SleepScheduler.cancel()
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

    private fun resolveDataSpec(spec: DataSpec): DataSpec {
        if (spec.uri.scheme != SONORA_URI_SCHEME) return spec
        val trackId = spec.uri.lastPathSegment?.takeIf(::isValidTrackId) ?: throw IOException("معرّف الأغنية غلط")

        container.offlineManager.localFile(trackId)?.let { file ->
            return spec.buildUpon().setUri(Uri.fromFile(file)).build()
        }

        val endpoint = try {
            container.resolver.resolve(trackId)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("مش قادر أجيب مسار الصوت لـ $trackId", e)
        }

        return spec.buildUpon()
            .setUri("${endpoint.url}&rn=${requestCounter.incrementAndGet()}")
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(POST_PAYLOAD)
            .setHttpRequestHeaders(spec.httpRequestHeaders + endpoint.headers)
            .setKey("$CACHE_SCHEMA:$trackId:${endpoint.renditionKey}")
            .build()
    }

    private val sessionCallback = object : MediaSession.Callback {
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
                radioSeedTrackId = null
            }
            if (mediaItem.mediaId != retriedTrackId) retriedTrackId = null
            container.vault.recordRecent(mediaItem.toTrack())
            pruneHistory()
            prefetchUpcoming()
            extendRadioIfNeeded()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) = extendRadioIfNeeded()

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) consecutiveFailures = 0
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                SleepScheduler.onTrackBoundaryPaused()
            }
        }

        override fun onPlayerError(error: PlaybackException) = recoverFromError(error)
    }

    private fun recoverFromError(error: PlaybackException) {
        val trackId = exo.currentMediaItem?.mediaId ?: return
        consecutiveFailures++

        if (isTransientFailure(error)) {
            val message = if (isConnectionError(error)) "مفيش اتصال بالإنترنت" else "يوتيوب مش بيرد دلوقتي"
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            return
        }
        if (consecutiveFailures >= MAX_CONSECUTIVE_ERRORS) {
            exo.pause()
            Toast.makeText(this, "التشغيل فشل أكتر من مرة. اتأكد من النت ودوس تشغيل.", Toast.LENGTH_SHORT).show()
            consecutiveFailures = 0
            return
        }
        if (retriedTrackId != trackId) {
            retriedTrackId = trackId
            container.resolver.invalidate(trackId)
            reprepareQueue(exo, resume = true)
            return
        }
        val title = exo.currentMediaItem?.mediaMetadata?.title ?: "track"
        Toast.makeText(this, "مش قادر أشغّل $title", Toast.LENGTH_SHORT).show()
        if (exo.hasNextMediaItem()) {
            exo.seekToNextMediaItem()
            exo.prepare()
            exo.play()
        }
    }

    private fun isConnectionError(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT

    private fun isTransientFailure(error: PlaybackException): Boolean {
        if (isConnectionError(error)) return true
        val httpError = generateSequence(error.cause) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()
        return httpError != null && (httpError.responseCode == 429 || httpError.responseCode >= 500)
    }

    private fun prefetchUpcoming() {
        val nextIdx = exo.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET } ?: return
        val nextId = exo.getMediaItemAt(nextIdx).mediaId
        if (container.offlineManager.localFile(nextId) != null) return
        container.resolver.prefetch(nextId)
    }

    private fun pruneHistory() {
        val idx = exo.currentMediaItemIndex
        if (idx > HISTORY_LIMIT + 10) exo.removeMediaItems(0, idx - HISTORY_LIMIT)
    }

    private fun extendRadioIfNeeded() {
        if (exo.repeatMode != Player.REPEAT_MODE_OFF || exo.mediaItemCount == 0) return
        if (exo.currentMediaItemIndex < exo.mediaItemCount - 2) return
        if (!shouldExtendRadio()) return
        val seedId = exo.currentMediaItem?.mediaId ?: return
        if (seedId == radioSeedTrackId) return
        radioSeedTrackId = seedId
        val epoch = queueEpoch

        serviceScope.launch {
            val related = withContext(Dispatchers.IO) {
                runCatching { container.resolver.relatedTracks(seedId) }.getOrDefault(emptyList())
            }
            val stillRelevant = epoch == queueEpoch &&
                exo.currentMediaItem?.mediaId == seedId &&
                exo.repeatMode == Player.REPEAT_MODE_OFF &&
                shouldExtendRadio()
            if (!stillRelevant) return@launch
            val existing = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it).mediaId }.toSet()
            val fresh = related.filter { it.id !in existing }.take(RADIO_APPEND_SIZE)
            if (fresh.isEmpty()) return@launch
            val endedWhileFetching = exo.playbackState == Player.STATE_ENDED && exo.playWhenReady
            exo.addMediaItems(fresh.map { it.toMediaItem() })
            if (endedWhileFetching) {
                exo.seekToNextMediaItem()
                exo.prepare()
                exo.play()
            }
        }
    }

    private fun shouldExtendRadio(): Boolean =
        container.vault.snapshot.value.autoplay || (exo.mediaItemCount > 0 && exo.getMediaItemAt(0).isRadioSeed())

    companion object {
        private val POST_PAYLOAD = byteArrayOf(0x78, 0)
        private const val RADIO_APPEND_SIZE = 10
        private const val HISTORY_LIMIT = 50
        private const val MAX_CONSECUTIVE_ERRORS = 3
        private const val CACHE_SCHEMA = "v2"
        private const val MAX_CACHE_BYTES = 512L * 1024 * 1024

        var activePlayer: ExoPlayer? = null
            private set

        private var cacheInstance: SimpleCache? = null

        @Synchronized
        private fun sharedMediaCache(context: Context): SimpleCache = cacheInstance ?: SimpleCache(
            File(context.cacheDir, "sonora_stream_cache"),
            LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
            StandaloneDatabaseProvider(context),
        ).also { cacheInstance = it }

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

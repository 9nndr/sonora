package com.anir.sonora.engine

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.anir.sonora.core.model.AudioQuality
import com.anir.sonora.core.model.Track
import com.anir.sonora.di.SonoraContainer
import com.anir.sonora.report.ErrorReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Compose-observable controller bridge between the UI and [AudioEngineService]. */
class EngineBridge(private val container: SonoraContainer) {
    var controller by mutableStateOf<MediaController?>(null)
        private set
    var activeTrack by mutableStateOf<Track?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var queue by mutableStateOf<List<Track>>(emptyList())
        private set
    var currentIndex by mutableIntStateOf(0)
        private set
    var shuffleEnabled by mutableStateOf(false)
        private set
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var errorMessage by mutableStateOf<String?>(null)
    var startingMix by mutableStateOf(false)
        private set

    private var appContext: Context? = null
    private var active = false
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val queuedCommands = ArrayDeque<(MediaController) -> Unit>()

    fun connect(context: Context) {
        appContext = context.applicationContext
        active = true
        ensureConnected()
    }

    fun disconnect() {
        active = false
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        controller = null
    }

    private fun ensureConnected() {
        val ctx = appContext ?: return
        if (!active || controllerFuture != null) return
        val token = SessionToken(ctx, ComponentName(ctx, AudioEngineService::class.java))
        val future = MediaController.Builder(ctx, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(ctrl: MediaController) {
                    if (controller === ctrl) {
                        controller = null
                        controllerFuture = null
                        ensureConnected()
                    }
                }
            })
            .buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) {
                MediaController.releaseFuture(future)
                return@addListener
            }
            val ctrl = runCatching { future.get() }.getOrNull()
            if (ctrl == null) {
                controllerFuture = null
                errorMessage = "مش قادر أوصل لمحرك الصوت"
                return@addListener
            }
            ctrl.addListener(listener)
            controller = ctrl
            mirror(ctrl, timelineChanged = true)
            while (queuedCommands.isNotEmpty()) queuedCommands.removeFirst().invoke(ctrl)
        }, ContextCompat.getMainExecutor(ctx))
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) =
            mirror(player, timelineChanged = events.contains(Player.EVENT_TIMELINE_CHANGED))

        override fun onPlayerError(error: PlaybackException) {
            val item = controller?.currentMediaItem
            val title = item?.mediaMetadata?.title
            ErrorReporter.log("playback", "player error ${error.errorCodeName} on ${item?.mediaId}: ${error.message}", error)
            errorMessage = if (title.isNullOrBlank()) {
                "مش قادر أشغّل الأغنية دي — المصدر رفض التشغيل"
            } else {
                "مش قادر أشغّل «$title» — المصدر رفض التشغيل، بجرّب تاني"
            }
        }
    }

    private fun mirror(player: Player, timelineChanged: Boolean) {
        activeTrack = player.currentMediaItem?.toTrack()
        isPlaying = player.isPlaying
        isBuffering = player.playbackState == Player.STATE_BUFFERING
        durationMs = player.duration.coerceAtLeast(0L)
        shuffleEnabled = player.shuffleModeEnabled
        repeatMode = player.repeatMode
        currentIndex = player.currentMediaItemIndex
        if (timelineChanged) {
            queue = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toTrack() }
        }
    }

    private fun withController(replaceQueue: Boolean = false, block: (MediaController) -> Unit) {
        val current = controller
        if (current != null) {
            block(current)
            return
        }
        if (replaceQueue) queuedCommands.clear()
        queuedCommands.addLast(block)
        ensureConnected()
    }

    fun playTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        shuffled: Boolean = false,
        asRadio: Boolean = false,
        playlistId: String? = null,
    ) {
        if (tracks.isEmpty()) return
        // A new queue ends any fixed list that was feeding the player, so the two never mix.
        QueueFeeder.clear()
        PlaybackTiming.mark()
        val tag = playlistId?.let { PlaylistLaunchTag(it, UUID.randomUUID().toString()) }
        val items = tracks.mapIndexed { idx, track -> track.toMediaItem(isRadioSeed = asRadio && idx == 0, playlistTag = tag) }
        withController(replaceQueue = true) { ctrl ->
            ctrl.shuffleModeEnabled = shuffled
            ctrl.setMediaItems(items, startIndex, 0L)
            ctrl.prepare()
            ctrl.play()
        }
    }

    fun startRadio(seed: Track) = playTracks(listOf(seed), asRadio = true)

    /** Off keeps a queue exactly as handed over: no radio extension, no songs from outside. */
    fun setRadioEnabled(enabled: Boolean) {
        RadioSwitch.enabled = enabled
    }

    /** Starts random, never-ending playback; [query] picks the mood it opens with. */
    fun startEndlessMix(query: String? = null) {
        if (startingMix) return
        startingMix = true
        container.appScope.launch {
            val snapshot = container.vault.snapshot.value
            val heard = snapshot.recentTracks.take(30).map { it.id }.toSet()
            val tracks = withContext(Dispatchers.IO) {
                if (query == null) fetchEndlessTracks(snapshot, null, heard)
                else runCatching { searchSongs(query).shuffled() }.getOrDefault(emptyList())
            }
            startingMix = false
            if (tracks.isEmpty()) {
                errorMessage = "مش قادر أبدأ الميكس اللانهائي. اتأكد من النت."
            } else {
                playTracks(tracks, asRadio = true)
                withController { it.repeatMode = Player.REPEAT_MODE_OFF }
            }
        }
    }

    fun playNext(track: Track) = withController { ctrl ->
        if (ctrl.mediaItemCount == 0) playTracks(listOf(track))
        else ctrl.addMediaItem(ctrl.currentMediaItemIndex + 1, track.toMediaItem())
    }

    fun addToQueue(track: Track) = withController { ctrl ->
        if (ctrl.mediaItemCount == 0) playTracks(listOf(track))
        else ctrl.addMediaItem(track.toMediaItem())
    }

    /** Stops playback and empties the queue, which also hides the player and its notification. */
    fun closePlayer() = withController { ctrl ->
        ctrl.stop()
        ctrl.clearMediaItems()
    }

    fun togglePlayPause() = withController { ctrl ->
        if (ctrl.isPlaying) {
            ctrl.pause()
        } else {
            if (ctrl.playbackState == Player.STATE_IDLE) ctrl.prepare()
            if (ctrl.playbackState == Player.STATE_ENDED) ctrl.seekToDefaultPosition()
            ctrl.play()
        }
    }

    fun clearUpcoming() = withController { ctrl ->
        val start = ctrl.currentMediaItemIndex + 1
        if (start < ctrl.mediaItemCount) ctrl.removeMediaItems(start, ctrl.mediaItemCount)
    }

    fun moveItem(from: Int, to: Int) = withController { ctrl ->
        if (from in 0 until ctrl.mediaItemCount && to in 0 until ctrl.mediaItemCount) {
            ctrl.moveMediaItem(from, to)
        }
    }

    fun setStreamQuality(quality: AudioQuality) {
        container.vault.setStreamQuality(quality)
        container.resolver.quality = quality
        AudioEngineService.reloadActiveQueue()
    }

    fun skipNext() = withController { it.seekToNext() }
    fun skipPrevious() = withController { it.seekToPrevious() }
    fun seekTo(positionMs: Long) = withController { it.seekTo(positionMs) }
    fun jumpToIndex(index: Int) = withController { it.seekTo(index, 0L); it.play() }
    fun removeAtIndex(index: Int) = withController { it.removeMediaItem(index) }
    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun cycleRepeatMode() = withController { ctrl ->
        ctrl.repeatMode = when (ctrl.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun currentPositionMs(): Long = controller?.currentPosition ?: 0L
}

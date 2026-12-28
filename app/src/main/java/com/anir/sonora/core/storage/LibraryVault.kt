package dev.sonora.player.core.storage

import dev.sonora.player.core.model.ArtistSummary
import dev.sonora.player.core.model.AudioQuality
import dev.sonora.player.core.model.DownloadTarget
import dev.sonora.player.core.model.CollectionSummary
import dev.sonora.player.core.model.EqualizerProfile
import dev.sonora.player.core.model.Track
import dev.sonora.player.core.model.UserPlaylist
import dev.sonora.player.core.model.VaultSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** Reactive on-device library repository. State mutates synchronously; disk writes are coalesced off-thread. */
class LibraryVault(directory: File) {
    private val store = VaultStore(directory)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushChannel = Channel<Unit>(Channel.CONFLATED)

    val loadState: VaultLoadState = store.read()
    val isCleanLoad: Boolean = loadState !is VaultLoadState.Corrupted

    private val _snapshot = MutableStateFlow(
        when (loadState) {
            is VaultLoadState.Ready -> loadState.snapshot
            else -> VaultSnapshot()
        }
    )
    val snapshot: StateFlow<VaultSnapshot> = _snapshot

    private val _writeError = MutableStateFlow<String?>(null)
    val writeError: StateFlow<String?> = _writeError

    val likedIds: StateFlow<Set<String>> = _snapshot
        .map { s -> s.liked.mapTo(HashSet()) { it.id } }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    val downloadedIds: StateFlow<Set<String>> = _snapshot
        .map { s -> s.downloads.mapTo(HashSet()) { it.id } }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    init {
        scope.launch {
            for (signal in flushChannel) {
                delay(COALESCE_MS)
                persistWithRetry()
            }
        }
    }

    fun isLiked(id: String) = _snapshot.value.liked.any { it.id == id }

    fun toggleLike(track: Track) = mutate { s ->
        if (s.liked.any { it.id == track.id }) s.copy(liked = s.liked.filterNot { it.id == track.id })
        else s.copy(liked = listOf(track) + s.liked)
    }

    fun createPlaylist(name: String, initialTracks: List<Track> = emptyList()): String {
        val id = UUID.randomUUID().toString()
        val now = clock()
        mutate { s ->
            s.copy(playlists = listOf(UserPlaylist(id, name.trim(), initialTracks, updatedAt = now, addedAt = now)) + s.playlists)
        }
        return id
    }

    fun renamePlaylist(id: String, name: String) = editPlaylist(id) { it.copy(name = name.trim()) }

    fun deletePlaylist(id: String) = mutate { s -> s.copy(playlists = s.playlists.filterNot { it.id == id }) }

    fun recordPlaylistPlay(id: String) = mutate { s ->
        val now = clock()
        s.copy(
            playlists = s.playlists.map { p ->
                if (p.id == id) p.copy(playCount = p.playCount + 1, lastPlayedAt = now) else p
            }
        )
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) = editPlaylist(playlistId) { p ->
        if (p.tracks.any { it.id == track.id }) p else p.copy(tracks = p.tracks + track)
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) = editPlaylist(playlistId) { p ->
        p.copy(tracks = p.tracks.filterNot { it.id == trackId })
    }

    fun reorderPlaylist(playlistId: String, fromIndex: Int, toIndex: Int) = editPlaylist(playlistId) { p ->
        if (fromIndex !in p.tracks.indices || toIndex !in p.tracks.indices) return@editPlaylist p
        val mutable = p.tracks.toMutableList()
        mutable.add(toIndex, mutable.removeAt(fromIndex))
        p.copy(tracks = mutable)
    }

    private fun editPlaylist(id: String, transform: (UserPlaylist) -> UserPlaylist) = mutate { s ->
        val now = clock()
        s.copy(playlists = s.playlists.map { if (it.id == id) transform(it).copy(updatedAt = now) else it })
    }

    fun toggleSavedCollection(collection: CollectionSummary) = mutate { s ->
        if (s.savedCollections.any { it.url == collection.url }) {
            s.copy(savedCollections = s.savedCollections.filterNot { it.url == collection.url })
        } else {
            s.copy(savedCollections = listOf(collection.copy(addedAt = clock())) + s.savedCollections)
        }
    }

    fun toggleFollowArtist(artist: ArtistSummary) = mutate { s ->
        if (s.followedArtists.any { it.url == artist.url }) {
            s.copy(followedArtists = s.followedArtists.filterNot { it.url == artist.url })
        } else {
            s.copy(followedArtists = listOf(artist.copy(addedAt = clock())) + s.followedArtists)
        }
    }

    fun recordRecent(track: Track) = mutate { s ->
        s.copy(recentTracks = (listOf(track) + s.recentTracks.filterNot { it.id == track.id }).take(MAX_RECENT))
    }

    fun clearRecent() = mutate { it.copy(recentTracks = emptyList()) }

    fun recordSearch(query: String) = mutate { s ->
        val trimmed = query.trim()
        s.copy(
            searchHistory = (listOf(trimmed) + s.searchHistory.filterNot { it.equals(trimmed, ignoreCase = true) })
                .take(MAX_SEARCHES)
        )
    }

    fun removeSearch(query: String) = mutate { it.copy(searchHistory = it.searchHistory - query) }

    fun clearSearchHistory() = mutate { it.copy(searchHistory = emptyList()) }

    fun enqueuePendingDownload(track: Track) = mutate { s ->
        if (s.pendingDownloads.any { it.id == track.id }) s
        else s.copy(pendingDownloads = s.pendingDownloads + track)
    }

    fun dropPendingDownload(id: String) = mutate { s ->
        s.copy(pendingDownloads = s.pendingDownloads.filterNot { it.id == id })
    }

    fun markDownloadComplete(track: Track, musicUri: String? = null) = mutate { s ->
        s.copy(
            musicDownloads = if (musicUri != null) s.musicDownloads + (track.id to musicUri) else s.musicDownloads - track.id,
            downloads = listOf(track) + s.downloads.filterNot { it.id == track.id },
            pendingDownloads = s.pendingDownloads.filterNot { it.id == track.id },
        )
    }

    fun removeDownload(id: String) = mutate { s ->
        s.copy(
            musicDownloads = s.musicDownloads - id,
            downloads = s.downloads.filterNot { it.id == id },
            pendingDownloads = s.pendingDownloads.filterNot { it.id == id },
        )
    }

    fun setCacheLimit(mb: Int) = mutate { it.copy(cacheLimitMb = mb) }
    fun setAutoplay(enabled: Boolean) = mutate { it.copy(autoplay = enabled) }
    fun setStreamQuality(quality: AudioQuality) =
        mutate { it.copy(streamQuality = quality, dataSaver = quality == AudioQuality.LOWEST) }
    fun setDownloadQuality(quality: AudioQuality) = mutate { it.copy(downloadQuality = quality) }
    fun setMp3Bitrate(kbps: Int) = mutate { it.copy(mp3BitrateKbps = kbps) }
    fun setDownloadTarget(target: DownloadTarget) = mutate { it.copy(downloadTarget = target) }
    fun setAutoBackup(enabled: Boolean) = mutate { it.copy(autoBackup = enabled) }
    fun setBlockAiGeneratedSongs(enabled: Boolean) = mutate { it.copy(blockAiGeneratedSongs = enabled) }
    fun updateEqualizer(transform: (EqualizerProfile) -> EqualizerProfile) = mutate { it.copy(equalizer = transform(it.equalizer)) }

    fun mergeFromBackup(incoming: VaultSnapshot) = mutate { current -> mergeVaults(current, incoming) }

    fun importPlaylist(name: String, tracks: List<Track>): String = createPlaylist(name, tracks.distinctBy { it.id })

    fun flushNow(): Boolean = writeOnce()

    private fun mutate(transform: (VaultSnapshot) -> VaultSnapshot) {
        _snapshot.updateAndGet(transform)
        flushChannel.trySend(Unit)
    }

    private suspend fun persistWithRetry() {
        repeat(RETRY_COUNT) { attempt ->
            if (writeOnce()) return
            delay(200L shl attempt)
        }
    }

    private fun writeOnce(): Boolean = try {
        store.write(_snapshot.value)
        _writeError.value = null
        true
    } catch (e: Exception) {
        _writeError.value = e.message ?: "Unable to save vault"
        false
    }

    private fun clock() = System.currentTimeMillis()

    companion object {
        private const val MAX_RECENT = 100
        private const val MAX_SEARCHES = 15
        private const val COALESCE_MS = 150L
        private const val RETRY_COUNT = 3
    }
}

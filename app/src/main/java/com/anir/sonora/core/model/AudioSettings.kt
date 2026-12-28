package com.anir.sonora.core.model

import kotlinx.serialization.Serializable

/** Audio EQ & SpatialBoost preferences persisted inside the user's vault. */
@Serializable
data class EqualizerProfile(
    val enabled: Boolean = false,
    val preset: String = "Flat",
    val bandsMb: List<Int> = emptyList(),
    val bassStrength: Int = 0,
    val virtualizerStrength: Int = 0,
    val loudnessGainMb: Int = 0,
    val spatialBoost: Boolean = false,
)

@Serializable
data class VaultSnapshot(
    val schemaVersion: Int = CURRENT_SCHEMA,
    val liked: List<Track> = emptyList(),
    val playlists: List<UserPlaylist> = emptyList(),
    val savedCollections: List<CollectionSummary> = emptyList(),
    val followedArtists: List<ArtistSummary> = emptyList(),
    val downloads: List<Track> = emptyList(),
    val pendingDownloads: List<Track> = emptyList(),
    val recentTracks: List<Track> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val autoplay: Boolean = true,
    val cacheLimitMb: Int = 512,
    val dataSaver: Boolean = false,
    val autoBackup: Boolean = true,
    /** Strict content filter: keeps AI-generated songs, AI covers and AI artist channels out of search, trending and playlists. */
    val blockAiGeneratedSongs: Boolean = true,
    val streamQuality: AudioQuality? = null,
    val downloadQuality: AudioQuality = AudioQuality.HIGHEST,
    val mp3BitrateKbps: Int = 192,
    val downloadTarget: DownloadTarget = DownloadTarget.APP,
    /** Track id to content URI for downloads saved in Music/Sonora. Device-specific, never backed up. */
    val musicDownloads: Map<String, String> = emptyMap(),
    val equalizer: EqualizerProfile = EqualizerProfile(),
) {
    /** Falls back to the old Hi-Res / Data Saver switch for vaults written before quality levels existed. */
    fun effectiveStreamQuality(): AudioQuality =
        streamQuality ?: if (dataSaver) AudioQuality.LOWEST else AudioQuality.HIGHEST

    fun isEmpty(): Boolean =
        liked.isEmpty() && playlists.isEmpty() && savedCollections.isEmpty() &&
            followedArtists.isEmpty() && recentTracks.isEmpty()

    companion object {
        const val CURRENT_SCHEMA = 2
    }
}

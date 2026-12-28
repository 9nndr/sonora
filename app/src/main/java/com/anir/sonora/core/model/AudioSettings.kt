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
    val dataSaver: Boolean = false,
    val autoLyrics: Boolean = true,
    val autoBackup: Boolean = true,
    val equalizer: EqualizerProfile = EqualizerProfile(),
) {
    fun isEmpty(): Boolean =
        liked.isEmpty() && playlists.isEmpty() && savedCollections.isEmpty() &&
            followedArtists.isEmpty() && recentTracks.isEmpty()

    companion object {
        const val CURRENT_SCHEMA = 2
    }
}

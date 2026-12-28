package com.anir.sonora.core.model

import kotlinx.serialization.Serializable

@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Long = -1,
    val artworkUrl: String? = null,
    val artistUrl: String? = null,
    val officialSource: Boolean = false,
)

@Serializable
data class UserPlaylist(
    val id: String,
    val name: String,
    val tracks: List<Track> = emptyList(),
    val updatedAt: Long = 0,
    val addedAt: Long = 0,
    val playCount: Long = 0,
    val lastPlayedAt: Long = 0,
)

fun List<UserPlaylist>.featuredPlaylists(): List<UserPlaylist> = asSequence()
    .filter { it.tracks.isNotEmpty() }
    .sortedWith(
        compareByDescending<UserPlaylist> { it.playCount }
            .thenByDescending { it.lastPlayedAt }
            .thenByDescending { it.addedAt }
    )
    .take(2)
    .toList()

@Serializable
data class ArtistSummary(
    val url: String,
    val name: String,
    val artworkUrl: String? = null,
    val subscribers: Long = -1,
    val addedAt: Long = 0,
)

@Serializable
data class CollectionSummary(
    val url: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val isAlbum: Boolean = true,
    val addedAt: Long = 0,
)

sealed interface CatalogEntry {
    data class TrackEntry(val track: Track) : CatalogEntry
    data class ArtistEntry(val artist: ArtistSummary) : CatalogEntry
    data class CollectionEntry(val collection: CollectionSummary) : CatalogEntry
}

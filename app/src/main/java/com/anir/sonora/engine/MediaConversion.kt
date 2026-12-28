package dev.sonora.player.engine

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import dev.sonora.player.core.common.LruMemoryCache
import dev.sonora.player.core.model.Track

const val SONORA_URI_SCHEME = "sonora"
private const val KEY_DURATION_SEC = "duration_sec"
private const val KEY_ARTIST_URL = "artist_url"
private const val KEY_IS_RADIO = "is_radio"
private const val KEY_PLAYLIST_ID = "playlist_id"
private const val KEY_PLAYLIST_TOKEN = "playlist_token"

data class PlaylistLaunchTag(val playlistId: String, val token: String)

private val trackRegistry = LruMemoryCache<String, Track>(2000)

fun sonoraTrackUri(trackId: String): Uri =
    Uri.Builder().scheme(SONORA_URI_SCHEME).authority("track").appendPath(trackId).build()

fun Track.toMediaItem(isRadioSeed: Boolean = false, playlistTag: PlaylistLaunchTag? = null): MediaItem {
    trackRegistry[id] = this
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(sonoraTrackUri(id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(artworkUrl?.let(Uri::parse))
                .setExtras(
                    Bundle().apply {
                        putLong(KEY_DURATION_SEC, durationSec)
                        putString(KEY_ARTIST_URL, artistUrl)
                        putBoolean(KEY_IS_RADIO, isRadioSeed)
                        if (playlistTag != null) {
                            putString(KEY_PLAYLIST_ID, playlistTag.playlistId)
                            putString(KEY_PLAYLIST_TOKEN, playlistTag.token)
                        }
                    }
                )
                .build()
        )
        .build()
}

fun MediaItem.isRadioSeed(): Boolean = mediaMetadata.extras?.getBoolean(KEY_IS_RADIO, false) == true

fun MediaItem.playlistTag(): PlaylistLaunchTag? {
    val extras = mediaMetadata.extras ?: return null
    val id = extras.getString(KEY_PLAYLIST_ID) ?: return null
    val token = extras.getString(KEY_PLAYLIST_TOKEN) ?: return null
    return PlaylistLaunchTag(id, token)
}

fun MediaItem.toTrack(): Track = trackRegistry[mediaId] ?: Track(
    id = mediaId,
    title = mediaMetadata.title?.toString().orEmpty(),
    artist = mediaMetadata.artist?.toString().orEmpty(),
    durationSec = mediaMetadata.extras?.getLong(KEY_DURATION_SEC, -1) ?: -1,
    artworkUrl = mediaMetadata.artworkUri?.toString(),
    artistUrl = mediaMetadata.extras?.getString(KEY_ARTIST_URL),
)

package com.anir.sonora.core.network

import com.anir.sonora.core.common.AiMusicFilter
import com.anir.sonora.core.common.isValidTrackId
import com.anir.sonora.core.model.ArtistSummary
import com.anir.sonora.core.model.CatalogEntry
import com.anir.sonora.core.model.CollectionSummary
import com.anir.sonora.core.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.net.URI

/** Catalog facade over NewPipeExtractor's YouTube Music service. Blocking calls must run on IO. */
object MusicCatalog {
    const val FILTER_SONGS = YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
    const val FILTER_VIDEOS = YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS
    const val FILTER_ARTISTS = YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS
    const val FILTER_ALBUMS = YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS
    const val FILTER_PLAYLISTS = YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS

    private val service get() = ServiceList.YouTube
    private val allowedHosts = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be",
    )
    private const val MAX_COLLECTION_PAGES = 10

    class PagedSearch(query: String, private val filter: String) {
        private val extractor: SearchExtractor = service.getSearchExtractor(query, listOf(filter), "")
        private var nextPage: Page? = null
        private var started = false
        var hasMore = true
            private set

        fun next(): List<CatalogEntry> {
            val page = if (!started) {
                extractor.fetchPage()
                started = true
                extractor.initialPage
            } else {
                extractor.getPage(nextPage ?: return emptyList())
            }
            nextPage = page.nextPage
            hasMore = page.hasNextPage()
            return page.items.mapNotNull { it.toCatalogEntry(isAlbum = filter == FILTER_ALBUMS) }.filterNot { it.isAiBlocked() }
        }
    }

    data class CombinedResults(
        val tracks: List<Track>,
        val artists: List<ArtistSummary>,
        val albums: List<CollectionSummary>,
        val playlists: List<CollectionSummary>,
    )

    suspend fun searchCombined(query: String): CombinedResults = coroutineScope {
        fun fetch(filter: String) = async(Dispatchers.IO) {
            runCatching { PagedSearch(query, filter).next() }.getOrDefault(emptyList())
        }
        // Songs come from YouTube's own search endpoint. The extractor answered his phone with an
        // HTML page where JSON was expected, so it is only the fallback for an empty answer here.
        val tracks = async(Dispatchers.IO) {
            val direct = runCatching { InnerTubeApi.searchSongs(query) }.getOrDefault(emptyList())
            if (direct.isNotEmpty()) {
                direct.map {
                    Track(
                        id = it.id,
                        title = it.title,
                        artist = it.artist,
                        durationSec = if (it.durationSec > 0) it.durationSec.toLong() else -1L,
                        artworkUrl = it.artworkUrl,
                    )
                }
            } else {
                runCatching { PagedSearch(query, FILTER_SONGS).next() }.getOrDefault(emptyList())
            }
        }
        val artists = fetch(FILTER_ARTISTS)
        val albums = fetch(FILTER_ALBUMS)
        val playlists = fetch(FILTER_PLAYLISTS)
        CombinedResults(
            tracks = tracks.await().mapNotNull {
                when (it) {
                    is Track -> it
                    is CatalogEntry.TrackEntry -> it.track
                    else -> null
                }
            },
            artists = artists.await().filterIsInstance<CatalogEntry.ArtistEntry>().map { it.artist },
            albums = albums.await().filterIsInstance<CatalogEntry.CollectionEntry>().map { it.collection },
            playlists = playlists.await().filterIsInstance<CatalogEntry.CollectionEntry>().map { it.collection },
        )
    }

    fun autocomplete(query: String): List<String> =
        service.suggestionExtractor.suggestionList(query)

    fun fetchStreamInfo(videoId: String): StreamInfo =
        StreamInfo.getInfo(service, "https://www.youtube.com/watch?v=$videoId")

    fun trackFromStreamInfo(info: StreamInfo): Track = Track(
        id = info.id,
        title = info.name,
        artist = stripTopicSuffix(info.uploaderName),
        durationSec = info.duration,
        artworkUrl = selectBestArtwork(info.thumbnails, info.id),
        artistUrl = info.uploaderUrl,
    )

    data class ArtistProfile(
        val artist: ArtistSummary,
        val bannerUrl: String?,
        val popularTracks: List<Track>,
        val discography: List<CollectionSummary>,
        val videos: List<Track>,
    )

    suspend fun loadArtistProfile(url: String, nameHint: String): ArtistProfile = coroutineScope {
        val channelDeferred = async(Dispatchers.IO) { runCatching { ChannelInfo.getInfo(service, url) }.getOrNull() }
        val popularDeferred = async(Dispatchers.IO) {
            runCatching {
                val results = PagedSearch(nameHint, FILTER_SONGS).next()
                    .filterIsInstance<CatalogEntry.TrackEntry>().map { it.track }
                val own = results.filter { it.artistUrl == url || it.artist.contains(nameHint, ignoreCase = true) }
                own.ifEmpty { results.take(5) }.take(10)
            }.getOrDefault(emptyList())
        }
        val channel = channelDeferred.await()
        val displayName = channel?.name?.let(::stripTopicSuffix) ?: nameHint
        val discographyDeferred = async(Dispatchers.IO) {
            runCatching {
                val tab = channel?.tabs?.firstOrNull { it.contentFilters.contains(ChannelTabs.ALBUMS) }
                    ?: return@runCatching emptyList<CollectionSummary>()
                ChannelTabInfo.getInfo(service, tab).relatedItems
                    .mapNotNull { (it as? PlaylistInfoItem)?.toCollection(isAlbum = true) }
            }.getOrDefault(emptyList()).ifEmpty {
                runCatching {
                    PagedSearch(displayName, FILTER_ALBUMS).next()
                        .filterIsInstance<CatalogEntry.CollectionEntry>().map { it.collection }
                        .filter { it.subtitle.contains(displayName, ignoreCase = true) }
                }.getOrDefault(emptyList())
            }
        }
        val videosDeferred = async(Dispatchers.IO) {
            runCatching {
                val tab = channel?.tabs?.firstOrNull { it.contentFilters.contains(ChannelTabs.VIDEOS) }
                    ?: return@runCatching emptyList<Track>()
                ChannelTabInfo.getInfo(service, tab).relatedItems
                    .mapNotNull { (it as? StreamInfoItem)?.toTrack() }.take(12)
            }.getOrDefault(emptyList())
        }

        ArtistProfile(
            artist = ArtistSummary(
                url = url,
                name = displayName,
                artworkUrl = channel?.avatars?.let(::largestImageUrl),
                subscribers = channel?.subscriberCount ?: -1,
            ),
            bannerUrl = channel?.banners?.let(::largestImageUrl),
            popularTracks = popularDeferred.await().filterNot { it.isAiBlocked() },
            discography = discographyDeferred.await().filterNot { it.isAiBlocked() },
            videos = videosDeferred.await().filterNot { it.isAiBlocked() },
        )
    }

    data class CollectionDetail(val summary: CollectionSummary, val tracks: List<Track>)

    suspend fun loadCollection(url: String, hint: CollectionSummary?): CollectionDetail = withContext(Dispatchers.IO) {
        val normalized = url.replace("music.youtube.com", "www.youtube.com")
        val info = PlaylistInfo.getInfo(service, normalized)
        val tracks = info.relatedItems.mapNotNull { it.toTrack() }.toMutableList()
        var next = info.nextPage
        var pageCount = 0
        while (Page.isValid(next) && pageCount < MAX_COLLECTION_PAGES) {
            val extra = PlaylistInfo.getMoreItems(service, normalized, next)
            tracks += extra.items.mapNotNull { it.toTrack() }
            next = extra.nextPage
            pageCount++
        }
        val summary = CollectionSummary(
            url = url,
            title = hint?.title?.takeIf { it.isNotBlank() }
                ?: info.name.replace(Regex("""^(Album|EP|Single)\s+[–-]\s+"""), ""),
            subtitle = hint?.subtitle?.takeIf { it.isNotBlank() } ?: stripTopicSuffix(info.uploaderName),
            artworkUrl = hint?.artworkUrl ?: largestImageUrl(info.thumbnails) ?: tracks.firstOrNull()?.artworkUrl,
            isAlbum = hint?.isAlbum ?: true,
        )
        CollectionDetail(summary, tracks.distinctBy { it.id }.filterNot { it.isAiBlocked() })
    }

    fun fetchTrending(): List<Track> {
        val extractor = service.kioskList.getExtractorById("trending_music", null)
        extractor.fetchPage()
        return extractor.initialPage.items.mapNotNull { (it as? StreamInfoItem)?.toTrack() }.filterNot { it.isAiBlocked() }
    }

    fun extractVideoId(text: String): String? =
        Regex("""https?://\S+""").findAll(text).firstNotNullOfOrNull { parseYouTubeUrl(it.value) }

    private fun parseYouTubeUrl(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trimEnd('.', ',', ')', '!')) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in allowedHosts) return null
        val segments = uri.path.orEmpty().trim('/').split('/')
        val candidate = when {
            host == "youtu.be" -> segments.firstOrNull()
            segments.firstOrNull() in setOf("shorts", "embed", "live") -> segments.getOrNull(1)
            else -> uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
        }
        return candidate?.takeIf(::isValidTrackId)
    }

    fun InfoItem.toCatalogEntry(isAlbum: Boolean): CatalogEntry? = when (this) {
        is StreamInfoItem -> toTrack()?.let { CatalogEntry.TrackEntry(it) }
        is ChannelInfoItem -> CatalogEntry.ArtistEntry(
            ArtistSummary(url = url, name = stripTopicSuffix(name), artworkUrl = largestImageUrl(thumbnails))
        )
        is PlaylistInfoItem -> CatalogEntry.CollectionEntry(toCollection(isAlbum))
        else -> null
    }

    fun StreamInfoItem.toTrack(): Track? {
        if (streamType == StreamType.LIVE_STREAM) return null
        val id = runCatching { service.streamLHFactory.getId(url) }.getOrNull() ?: return null
        return Track(
            id = id,
            title = name,
            artist = stripTopicSuffix(uploaderName),
            durationSec = duration,
            artworkUrl = selectBestArtwork(thumbnails, id),
            artistUrl = uploaderUrl,
            officialSource = isUploaderVerified || uploaderName.orEmpty().endsWith(" - Topic"),
        )
    }

    private fun PlaylistInfoItem.toCollection(isAlbum: Boolean) = CollectionSummary(
        url = url,
        title = name,
        subtitle = stripTopicSuffix(uploaderName),
        artworkUrl = largestImageUrl(thumbnails),
        isAlbum = isAlbum,
    )

    private fun Track.isAiBlocked(): Boolean = AiMusicFilter.isAiGenerated(title, artist)

    private fun CollectionSummary.isAiBlocked(): Boolean = AiMusicFilter.isAiGenerated(title, subtitle)

    private fun CatalogEntry.isAiBlocked(): Boolean = when (this) {
        is CatalogEntry.TrackEntry -> track.isAiBlocked()
        is CatalogEntry.ArtistEntry -> AiMusicFilter.isAiGenerated(artist.name)
        is CatalogEntry.CollectionEntry -> collection.isAiBlocked()
    }

    private fun stripTopicSuffix(name: String?): String = name.orEmpty().removeSuffix(" - Topic")

    private fun largestImageUrl(images: List<Image>): String? =
        images.maxByOrNull { it.height }?.url?.let(::requestHighRes)

    private fun selectBestArtwork(images: List<Image>, id: String): String =
        largestImageUrl(images) ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"

    private fun requestHighRes(url: String): String =
        url.replace(Regex("""=w\d+-h\d+[^/]*$"""), "=w544-h544-l90-rj")
            .replace(Regex("""=s\d+[^/]*$"""), "=s544")
}

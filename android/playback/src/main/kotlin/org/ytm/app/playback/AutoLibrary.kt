package org.ytm.app.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import kotlinx.coroutines.CancellationException
import org.ytm.app.core.Covers
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.DownloadStatus
import kotlinx.coroutines.flow.first
import uniffi.ytm_ffi.AiMixResult
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.SearchScope
import uniffi.ytm_ffi.ShelfKind
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import java.util.concurrent.ConcurrentHashMap

/**
 * What Android Auto (and Android Automotive) browse: Home, Library and Downloads as tabs, then
 * playlists, albums and artists as folders of songs. Picking a song plays it with the rest of
 * the list it was in after it, as tapping a song on the phone does; a playlist keeps filling
 * the queue past what was listed. Search and "play … on Tarane" go through YouTube Music's search.
 */
internal class AutoLibrary(private val context: Context, private val music: MusicRepository) {
    /** The songs each list last showed, so a song picked from one can be played with the rest. */
    private val lists = ConcurrentHashMap<String, List<Track>>()

    fun root(): MediaItem = folder(ROOT, "Tarane")

    /** Folders show as a grid, songs as a list, and search is offered. */
    fun rootExtras(): Bundle = Bundle().apply {
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        putBoolean(SEARCH_SUPPORTED, true)
    }

    suspend fun children(parent: String): List<MediaItem> = when (parent) {
        ROOT -> listOf(folder(HOME, "Home"), folder(LIBRARY, "Library"), folder(DOWNLOADS, "Downloads"))
        HOME -> home()
        LIBRARY -> library()
        else -> songs(parent, tracksOf(parent))
    }

    /** Home's first shelves: their playlists, albums and artists as folders and their songs, under each shelf's title. */
    private suspend fun home(): List<MediaItem> =
        music.client().home(null).shelves.take(8).withIndex().flatMap { (i, shelf) ->
            val parent = "$SHELF$i"
            when (val kind = shelf.kind) {
                is ShelfKind.Songs -> songs(parent, kind.tracks.take(20), shelf.title)
                is ShelfKind.Cards -> {
                    val cards = kind.cards.take(12)
                    lists[parent] = visible(cards.mapNotNull { (it.target as? Target.Song)?.track })
                    cards.mapNotNull { card ->
                        when (val target = card.target) {
                            is Target.Song -> target.track.takeIf { it in lists[parent].orEmpty() }?.let { song(parent, it, shelf.title) }
                            else -> folder(card, shelf.title)
                        }
                    }
                }
            }
        }

    /** Liked songs, then your playlists, albums and artists. Empty until you sign in on the phone. */
    private suspend fun library(): List<MediaItem> {
        val library = try {
            music.client().library()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        }
        return listOf(folder("$PLAYLIST$LIKED", "Liked songs", group = "Your music")) +
            library.playlists.mapNotNull { folder(it, "Playlists") } +
            library.albums.mapNotNull { folder(it, "Albums") } +
            library.artists.mapNotNull { folder(it, "Artists") }
    }

    /** The songs a folder holds, fetched again each time it's opened. */
    private suspend fun tracksOf(parent: String): List<Track> {
        val client = music.client()
        return when {
            parent == DOWNLOADS -> music.downloads.rows.first()
                .filter { it.status == DownloadStatus.DONE }.sortedByDescending { it.queuedAt }.map { it.track() }
            parent.startsWith(PLAYLIST) -> {
                val page = client.playlist(parent.removePrefix(PLAYLIST))
                val collection = page.collection
                val tracks = collection.entries.map { it.track }.toMutableList()
                var next = page.continuation
                try {
                    // Enough to pick from; playing one keeps filling the queue with the rest.
                    while (next != null && tracks.size < LISTED) {
                        val more = client.playlistMore(next)
                        next.destroy()
                        next = more.continuation
                        tracks += more.entries.map { it.track }
                    }
                } finally {
                    next?.destroy()
                    collection.destroy()
                }
                tracks
            }
            parent.startsWith(ALBUM) -> client.album(parent.removePrefix(ALBUM)).let { album ->
                try { album.entries.map { it.track } } finally { album.destroy() }
            }
            parent.startsWith(ARTIST) -> client.artist(parent.removePrefix(ARTIST)).top
            else -> lists[parent].orEmpty()
        }
    }

    /** Songs, then albums, playlists and artists, for a search. */
    suspend fun search(query: String): List<MediaItem> {
        val results = music.client().search(query, SearchScope.EVERYWHERE)
        return songs("$SEARCH$query", results.tracks.take(20), "Songs") +
            results.albums.take(8).mapNotNull { folder(it, "Albums") } +
            results.playlists.take(8).mapNotNull { folder(it, "Playlists") } +
            results.artists.take(8).mapNotNull { folder(it, "Artists") }
    }

    /**
     * What to play for a song picked in the car: its list, from it on, with the list's playlist so the
     * queue keeps filling. Offline, only the songs on the phone, from it or the next one that's there.
     */
    suspend fun queueFor(mediaId: String): Pair<List<MediaItem>, Int>? {
        val (parent, id) = mediaId.removePrefix(SONG).let { it.substringBeforeLast(SEP) to it.substringAfterLast(SEP) }
        val songs = lists[parent] ?: visible(tracksOf(parent)).also { lists[parent] = it }
        val start = songs.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return null
        return playable(songs, start, parent.takeIf { it.startsWith(PLAYLIST) }?.removePrefix(PLAYLIST))
    }

    /**
     * A spoken request in the car. With Make a Mix on, it goes through the same AI mix
     * pipeline as the phone, and its verified songs start through the media session. No
     * listening history is sent: in the car there is no way to ask, so the artists are always
     * empty. Anything unavailable or unverified falls back to an ordinary YouTube Music search.
     */
    suspend fun voice(query: String): Pair<List<MediaItem>, Int>? {
        if (music.settings.current.aiMix) {
            try {
                val mix = music.client().aiMakeMix(query, emptyList(), music.settings.current.hideExplicit)
                if (mix is AiMixResult.Songs && mix.tracks.isNotEmpty()) {
                    playable(visible(mix.tracks), 0, null)?.let { return it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline, no key or a provider error: the ordinary search below still works.
            }
        }
        val songs = visible(music.client().search(query, SearchScope.EVERYWHERE).tracks)
        return playable(songs, 0, null)
    }

    private fun playable(songs: List<Track>, start: Int, playlist: String?): Pair<List<MediaItem>, Int>? {
        val offline = music.playableOffline.value
        val list = if (offline == null) songs else songs.filter { it.id in offline }
        val first = if (offline == null) start else songs.drop(start).firstOrNull { it.id in offline }?.let(list::indexOf) ?: return null
        if (list.isEmpty()) return null
        return list.map { it.asMediaItem(playlist) } to first
    }

    private fun songs(parent: String, tracks: List<Track>, group: String? = null): List<MediaItem> {
        val shown = visible(tracks)
        lists[parent] = shown
        return shown.map { song(parent, it, group) }
    }

    private fun song(parent: String, track: Track, group: String?): MediaItem =
        MediaItem.Builder().setMediaId("$SONG$parent$SEP${track.id}").setMediaMetadata(
            MediaMetadata.Builder().setTitle(track.title).setArtist(track.artists.joinToString { it.name })
                .setAlbumTitle(track.album?.name).setArtworkUri(art(track.thumbs))
                .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(grouped(group)).build(),
        ).build()

    private fun folder(card: Card, group: String?): MediaItem? {
        val (prefix, id, type) = when (val target = card.target) {
            is Target.Playlist -> Triple(PLAYLIST, target.id, MediaMetadata.MEDIA_TYPE_PLAYLIST)
            is Target.Album -> Triple(ALBUM, target.id, MediaMetadata.MEDIA_TYPE_ALBUM)
            is Target.Artist -> Triple(ARTIST, target.id, MediaMetadata.MEDIA_TYPE_ARTIST)
            else -> return null
        }
        return folder(prefix + id, card.title, card.subtitle.takeIf(String::isNotBlank), art(card.thumbs), group, type)
    }

    private fun folder(
        id: String,
        title: String,
        subtitle: String? = null,
        art: Uri? = null,
        group: String? = null,
        type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
    ): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle).setArtworkUri(art)
            .setIsBrowsable(true).setIsPlayable(false).setMediaType(type).setExtras(grouped(group)).build(),
    ).build()

    /** Songs hidden on the phone (Hide explicit) are hidden in the car too. */
    private fun visible(tracks: List<Track>) =
        if (music.settings.current.hideExplicit) tracks.filterNot { it.explicit } else tracks

    /** The car reads covers through [ArtworkProvider]; it can't fetch web addresses itself. */
    private fun art(thumbs: List<Thumb>): Uri? = Covers.url(thumbs, Covers.LARGE)?.let { ArtworkProvider.uri(context, it) }

    private fun grouped(group: String?) = group?.let {
        Bundle().apply { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, it) }
    }

    companion object {
        const val ROOT = "root"
        private const val HOME = "home"
        private const val LIBRARY = "library"
        private const val DOWNLOADS = "downloads"
        private const val PLAYLIST = "playlist:"
        private const val ALBUM = "album:"
        private const val ARTIST = "artist:"
        private const val SHELF = "shelf:"
        private const val SEARCH = "search:"
        /** A song in the car's lists: `song|<the list it's in>|<video id>`. */
        const val SONG = "song|"
        private const val SEP = '|'
        private const val LIKED = "LM"
        /** How many of a playlist's songs a folder lists. */
        private const val LISTED = 300
        /** The browser-service hint that tells the car it may search. */
        private const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
    }
}

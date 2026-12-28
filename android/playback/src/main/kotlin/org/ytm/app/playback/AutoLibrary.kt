package org.ytm.app.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.ytm.app.core.AccountProfile
import org.ytm.app.core.Covers
import org.ytm.app.core.DownloadStatus
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ProfileProvider
import org.ytm.app.core.SmartPlaylistKind
import org.ytm.app.core.buildSmartPlaylist
import org.ytm.app.core.isLocalTrackId
import org.ytm.app.core.scanLocalAudioTracks
import org.ytm.app.core.track
import uniffi.ytm_ffi.AiMixResult
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.SearchScope
import uniffi.ytm_ffi.ShelfKind
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.YtmClient
import java.util.concurrent.ConcurrentHashMap

/** Returns the provider-specific Liked Songs playlist ID for Android Auto browsing. */
internal fun autoLikedPlaylistId(provider: ProfileProvider): String =
    if (provider == ProfileProvider.SPOTIFY) AutoLibrary.SPOTIFY_LIKED else AutoLibrary.YTM_LIKED

/** Formats a secondary profile's folder label for Android Auto's Library view. */
internal fun autoProfileFolderTitle(profile: AccountProfile): String =
    when (profile.provider) {
        ProfileProvider.SPOTIFY ->
            if (profile.name.contains("spotify", ignoreCase = true)) profile.name
            else "Spotify · ${profile.name}"
        ProfileProvider.YOUTUBE_MUSIC -> profile.name
    }

/**
 * Parsed target for a profile-scoped Android Auto folder (`prof:<profileId>:<kind>:<itemId>`).
 */
internal data class ProfileFolderTarget(
    val profileId: String,
    val kind: String,
    val itemId: String,
)

internal fun encodeProfileFolderId(profileId: String, kind: String, itemId: String): String =
    "${AutoLibrary.PROFILE_ITEM}$profileId::$kind::$itemId"

internal fun parseProfileFolderId(parent: String): ProfileFolderTarget? {
    if (!parent.startsWith(AutoLibrary.PROFILE_ITEM)) return null
    val rest = parent.removePrefix(AutoLibrary.PROFILE_ITEM)
    val first = rest.indexOf("::")
    if (first <= 0) return null
    val second = rest.indexOf("::", first + 2)
    if (second <= first + 2) return null
    val profileId = rest.substring(0, first)
    val kind = rest.substring(first + 2, second)
    val itemId = rest.substring(second + 2)
    if (itemId.isBlank()) return null
    return ProfileFolderTarget(profileId, kind, itemId)
}

/**
 * What Android Auto (and Android Automotive) browse:
 * - Four root tabs: **Home**, **Smart mixes**, **Library**, and **Downloads**
 * - **Smart mixes**: Most Played, Forgotten Favorites, Recently Added, and Offline Ready
 * - **Library**: Active profile's Liked songs, playlists, albums, artists, saved sessions, AND
 *   browsable folders for every secondary Spotify / YouTube Music profile on the device
 * - **Downloads**: Downloaded tracks, Offline Ready mix (downloads + whole song cache), and
 *   Local on-device music (when audio permission is granted)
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

    suspend fun children(parent: String): List<MediaItem> = when {
        parent == ROOT -> listOf(
            folder(HOME, "Home"),
            folder(SMART_ROOT, "Smart mixes"),
            folder(LIBRARY, "Library"),
            folder(DOWNLOADS, "Downloads"),
        )
        parent == HOME -> home()
        parent == SMART_ROOT -> smartMixes()
        parent == LIBRARY -> library()
        parent == DOWNLOADS -> downloads()
        parent.startsWith(PROFILE_ROOT) -> profileLibrary(parent.removePrefix(PROFILE_ROOT))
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

    /** Dynamic Smart Auto-Playlists computed on-device from listening history & offline cache. */
    private suspend fun smartMixes(): List<MediaItem> {
        val plays = runCatching { music.plays.since(0) }.getOrDefault(emptyList())
        val offline = runCatching { music.songsOnPhone.first() }.getOrDefault(emptyList())
        return SmartPlaylistKind.entries.map { kind ->
            val tracks = visible(buildSmartPlaylist(kind, plays, offline))
            val folderId = "$SMART${kind.id}"
            lists[folderId] = tracks
            val countLabel = if (tracks.isEmpty()) "No songs yet" else "${tracks.size} song${if (tracks.size == 1) "" else "s"}"
            folder(
                id = folderId,
                title = kind.title,
                subtitle = "$countLabel · ${kind.subtitle}",
                art = tracks.firstOrNull()?.let { art(it.thumbs) },
                group = "Smart auto-playlists",
                type = MediaMetadata.MEDIA_TYPE_PLAYLIST,
            )
        }
    }

    /**
     * Active profile's library (supporting both YouTube Music and Spotify), plus saved sessions
     * and browsable folders for any additional Spotify / YouTube Music profiles.
     */
    private suspend fun library(): List<MediaItem> {
        val state = music.profiles.state.value
        val active = music.profiles.activeProfile()
        val items = mutableListOf<MediaItem>()

        // Secondary profiles (e.g. Spotify profile when YouTube Music is active, or vice versa)
        val others = state.profiles.filter { it.id != active.id }
        val spotifyOthers = others.filter { it.provider == ProfileProvider.SPOTIFY }
        val ytmOthers = others.filter { it.provider != ProfileProvider.SPOTIFY }
        (spotifyOthers + ytmOthers).forEach { profile ->
            val group = if (profile.provider == ProfileProvider.SPOTIFY) "Spotify libraries" else "Other accounts"
            items += folder(
                id = "$PROFILE_ROOT${profile.id}",
                title = autoProfileFolderTitle(profile),
                subtitle = profile.provider.label,
                art = profile.photo?.let { ArtworkProvider.uri(context, it) },
                group = group,
                type = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            )
        }

        // Active profile's library
        val activeLibrary = try {
            music.client().library()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (activeLibrary != null) {
            val likedId = autoLikedPlaylistId(active.provider)
            val likedGroup = if (active.provider == ProfileProvider.SPOTIFY) "Spotify" else "Your music"
            items += folder("$PLAYLIST$likedId", "Liked songs", subtitle = active.provider.label, group = likedGroup, type = MediaMetadata.MEDIA_TYPE_PLAYLIST)
            items += activeLibrary.playlists.mapNotNull { folder(it, "Playlists") }
            items += activeLibrary.albums.mapNotNull { folder(it, "Albums") }
            items += activeLibrary.artists.mapNotNull { folder(it, "Artists") }
        }

        // Saved listening sessions
        val sessions = runCatching { music.sessions.all().filterNot { it.deleted || it.songs.isEmpty() } }.getOrDefault(emptyList())
        sessions.take(12).forEach { session ->
            val sessionTracks = visible(session.songs.map { it.track() })
            val folderId = "$SESSION${session.id}"
            lists[folderId] = sessionTracks
            items += folder(
                id = folderId,
                title = session.name,
                subtitle = "${sessionTracks.size} songs",
                art = sessionTracks.firstOrNull()?.let { art(it.thumbs) },
                group = "Saved sessions",
                type = MediaMetadata.MEDIA_TYPE_PLAYLIST,
            )
        }
        return items
    }

    /** Secondary profile's library (e.g. Spotify profile's Liked Songs, playlists, albums, artists). */
    private suspend fun profileLibrary(profileId: String): List<MediaItem> {
        val profile = music.profiles.state.value.profiles.firstOrNull { it.id == profileId } ?: return emptyList()
        val library = try {
            music.clientForProfile(profileId).library()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        }
        val likedId = autoLikedPlaylistId(profile.provider)
        val group = profile.provider.label
        val out = mutableListOf<MediaItem>()
        out += folder(
            id = encodeProfileFolderId(profileId, "playlist", likedId),
            title = "Liked songs",
            subtitle = profile.name,
            group = group,
            type = MediaMetadata.MEDIA_TYPE_PLAYLIST,
        )
        out += library.playlists.mapNotNull { profileFolder(profileId, it, "Playlists") }
        out += library.albums.mapNotNull { profileFolder(profileId, it, "Albums") }
        out += library.artists.mapNotNull { profileFolder(profileId, it, "Artists") }
        return out
    }

    /**
     * Downloads tab: quick offline folders (Offline Ready mix, Local device music) followed by
     * all downloaded tracks directly playable with zero signal.
     */
    private suspend fun downloads(): List<MediaItem> {
        val downloaded = music.downloads.rows.first()
            .filter { it.status == DownloadStatus.DONE }
            .sortedByDescending { it.queuedAt }
            .map { it.track() }
        val offlineAll = runCatching { music.songsOnPhone.first() }.getOrDefault(downloaded)
        val localTracks = runCatching { scanLocalAudioTracks(context) }.getOrDefault(emptyList())

        val items = mutableListOf<MediaItem>()
        if (offlineAll.size > downloaded.size) {
            val folderId = "$SMART${SmartPlaylistKind.OFFLINE_READY.id}"
            val shown = visible(offlineAll)
            lists[folderId] = shown
            items += folder(
                id = folderId,
                title = "Offline Ready",
                subtitle = "${shown.size} downloaded & cached songs",
                art = shown.firstOrNull()?.let { art(it.thumbs) },
                group = "Offline mixes",
                type = MediaMetadata.MEDIA_TYPE_PLAYLIST,
            )
        }
        if (localTracks.isNotEmpty()) {
            val shownLocal = visible(localTracks)
            lists[LOCAL_MUSIC] = shownLocal
            items += folder(
                id = LOCAL_MUSIC,
                title = "On this phone",
                subtitle = "${shownLocal.size} local audio files",
                art = shownLocal.firstOrNull()?.let { art(it.thumbs) },
                group = "Offline mixes",
                type = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            )
        }
        items += songs(DOWNLOADS, downloaded, group = if (items.isNotEmpty()) "Downloaded" else null)
        return items
    }

    /** The songs a folder holds, fetched again each time it's opened. */
    private suspend fun tracksOf(parent: String): List<Track> {
        return when {
            parent == DOWNLOADS -> music.downloads.rows.first()
                .filter { it.status == DownloadStatus.DONE }.sortedByDescending { it.queuedAt }.map { it.track() }
            parent == LOCAL_MUSIC -> runCatching { scanLocalAudioTracks(context) }.getOrDefault(emptyList())
            parent.startsWith(SMART) -> {
                val kind = SmartPlaylistKind.fromId(parent.removePrefix(SMART)) ?: return emptyList()
                val plays = runCatching { music.plays.since(0) }.getOrDefault(emptyList())
                val offline = runCatching { music.songsOnPhone.first() }.getOrDefault(emptyList())
                buildSmartPlaylist(kind, plays, offline)
            }
            parent.startsWith(SESSION) -> {
                val id = parent.removePrefix(SESSION)
                music.sessions.find(id)?.songs?.map { it.track() }.orEmpty()
            }
            parent.startsWith(PROFILE_ITEM) -> {
                val parsed = parseProfileFolderId(parent) ?: return emptyList()
                val client = music.clientForProfile(parsed.profileId)
                fetchClientTracks(client, parsed.kind, parsed.itemId)
            }
            parent.startsWith(PLAYLIST) -> fetchClientTracks(music.client(), "playlist", parent.removePrefix(PLAYLIST))
            parent.startsWith(ALBUM) -> fetchClientTracks(music.client(), "album", parent.removePrefix(ALBUM))
            parent.startsWith(ARTIST) -> fetchClientTracks(music.client(), "artist", parent.removePrefix(ARTIST))
            else -> lists[parent].orEmpty()
        }
    }

    private suspend fun fetchClientTracks(client: YtmClient, kind: String, id: String): List<Track> = when (kind) {
        "playlist" -> {
            val page = client.playlist(id)
            val collection = page.collection
            val tracks = collection.entries.map { it.track }.toMutableList()
            var next = page.continuation
            try {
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
        "album" -> client.album(id).let { album ->
            try { album.entries.map { it.track } } finally { album.destroy() }
        }
        "artist" -> client.artist(id).top
        else -> emptyList()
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
     * queue keeps filling. Offline, only the songs on the phone (downloads, cache, or local files) play.
     */
    suspend fun queueFor(mediaId: String): Pair<List<MediaItem>, Int>? {
        val (parent, id) = mediaId.removePrefix(SONG).let { it.substringBeforeLast(SEP) to it.substringAfterLast(SEP) }
        val songs = lists[parent] ?: visible(tracksOf(parent)).also { lists[parent] = it }
        val start = songs.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return null
        val playlistId = when {
            parent.startsWith(PLAYLIST) -> parent.removePrefix(PLAYLIST)
            else -> null
        }
        return playable(songs, start, playlistId)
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
        val list = if (offline == null) songs else songs.filter { it.id in offline || isLocalTrackId(it.id) }
        val first = if (offline == null) start
            else songs.drop(start).firstOrNull { it.id in offline || isLocalTrackId(it.id) }?.let(list::indexOf) ?: return null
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

    private fun profileFolder(profileId: String, card: Card, group: String?): MediaItem? {
        val (kind, id, type) = when (val target = card.target) {
            is Target.Playlist -> Triple("playlist", target.id, MediaMetadata.MEDIA_TYPE_PLAYLIST)
            is Target.Album -> Triple("album", target.id, MediaMetadata.MEDIA_TYPE_ALBUM)
            is Target.Artist -> Triple("artist", target.id, MediaMetadata.MEDIA_TYPE_ARTIST)
            else -> return null
        }
        return folder(
            id = encodeProfileFolderId(profileId, kind, id),
            title = card.title,
            subtitle = card.subtitle.takeIf(String::isNotBlank),
            art = art(card.thumbs),
            group = group,
            type = type,
        )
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

    /** The car reads covers through [ArtworkProvider]; local MediaStore URIs pass through safely. */
    private fun art(thumbs: List<Thumb>): Uri? {
        val raw = Covers.url(thumbs, Covers.LARGE) ?: thumbs.firstOrNull()?.url ?: return null
        return if (raw.startsWith("content://")) Uri.parse(raw) else ArtworkProvider.uri(context, raw)
    }

    private fun grouped(group: String?) = group?.let {
        Bundle().apply { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, it) }
    }

    companion object {
        const val ROOT = "root"
        private const val HOME = "home"
        private const val SMART_ROOT = "smart_root"
        private const val SMART = "smart:"
        private const val LIBRARY = "library"
        private const val DOWNLOADS = "downloads"
        private const val LOCAL_MUSIC = "local:all"
        private const val SESSION = "session:"
        private const val PROFILE_ROOT = "profile_root:"
        internal const val PROFILE_ITEM = "prof:"
        private const val PLAYLIST = "playlist:"
        private const val ALBUM = "album:"
        private const val ARTIST = "artist:"
        private const val SHELF = "shelf:"
        private const val SEARCH = "search:"
        /** A song in the car's lists: `song|<the list it's in>|<video id>`. */
        const val SONG = "song|"
        private const val SEP = '|'
        internal const val YTM_LIKED = "LM"
        internal const val SPOTIFY_LIKED = "sp:liked"
        /** How many of a playlist's songs a folder lists. */
        private const val LISTED = 300
        /** The browser-service hint that tells the car it may search. */
        private const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
    }
}

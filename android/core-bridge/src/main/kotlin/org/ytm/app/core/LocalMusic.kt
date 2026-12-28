package org.ytm.app.core

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track

const val LOCAL_TRACK_PREFIX = "local:"
const val LOCAL_MUSIC_PLAYLIST_KEY = "local:device"

fun isLocalTrackId(id: String): Boolean = id.startsWith(LOCAL_TRACK_PREFIX)

fun localTrackMediaStoreId(id: String): Long? =
    if (!isLocalTrackId(id)) null else id.removePrefix(LOCAL_TRACK_PREFIX).toLongOrNull()

/** Device tracks live in MediaStore, outside the download and stream caches. */
fun playableOffline(id: String, cached: Set<String>): Boolean =
    id in cached || localTrackMediaStoreId(id) != null

fun localTrackContentUri(id: String): Uri? =
    localTrackMediaStoreId(id)?.let { ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it) }

fun localAudioPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

fun hasLocalAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, localAudioPermission()) == PackageManager.PERMISSION_GRANTED

private val ALBUM_ART_URI by lazy { Uri.parse("content://media/external/audio/albumart") }

/**
 * Scans local music files on the phone via [MediaStore.Audio.Media] (MP3, FLAC, M4A, OGG, WAV, Opus).
 * Requires [localAudioPermission] to be granted first.
 */
suspend fun scanLocalAudioTracks(context: Context): List<Track> = withContext(Dispatchers.IO) {
    if (!hasLocalAudioPermission(context)) return@withContext emptyList()
    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.TRACK,
    )
    val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 5000"
    val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"
    val out = ArrayList<Track>()
    runCatching {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            while (cursor.moveToNext()) {
                val mediaId = cursor.getLong(idCol)
                val title = cursor.getString(titleCol)?.trim().takeUnless { it.isNullOrBlank() } ?: continue
                val artistRaw = cursor.getString(artistCol)?.trim()
                val artist = artistRaw.takeUnless { it.isNullOrBlank() || it == "<unknown>" } ?: "Unknown artist"
                val albumRaw = cursor.getString(albumCol)?.trim()
                val album = albumRaw.takeUnless { it.isNullOrBlank() || it == "<unknown>" }
                val albumId = cursor.getLong(albumIdCol)
                val durationSec = (cursor.getLong(durationCol) / 1000L).coerceAtLeast(0L)
                val trackNr = (cursor.getInt(trackCol) % 1000).takeIf { it > 0 }?.toUShort()
                val artUri = if (albumId > 0L) ContentUris.withAppendedId(ALBUM_ART_URI, albumId).toString() else null
                out += Track(
                    id = "$LOCAL_TRACK_PREFIX$mediaId",
                    title = title,
                    artists = listOf(Link(artist, null)),
                    album = album?.let { Link(it, null) },
                    duration = durationSec.toUInt(),
                    thumbs = listOfNotNull(artUri?.let { Thumb(it, 0u, 0u) }),
                    trackNr = trackNr,
                    plays = null,
                    musicVideo = false,
                    video = false,
                    explicit = false,
                    standsFor = null,
                )
            }
        }
    }
    out
}

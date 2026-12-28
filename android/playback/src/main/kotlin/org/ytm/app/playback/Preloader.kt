// Media3 marks its cache and data sources unstable.
@file:OptIn(UnstableApi::class)

package org.ytm.app.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.ytm.app.core.MusicRepository
import uniffi.ytm_ffi.StreamSource

/**
 * Saves the next songs in the queue to the song cache while one plays, so skipping ahead
 * still plays with no connection: the next three on Wi-Fi, the next one on mobile data. A
 * song is fetched in pieces, one after another (YouTube serves a whole-file request slowly),
 * and it counts as on the phone only once every piece is in. Songs already downloaded or
 * cached whole are left alone; HLS-only songs are kept as they play, not before.
 */
internal class Preloader(
    private val music: MusicRepository,
    private val streams: Streams,
    private val scope: CoroutineScope,
) : Player.Listener {
    private val http = OkHttpClient()
    private var wanted: List<String> = emptyList()
    private var job: Job? = null

    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) return
        val count = when {
            !music.songCache.enabled || !music.isOnline.value || music.isSlow.value -> 0
            music.metered -> 1
            else -> 3
        }
        val next = upcoming(player, count)
        if (next == wanted) return
        wanted = next
        job?.cancel()
        if (next.isEmpty()) return
        job = scope.launch(Dispatchers.IO) {
            // The song that just started gets the connection to itself first.
            delay(START_AFTER_MS)
            for (id in next) {
                if (org.ytm.app.core.isLocalTrackId(id)) continue
                try { preload(id) }
                catch (e: CancellationException) { throw e }
                // Not saved this time: it streams as usual when it plays.
                catch (_: Exception) { }
            }
        }
    }

    /** The next [count] songs after the one playing, in the order they'll play. */
    private fun upcoming(player: Player, count: Int): List<String> {
        val timeline = player.currentTimeline
        if (count == 0 || timeline.isEmpty || player.currentMediaItemIndex == C.INDEX_UNSET) return emptyList()
        val ids = ArrayList<String>(count)
        var index = player.currentMediaItemIndex
        while (ids.size < count) {
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            if (index == C.INDEX_UNSET) break
            ids += player.getMediaItemAt(index).videoId
        }
        return ids
    }

    private suspend fun preload(id: String, maxPieces: Int = Int.MAX_VALUE) {
        val songs = music.songCache
        if (id in songs.wholeSongs() || music.downloads.local(id) != null) return
        val info = streams.get(id)
        val source = info.source as? StreamSource.Progressive ?: return
        val itag = info.itag ?: return
        val uri = Uri.parse(source.url)
        // YouTube's file addresses carry the file's length; without it a piece can't be placed.
        val length = uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 } ?: return
        val key = songs.key(id, itag)
        songs.remember(key, info.loudnessDb)
        songs.cache.applyContentMetadataMutations(key, ContentMetadataMutations().also {
            ContentMetadataMutations.setContentLength(it, length)
        })
        val upstream = OkHttpDataSource.Factory(http).setDefaultRequestProperties(info.headers)
        val data = CacheDataSource.Factory().setCache(songs.cache).setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory { key }.createDataSource()
        var position = 0L
        var pieces = 0
        while (position < length && pieces < maxPieces) {
            currentCoroutineContext().ensureActive()
            val size = minOf(PIECE, length - position)
            val spec = DataSpec.Builder().setUri(uri).setPosition(position).setLength(size).setKey(key).build()
            // Pieces already in the cache (the part a skip already played) are passed over.
            val writer = CacheWriter(data, spec, null, null)
            val stop = currentCoroutineContext().job.invokeOnCompletion { writer.cancel() }
            try { writer.cache() } finally { stop.dispose() }
            position += size
            pieces++
        }
    }

    private companion object {
        const val PIECE = 512L * 1024
        const val METERED_HEAD_PIECES = 2 // 1 MB head buffer on mobile data for instant start
        const val START_AFTER_MS = 4_000L
        const val RESOLVE_ONLY_DELAY_MS = 2_000L
    }
}

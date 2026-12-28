// Built on Media3's player internals (sources, data sources, the audio sink), which it marks unstable.
@file:OptIn(UnstableApi::class)

package org.ytm.app.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

import android.net.Uri
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.datasource.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.*
import androidx.media3.exoplayer.upstream.*
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.DownloadRepository
import org.ytm.app.core.SongCache
import androidx.media3.datasource.cache.CacheDataSource
import uniffi.ytm_ffi.StreamInfo
import uniffi.ytm_ffi.StreamQuality
import uniffi.ytm_ffi.StreamSource
import java.io.IOException

internal val MediaItem.videoId get() = mediaId.substringBefore('/')
internal class RefreshStream(val rejectedHls: Boolean? = null) : IOException("The stream address changed")

internal class Streams(private val music: MusicRepository) {
    private data class Entry(val network: Long, val account: Long, val quality: StreamQuality, val info: StreamInfo)
    private val entries = LruCache<String, Entry>(12)
    private val alternatives = LruCache<String, Boolean>(12)
    private data class Local(val loudness: Float?)
    private val local = LruCache<String, Local>(12)

    fun useLocal(id: String, loudness: Float?) { local.put(id, Local(loudness)) }

    private val locks = Array(16) { Mutex() }

    private fun current(id: String): StreamInfo? = entries.get(id)?.takeIf {
        it.network == music.networkRevision.value && it.account == music.accountRevision.value &&
            it.quality == music.streamQuality() &&
            (it.info.expiresAtMs?.toLong() ?: Long.MAX_VALUE) > System.currentTimeMillis() + 60_000
    }?.info

    fun loudness(id: String): Float? {
        val saved = local.get(id)
        return if (saved != null) saved.loudness else entries.get(id)?.info?.loudnessDb
    }

    suspend fun get(id: String): StreamInfo = locks[id.hashCode() and 15].withLock {
        local.remove(id)
        current(id) ?: run {
            val network = music.networkRevision.value
            val account = music.accountRevision.value
            music.settings.read()
            val quality = music.streamQuality()
            music.resolve(id, quality, alternatives.remove(id)).also { entries.put(id, Entry(network, account, quality, it)) }
        }
    }

    fun rejected(id: String, info: StreamInfo) = synchronized(entries) {
        if (entries.get(id)?.info === info) entries.remove(id)
    }

    fun evict(id: String) {
        synchronized(entries) { entries.remove(id) }
    }

    fun useAlternate(id: String, rejectedHls: Boolean) {
        alternatives.put(id, rejectedHls)
        entries.remove(id)
    }
}

internal class SongSources(
    context: Context,
    private val downloads: DownloadRepository,
    private val songs: SongCache,
    private val streams: Streams,
) : MediaSource.Factory {
    private val localFiles = DefaultDataSource.Factory(context)
    private val http = OkHttpDataSource.Factory(OkHttpClient())
    private val retry = object : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if (info.exception is RefreshStream) C.TIME_UNSET else super.getRetryDelayMsFor(info)
    }

    override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER, C.CONTENT_TYPE_HLS)
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this

    override fun createMediaSource(mediaItem: MediaItem): MediaSource = LazySong(mediaItem) {
        val id = mediaItem.videoId
        org.ytm.app.core.localTrackContentUri(id)?.let { localUri ->
            streams.useLocal(id, null)
            return@LazySong ProgressiveMediaSource.Factory(localFiles)
                .createMediaSource(mediaItem.buildUpon().setUri(localUri).build())
        }
        val saved = downloads.local(id)
        val uri = saved?.uri
        if (uri != null) {
            streams.useLocal(id, saved.loudness)
            return@LazySong ProgressiveMediaSource.Factory(localFiles)
                .createMediaSource(mediaItem.buildUpon().setUri(uri).build())
        }
        // Played whole before: from the song cache, without asking YouTube (so offline too).
        songs.wholeKey(id)?.let { key ->
            streams.useLocal(id, songs.loudness(key))
            val kept = CacheDataSource.Factory().setCache(songs.cache).setUpstreamDataSourceFactory(null).setCacheKeyFactory { key }
            return@LazySong ProgressiveMediaSource.Factory(kept)
                .createMediaSource(mediaItem.buildUpon().setUri("tarane-cache://$id").build())
        }
        val initial = streams.get(id)
        val hls = initial.source is StreamSource.Hls
        val data = DataSource.Factory {
            var used = initial
            val upstream = http.createDataSource()
            val checked = object : DataSource by upstream {
                override fun open(spec: DataSpec): Long = try {
                    upstream.open(spec)
                } catch (error: HttpDataSource.InvalidResponseCodeException) {
                    if (error.responseCode !in listOf(403, 404, 410, 416, 500, 502, 503)) throw error
                    streams.rejected(id, used)
                    throw RefreshStream(used.source is StreamSource.Hls)
                }
            }
            ResolvingDataSource(checked) { spec ->
                // Media3 calls this on a loader thread for each range, playlist and segment.
                used = try { runBlocking { streams.get(id) } } catch (e: Exception) { throw IOException(e) }
                val source = used.source
                if ((source is StreamSource.Hls) != hls || used.itag != initial.itag || used.mime != initial.mime ||
                    (hls && initial !== used)) throw RefreshStream()
                val uri = if (spec.uri.scheme == "ytm") Uri.parse(when (source) {
                    is StreamSource.Hls -> source.manifestUrl
                    is StreamSource.Progressive -> source.url
                }) else spec.uri
                spec.withUri(uri).withAdditionalHeaders(used.headers)
            }
        }
        if (hls) return@LazySong HlsMediaSource.Factory(data).setLoadErrorHandlingPolicy(retry).createMediaSource(mediaItem)
        // A single stream is kept in the song cache as it plays, as `<videoId>/<itag>`.
        val itag = initial.itag
        val stored = if (itag != null && songs.enabled) {
            val key = songs.key(id, itag)
            songs.remember(key, initial.loudnessDb)
            CacheDataSource.Factory().setCache(songs.cache).setUpstreamDataSourceFactory(data).setCacheKeyFactory { key }
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else data
        ProgressiveMediaSource.Factory(stored).setLoadErrorHandlingPolicy(retry).createMediaSource(mediaItem)
    }
}

/** Resolve the protocol only when ExoPlayer prepares this window. The outer masking
 * source holds seeks/period creation until the selected child publishes its timeline. */
private class LazySong(
    private val song: MediaItem,
    private val resolve: suspend () -> MediaSource,
) : CompositeMediaSource<Unit>() {
    private var child: MediaSource? = null
    private var request: Job? = null
    private var error: IOException? = null

    override fun getMediaItem() = song
    override fun prepareSourceInternal(listener: TransferListener?) {
        super.prepareSourceInternal(listener)
        val dispatcher = Handler(checkNotNull(Looper.myLooper())).asCoroutineDispatcher()
        request = CoroutineScope(dispatcher).launch {
            try {
                val source = resolve()
                child = source
                prepareChildSource(Unit, source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                error = IOException("Could not resolve song", e)
            }
        }
    }

    override fun onChildSourceInfoRefreshed(id: Unit, source: MediaSource, timeline: Timeline) =
        refreshSourceInfo(timeline)
    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long) =
        checkNotNull(child).createPeriod(id, allocator, startPositionUs)
    override fun releasePeriod(period: MediaPeriod) = checkNotNull(child).releasePeriod(period)
    override fun maybeThrowSourceInfoRefreshError() {
        error?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }
    override fun releaseSourceInternal() {
        request?.cancel()
        super.releaseSourceInternal()
        child = null
        error = null
    }
}

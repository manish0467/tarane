// Media3 marks its cache unstable.
@file:OptIn(UnstableApi::class)

package org.ytm.app.core

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TreeSet

/** How big the song cache can grow, in MB; 0 keeps nothing. */
val SONG_CACHE_SIZES = listOf(0, 512, 1024, 2048, 4096)

/**
 * The song cache: what you play stays on the phone, up to a size you choose (Settings ›
 * Song cache), and plays again from there, offline too. Downloads are kept apart and
 * never go to make room. When it's full, the songs played longest ago go first.
 *
 * A song is kept as its stream (`<videoId>/<itag>`): another quality is another entry.
 * Only a song kept whole counts as on the phone; a song skipped halfway through is kept
 * as far as it played, so playing it again starts from the phone, but it doesn't play offline.
 */
class SongCache internal constructor(app: Application, settings: PlaybackSettings) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val evictor = Evictor(settings.current.songCacheMb * MB) { key -> changed(key) }

    /** Media3's cache. Made on first use, off the main thread (it reads its index from disk). */
    val cache: Cache by lazy {
        SimpleCache(File(app.noBackupFilesDir, "song-cache"), evictor, StandaloneDatabaseProvider(app))
    }

    private val whole = MutableStateFlow<Set<String>>(emptySet())
    private val loaded = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** The songs kept whole, by video ID: these play offline. */
    val songs: StateFlow<Set<String>> = whole.asStateFlow()

    init {
        scope.launch {
            try {
                whole.value = cache.keys.filter(::complete).mapTo(HashSet()) { it.substringBefore('/') }
            } finally {
                loaded.complete(Unit)
            }
        }
        scope.launch {
            settings.values.filterNotNull().map { it.songCacheMb }.distinctUntilChanged().collect { mb ->
                evictor.resize(cache, mb * MB)
                if (mb == 0) clear()
            }
        }
    }

    /** The songs kept whole, once the cache has been read from disk. */
    suspend fun wholeSongs(): Set<String> {
        loaded.await()
        return whole.value
    }

    /** Whether the cache keeps anything at all (Settings › Song cache isn't off). */
    val enabled get() = evictor.maxBytes > 0

    /** Where a stream of [id] is cached. */
    fun key(id: String, itag: UInt) = "$id/$itag"

    /** The cache entry holding [id] whole, if there is one. */
    suspend fun wholeKey(id: String): String? = withContext(Dispatchers.IO) {
        if (id !in whole.value) null else cache.keys.firstOrNull { it.startsWith("$id/") && complete(it) }
    }

    /** What [copyWhole] copied: the song's loudness, and the file type its stream is. */
    class Copied(val loudnessDb: Float?, val extension: String)

    /**
     * Copies the stream the cache holds whole for [id] to [destination], reading only the
     * cache (no network): a download of a song you've played to the end is instant. Null when
     * the cache doesn't hold it whole.
     */
    suspend fun copyWhole(id: String, destination: File): Copied? = withContext(Dispatchers.IO) {
        val key = wholeKey(id) ?: return@withContext null
        val source = androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(null).setCacheKeyFactory { key }.createDataSource()
        try {
            source.open(androidx.media3.datasource.DataSpec(android.net.Uri.parse("tarane-cache://$id")))
            destination.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val read = source.read(buffer, 0, buffer.size)
                    if (read == C.RESULT_END_OF_INPUT) break
                    output.write(buffer, 0, read)
                }
            }
        } finally {
            source.close()
        }
        // AAC streams (itags 139-141) are MP4 files; the rest (Opus) are WebM.
        val aac = key.substringAfter('/').toIntOrNull() in 139..141
        Copied(loudness(key), if (aac) "m4a" else "webm")
    }

    /** Drops [id] from the cache: once it's downloaded, the cache needn't keep it too. */
    suspend fun forget(id: String) = withContext(Dispatchers.IO) {
        cache.keys.filter { it.startsWith("$id/") }.forEach(cache::removeResource)
    }

    /** Notes the song's loudness with its entry, for volume normalisation when it plays from here. */
    suspend fun remember(key: String, loudnessDb: Float?) = withContext(Dispatchers.IO) {
        if (loudnessDb != null) {
            cache.applyContentMetadataMutations(key, ContentMetadataMutations().set(LOUDNESS, loudnessDb.toString()))
        }
    }

    fun loudness(key: String): Float? = cache.getContentMetadata(key).get(LOUDNESS, null as String?)?.toFloatOrNull()

    /** How much the cache holds now, in bytes. */
    suspend fun usedBytes(): Long = withContext(Dispatchers.IO) { cache.cacheSpace }

    /** Empties the cache (Settings › Clear song cache). */
    suspend fun clear() = withContext(Dispatchers.IO) {
        cache.keys.toList().forEach(cache::removeResource)
        whole.value = emptySet()
    }

    private fun complete(key: String): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length > 0 && cache.isCached(key, 0, length)
    }

    private fun changed(key: String) {
        val id = key.substringBefore('/')
        val kept = complete(key) || cache.keys.any { it != key && it.startsWith("$id/") && complete(it) }
        whole.update { if (kept) it + id else it - id }
    }

    /**
     * Least recently played first, like Media3's own evictor, but its size can change while
     * the app runs, and it tells [SongCache] when a song comes or goes.
     */
    private class Evictor(@Volatile var maxBytes: Long, private val changed: (String) -> Unit) : CacheEvictor {
        private val spans = TreeSet<CacheSpan> { a, b ->
            if (a.lastTouchTimestamp != b.lastTouchTimestamp) a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp) else a.compareTo(b)
        }
        private var size = 0L

        override fun requiresCacheSpanTouches() = true
        override fun onCacheInitialized() = Unit

        override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
            if (length != C.LENGTH_UNSET.toLong()) evict(cache, length)
        }

        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            spans.add(span)
            size += span.length
            evict(cache, 0)
            changed(span.key)
        }

        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            spans.remove(span)
            size -= span.length
            changed(span.key)
        }

        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
            spans.remove(oldSpan)
            spans.add(newSpan)
            size += newSpan.length - oldSpan.length
        }

        fun resize(cache: Cache, bytes: Long) {
            maxBytes = bytes
            synchronized(cache) { evict(cache, 0) }
        }

        private fun evict(cache: Cache, needed: Long) {
            while (size + needed > maxBytes && spans.isNotEmpty()) {
                val oldest = spans.first()
                try { cache.removeSpan(oldest) } catch (_: Cache.CacheException) { break }
                // Not removed (already gone from the cache's index): drop it here, or this never ends.
                if (spans.remove(oldest)) size -= oldest.length
            }
        }
    }

    private companion object {
        const val MB = 1024L * 1024L
        const val LOUDNESS = "tarane.loudness_db"
    }
}

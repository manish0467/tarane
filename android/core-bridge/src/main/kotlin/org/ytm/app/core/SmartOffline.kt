package org.ytm.app.core

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import uniffi.ytm_ffi.Track
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlin.math.exp
import kotlin.math.max

/** Which way the offline mix leans (after BitChord's Smart Offline strategies). */
enum class SmartMode(val title: String, val explain: String) {
    BALANCED("Balanced", "What you play often and lately, weighed together"),
    RECENT("Recent", "What you've been playing these past days"),
    MOST("Most played", "Your long-time favourites"),
}

/** A song in the offline mix, with why it's there. */
data class RankedSong(val track: Track, val score: Double, val plays: Int, val lastPlayed: Long, val reason: String)

/**
 * Smart Offline: keeps the songs your own listening points to downloaded, so they play
 * without a connection. Only songs you've already played count, from this phone's play
 * log; nothing is recommended. BitChord previews such a ranking; this one also keeps it
 * downloaded, on Wi-Fi, and lets songs that fall out of the mix go again.
 */
object SmartOffline {
    /** How far back the ranking looks. */
    const val WINDOW_DAYS = 90
    private const val DAY = 86_400_000.0
    /** A listen this many days old counts about a third as much as one today, for recency. */
    private const val RECENCY_DAYS = 14.0
    /**
     * No artist takes more than this share of the mix while other songs wait for a place, so a
     * week of one album doesn't make the whole mix (Spotify's offline mix caps its groups too).
     */
    private const val ARTIST_SHARE = 0.2
    private const val WORK = "smart-offline"
    private const val WORK_NOW = "smart-offline-now"

    fun rank(plays: List<PlayRow>, mode: SmartMode, now: Long = System.currentTimeMillis()): List<RankedSong> {
        if (plays.isEmpty()) return emptyList()
        data class Tally(val latest: PlayRow, var count: Int = 0, var recency: Double = 0.0, var listened: Long = 0, var last: Long = 0)
        val tallies = LinkedHashMap<String, Tally>()
        for (play in plays) {
            val t = tallies.getOrPut(play.videoId) { Tally(play) }
            t.count++
            t.recency += exp(-((now - play.playedAt) / DAY) / RECENCY_DAYS)
            t.listened += play.listenedMs
            t.last = max(t.last, play.playedAt)
        }
        val maxCount = tallies.values.maxOf { it.count }.toDouble()
        val maxRecency = tallies.values.maxOf { it.recency }.coerceAtLeast(1e-9)
        val maxListened = tallies.values.maxOf { it.listened }.coerceAtLeast(1).toDouble()
        return tallies.values.map { t ->
            val frequency = t.count / maxCount
            val recency = t.recency / maxRecency
            val time = t.listened / maxListened
            val score = when (mode) {
                SmartMode.RECENT -> 0.75 * recency + 0.25 * frequency
                SmartMode.MOST -> 0.8 * frequency + 0.2 * time
                SmartMode.BALANCED -> 0.45 * frequency + 0.4 * recency + 0.15 * time
            }
            RankedSong(t.latest.track(), score, t.count, t.last, reason(t.count, t.last, now))
        }.sortedWith(compareByDescending<RankedSong> { it.score }.thenByDescending { it.lastPlayed })
    }

    private fun reason(count: Int, last: Long, now: Long): String {
        val days = ((now - last) / DAY).toInt()
        val whenText = when {
            days <= 0 -> "today"
            days == 1 -> "yesterday"
            days < 7 -> "$days days ago"
            days < 30 -> "${days / 7} week${if (days >= 14) "s" else ""} ago"
            else -> "${days / 30} month${if (days >= 60) "s" else ""} ago"
        }
        return "Played ${if (count == 1) "once" else "$count times"} · last $whenText"
    }

    /** Runs the mix twice a day on Wi-Fi with a healthy battery, or stops it. */
    fun schedule(context: Context, enabled: Boolean) {
        val work = WorkManager.getInstance(context)
        if (!enabled) {
            work.cancelUniqueWork(WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<SmartOfflineWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
            .build()
        work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Brings the mix up to date as soon as there's Wi-Fi (also used when it's switched off, to clear it). */
    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<SmartOfflineWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    /** The mix as it stands now: the songs it keeps, best first. */
    suspend fun current(music: MusicRepository): List<RankedSong> {
        val settings = music.settings.read()
        val since = System.currentTimeMillis() - WINDOW_DAYS * DAY.toLong()
        return diversify(rank(music.plays.since(since), settings.smartMode), settings.smartSize) { song ->
            song.track.artists.firstOrNull()?.let { it.id ?: it.name }.orEmpty()
        }
    }

    /**
     * The best [size] of [ranked], with no [artist] taking more than [ARTIST_SHARE] of the places
     * (at least two) while others are left out. When there aren't enough other songs, the ones held
     * back fill the rest, best first.
     */
    internal fun <T> diversify(ranked: List<T>, size: Int, artist: (T) -> String): List<T> {
        if (ranked.size <= size) return ranked
        val cap = max(2, kotlin.math.ceil(size * ARTIST_SHARE).toInt())
        val counts = HashMap<String, Int>()
        val picked = ArrayList<T>(size)
        val held = ArrayList<T>()
        for (song in ranked) {
            if (picked.size == size) break
            val key = artist(song)
            val count = counts[key] ?: 0
            if (key.isEmpty() || count < cap) {
                picked += song
                counts[key] = count + 1
            } else held += song
        }
        picked += held.take(size - picked.size)
        return picked
    }
}

/** Keeps the downloads in line with the mix: queues what's new in it, removes what fell out. */
class SmartOfflineWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val music = (applicationContext as YtmApplication).music
        val settings = music.settings.read()
        if (!settings.smartOffline) {
            music.downloads.pruneSmart(emptySet())
            return Result.success()
        }
        // Fit the mix inside the download limit, after the songs you downloaded yourself.
        val all = music.downloads.rows.first()
        val yours = all.filter { !it.smart && it.status == DownloadStatus.DONE }.sumOf { it.total ?: it.completed }
        val budget = settings.storageLimitMb * 1024L * 1024L - yours
        val room = (budget / music.downloads.averageSongBytes()).coerceAtLeast(0).toInt()
        // A song the song cache holds whole already plays offline: it isn't downloaded again,
        // and takes none of the room.
        val cached = music.songCache.wholeSongs()
        var left = room
        val mix = SmartOffline.current(music).filter { it.track.id in cached || left-- > 0 }
        music.downloads.pruneSmart(mix.map { it.track.id }.toSet())
        music.downloads.enqueueSmart(mix.map { it.track }.filter { it.id !in cached })
        return Result.success()
    }
}

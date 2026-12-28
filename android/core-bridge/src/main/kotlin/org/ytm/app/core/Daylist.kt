package org.ytm.app.core

import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import java.util.Calendar
import java.util.TimeZone

/** Time-of-day bucket for Tarane's 100% on-device Daylist. */
enum class DayBucket(val label: String, val moodTitle: String) {
    MORNING("Morning", "Morning Energy"),
    AFTERNOON("Afternoon", "Afternoon Flow"),
    EVENING("Evening", "Golden Hour Mix"),
    LATE_NIGHT("Late night", "Late Night Chill");

    companion object {
        fun forHour(hourOfDay: Int): DayBucket = when (hourOfDay.coerceIn(0, 23)) {
            in 5..11 -> MORNING
            in 12..16 -> AFTERNOON
            in 17..21 -> EVENING
            else -> LATE_NIGHT
        }
    }
}

data class DaylistMix(
    val title: String,
    val subtitle: String,
    val bucket: DayBucket,
    val weekend: Boolean,
    val tracks: List<Track>,
)

/**
 * Generates an evolving private Daylist from local [PlayLog] timestamps without any cloud tracking.
 */
object DaylistBuilder {
    fun build(
        plays: List<PlayRow>,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        limit: Int = 25,
    ): DaylistMix? {
        if (plays.isEmpty()) return null
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
        val bucket = DayBucket.forHour(cal.get(Calendar.HOUR_OF_DAY))
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        val isWeekend = dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY
        val dayLabel = if (isWeekend) "Weekend" else when (dayOfWeek) {
            Calendar.MONDAY -> "Monday"
            Calendar.TUESDAY -> "Tuesday"
            Calendar.WEDNESDAY -> "Wednesday"
            Calendar.THURSDAY -> "Thursday"
            Calendar.FRIDAY -> "Friday"
            else -> "Weekday"
        }

        val matching = plays.filter { row ->
            val pCal = Calendar.getInstance(timeZone).apply { timeInMillis = row.playedAt }
            val pBucket = DayBucket.forHour(pCal.get(Calendar.HOUR_OF_DAY))
            val pDow = pCal.get(Calendar.DAY_OF_WEEK)
            val pWeekend = pDow == Calendar.SATURDAY || pDow == Calendar.SUNDAY
            pBucket == bucket && pWeekend == isWeekend
        }

        // Fall back to matching time-of-day across all days if weekend/weekday bucket is sparse
        val pool = if (matching.size >= 5) matching else plays.filter { row ->
            val pCal = Calendar.getInstance(timeZone).apply { timeInMillis = row.playedAt }
            DayBucket.forHour(pCal.get(Calendar.HOUR_OF_DAY)) == bucket
        }.ifEmpty { plays }

        val ranked = pool.groupBy { it.videoId }
            .map { (_, rows) ->
                val latest = rows.maxBy { it.playedAt }
                latest to rows.size
            }
            .sortedWith(compareByDescending<Pair<PlayRow, Int>> { it.second }.thenByDescending { it.first.playedAt })
            .take(limit)
            .map { (row, _) -> row.track() }

        return DaylistMix(
            title = "$dayLabel ${bucket.moodTitle}",
            subtitle = "On-device mix · ${ranked.size} songs",
            bucket = bucket,
            weekend = isWeekend,
            tracks = ranked,
        )
    }
}

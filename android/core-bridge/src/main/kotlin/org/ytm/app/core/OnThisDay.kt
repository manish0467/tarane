package org.ytm.app.core

import java.time.LocalDate
import java.time.ZoneId

/** A day in the past to look back on ("1 year ago"), and what played on it, in order. */
data class Memory(val label: String, val day: LocalDate, val plays: List<PlayRow>) {
    /** Each song once, the day's favourites first, ties in the order they first played. */
    val songs: List<PlayRow> by lazy {
        val counts = plays.groupingBy { it.videoId }.eachCount()
        plays.distinctBy { it.videoId }.sortedByDescending { counts[it.videoId] ?: 0 }
    }
    val minutes get() = plays.sumOf { it.listenedMs } / 60_000
}

/**
 * "On this day": what you listened to on today's date in years past, on this day of earlier
 * months, or a week ago, from the play log on this phone. Only days with a few songs count.
 */
object OnThisDay {
    /** A day needs this many different songs to be worth bringing back. */
    const val MIN_SONGS = 3
    private const val YEARS = 10

    /** The days to look at from [today], most nostalgic first: years, then months, then a week ago. */
    fun candidates(today: LocalDate): List<Pair<String, LocalDate>> = buildList {
        for (n in 1..YEARS) add((if (n == 1) "1 year ago" else "$n years ago") to today.minusYears(n.toLong()))
        for (n in 11 downTo 1) add((if (n == 1) "1 month ago" else "$n months ago") to today.minusMonths(n.toLong()))
        add("A week ago" to today.minusWeeks(1))
    }.distinctBy { it.second }

    /** The [candidates] that had enough listening, given each day's plays. */
    fun memories(today: LocalDate, playsOn: (LocalDate) -> List<PlayRow>): List<Memory> =
        candidates(today).mapNotNull { (label, day) ->
            val plays = playsOn(day)
            if (plays.distinctBy { it.videoId }.size >= MIN_SONGS) Memory(label, day, plays) else null
        }

    /** The memories for today from the play log, in the phone's time zone. */
    suspend fun load(log: PlayLog, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): List<Memory> {
        val days = candidates(today).associate { (_, day) ->
            day to log.between(day.atStartOfDay(zone).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        }
        return memories(today) { days[it].orEmpty() }
    }
}

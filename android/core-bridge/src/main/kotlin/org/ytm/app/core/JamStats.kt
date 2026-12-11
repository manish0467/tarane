package org.ytm.app.core

/** One Jam as History and Jam stats show it: when it ran, who was in it and what played. */
data class JamSummary(
    val jam: JamRow,
    /** When it ended, or now for the Jam this phone is in. */
    val end: Long,
    val members: List<JamMemberRow>,
    /** Newest first. */
    val plays: List<PlayRow>,
) {
    val durationMs get() = (end - jam.startedAt).coerceAtLeast(0)

    /** Everyone else who was in it, once each, in the order they came. */
    val others get() = members.filterNot { it.you }.map { it.name }.distinct()
}

/** Someone you've been in Jams with, matched by name (a member's id is new in every room). */
data class JamCompanion(val name: String, val jams: Int, val togetherMs: Long, val songs: Int, val added: Int)

/** A song played in Jams, with how often. */
data class JamSong(val play: PlayRow, val count: Int)

object JamStats {
    /**
     * Each Jam with its members and plays, newest first. A Jam the app was stopped in has no end:
     * it's taken as its last sign of life (a play or someone coming or going); [liveId] is still on.
     */
    fun summaries(jams: List<JamRow>, members: List<JamMemberRow>, plays: List<PlayRow>, now: Long, liveId: String?): List<JamSummary> {
        val membersOf = members.groupBy { it.jamId }
        val playsOf = plays.filter { it.jamId != null }.groupBy { it.jamId }
        return jams.sortedByDescending { it.startedAt }.map { jam ->
            val who = membersOf[jam.id].orEmpty()
            val heard = playsOf[jam.id].orEmpty().sortedByDescending { it.playedAt }
            val end = jam.endedAt ?: if (jam.id == liveId) now else maxOf(
                jam.startedAt,
                who.maxOfOrNull { it.leftAt ?: it.joinedAt } ?: 0,
                heard.maxOfOrNull { it.playedAt + it.listenedMs } ?: 0,
            )
            JamSummary(jam, end, who, heard)
        }
    }

    /** The people you've listened with most, by time spent in the same room. */
    fun companions(summaries: List<JamSummary>): List<JamCompanion> {
        class Tally(val name: String) { val jams = HashSet<String>(); var ms = 0L; var songs = 0; var added = 0 }
        val tallies = LinkedHashMap<String, Tally>()
        for (summary in summaries) {
            val start = summary.jam.startedAt
            for ((key, stretches) in summary.members.filterNot { it.you }.groupBy { it.name.trim().lowercase() }) {
                val tally = tallies.getOrPut(key) { Tally(stretches.first().name.trim()) }
                tally.jams += summary.jam.id
                val spans = stretches.map { it.joinedAt.coerceAtLeast(start) to (it.leftAt ?: summary.end).coerceAtMost(summary.end) }
                tally.ms += spans.sumOf { (from, to) -> (to - from).coerceAtLeast(0) }
                tally.songs += summary.plays.count { play -> spans.any { (from, to) -> play.playedAt in from..to } }
                tally.added += summary.plays.count { it.addedBy?.trim()?.lowercase() == key }
            }
        }
        return tallies.values.map { JamCompanion(it.name, it.jams.size, it.ms, it.songs, it.added) }
            .sortedWith(compareByDescending<JamCompanion> { it.togetherMs }.thenByDescending { it.songs })
    }

    /** One Jam's recap, from its summary and the reactions and votes logged for it. */
    fun recap(summary: JamSummary, reactions: List<JamReactionRow>, votes: List<JamVoteRow>): JamRecap {
        val id = summary.jam.id
        val sent = reactions.filter { it.jamId == id }
        val upVotes = votes.filter { it.jamId == id }.associate { it.videoId to it.up }
        val songs = summary.plays.sortedBy { it.playedAt }
        val love = songs.distinctBy { it.videoId }.map { play ->
            play to sent.count { it.videoId == play.videoId } + (upVotes[play.videoId] ?: 0)
        }.filter { it.second > 0 }.maxByOrNull { it.second }
        val picker = songs.mapNotNull { it.addedBy?.trim()?.takeIf(String::isNotEmpty) }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.toPair()
        val you = summary.members.firstOrNull { it.you }?.name
        return JamRecap(
            summary, songs, love?.first, love?.second ?: 0, picker,
            sent.groupingBy { it.emoji }.eachCount().toList().sortedByDescending { it.second },
            (listOfNotNull(you) + summary.others).distinctBy { it.trim().lowercase() },
        )
    }

    /** The songs played most across Jams. */
    fun topSongs(summaries: List<JamSummary>): List<JamSong> =
        summaries.flatMap { it.plays }.groupBy { it.videoId }.map { (_, p) -> JamSong(p.first(), p.size) }
            .sortedByDescending { it.count }
}

/** What a Jam recap card shows: one Jam's numbers, its crowd favourite and who picked most. */
data class JamRecap(
    val summary: JamSummary,
    /** Songs in the order they played. */
    val songs: List<PlayRow>,
    /** The song the room liked most (reactions during it and votes up), if any got either. */
    val favourite: PlayRow?,
    val favouriteLove: Int,
    /** Who added the most songs, and how many. */
    val topPicker: Pair<String, Int>?,
    /** Each reaction and how often it was sent, most first. */
    val reactions: List<Pair<String, Int>>,
    /** Everyone who was in it, this phone first. */
    val people: List<String>,
)

/** "1 h 05 min", "12 min" or "under a minute". */
fun listenTime(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes <= 0 -> "under a minute"
        minutes < 60 -> "$minutes min"
        else -> "%d h %02d min".format(minutes / 60, minutes % 60)
    }
}

package org.ytm.app.core

/**
 * Everything in the play log, as it travels between phones (see [DriveSync]): plays, Jams, who
 * was in them, reactions and votes, and when the history was last cleared.
 *
 * Rows have no IDs that mean anything on another phone, so each is known by what it is: a play
 * by its song and the moment it started, a Jam member by the Jam, the member and when they
 * joined, and so on. Merging is a union by those keys, so syncing never loses a play, and
 * syncing twice changes nothing.
 */
data class PlaySnapshot(
    /** History before this (epoch ms) was cleared, on whichever phone: it's dropped everywhere. 0: never. */
    val clearedAt: Long = 0,
    val plays: List<PlayRow> = emptyList(),
    val jams: List<JamRow> = emptyList(),
    val members: List<JamMemberRow> = emptyList(),
    val reactions: List<JamReactionRow> = emptyList(),
    val votes: List<JamVoteRow> = emptyList(),
) {
    val size get() = plays.size + jams.size + members.size + reactions.size + votes.size
}

internal fun PlayRow.key() = videoId to playedAt
internal fun JamMemberRow.key() = Triple(jamId, memberId, joinedAt)
internal fun JamReactionRow.key() = listOf(jamId, at, name, emoji)
internal fun JamVoteRow.key() = jamId to videoId

/** Both phones' history together; local row IDs are dropped (0), as they mean nothing elsewhere. */
fun mergeSnapshots(a: PlaySnapshot, b: PlaySnapshot): PlaySnapshot {
    val cleared = maxOf(a.clearedAt, b.clearedAt)
    // A play's listened time only grows, if it's logged again; the longer one is the later.
    val plays = (a.plays + b.plays).filter { it.playedAt >= cleared }
        .groupBy { it.key() }.values.map { same -> same.maxBy { it.listenedMs }.copy(id = 0) }
        .sortedBy { it.playedAt }
    // A Jam ends once: whichever phone saw it end has the time.
    val jams = (a.jams + b.jams).filter { it.startedAt >= cleared }
        .groupBy { it.id }.values.map { same -> same.first().copy(endedAt = same.mapNotNull { it.endedAt }.maxOrNull()) }
        .sortedBy { it.startedAt }
    val jamIds = jams.mapTo(HashSet()) { it.id }
    val members = (a.members + b.members).filter { it.jamId in jamIds && it.joinedAt >= cleared }
        .groupBy { it.key() }.values.map { same -> same.first().copy(id = 0, leftAt = same.mapNotNull { it.leftAt }.maxOrNull()) }
        .sortedBy { it.joinedAt }
    val reactions = (a.reactions + b.reactions).filter { it.jamId in jamIds && it.at >= cleared }
        .distinctBy { it.key() }.map { it.copy(id = 0) }.sortedBy { it.at }
    // Votes are a song's tally as a phone last saw it: the one that saw more votes saw later.
    val votes = (a.votes + b.votes).filter { it.jamId in jamIds }
        .groupBy { it.key() }.values.map { same -> same.maxBy { it.up + it.down } }
    return PlaySnapshot(cleared, plays, jams, members, reactions, votes)
}

/** What to change on this phone to get from [local] to [merged]. */
data class PlayChanges(
    /** Clear everything before this first, when another phone cleared its history; else null. */
    val clearBefore: Long?,
    val plays: List<PlayRow>,
    val jams: List<JamRow>,
    /** Jams this phone has, that another saw end: (id, ended at). */
    val jamEnds: List<Pair<String, Long>>,
    val members: List<JamMemberRow>,
    /** Members this phone has, that another saw leave. */
    val memberLeaves: List<JamMemberRow>,
    val reactions: List<JamReactionRow>,
    val votes: List<JamVoteRow>,
) {
    val isEmpty get() = clearBefore == null && plays.isEmpty() && jams.isEmpty() && jamEnds.isEmpty() &&
        members.isEmpty() && memberLeaves.isEmpty() && reactions.isEmpty() && votes.isEmpty()
}

fun changesFor(local: PlaySnapshot, merged: PlaySnapshot): PlayChanges {
    val plays = local.plays.mapTo(HashSet()) { it.key() }
    val jams = local.jams.associateBy { it.id }
    val members = local.members.associateBy { it.key() }
    val reactions = local.reactions.mapTo(HashSet()) { it.key() }
    val votes = local.votes.associateBy { it.key() }
    return PlayChanges(
        clearBefore = merged.clearedAt.takeIf { it > local.clearedAt },
        plays = merged.plays.filter { it.key() !in plays },
        jams = merged.jams.filter { it.id !in jams },
        jamEnds = merged.jams.mapNotNull { jam ->
            val mine = jams[jam.id] ?: return@mapNotNull null
            jam.endedAt?.takeIf { mine.endedAt == null }?.let { jam.id to it }
        },
        members = merged.members.filter { it.key() !in members },
        memberLeaves = merged.members.filter { member -> member.leftAt != null && members[member.key()]?.leftAt == null && member.key() in members },
        reactions = merged.reactions.filter { it.key() !in reactions },
        votes = merged.votes.filter { vote -> votes[vote.key()].let { it == null || it.up + it.down < vote.up + vote.down } },
    )
}

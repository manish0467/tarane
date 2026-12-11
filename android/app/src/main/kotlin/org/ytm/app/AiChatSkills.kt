package org.ytm.app

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.ytm.app.core.DownloadStatus
import org.ytm.app.core.LoadState
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.aiMessage
import org.ytm.app.core.covers
import org.ytm.app.core.readableMessage
import uniffi.ytm_ffi.*


internal class ChatSkillException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal suspend fun <T> loadChatSkill(block: suspend () -> T): LoadState<T> = try {
    LoadState.Ready(block())
} catch (e: CancellationException) {
    throw e
} catch (e: ChatSkillException) {
    LoadState.Failed(e.message.orEmpty())
} catch (e: Exception) {
    LoadState.Failed(e.readableMessage())
}

internal data class ChatQueuePreview(
    val snapshot: String,
    val tracks: List<Track>,
    val keepUpcoming: Int?,
    val roomCode: String?,
    val roomLog: String?,
    val keptCount: Int,
)

internal fun chatKeepCount(request: String): Int {
    val value = Regex("\\bkeep\\s+(?:the\\s+)?(?:first|next)\\s+(\\d+|one|two|three|four|five|six|seven|eight|nine|ten)\\b",
        RegexOption.IGNORE_CASE).find(request)?.groupValues?.get(1)?.lowercase() ?: return 0
    return value.toIntOrNull() ?: listOf("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
        .indexOf(value).coerceAtLeast(0)
}

internal suspend fun chatRank(client: YtmClient, candidates: List<Track>, request: String, limit: UByte = 15u): List<Track> =
    when (val result = client.aiSteer(candidates.take(50), request.take(500), limit)) {
        is AiMixResult.Songs -> result.tracks
        is AiMixResult.Failed -> throw ChatSkillException(result.status.aiMessage())
    }

internal data class PlaylistCleanup(
    val id: String,
    val title: String,
    val account: Long,
    val originalIds: List<String>,
    val duplicates: List<PlaylistEntry>,
    val moveToEnd: List<PlaylistEntry>,
)

private data class EditablePlaylist(val title: String, val entries: List<PlaylistEntry>, val manual: Boolean)

private suspend fun YtmClient.readEditablePlaylist(id: String): EditablePlaylist {
    val first = playlist(id)
    val collection = first.collection
    var cursor = first.continuation
    try {
        if (!collection.owned) throw ChatSkillException("Choose a playlist you own.")
        val entries = collection.entries.toMutableList()
        while (true) {
            val next = cursor ?: break
            val page = playlistMore(next)
            cursor = page.continuation
            next.destroy()
            entries += page.entries
        }
        if (entries.any { it.setVideoId == null }) throw ChatSkillException("YouTube Music did not provide all playlist entry IDs.")
        return EditablePlaylist(collection.title, entries, collection.sorts.none { it.on && !it.manual })
    } finally {
        collection.destroy()
        cursor?.destroy()
    }
}

internal suspend fun MusicRepository.previewCleanup(playlist: String, request: String): PlaylistCleanup {
    val revision = accountRevision.value
    val client = client()
    val input = playlist.trim()
    val fromLink = Uri.parse(input).takeIf { it.host in setOf("music.youtube.com", "www.youtube.com", "youtube.com") }
        ?.getQueryParameter("list")
    val id = fromLink ?: input.takeIf { it.startsWith("PL") && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
        ?: client.library().playlists.filter { it.title.equals(input, ignoreCase = true) }
            .mapNotNull { (it.target as? Target.Playlist)?.id }.distinct().singleOrNull()
        ?: throw ChatSkillException("Enter the exact playlist name or paste its YouTube Music link.")
    val snapshot = client.readEditablePlaylist(id)
    val seen = mutableSetOf<String>()
    val duplicates = snapshot.entries.filterNot { seen.add(it.track.id) }
    val remove = duplicates.takeIf { Regex("\\b(duplicates?|repeats?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(request) }.orEmpty()
    val moving = Regex("\\b(move|reorder|sort|last|end)\\b", RegexOption.IGNORE_CASE).containsMatchIn(request)
    val remaining = snapshot.entries - remove.toSet()
    val move = if (moving && remaining.isNotEmpty()) {
        if (!snapshot.manual) throw ChatSkillException("Switch this playlist to Manual ordering before previewing a reorder.")
        val candidates = remaining.distinctBy { it.track.id }
        if (candidates.size > 50) throw ChatSkillException("Reordering in AI chat supports up to 50 unique songs. Duplicate cleanup still works on larger playlists.")
        val ranked = chatRank(client, candidates.map { it.track },
            "Select only songs that should move to the end. ${request.take(420)}")
        val ids = ranked.map { it.id }.toSet()
        remaining.filter { it.track.id in ids }.takeUnless { it == remaining.takeLast(it.size) }.orEmpty()
    } else emptyList()
    if (remove.isEmpty() && move.isEmpty()) throw ChatSkillException("No changes found. Ask to remove duplicates or move a group of songs to the end.")
    return PlaylistCleanup(id, snapshot.title, revision, snapshot.entries.map { requireNotNull(it.setVideoId) }, remove, move)
}

internal suspend fun MusicRepository.applyCleanup(plan: PlaylistCleanup): String {
    val client = client()
    val latest = client.readEditablePlaylist(plan.id)
    if (accountRevision.value != plan.account || latest.entries.map { it.setVideoId } != plan.originalIds ||
        (plan.moveToEnd.isNotEmpty() && !latest.manual)) throw ChatSkillException("The playlist changed. Create a fresh preview.")
    var completed = 0
    try {
        plan.duplicates.chunked(50).forEach { batch ->
            if (accountRevision.value != plan.account) throw ChatSkillException("The account changed.")
            client.removeFromPlaylist(plan.id, batch.map { PlaylistRemoval(it.track.id, requireNotNull(it.setVideoId)) })
            completed += batch.size
        }
        plan.moveToEnd.forEach {
            if (accountRevision.value != plan.account) throw ChatSkillException("The account changed.")
            client.moveInPlaylist(plan.id, requireNotNull(it.setVideoId), null)
            completed++
        }
        return "Updated ${plan.title}."
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        if (completed > 0) throw ChatSkillException("Some changes were saved. Reload the playlist before creating another preview.", e)
        throw e
    } finally {
        playlistsChanged()
    }
}

internal data class OfflineTrip(val tracks: List<Track>, val seconds: Long, val targetSeconds: Long)

internal suspend fun MusicRepository.offlineTrip(request: String, allowProvider: Boolean): OfflineTrip {
    val duration = Regex("(\\d+|one|two|three|four)\\s*(hours?|hrs?|h|minutes?|mins?|m)\\b", RegexOption.IGNORE_CASE)
        .findAll(request).sumOf { match ->
            val n = match.groupValues[1].toLongOrNull()?.coerceAtMost(1440) ?:
                listOf("", "one", "two", "three", "four").indexOf(match.groupValues[1].lowercase()).toLong()
            n * if (match.groupValues[2].lowercase().startsWith("h")) 3600 else 60
        }.takeIf { it > 0 }?.coerceAtMost(86_400) ?: 3600
    val prefs = settings.current
    val tracks = downloads.rows.first().filter { it.status == DownloadStatus.DONE }.map { it.track() }
        .filter { it.duration != null && it.duration != 0u && !(prefs.hideExplicit && it.explicit) && !prefs.snoozed.covers(it) }
        .distinctBy { it.id }
    if (tracks.isEmpty()) throw ChatSkillException("Download some songs with known durations first.")
    val ranked = if (allowProvider && isOnline.value) {
        val client = client()
        val picks = mutableListOf<Track>()
        for (batch in tracks.chunked(15).take(8)) {
            picks += chatRank(client, batch, "Choose matching songs from downloads for this trip. ${request.take(420)}")
            if (picks.sumOf { it.duration?.toLong() ?: 0 } >= duration) break
        }
        picks
    } else {
        val words = request.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 2 }
            .filterNot { it in setOf("hour", "hours", "minutes", "minute", "one", "two", "three", "four", "downloads", "downloaded", "trip", "mix", "make", "give", "from", "songs", "music", "offline") }
        if (words.isEmpty()) tracks else tracks.filter { track ->
            val text = (listOf(track.title, track.album?.name.orEmpty()) + track.artists.map { it.name }).joinToString(" ").lowercase()
            words.any { it in text }
        }
    }
    if (ranked.isEmpty()) throw ChatSkillException("No downloaded songs matched that request.")
    var total = 0L
    val selected = ranked.takeWhile { track ->
        if (total >= duration) false else { total += track.duration?.toLong() ?: 0; true }
    }
    return OfflineTrip(selected, total, duration)
}

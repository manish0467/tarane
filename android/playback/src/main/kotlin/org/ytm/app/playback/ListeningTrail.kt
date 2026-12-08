package org.ytm.app.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.ytm_ffi.Track

/**
 * The listening session so far, for the queue's "Save this session": the songs heard, in the
 * order they played, from the one that started it (the song a radio grew from, or the first
 * played of an album or playlist). A song counts once it's played 30 seconds (or half, if
 * shorter); one skipped sooner doesn't. Playing something new starts a new session.
 */
object ListeningTrail {
    private const val MOST = 500
    private val heard = MutableStateFlow<List<Track>>(emptyList())
    val songs = heard.asStateFlow()

    /** A new session, from [start] (the song playing, when a radio grows from it). */
    internal fun reset(start: Track? = null) { heard.value = listOfNotNull(start) }

    internal fun played(track: Track) {
        val now = heard.value
        // The same song again straight after (repeat one) is still one.
        if (now.lastOrNull()?.id != track.id) heard.value = (now + track).takeLast(MOST)
    }

    /** The session to save: what's been heard, and [playing], the song on now, however long it's played. */
    fun session(playing: Track?): List<Track> = heard.value.let { if (playing != null && it.lastOrNull()?.id != playing.id) it + playing else it }
}

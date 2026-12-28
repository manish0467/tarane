package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Track

class SmartPlaylistsTest {
    private fun play(id: String, title: String, playedAt: Long, listenedMs: Long = 180_000L) = PlayRow(
        videoId = id,
        title = title,
        artist = "Artist",
        artistId = null,
        album = null,
        albumId = null,
        cover = null,
        durationMs = 200_000L,
        playedAt = playedAt,
        listenedMs = listenedMs,
    )

    @Test
    fun buildsMostPlayedForgottenFavoritesAndRecentlyAdded() {
        val now = 1_800_000_000_000L
        val old = now - 15L * 24L * 60L * 60L * 1000L
        val plays = listOf(
            play("a", "Old Favorite", old - 1000),
            play("a", "Old Favorite", old),
            play("a", "Old Favorite", old + 1000),
            play("b", "Current Hit", now - 5000),
            play("b", "Current Hit", now - 2000),
            play("c", "Fresh Track", now - 1000),
        )
        val offline = listOf(
            Track("off1", "Offline Song", listOf(Link("Art", null)), null, null, emptyList(), null, null, false, false, false, null),
        )

        val most = buildSmartPlaylist(SmartPlaylistKind.MOST_PLAYED, plays, offline, nowMs = now)
        assertEquals(listOf("a", "b", "c"), most.map { it.id })

        val forgotten = buildSmartPlaylist(SmartPlaylistKind.FORGOTTEN_FAVORITES, plays, offline, nowMs = now)
        assertEquals(listOf("a"), forgotten.map { it.id })

        val recent = buildSmartPlaylist(SmartPlaylistKind.RECENTLY_ADDED, plays, offline, nowMs = now)
        assertEquals(listOf("c", "b", "a"), recent.map { it.id })

        val ready = buildSmartPlaylist(SmartPlaylistKind.OFFLINE_READY, plays, offline, nowMs = now)
        assertEquals(listOf("off1"), ready.map { it.id })
    }
}

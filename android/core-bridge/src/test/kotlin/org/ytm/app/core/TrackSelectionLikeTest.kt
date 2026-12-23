package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.ytm_ffi.Track

class TrackSelectionLikeTest {
    private fun track(id: String) = Track(
        id = id,
        title = "Song $id",
        artists = emptyList(),
        album = null,
        duration = null,
        thumbs = emptyList(),
        trackNr = null,
        plays = null,
        musicVideo = false,
        video = false,
        explicit = false,
        standsFor = null,
    )

    @Test
    fun recognizesLikedMusicPlaylistWithOrWithoutBrowsePrefix() {
        assertTrue(isLikedMusicPlaylist("LM"))
        assertTrue(isLikedMusicPlaylist("VLLM"))
        assertFalse(isLikedMusicPlaylist("PL123"))
        assertFalse(isLikedMusicPlaylist("VLPL123"))
    }

    @Test
    fun tracksToLikeReturnsEmptyWhenLikingDisabled() {
        val tracks = listOf(track("a"), track("b"))
        assertEquals(emptyList<Track>(), tracksToLike(tracks, canLike = false, knownLiked = emptySet()))
    }

    @Test
    fun tracksToLikeFiltersOutAlreadyLikedTracks() {
        val tracks = listOf(track("a"), track("b"), track("c"))
        assertEquals(
            listOf("b"),
            tracksToLike(tracks, canLike = true, knownLiked = setOf("a", "c")).map { it.id },
        )
        assertEquals(
            emptyList<Track>(),
            tracksToLike(tracks, canLike = true, knownLiked = setOf("a", "b", "c")),
        )
    }
}

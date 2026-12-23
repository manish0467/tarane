package org.ytm.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Thumb

class BulkLikeAndPlaylistPickerTest {
    @Test
    fun bulkLikeMessageCoversOnlineOfflineAndFailureStates() {
        assertEquals("Added to Liked songs", bulkLikeMessage(likedNow = 1, queuedOffline = 0, failed = 0))
        assertEquals("Added 4 songs to Liked songs", bulkLikeMessage(likedNow = 4, queuedOffline = 0, failed = 0))
        assertEquals("Will like when back online", bulkLikeMessage(likedNow = 0, queuedOffline = 1, failed = 0))
        assertEquals("Will like 3 songs when back online", bulkLikeMessage(likedNow = 0, queuedOffline = 3, failed = 0))
        assertEquals(
            "Liked 2 · 3 will sync when back online",
            bulkLikeMessage(likedNow = 2, queuedOffline = 3, failed = 0),
        )
        assertEquals(
            "Sign in from Account to continue.",
            bulkLikeMessage(likedNow = 0, queuedOffline = 0, failed = 2, firstError = "Sign in from Account to continue."),
        )
        assertEquals(
            "Couldn't like these songs.",
            bulkLikeMessage(likedNow = 0, queuedOffline = 0, failed = 2, firstError = null),
        )
        assertEquals("Liked 2 of 3 songs.", bulkLikeMessage(likedNow = 2, queuedOffline = 0, failed = 1))
        assertEquals(
            "Will like 2 of 3 songs when back online.",
            bulkLikeMessage(likedNow = 0, queuedOffline = 2, failed = 1),
        )
        assertEquals("Liked 1, queued 1 · 1 failed.", bulkLikeMessage(likedNow = 1, queuedOffline = 1, failed = 1))
    }

    @Test
    fun bulkLikeMessageCoversAlreadyLikedSongs() {
        assertEquals(
            "Already in Liked songs",
            bulkLikeMessage(likedNow = 0, queuedOffline = 0, failed = 0, alreadyLiked = 1),
        )
        assertEquals(
            "All 3 songs are already in Liked songs",
            bulkLikeMessage(likedNow = 0, queuedOffline = 0, failed = 0, alreadyLiked = 3),
        )
        assertEquals(
            "Added to Liked songs · 2 already liked",
            bulkLikeMessage(likedNow = 1, queuedOffline = 0, failed = 0, alreadyLiked = 2),
        )
        assertEquals(
            "Added 2 songs to Liked songs · 1 already liked",
            bulkLikeMessage(likedNow = 2, queuedOffline = 0, failed = 0, alreadyLiked = 1),
        )
        assertEquals(
            "Will like 2 songs when back online · 1 already liked",
            bulkLikeMessage(likedNow = 0, queuedOffline = 2, failed = 0, alreadyLiked = 1),
        )
        assertEquals(
            "2 already liked · 1 failed.",
            bulkLikeMessage(likedNow = 0, queuedOffline = 0, failed = 1, alreadyLiked = 2),
        )
        assertEquals(
            "Liked 1 of 2 songs · 1 already liked.",
            bulkLikeMessage(likedNow = 1, queuedOffline = 0, failed = 1, alreadyLiked = 1),
        )
    }

    @Test
    fun runBulkLikeSkipsAlreadyLikedWithoutCountingAsNewlyLiked() = runBlocking {
        val result = runBulkLike(listOf("a", "b", "c", "d")) { id ->
            when (id) {
                "a", "c" -> LikeOutcome.ALREADY_LIKED
                "b" -> LikeOutcome.LIKED_NOW
                else -> LikeOutcome.QUEUED_OFFLINE
            }
        }
        assertEquals(
            BulkLikeResult(likedNow = 1, queuedOffline = 1, alreadyLiked = 2, failed = 0),
            result,
        )
    }

    @Test
    fun runBulkLikeAllAlreadyLikedProducesZeroNewlyLiked() = runBlocking {
        val result = runBulkLike(listOf("a", "b")) { LikeOutcome.ALREADY_LIKED }
        assertEquals(
            BulkLikeResult(likedNow = 0, queuedOffline = 0, alreadyLiked = 2, failed = 0),
            result,
        )
    }

    @Test
    fun editablePlaylistsKeepsOnlyEditablePlaylistsWithMetadataAndDeduplicates() {
        val thumb = Thumb("https://example.com/art.jpg", 226u, 226u)
        val cards = listOf(
            Card("Liked Music", "Auto playlist", listOf(thumb), Target.Playlist("LM"), false, emptyList()),
            Card("Road Trip", "24 songs", listOf(thumb), Target.Playlist("PL123"), false, emptyList()),
            Card("Road Trip Duplicate", "24 songs", emptyList(), Target.Playlist("PL123"), false, emptyList()),
            Card("Some Album", "Artist", emptyList(), Target.Album("MPREb_1"), false, emptyList()),
            Card("Chill", "", emptyList(), Target.Playlist("PL999"), false, emptyList()),
        )

        assertEquals(
            listOf(
                PlaylistOption("PL123", "Road Trip", "24 songs", listOf(thumb)),
                PlaylistOption("PL999", "Chill", "", emptyList()),
            ),
            editablePlaylists(cards),
        )
    }
}

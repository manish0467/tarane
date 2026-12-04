package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongLinkTest {
    @Test fun aPlayLinkIsOneSong() {
        val request = SongLink.parse("tarane://play?q=Heroes%20David%20Bowie&t=Heroes&a=David%20Bowie")
        assertEquals(SongRequest(null, listOf(WantedSong("Heroes David Bowie", "Heroes", "David Bowie"))), request)
    }

    @Test fun aQueueLinkKeepsTheOrderAndTheName() {
        val request = SongLink.parse("tarane://queue?title=S1%20E1&q=A%20x&t=A&a=x&q=B%20y&t=B&q=C")!!
        assertEquals("S1 E1", request.label)
        assertEquals(
            listOf(WantedSong("A x", "A", "x"), WantedSong("B y", "B", null), WantedSong("C", null, null)),
            request.songs,
        )
    }

    @Test fun plusAndPercentBothDecode() {
        assertEquals("Lose Yourself", SongLink.parse("tarane://play?q=Lose+Yourself")!!.songs.single().query)
    }

    @Test fun aSongWithoutWordsUsesItsTitleAndArtist() {
        assertEquals("Song Band", SongLink.parse("tarane://play?t=Song&a=Band")!!.songs.single().query)
    }

    @Test fun otherLinksAreNotSongs() {
        assertNull(SongLink.parse("tarane://jam?code=ABC"))
        assertNull(SongLink.parse("https://example.com/play?q=x"))
        assertNull(SongLink.parse("tarane://queue"))
        assertNull(SongLink.parse("tarane://play?title=Nothing"))
    }

    private data class Hit(val title: String, val artists: List<String>)
    private fun best(hits: List<Hit>, song: WantedSong) = SongLink.best(hits, song, { it.title }, { it.artists })

    @Test fun theRecordingWithTheSameTitleAndArtistWins() {
        val hits = listOf(Hit("Heroes (Cover)", listOf("Someone")), Hit("\"Heroes\" - 2017 Remaster", listOf("David Bowie")))
        assertEquals(hits[1], best(hits, WantedSong("q", "Heroes", "David Bowie")))
    }

    @Test fun accentsCaseAndNotesDoNotMatter() {
        val hits = listOf(Hit("Café Del Mar (Remastered)", listOf("Energy 52")))
        assertEquals(hits[0], best(hits, WantedSong("q", "cafe del mar", "energy 52")))
    }

    @Test fun aStrangerIsNotPlayed() {
        assertNull(best(listOf(Hit("Other Song", listOf("David Bowie"))), WantedSong("q", "Heroes", "David Bowie")))
        assertNull(best(listOf(Hit("Heroes", listOf("Wallflowers"))), WantedSong("q", "Heroes", "David Bowie")))
    }

    @Test fun withoutATitleTheFirstHitPlays() {
        val hits = listOf(Hit("X", listOf("Y")))
        assertEquals(hits[0], best(hits, WantedSong("q", null, null)))
    }
}

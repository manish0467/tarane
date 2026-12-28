package org.ytm.app.search

import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target

class NewReleasesRadarTest {
    private fun card(title: String, subtitle: String) = Card(
        title = title,
        subtitle = subtitle,
        thumbs = emptyList(),
        round = false,
        target = Target.Album("MPRE_$title"),
        links = emptyList(),
    )

    @Test
    fun matchesReleasesFromListenedArtistsIgnoringCaseAndSeparators() {
        val releases = listOf(
            card("New Album", "Album • Arijit Singh"),
            card("Collab Single", "Single · Pritam, Shreya Ghoshal"),
            card("Unrelated", "Album • Unknown Artist"),
        )
        val matched = filterReleasesForArtists(releases, setOf("arijit singh", "Shreya Ghoshal"))
        assertEquals(listOf("New Album", "Collab Single"), matched.map { it.title })
    }
}

package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistCoversTest {
    @Test
    fun encodesAndParsesCustomPlaylistCovers() {
        val input = mapOf(
            "session:123" to CustomPlaylistCover(paletteIndex = 3, iconKey = "night", title = "Late Drive", subtitle = "Chill"),
        )
        val encoded = encodePlaylistCoversJson(input)
        val decoded = parsePlaylistCoversJson(encoded)
        assertEquals(input, decoded)
    }
}

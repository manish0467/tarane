package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsSearchTest {
    private val playback = buildList {
        section(SettingsPage.PLAYBACK, "Queue") {
            setting("High quality on Wi-Fi") {}
            setting("Autoplay", "Keep playing similar songs") {}
        }
    }.single()

    @Test
    fun searchMatchesSectionAndRowTextTogether() {
        val result = playback.matching(settingSearchTerms("  playback WIFI  "))
        assertEquals(listOf("High quality on Wi-Fi"), result?.rows?.map { it.title })
    }

    @Test
    fun matchingKeepsPageAndIgnoresPunctuation() {
        val result = playback.matching(settingSearchTerms("Queue Wi-Fi"))
        assertEquals(SettingsPage.PLAYBACK, result?.page)
        assertEquals("High quality on Wi-Fi", result?.rows?.single()?.title)
    }

    @Test
    fun searchMatchesDescriptionsAndOmitsEmptySections() {
        val result = playback.matching(settingSearchTerms("similar songs"))
        assertEquals(listOf("Autoplay"), result?.rows?.map { it.title })
        assertNull(playback.matching(settingSearchTerms("screen timeout")))
    }
}

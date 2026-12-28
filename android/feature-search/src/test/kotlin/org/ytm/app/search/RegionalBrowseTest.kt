package org.ytm.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target

class RegionalBrowseTest {

    @Test
    fun regionalSpotlightAdaptsToMajorMarkets() {
        assertEquals("United States", regionalSpotlight("US").title)
        assertEquals("United Kingdom", regionalSpotlight("GB").title)
        assertEquals("India", regionalSpotlight("IN").title)
        assertEquals("Japan", regionalSpotlight("JP").title)
        assertEquals("South Korea", regionalSpotlight("KR").title)
        assertEquals("Brazil", regionalSpotlight("BR").title)
        assertEquals("Germany", regionalSpotlight("DE").title)
        assertEquals("France", regionalSpotlight("FR").title)
        assertEquals("Nigeria", regionalSpotlight("NG").title)
        assertEquals("Australia", regionalSpotlight("AU").title)
        assertEquals("Canada", regionalSpotlight("CA").title)
    }

    @Test
    fun regionalSpotlightFallsBackGracefullyForOtherCountries() {
        val se = regionalSpotlight("SE", countryName = "Sweden")
        assertEquals("Sweden", se.title)
        assertEquals("Trending & local hits", se.subtitle)
        assertTrue(se.shelves.isNotEmpty())
        assertTrue(se.shelves.all { it.second.contains("Sweden") })
    }

    @Test
    fun officialCollectionsAreProviderAwareAndNotIndiaHardcoded() {
        val ytmUs = officialCollections(isSpotify = false, countryCode = "US", countryName = "United States")
        assertTrue(ytmUs.any { it.title == "United States" })
        assertFalse(ytmUs.any { it.id == "ytm-india" })
        assertTrue(ytmUs.first().shelves.all { it.second.contains("YouTube Music") })

        val spotifyUs = officialCollections(isSpotify = true, countryCode = "US", countryName = "United States")
        assertTrue(spotifyUs.any { it.title == "United States" })
        assertTrue(spotifyUs.flatMap { it.shelves }.none { it.second.contains("YouTube Music") })
        assertTrue(spotifyUs.first().shelves.any { it.second == "Today's Top Hits" })
    }

    @Test
    fun officialFirstPrioritizesActiveProvider() {
        val ytmCard = Card("A", "YouTube Music", emptyList(), Target.Playlist("p1"), false, emptyList())
        val spCard = Card("B", "Spotify · 50 songs", emptyList(), Target.Playlist("p2"), false, emptyList())
        assertEquals("B", officialFirst(listOf(ytmCard, spCard), isSpotify = true).first().title)
        assertEquals("A", officialFirst(listOf(spCard, ytmCard), isSpotify = false).first().title)
    }

    @Test
    fun countryFlagRendersValidIsoCodes() {
        assertEquals("🇺🇸", countryFlag("US"))
        assertEquals("🇮🇳", countryFlag("in"))
        assertEquals("🌐", countryFlag("ZZ"))
        assertEquals("🌐", countryFlag(""))
    }
}

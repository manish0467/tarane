package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountProfilesTest {
    @Test
    fun encodesAndParsesProfilesWithDefaultGuarantee() {
        val state = AccountProfilesState(
            activeId = "p_sp",
            profiles = listOf(
                AccountProfile(DEFAULT_PROFILE_ID, "Personal", "https://example.com/a.jpg", 100L, ProfileProvider.YOUTUBE_MUSIC),
                AccountProfile("p_sp", "Spotify", null, 200L, ProfileProvider.SPOTIFY),
            ),
        )
        val json = encodeProfilesJson(state)
        val parsed = parseProfilesJson(json)
        assertEquals("p_sp", parsed.activeId)
        assertEquals(2, parsed.profiles.size)
        assertEquals("Personal", parsed.profiles[0].name)
        assertEquals(ProfileProvider.YOUTUBE_MUSIC, parsed.profiles[0].provider)
        assertEquals("Spotify", parsed.profiles[1].name)
        assertEquals(ProfileProvider.SPOTIFY, parsed.profiles[1].provider)
    }

    @Test
    fun restoresDefaultProfileWhenMissingOrCorrupt() {
        val parsed = parseProfilesJson("not-json")
        assertEquals(DEFAULT_PROFILE_ID, parsed.activeId)
        assertEquals(1, parsed.profiles.size)
        assertEquals(DEFAULT_PROFILE_ID, parsed.profiles.first().id)
    }
}

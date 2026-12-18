package org.ytm.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class ThemeRolesTest {
    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    @Test
    fun darkSchemeHasDistinctRolesAndNoWhiteSecondaryContainer() {
        val accents = listOf(
            Color(0xFFFF3048), // Red
            Color(0xFF4C8DFF), // Blue
            Color(0xFF34C759), // Green
            Color(0xFFD0D0D0), // Greyscale
        )
        for (accent in accents) {
            val scheme = darkScheme(accent)
            assertNotEquals("secondary should differ from primary for $accent", scheme.primary, scheme.secondary)
            assertNotEquals("tertiary should differ from primary for $accent", scheme.primary, scheme.tertiary)
            assertNotEquals("tertiary should differ from secondary for $accent", scheme.secondary, scheme.tertiary)
            assertNotEquals("secondaryContainer must not be pure white in dark mode", Color.White, scheme.secondaryContainer)
            assertTrue("primaryContainer contrast", contrast(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5f)
            assertTrue("secondaryContainer contrast", contrast(scheme.onSecondaryContainer, scheme.secondaryContainer) >= 4.5f)
            assertTrue("tertiaryContainer contrast", contrast(scheme.onTertiaryContainer, scheme.tertiaryContainer) >= 4.5f)
        }
    }

    @Test
    fun lightSchemeHasDistinctRolesAndReadableContainers() {
        val accents = listOf(
            Color(0xFFFF3048),
            Color(0xFF4C8DFF),
            Color(0xFF34C759),
            Color(0xFFD0D0D0),
        )
        for (accent in accents) {
            val scheme = lightScheme(accent)
            assertNotEquals("secondary should differ from primary for $accent", scheme.primary, scheme.secondary)
            assertNotEquals("tertiary should differ from primary for $accent", scheme.primary, scheme.tertiary)
            assertTrue("primaryContainer contrast", contrast(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5f)
            assertTrue("secondaryContainer contrast", contrast(scheme.onSecondaryContainer, scheme.secondaryContainer) >= 4.5f)
            assertTrue("tertiaryContainer contrast", contrast(scheme.onTertiaryContainer, scheme.tertiaryContainer) >= 4.5f)
        }
    }
}

package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class StoryCardLayoutTest {
    @Test fun initialSelectionPrefersProvidedLineOrFirstNonBlank() {
        val lines = listOf("", "First line", "Second line")
        assertEquals(2..2, LyricSelection.initial(lines, index = 2))
        assertEquals(1..1, LyricSelection.initial(lines, index = 0))
        assertEquals(1..1, LyricSelection.initial(lines, index = null))
        assertNull(LyricSelection.initial(listOf("", "  "), index = null))
    }

    @Test fun toggleSelectionExpandsUpToTenLinesAndResetsBeyond() {
        val total = 15
        var range = LyricSelection.initial(List(total) { "Line $it" }, index = 1)
        assertEquals(1..1, range)

        // Expand contiguously up to 10 lines.
        range = LyricSelection.toggle(range, tapped = 6, totalLines = total)
        assertEquals(1..6, range)
        range = LyricSelection.toggle(range, tapped = 10, totalLines = total)
        assertEquals(1..10, range)

        // Expanding beyond MAX_LINES (10) starts a fresh single-line selection.
        range = LyricSelection.toggle(range, tapped = 11, totalLines = total)
        assertEquals(11..11, range)

        // Single selected line cannot be cleared to empty.
        assertEquals(11..11, LyricSelection.toggle(range, tapped = 11, totalLines = total))

        // Trimming edges and narrowing inside an existing range.
        range = 2..5
        assertEquals(3..5, LyricSelection.toggle(range, tapped = 2, totalLines = total))
        assertEquals(2..4, LyricSelection.toggle(range, tapped = 5, totalLines = total))
        assertEquals(3..3, LyricSelection.toggle(range, tapped = 3, totalLines = total))
    }

    @Test fun mapNonBlankIndexPreservesRepeatedChorusOccurrence() {
        val raw = listOf("", "Chorus line", "Verse one", "  ", "Chorus line", "Outro")
        assertNull(LyricSelection.mapNonBlankIndex(raw, 0))
        assertEquals(0, LyricSelection.mapNonBlankIndex(raw, 1))
        assertEquals(1, LyricSelection.mapNonBlankIndex(raw, 2))
        assertNull(LyricSelection.mapNonBlankIndex(raw, 3))
        assertEquals(2, LyricSelection.mapNonBlankIndex(raw, 4))
        assertEquals(3, LyricSelection.mapNonBlankIndex(raw, 5))
    }

    @Test fun formattingScalesQuoteBuildsCaptionAndSanitizesFilename() {
        val shortSize = StoryFormatting.quoteFontPx(listOf("Short line"), canvasWidth = 1080)
        val longSize = StoryFormatting.quoteFontPx(
            listOf(
                "A much longer lyric verse that spans across the card",
                "Followed by a second long verse and a third line too",
                "And a fourth long line pushing past one hundred seventy characters",
            ),
            canvasWidth = 1080,
        )
        assertTrue(shortSize > longSize)
        assertEquals(shortSize / 2f, StoryFormatting.quoteFontPx(listOf("Short line"), canvasWidth = 540), 1e-3f)

        assertEquals(
            "Midnight City — M83\nhttps://music.youtube.com/watch?v=dX3k_QDnzHE",
            StoryFormatting.caption("Midnight City", "M83", "dX3k_QDnzHE"),
        )
        assertEquals(
            "https://music.youtube.com/watch?v=dX3k_QDnzHE",
            StoryFormatting.caption("", "", "dX3k_QDnzHE"),
        )

        assertEquals("tarane-midnight-city-live.png", StoryFormatting.safeFileName("Midnight City (Live!)"))
        assertEquals("tarane-story.png", StoryFormatting.safeFileName("!!!"))
        assertEquals("tarane-midnight-city-live.mp4", StoryFormatting.safeVideoFileName("Midnight City (Live!)"))
        assertEquals("tarane-story.mp4", StoryFormatting.safeVideoFileName("!!!"))
    }

    @Test fun backdropStylesExposeMinimalMeshAndVinylWithConfigurableBackgrounds() {
        assertEquals(
            listOf(StoryBackdrop.MINIMAL, StoryBackdrop.MESH, StoryBackdrop.VINYL),
            StoryBackdrop.entries,
        )
        assertEquals("Minimal", StoryBackdrop.MINIMAL.label)
        assertEquals("Mesh", StoryBackdrop.MESH.label)
        assertEquals("Vinyl", StoryBackdrop.VINYL.label)
        assertTrue(StoryBackdrop.MINIMAL.isMinimal)
        assertTrue(StoryBackdrop.VINYL.isVideo)
        assertEquals(StoryBackground.GRADIENT, StoryBackdrop.MINIMAL.defaultBackground)
        assertEquals(StoryBackground.MESH, StoryBackdrop.MESH.defaultBackground)
        assertEquals(StoryBackground.COVER, StoryBackdrop.VINYL.defaultBackground)
        assertEquals(
            listOf(
                StoryBackground.GRADIENT,
                StoryBackground.MESH,
                StoryBackground.DARK,
                StoryBackground.COVER,
                StoryBackground.PHOTO,
            ),
            StoryBackground.entries,
        )
    }

    @Test fun minimalPaletteDerivesMonochromeGradientAndPastelSubtitleFromCoverHue() {
        // Green cover accent similar to the reference image (#277C4C).
        val green = MinimalPalette.fromColor(0xFF277C4C.toInt())
        val (topH, topS, topV) = MinimalPalette.rgbToHsv(green.bgTop)
        val (_, _, midV) = MinimalPalette.rgbToHsv(green.bgMid)
        val (_, _, botV) = MinimalPalette.rgbToHsv(green.bgBottom)
        val (subH, subS, subV) = MinimalPalette.rgbToHsv(green.subtitleTint)

        assertTrue("Expected green hue (~146°), got $topH", topH in 135f..155f)
        assertTrue("Expected saturated dark backdrop, got $topS", topS > 0.6f)
        assertTrue("Expected top brighter than mid and bottom", topV > midV && midV > botV)
        assertTrue("Expected subtitle to keep cover hue, got $subH", subH in 135f..155f)
        assertTrue("Expected soft pastel subtitle tint", subS in 0.15f..0.35f && subV > 0.85f)

        // Greyscale cover should stay neutral without inventing a hue.
        val grey = MinimalPalette.fromColor(0xFF808080.toInt())
        val (_, greyTopS, _) = MinimalPalette.rgbToHsv(grey.bgTop)
        val (_, greySubS, _) = MinimalPalette.rgbToHsv(grey.subtitleTint)
        assertEquals(0f, greyTopS, 1e-3f)
        assertEquals(0f, greySubS, 1e-3f)

        // Hex formatting for Instagram background colors.
        assertEquals("#09331C", MinimalPalette.toHexRgb(0xFF09331C.toInt()))
        assertEquals("#020C06", MinimalPalette.toHexRgb(0x80020C06.toInt()))
    }

    @Test fun legacyUniqueFileAvoidsOverwritingExistingExports() {
        val dir = Files.createTempDirectory("story-save-test").toFile()
        try {
            val first = StoryShare.createUniqueFile(dir, "tarane-midnight-city.png")
            val second = StoryShare.createUniqueFile(dir, "tarane-midnight-city.png")
            val third = StoryShare.createUniqueFile(dir, "tarane-midnight-city.png")
            assertEquals("tarane-midnight-city.png", first.name)
            assertEquals("tarane-midnight-city-2.png", second.name)
            assertEquals("tarane-midnight-city-3.png", third.name)
            assertTrue(first.exists() && second.exists() && third.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun cachePruningRetainsRecentExportsAndRemovesExpired() {
        val dir = Files.createTempDirectory("story-cache-test").toFile()
        try {
            val now = 10_000_000L
            val recent = java.io.File(dir, "recent.png").apply {
                createNewFile()
                setLastModified(now - 5_000L)
            }
            val expired = java.io.File(dir, "expired.png").apply {
                createNewFile()
                setLastModified(now - StoryShare.CACHE_TTL_MS - 1_000L)
            }
            val revoked = mutableListOf<String>()
            StoryShare.pruneExpiredCacheFiles(dir, nowMs = now) { revoked.add(it.name) }

            assertTrue("Recent export should remain intact", recent.exists())
            assertTrue("Expired export should be deleted", !expired.exists())
            assertEquals(listOf("expired.png"), revoked)
        } finally {
            dir.deleteRecursively()
        }
    }
}

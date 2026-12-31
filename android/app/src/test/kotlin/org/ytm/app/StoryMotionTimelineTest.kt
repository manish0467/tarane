package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryMotionTimelineTest {
    @Test fun keyframePositionsAndScrimMatchFigmaTimeline() {
        val t0 = StoryMotionTimeline.evaluate(0f)
        assertEquals(0.95f, t0.scrimOpacity, 1e-4f)
        assertEquals(0.424f, t0.groupTranslateX, 1e-3f)
        assertEquals(1657.424f, t0.groupTranslateY, 1e-3f)
        assertEquals(0f, t0.vinylTranslateX, 1e-3f)
        assertEquals(StoryMotionTimeline.VINYL_START_ROT_DEG, t0.vinylRotationDeg, 1e-3f)

        // Backdrop scrim holds 0.95 until 1.578%, then eases down to 0.45 by 3.08%.
        val tScrimStart = StoryMotionTimeline.evaluate(StoryMotionTimeline.T_SCRIM_START_MS)
        assertEquals(0.95f, tScrimStart.scrimOpacity, 1e-4f)
        val tScrimMid = StoryMotionTimeline.evaluate(
            (StoryMotionTimeline.T_SCRIM_START_MS + StoryMotionTimeline.T_SCRIM_END_MS) * 0.5f,
        )
        assertEquals(0.70f, tScrimMid.scrimOpacity, 0.01f)
        val tScrimEnd = StoryMotionTimeline.evaluate(StoryMotionTimeline.T_SCRIM_END_MS)
        assertEquals(0.45f, tScrimEnd.scrimOpacity, 1e-4f)

        val tLand = StoryMotionTimeline.evaluate(StoryMotionTimeline.T_COVER_LAND_MS)
        assertEquals(0.45f, tLand.scrimOpacity, 1e-4f)
        assertEquals(0f, tLand.groupTranslateX, 1e-3f)
        assertEquals(0f, tLand.groupTranslateY, 1e-3f)
        assertEquals(0f, tLand.vinylTranslateX, 1e-3f)

        // Cover holds centered until vinyl slide begins at 1210.5ms.
        val tPause = StoryMotionTimeline.evaluate(1000f)
        assertEquals(0f, tPause.groupTranslateX, 1e-3f)
        assertEquals(0f, tPause.groupTranslateY, 1e-3f)
        assertEquals(0f, tPause.vinylTranslateX, 1e-3f)

        // After 1720.4ms, cover rests aligned with x=76 and vinyl peeks +320px to the right.
        val tSlideEnd = StoryMotionTimeline.evaluate(StoryMotionTimeline.T_SLIDE_END_MS)
        assertEquals(-143.576f, tSlideEnd.groupTranslateX, 1e-3f)
        assertEquals(21.425f, tSlideEnd.groupTranslateY, 1e-3f)
        assertEquals(76.0f, StoryMotionTimeline.GROUP_X + tSlideEnd.groupTranslateX, 0.05f)
        assertEquals(320.0f, StoryMotionTimeline.GROUP_Y + tSlideEnd.groupTranslateY, 0.05f)
        assertEquals(320f, tSlideEnd.vinylTranslateX, 1e-3f)
    }

    @Test fun layoutRemainsStaticAfter3200msWhileVinylSpinsContinuouslyForAnyDuration() {
        val at3300 = StoryMotionTimeline.evaluate(3300f)
        val at10000 = StoryMotionTimeline.evaluate(9999.218f)
        val at20000 = StoryMotionTimeline.evaluate(20_000f)

        // Scrim opacity, cover position, and vinyl offset hold static after intro.
        assertEquals(at3300.scrimOpacity, at10000.scrimOpacity, 1e-4f)
        assertEquals(at3300.groupTranslateX, at10000.groupTranslateX, 1e-4f)
        assertEquals(at3300.groupTranslateY, at10000.groupTranslateY, 1e-4f)
        assertEquals(at3300.vinylTranslateX, at10000.vinylTranslateX, 1e-4f)
        assertEquals(at3300.groupTranslateX, at20000.groupTranslateX, 1e-4f)
        assertEquals(at3300.vinylTranslateX, at20000.vinylTranslateX, 1e-4f)

        // At Figma's 9999.218ms end, vinyl reaches 0deg; past 10s it keeps rotating at constant speed.
        assertEquals(0f, at10000.vinylRotationDeg, 0.05f)
        assertTrue(at20000.vinylRotationDeg > at10000.vinylRotationDeg)
    }

    @Test fun textCharacterStaggerMatchesFigmaStartDurationAndSettleAt3231ms() {
        // Title: 40 chars over 1000ms starting at 1843.4ms -> finishes at 2843.4ms.
        val titleBefore = StoryMotionTimeline.evaluateCharacter(
            timeMs = 1800f, charIndex = 0, totalChars = 40,
            startMs = StoryMotionTimeline.TITLE_START_MS, presetDurationMs = StoryMotionTimeline.TITLE_DURATION_MS,
        )
        assertEquals(0f, titleBefore.alpha, 1e-4f)
        assertEquals(-40f, titleBefore.offsetYPx, 1e-4f)
        assertEquals(20f, titleBefore.blurPx, 1e-4f)

        val titleMid = StoryMotionTimeline.evaluateCharacter(
            timeMs = 2343.4f, charIndex = 19, totalChars = 40,
            startMs = StoryMotionTimeline.TITLE_START_MS, presetDurationMs = StoryMotionTimeline.TITLE_DURATION_MS,
        )
        assertTrue(titleMid.alpha in 0.1f..0.99f)
        assertTrue(titleMid.offsetYPx in -40f..0f)
        assertTrue(titleMid.blurPx in 0f..20f)

        val titleAfter = StoryMotionTimeline.evaluateCharacter(
            timeMs = 2850f, charIndex = 39, totalChars = 40,
            startMs = StoryMotionTimeline.TITLE_START_MS, presetDurationMs = StoryMotionTimeline.TITLE_DURATION_MS,
        )
        assertEquals(1f, titleAfter.alpha, 1e-4f)
        assertEquals(0f, titleAfter.offsetYPx, 1e-4f)
        assertEquals(0f, titleAfter.blurPx, 1e-4f)

        // Artist: 8 chars over 500ms starting at 2731.002ms -> finishes at 3231.002ms.
        val artistSettled = StoryMotionTimeline.evaluateCharacter(
            timeMs = StoryMotionTimeline.INTRO_END_MS, charIndex = 7, totalChars = 8,
            startMs = StoryMotionTimeline.ARTIST_START_MS, presetDurationMs = StoryMotionTimeline.ARTIST_DURATION_MS,
        )
        assertEquals(1f, artistSettled.alpha, 1e-4f)
        assertEquals(0f, artistSettled.offsetYPx, 1e-4f)
        assertEquals(0f, artistSettled.blurPx, 1e-4f)
    }

    @Test fun cubicBezierIsMonotonicAndHitsEndpoints() {
        assertEquals(0f, StoryMotionTimeline.easeCoverEntry(0f), 1e-5f)
        assertEquals(1f, StoryMotionTimeline.easeCoverEntry(1f), 1e-5f)
        assertEquals(0f, StoryMotionTimeline.easeSymmetric(0f), 1e-5f)
        assertEquals(0.5f, StoryMotionTimeline.easeSymmetric(0.5f), 1e-3f)
        assertEquals(1f, StoryMotionTimeline.easeSymmetric(1f), 1e-5f)

        var prev = -1f
        for (i in 0..20) {
            val y = StoryMotionTimeline.easeOutText(i / 20f)
            assertTrue("Expected monotonic curve at step $i: $prev -> $y", y >= prev)
            prev = y
        }
    }

    @Test fun durationClampsWithinBoundsAndComputesFrameCount() {
        assertEquals(StoryMotionTimeline.MIN_DURATION_SEC, StoryMotionTimeline.clampDurationSec(1))
        assertEquals(12, StoryMotionTimeline.clampDurationSec(12))
        assertEquals(StoryMotionTimeline.MAX_DURATION_SEC, StoryMotionTimeline.clampDurationSec(90))
        assertEquals(300, StoryMotionTimeline.totalFrames(StoryMotionTimeline.durationMs(10), fps = 30))
        assertEquals(450, StoryMotionTimeline.totalFrames(StoryMotionTimeline.durationMs(15), fps = 30))
    }

    @Test fun artistIsSecondarySizeAndFollowsTitleHeightDirectly() {
        assertTrue(StoryMotionTimeline.ARTIST_FONT_PX < StoryMotionTimeline.TITLE_FONT_PX)
        val oneLineBottom = StoryMotionTimeline.TITLE_Y + 87f
        val twoLineBottom = StoryMotionTimeline.TITLE_Y + 174f
        val artistOneLine = StoryMotionTimeline.artistTop(oneLineBottom, scale = 1f)
        val artistTwoLine = StoryMotionTimeline.artistTop(twoLineBottom, scale = 1f)
        assertEquals(oneLineBottom + StoryMotionTimeline.TITLE_TO_ARTIST_GAP_PX, artistOneLine, 1e-3f)
        assertTrue("Short title should not leave extra two-line gap", artistOneLine < artistTwoLine - 80f)
    }

    @Test fun rtlAndMixedTextRunsPreserveShapingContextAndVisualOrder() {
        // Monospace mock: 10px per UTF-16 code unit within the run.
        val fixedAdvance: (Int, Int, Boolean, Int) -> Float = { runStart, _, _, offset ->
            (offset - runStart) * 10f
        }

        // Pure RTL Arabic word "سلام" (4 chars): logical order runs right-to-left visually.
        val rtl = StoryMotionScene.layoutLineRuns(
            displayLine = "سلام",
            paragraphRtl = true,
            lineLeft = 100f,
            baselineY = 50f,
            measureAdvance = fixedAdvance,
        )
        assertEquals(4, rtl.size)
        // Every glyph carries the full word as shaping context and is marked RTL.
        rtl.forEach { g ->
            assertEquals(0, g.contextStart)
            assertEquals(4, g.contextEnd)
            assertTrue(g.isRtl)
        }
        // First logical letter ('س') sits rightmost; last logical letter ('م') sits leftmost at lineLeft.
        assertEquals(130f, rtl[0].x, 1e-3f)
        assertEquals(120f, rtl[1].x, 1e-3f)
        assertEquals(110f, rtl[2].x, 1e-3f)
        assertEquals(100f, rtl[3].x, 1e-3f)

        // Combining mark stays in a single grapheme cluster instead of splitting.
        val combining = StoryMotionScene.layoutLineRuns(
            displayLine = "e\u0301a",
            paragraphRtl = false,
            lineLeft = 0f,
            baselineY = 50f,
            measureAdvance = fixedAdvance,
        )
        assertEquals(2, combining.size)
        assertEquals(0, combining[0].start)
        assertEquals(2, combining[0].end)
        assertEquals(2, combining[1].start)
        assertEquals(3, combining[1].end)
    }
}

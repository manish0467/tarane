package org.ytm.app

import kotlin.math.abs

/**
 * Pure keyframe evaluation for Figma node "Instagram story - 3" (1080x1920).
 *
 * All intro motion runs on fixed absolute timestamps and completes by [INTRO_END_MS] (~3231ms).
 * Regardless of the user-selected video duration, the layout (cover position, title, artist)
 * holds static after ~3200ms while the vinyl disc continues rotating at a constant angular speed,
 * matching the Figma timeline from 3200ms onward.
 */
internal object StoryMotionTimeline {
    const val CANVAS_WIDTH = 1080f
    const val CANVAS_HEIGHT = 1920f

    const val GROUP_X = 219.5756f
    const val GROUP_Y = 298.5755f
    const val GROUP_SIZE = 640f

    const val TITLE_X = 76f
    const val TITLE_Y = 987f
    const val TITLE_WIDTH = 819f
    const val TITLE_FONT_PX = 60f
    const val TITLE_TO_ARTIST_GAP_PX = 6f

    const val ARTIST_X = 76f
    const val ARTIST_WIDTH = 928f
    const val ARTIST_FONT_PX = 38f
    const val ARTIST_COLOR = 0xFFC7C7C7.toInt()
    const val BACKDROP_BASE_COLOR = 0xFF1E1E1E.toInt()
    const val BACKDROP_COVER_ALPHA = 128
    const val SCRIM_COLOR = 0xFF2A2A2A.toInt()
    const val SCRIM_START_OPACITY = 0.95f
    const val SCRIM_END_OPACITY = 0.45f

    fun artistTop(titleBottomPx: Float, scale: Float): Float =
        titleBottomPx + TITLE_TO_ARTIST_GAP_PX * scale

    // Keyframe timestamps derived from Figma's 9999.218ms timeline.
    private const val FIGMA_DURATION_MS = 9999.218f
    const val T_SCRIM_START_MS = FIGMA_DURATION_MS * 0.01578f  // 157.79ms
    const val T_SCRIM_END_MS = FIGMA_DURATION_MS * 0.0308f     // 307.98ms
    const val T_COVER_LAND_MS = FIGMA_DURATION_MS * 0.08479f   // 847.83ms
    const val T_SLIDE_START_MS = FIGMA_DURATION_MS * 0.12106f  // 1210.51ms
    const val T_SLIDE_END_MS = FIGMA_DURATION_MS * 0.17205f    // 1720.37ms

    const val TITLE_START_MS = 1843.4f
    const val TITLE_DURATION_MS = 1000f
    const val ARTIST_START_MS = 2731.002f
    const val ARTIST_DURATION_MS = 500f
    const val INTRO_END_MS = ARTIST_START_MS + ARTIST_DURATION_MS // 3231.002ms

    private const val RAD_TO_DEG = (180.0 / Math.PI).toFloat()

    const val GROUP_START_TX = 0.424f
    const val GROUP_START_TY = 1657.424f
    const val GROUP_FINAL_TX = -143.576f
    const val GROUP_FINAL_TY = 21.425f

    const val VINYL_FINAL_TX = 320f
    const val VINYL_START_ROT_DEG = -9.878564f * RAD_TO_DEG     // -566.0°
    // Constant angular velocity from Figma's linear 12.106% -> 100% vinyl rotation track.
    const val VINYL_DEG_PER_MS = (0f - VINYL_START_ROT_DEG) / (FIGMA_DURATION_MS - T_SLIDE_START_MS)

    const val CHAR_SLIDE_DISTANCE_PX = 40f
    const val CHAR_BLUR_MAX_PX = 20f

    const val MIN_DURATION_SEC = 4
    const val MAX_DURATION_SEC = 30
    const val DEFAULT_DURATION_SEC = 10
    val DURATION_PRESETS_SEC = listOf(5, 8, 10, 15)
    const val DEFAULT_FPS = 30

    fun clampDurationSec(seconds: Int): Int = seconds.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)

    fun durationMs(seconds: Int): Long = clampDurationSec(seconds) * 1000L

    fun totalFrames(durationMs: Long, fps: Int = DEFAULT_FPS): Int =
        ((durationMs * fps) / 1000L).toInt().coerceAtLeast(1)

    fun evaluate(timeMs: Float): StoryMotionState {
        val t = timeMs.coerceAtLeast(0f)

        val scrimOpacity = when {
            t <= T_SCRIM_START_MS -> SCRIM_START_OPACITY
            t <= T_SCRIM_END_MS -> {
                val p = easeSymmetric((t - T_SCRIM_START_MS) / (T_SCRIM_END_MS - T_SCRIM_START_MS))
                lerp(SCRIM_START_OPACITY, SCRIM_END_OPACITY, p)
            }
            else -> SCRIM_END_OPACITY
        }

        val groupTx: Float
        val groupTy: Float
        when {
            t <= T_COVER_LAND_MS -> {
                val p = easeCoverEntry(t / T_COVER_LAND_MS)
                groupTx = lerp(GROUP_START_TX, 0f, p)
                groupTy = lerp(GROUP_START_TY, 0f, p)
            }
            t <= T_SLIDE_START_MS -> {
                groupTx = 0f
                groupTy = 0f
            }
            t <= T_SLIDE_END_MS -> {
                val p = easeSymmetric((t - T_SLIDE_START_MS) / (T_SLIDE_END_MS - T_SLIDE_START_MS))
                groupTx = lerp(0f, GROUP_FINAL_TX, p)
                groupTy = lerp(0f, GROUP_FINAL_TY, p)
            }
            else -> {
                groupTx = GROUP_FINAL_TX
                groupTy = GROUP_FINAL_TY
            }
        }

        val vinylTx = when {
            t <= T_SLIDE_START_MS -> 0f
            t <= T_SLIDE_END_MS -> {
                val p = easeSymmetric((t - T_SLIDE_START_MS) / (T_SLIDE_END_MS - T_SLIDE_START_MS))
                lerp(0f, VINYL_FINAL_TX, p)
            }
            else -> VINYL_FINAL_TX
        }

        val vinylRot = if (t <= T_SLIDE_START_MS) {
            VINYL_START_ROT_DEG
        } else {
            VINYL_START_ROT_DEG + (t - T_SLIDE_START_MS) * VINYL_DEG_PER_MS
        }

        return StoryMotionState(
            scrimOpacity = scrimOpacity,
            groupTranslateX = groupTx,
            groupTranslateY = groupTy,
            vinylTranslateX = vinylTx,
            vinylRotationDeg = vinylRot,
        )
    }

    /**
     * Evaluates a single character in Figma's LEFT_RIGHT character stagger preset.
     * For N characters over [presetDurationMs], Figma assigns:
     *   staggerStepMs = presetDurationMs / (N + 1)
     *   groupDurationMs = 2 * staggerStepMs
     */
    fun evaluateCharacter(
        timeMs: Float,
        charIndex: Int,
        totalChars: Int,
        startMs: Float,
        presetDurationMs: Float,
    ): CharMotionState {
        if (totalChars <= 0) return CharMotionState.VISIBLE
        val stepMs = presetDurationMs / (totalChars + 1).toFloat()
        val groupDurationMs = 2f * stepMs
        val charStart = startMs + charIndex * stepMs
        if (timeMs <= charStart) return CharMotionState.HIDDEN
        if (timeMs >= charStart + groupDurationMs) return CharMotionState.VISIBLE
        val raw = ((timeMs - charStart) / groupDurationMs).coerceIn(0f, 1f)
        val eased = easeOutText(raw)
        val inv = 1f - eased
        return CharMotionState(
            alpha = eased,
            offsetYPx = -CHAR_SLIDE_DISTANCE_PX * inv,
            blurPx = CHAR_BLUR_MAX_PX * inv,
        )
    }

    /** Figma `cubic-bezier(0.5, 0, 0.5, 1)` used on scrim reveal and cover/vinyl slide. */
    fun easeSymmetric(t: Float): Float = cubicBezier(0.5f, 0f, 0.5f, 1f, t)

    /** Figma `cubic-bezier(0, 0, 0.301, 0.99)` used on cover fly-in translation. */
    fun easeCoverEntry(t: Float): Float = cubicBezier(0f, 0f, 0.301f, 0.99f, t)

    /** Figma `cubic-bezier(0, 0, 0.58, 1)` used on character reveal animations. */
    fun easeOutText(t: Float): Float = cubicBezier(0f, 0f, 0.58f, 1f, t)

    /**
     * Evaluates a CSS `cubic-bezier(x1, y1, x2, y2)` curve at normalized time [t] in [0, 1].
     */
    fun cubicBezier(x1: Float, y1: Float, x2: Float, y2: Float, t: Float): Float {
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f

        val cx = 3f * x1
        val bx = 3f * (x2 - x1) - cx
        val ax = 1f - cx - bx

        val cy = 3f * y1
        val by = 3f * (y2 - y1) - cy
        val ay = 1f - cy - by

        fun sampleX(u: Float): Float = ((ax * u + bx) * u + cx) * u
        fun sampleY(u: Float): Float = ((ay * u + by) * u + cy) * u
        fun sampleDerivativeX(u: Float): Float = (3f * ax * u + 2f * bx) * u + cx

        // Newton-Raphson with bracketed bisection fallback.
        var u = t
        for (i in 0 until 8) {
            val err = sampleX(u) - t
            if (abs(err) < 1e-6f) return sampleY(u)
            val d = sampleDerivativeX(u)
            if (abs(d) < 1e-6f) break
            val next = u - err / d
            if (next < 0f || next > 1f) break
            u = next
        }

        var lo = 0f
        var hi = 1f
        u = t
        for (i in 0 until 20) {
            val x = sampleX(u)
            if (abs(x - t) < 1e-6f) break
            if (t > x) lo = u else hi = u
            u = 0.5f * (lo + hi)
        }
        return sampleY(u)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

internal data class StoryMotionState(
    val scrimOpacity: Float,
    val groupTranslateX: Float,
    val groupTranslateY: Float,
    val vinylTranslateX: Float,
    val vinylRotationDeg: Float,
)

internal data class CharMotionState(
    val alpha: Float,
    val offsetYPx: Float,
    val blurPx: Float,
) {
    companion object {
        val HIDDEN = CharMotionState(
            alpha = 0f,
            offsetYPx = -StoryMotionTimeline.CHAR_SLIDE_DISTANCE_PX,
            blurPx = StoryMotionTimeline.CHAR_BLUR_MAX_PX,
        )
        val VISIBLE = CharMotionState(alpha = 1f, offsetYPx = 0f, blurPx = 0f)
    }
}

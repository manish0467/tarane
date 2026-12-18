package org.ytm.app

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.dp

/**
 * Every number the player's motion uses, in one place to tune. Progress values are
 * fractions of the move they belong to: 0 is where it starts, 1 where it ends.
 */
internal object PlayerMotion {
    // Opening and closing the player (mini player ⇄ Now Playing).
    /** Damping 1 settles without overshoot; lower bounces. */
    const val SHEET_DAMPING = 0.85f
    /** Higher is faster. 300 settles an open in about 0.6 s. */
    const val SHEET_STIFFNESS = 300f
    /** Release faster than this (dp/s) and the flick decides, wherever the sheet is. */
    const val FLING_VELOCITY = 1000f
    /** Slower releases close past this fraction of a full drag down from open… */
    const val CLOSE_FRACTION = 0.25f
    /** …and open past this fraction of a full drag up from the mini player. */
    const val OPEN_FRACTION = 0.2f

    // What fades with the sheet, as a fraction of its progress from mini (0) to open (1).
    /** The tab bar and mini player are gone by here. */
    const val BARS_GONE_AT = 0.35f
    /** The player's backdrop is fully in by here. */
    const val BACKDROP_IN_AT = 0.3f
    /** The player's controls and labels start fading in here (the last 40% of the move). */
    const val CONTROLS_IN_FROM = 0.6f

    // The cover shrinking into the lyrics or queue header and growing back.
    const val PANEL_DAMPING = 0.85f
    const val PANEL_STIFFNESS = 300f
    /** The cover's own title row is gone by this fraction of the shrink… */
    const val COVER_CONTENT_GONE_AT = 0.45f
    /** …and lyrics or the queue start fading in from this one (about 120 ms in). */
    const val PANEL_CONTENT_IN_FROM = 0.3f

    /** Scroll this far ahead in the lyrics and the controls fold away. */
    val CONTROLS_HIDE_SCROLL = 24.dp

    // The cover in each place it sits.
    val MINI_CORNER = 14.dp
    val FULL_CORNER = 22.dp
    val HEADER_CORNER = 14.dp
    val FULL_SHADOW = 36.dp
    /** Apple's cue: the cover sits back a little while paused. */
    const val PAUSED_SCALE = 0.86f
    val pauseSpring = spring<Float>(0.6f, Spring.StiffnessLow)

    // Swiping the cover sideways to skip.
    val FULL_SKIP_DISTANCE = 96.dp
    val MINI_SKIP_DISTANCE = 56.dp
    /** How far the mini player's row follows a sideways swipe, as a fraction of the finger. */
    const val MINI_SWIPE_FOLLOW = 0.35f

    // Swiping the mini player down to stop and hide it.
    /** Let go past this and it goes; short of it, it springs back. */
    val MINI_DISMISS_DISTANCE = 44.dp
    /** A flick down this fast (dp/s) sends it from a third of that distance. */
    const val MINI_DISMISS_VELOCITY = 800f
    /** It has faded out by the time it's this far down. */
    val MINI_DISMISS_FADE = 96.dp

    fun sheetSpring() = spring<Float>(SHEET_DAMPING, SHEET_STIFFNESS)
    fun panelSpring() = spring<Float>(PANEL_DAMPING, PANEL_STIFFNESS)
    /** Crisp, critically-damped spring for committed Predictive Back dismissals (~130–170 ms). */
    fun fastDismissSpring() = spring<Float>(dampingRatio = 1.0f, stiffness = 950f)
}

/** Where [value] sits between [from] and [to], clamped to 0..1. */
internal fun fraction(value: Float, from: Float, to: Float): Float =
    if (to == from) (if (value >= to) 1f else 0f) else ((value - from) / (to - from)).coerceIn(0f, 1f)

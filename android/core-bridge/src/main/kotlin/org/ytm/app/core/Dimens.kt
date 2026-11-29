package org.ytm.app.core

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Spacing and sizes shared by every screen, so paddings and corners stay consistent. */
object Dimens {
    /** Left and right page margin. */
    val gutter = 20.dp
    val gap = 12.dp
    val gapSmall = 6.dp

    val rowArt = 52.dp
    val cardArt = 160.dp
    val miniArt = 44.dp
    val headerArt = 220.dp
    val playButton = 72.dp
}

/** Corner radii shared by every screen. */
object Corners {
    val small = RoundedCornerShape(6.dp)
    val art = RoundedCornerShape(10.dp)
    val large = RoundedCornerShape(16.dp)
}

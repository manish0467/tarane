package org.ytm.app

import android.app.ActivityManager
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes as MaterialShapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.ytm.app.core.ArtAccent
import org.ytm.app.core.ArtColors
import org.ytm.app.core.Glass
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalNowPlayingColors
import org.ytm.app.core.ThemeMode
import org.ytm.app.core.vivid

// The ytm-rs website's warm palette (site/styles.css).
private val Page = Color(0xFF0B0707)
private val Raised = Color(0xFF120B0B)
private val Ink = Color(0xFFF6EFE9)
private val InkDim = Color(0xFFC9BCB3)
private val InkFaint = Color(0xFF8F8079)
private val GlassTone = Color(0xFFFFF0E6)
private val LineTone = Color(0xFFFFECE1)
// Light mode: a warm off-white and dark warm ink.
private val PageLight = Color(0xFFF7F2EE)
private val InkLight = Color(0xFF1C1414)
private val InkDimLight = Color(0xFF5E5250)
private val InkFaintLight = Color(0xFF8A7E78)

private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_extrabold, FontWeight.ExtraBold),
)

/** Inter throughout; display sizes heavy with tight tracking, like the website's headings. */
private val Type = Typography().let { base ->
    fun TextStyle.inter(weight: FontWeight, tracking: Float = 0f) =
        copy(fontFamily = Inter, fontWeight = weight, letterSpacing = tracking.em)
    base.copy(
        displayLarge = base.displayLarge.inter(FontWeight.ExtraBold, -0.035f),
        displayMedium = base.displayMedium.inter(FontWeight.ExtraBold, -0.035f),
        displaySmall = base.displaySmall.inter(FontWeight.ExtraBold, -0.03f),
        headlineLarge = base.headlineLarge.inter(FontWeight.ExtraBold, -0.03f).copy(fontSize = 32.sp, lineHeight = 36.sp),
        headlineMedium = base.headlineMedium.inter(FontWeight.ExtraBold, -0.025f),
        headlineSmall = base.headlineSmall.inter(FontWeight.ExtraBold, -0.02f),
        titleLarge = base.titleLarge.inter(FontWeight.ExtraBold, -0.02f).copy(fontSize = 21.sp),
        titleMedium = base.titleMedium.inter(FontWeight.SemiBold, -0.01f),
        titleSmall = base.titleSmall.inter(FontWeight.SemiBold, -0.005f),
        bodyLarge = base.bodyLarge.inter(FontWeight.Normal),
        bodyMedium = base.bodyMedium.inter(FontWeight.Normal),
        bodySmall = base.bodySmall.inter(FontWeight.Normal),
        labelLarge = base.labelLarge.inter(FontWeight.SemiBold),
        labelMedium = base.labelMedium.inter(FontWeight.Medium),
        labelSmall = base.labelSmall.inter(FontWeight.Medium),
    )
}

/**
 * Dialogs, sheets and menus get the website's generous radii. Material needs plain
 * rounded corners here; cards and art use the smoother [org.ytm.app.core.Shapes].
 */
private val AppShapes = MaterialShapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** White or near-black on the accent, whichever has more contrast (WCAG ratio). */
private fun onAccent(accent: Color): Color {
    val l = accent.luminance()
    return if ((l + 0.05f) / 0.05f > 1.05f / (l + 0.05f)) Color(0xFF120A0A) else Color.White
}

private fun glass(dark: Boolean, glow: Color, blur: Boolean, motion: Boolean) = if (dark) Glass(
    dark = true, page = Page, raised = Raised,
    fill = GlassTone.copy(alpha = 0.045f), fillStrong = GlassTone.copy(alpha = 0.085f),
    hairline = LineTone.copy(alpha = 0.09f), hairlineStrong = LineTone.copy(alpha = 0.16f),
    ink = Ink, inkDim = InkDim, inkFaint = InkFaint, glow = glow, blur = blur, motion = motion,
) else Glass(
    dark = false, page = PageLight, raised = Color.White,
    fill = Color.Black.copy(alpha = 0.04f), fillStrong = Color.Black.copy(alpha = 0.07f),
    hairline = Color.Black.copy(alpha = 0.08f), hairlineStrong = Color.Black.copy(alpha = 0.14f),
    ink = InkLight, inkDim = InkDimLight, inkFaint = InkFaintLight, glow = glow, blur = blur, motion = motion,
)

private fun darkScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = onAccent(accent),
    // Containers are glass now, not a wash of the accent over black (that read as mud).
    primaryContainer = GlassTone.copy(alpha = 0.10f).compositeOver(Page),
    onPrimaryContainer = Ink,
    secondary = accent,
    onSecondary = onAccent(accent),
    secondaryContainer = Color.White,
    onSecondaryContainer = Color(0xFF120A0A),
    tertiary = accent,
    background = Page,
    onBackground = Ink,
    surface = Page,
    onSurface = Ink,
    surfaceVariant = GlassTone.copy(alpha = 0.08f).compositeOver(Page),
    onSurfaceVariant = InkDim,
    surfaceContainerLowest = Page,
    surfaceContainerLow = Raised,
    surfaceContainer = GlassTone.copy(alpha = 0.05f).compositeOver(Raised),
    surfaceContainerHigh = GlassTone.copy(alpha = 0.08f).compositeOver(Raised),
    surfaceContainerHighest = GlassTone.copy(alpha = 0.12f).compositeOver(Raised),
    outline = InkFaint,
    outlineVariant = LineTone.copy(alpha = 0.12f).compositeOver(Page),
)

private fun lightScheme(dark: Color): ColorScheme {
    val accent = Color(ArtAccent.forLight(dark.toArgb()))
    return lightColorScheme(
        primary = accent,
        onPrimary = onAccent(accent),
        primaryContainer = Color.Black.copy(alpha = 0.06f).compositeOver(PageLight),
        onPrimaryContainer = InkLight,
        secondary = accent,
        onSecondary = onAccent(accent),
        secondaryContainer = InkLight,
        onSecondaryContainer = Color.White,
        tertiary = accent,
        background = PageLight,
        onBackground = InkLight,
        surface = PageLight,
        onSurface = InkLight,
        surfaceVariant = Color.Black.copy(alpha = 0.06f).compositeOver(PageLight),
        onSurfaceVariant = InkDimLight,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color.White,
        surfaceContainer = Color.Black.copy(alpha = 0.03f).compositeOver(Color.White),
        surfaceContainerHigh = Color.Black.copy(alpha = 0.05f).compositeOver(Color.White),
        surfaceContainerHighest = Color.Black.copy(alpha = 0.08f).compositeOver(Color.White),
        outline = InkFaintLight,
        outlineVariant = Color.Black.copy(alpha = 0.10f).compositeOver(PageLight),
    )
}

/** Animates the colours that follow the accent, so a new song's colour fades in. */
@Composable
private fun animated(target: ColorScheme): ColorScheme {
    @Composable fun a(c: Color) = animateColorAsState(c, tween(700), label = "theme").value
    return target.copy(
        primary = a(target.primary),
        onPrimary = a(target.onPrimary),
        secondary = a(target.secondary),
        onSecondary = a(target.onSecondary),
        tertiary = a(target.tertiary),
        background = a(target.background),
        surface = a(target.surface),
        onSurface = a(target.onSurface),
        onSurfaceVariant = a(target.onSurfaceVariant),
    )
}

/** Whether this phone can afford live blur: Android 12+ and not a low-RAM device. */
@Composable
private fun rememberBlurAllowed(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Build.VERSION.SDK_INT >= 31 &&
            !(context.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false)
    }
}

/** Whether ambient motion should run: off with the app's setting or with system animations off. */
@Composable
private fun rememberMotionAllowed(reduceMotion: Boolean): Boolean {
    val context = LocalContext.current
    val systemScale = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }
    return !reduceMotion && systemScale > 0f
}

/**
 * The app theme: the playing song's accent (Material You's wallpaper colour, else the
 * desktop's red, when idle) on the website's warm palette, in Inter.
 */
@Composable
internal fun YtmTheme(
    colors: ArtColors?,
    mode: ThemeMode,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val context = LocalContext.current
    val accent = colors?.accent
        ?: if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(context).primary else Color(ArtAccent.DEFAULT)
    val scheme = animated(if (dark) darkScheme(accent) else lightScheme(accent))
    val glow = animateColorAsState(vivid(accent), tween(700), label = "glow").value
    CompositionLocalProvider(
        LocalNowPlayingColors provides colors,
        LocalGlass provides glass(dark, glow, rememberBlurAllowed(), rememberMotionAllowed(reduceMotion)),
    ) {
        MaterialTheme(colorScheme = scheme, typography = Type, shapes = AppShapes, content = content)
    }
}

/** Now Playing always draws dark, over the album art, as on desktop. */
@Composable
internal fun NowPlayingTheme(content: @Composable () -> Unit) {
    val outer = LocalGlass.current
    val accent = LocalNowPlayingColors.current?.accent ?: Color(ArtAccent.DEFAULT)
    CompositionLocalProvider(LocalGlass provides glass(true, outer.glow, outer.blur, outer.motion)) {
        MaterialTheme(colorScheme = animated(darkScheme(accent)), typography = Type, shapes = AppShapes, content = content)
    }
}

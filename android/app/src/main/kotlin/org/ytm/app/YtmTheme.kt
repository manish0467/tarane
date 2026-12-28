package org.ytm.app

import android.app.ActivityManager
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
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
import org.ytm.app.core.AccentPreset
import org.ytm.app.core.ArtAccent
import org.ytm.app.core.ArtColors
import org.ytm.app.core.Glass
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalNowPlayingColors
import org.ytm.app.core.Motion
import org.ytm.app.core.ThemeMode
import org.ytm.app.core.UiStyle
import org.ytm.app.core.vivid
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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
        labelMedium = base.labelMedium.inter(FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
        labelSmall = base.labelSmall.inter(FontWeight.Medium).copy(fontFeatureSettings = "tnum"),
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

private fun glass(dark: Boolean, glow: Color, blur: Boolean, motion: Boolean, style: UiStyle, amoled: Boolean = false): Glass {
    val base = when (style) {
        UiStyle.GLASS -> if (dark) Glass(
            dark = true, page = Page, raised = Raised,
            fill = GlassTone.copy(alpha = 0.055f), fillStrong = GlassTone.copy(alpha = 0.105f),
            hairline = LineTone.copy(alpha = 0.11f), hairlineStrong = LineTone.copy(alpha = 0.20f),
            ink = Ink, inkDim = InkDim, inkFaint = InkFaint, glow = glow, blur = blur, motion = motion, style = style,
        ) else Glass(
            dark = false, page = PageLight, raised = Color.White,
            fill = Color.Black.copy(alpha = 0.045f), fillStrong = Color.Black.copy(alpha = 0.085f),
            hairline = Color.Black.copy(alpha = 0.09f), hairlineStrong = Color.Black.copy(alpha = 0.16f),
            ink = InkLight, inkDim = InkDimLight, inkFaint = InkFaintLight, glow = glow, blur = blur, motion = motion, style = style,
        )
        UiStyle.MODERN -> if (dark) Glass(
            dark = true, page = Color(0xFF0A090C), raised = Color(0xFF18151B),
            fill = Color(0xFF151218), fillStrong = Color(0xFF211C25),
            hairline = Color.White.copy(alpha = 0.075f), hairlineStrong = Color.White.copy(alpha = 0.14f),
            ink = Color(0xFFFAF8F7), inkDim = Color(0xFFC2BAC7), inkFaint = Color(0xFF887F90),
            glow = glow, blur = false, motion = motion, style = style,
        ) else Glass(
            dark = false, page = Color(0xFFF5F3F7), raised = Color.White,
            fill = Color(0xFFFFFFFF), fillStrong = Color(0xFFECE9F1),
            hairline = Color.Black.copy(alpha = 0.07f), hairlineStrong = Color.Black.copy(alpha = 0.13f),
            ink = Color(0xFF17131B), inkDim = Color(0xFF5A5262), inkFaint = Color(0xFF888091),
            glow = glow, blur = false, motion = motion, style = style,
        )
    }
    return if (dark && amoled) base.copy(page = Color.Black, raised = Color(0xFF09090B)) else base
}

/** Pure Kotlin RGB (0..1) to HSV (h in 0..360, s in 0..1, v in 0..1) so theme math works in JVM unit tests. */
private fun rgbToHsv(color: Color): Triple<Float, Float, Float> {
    val r = color.red
    val g = color.green
    val b = color.blue
    val hi = max(r, max(g, b))
    val lo = min(r, min(g, b))
    val delta = hi - lo
    val h = when {
        delta <= 1e-5f -> 0f
        hi == r -> ((g - b) / delta).mod(6f) * 60f
        hi == g -> ((b - r) / delta + 2f) * 60f
        else -> ((r - g) / delta + 4f) * 60f
    }
    val s = if (hi <= 1e-5f) 0f else delta / hi
    return Triple(h, s, hi)
}

private fun hsvToColor(h: Float, s: Float, v: Float): Color {
    val hue = ((h % 360f) + 360f) % 360f
    val sat = s.coerceIn(0f, 1f)
    val valComp = v.coerceIn(0f, 1f)
    val c = valComp * sat
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = valComp - c
    val (r, g, b) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(r + m, g + m, b + m, 1f)
}

/** A muted tonal companion for M3's secondary role (same hue, reduced chroma). */
internal fun deriveSecondary(accent: Color, dark: Boolean): Color {
    val (h, s, v) = rgbToHsv(accent)
    val raw = if (s < 0.05f) {
        hsvToColor(20f, 0.08f, if (dark) (v * 0.86f).coerceIn(0.62f, 0.82f) else (v * 0.84f).coerceIn(0.28f, 0.44f))
    } else {
        hsvToColor(h, (s * 0.48f).coerceIn(0.16f, 0.50f), if (dark) v.coerceAtLeast(0.78f) else (v * 0.88f).coerceIn(0.30f, 0.55f))
    }
    return if (dark) raw else Color(ArtAccent.forLight(raw.toArgb()))
}

/** A warm/cool harmonic companion for M3's tertiary role (hue shifted +38°). */
internal fun deriveTertiary(accent: Color, dark: Boolean): Color {
    val (h, s, v) = rgbToHsv(accent)
    val raw = if (s < 0.05f) {
        hsvToColor(32f, 0.22f, if (dark) v.coerceAtLeast(0.78f) else 0.42f)
    } else {
        hsvToColor((h + 38f) % 360f, (s * 0.75f).coerceIn(0.25f, 0.80f), if (dark) v.coerceAtLeast(0.80f) else (v * 0.90f).coerceIn(0.32f, 0.58f))
    }
    return if (dark) raw else Color(ArtAccent.forLight(raw.toArgb()))
}

internal fun darkScheme(accent: Color, amoled: Boolean = false): ColorScheme {
    val secondary = deriveSecondary(accent, dark = true)
    val tertiary = deriveTertiary(accent, dark = true)
    val bg = if (amoled) Color.Black else Page
    val raised = if (amoled) Color(0xFF0A0A0C) else Raised
    return darkColorScheme(
        primary = accent,
        onPrimary = onAccent(accent),
        primaryContainer = accent.copy(alpha = 0.22f).compositeOver(raised),
        onPrimaryContainer = Ink,
        secondary = secondary,
        onSecondary = onAccent(secondary),
        secondaryContainer = secondary.copy(alpha = 0.22f).compositeOver(raised),
        onSecondaryContainer = Ink,
        tertiary = tertiary,
        onTertiary = onAccent(tertiary),
        tertiaryContainer = tertiary.copy(alpha = 0.22f).compositeOver(raised),
        onTertiaryContainer = Ink,
        background = bg,
        onBackground = Ink,
        surface = bg,
        onSurface = Ink,
        surfaceVariant = GlassTone.copy(alpha = 0.08f).compositeOver(bg),
        onSurfaceVariant = InkDim,
        surfaceContainerLowest = bg,
        surfaceContainerLow = raised,
        surfaceContainer = GlassTone.copy(alpha = 0.05f).compositeOver(raised),
        surfaceContainerHigh = GlassTone.copy(alpha = 0.08f).compositeOver(raised),
        surfaceContainerHighest = GlassTone.copy(alpha = 0.12f).compositeOver(raised),
        outline = InkFaint,
        outlineVariant = LineTone.copy(alpha = 0.12f).compositeOver(bg),
    )
}

internal fun lightScheme(dark: Color): ColorScheme {
    val accent = Color(ArtAccent.forLight(dark.toArgb()))
    val secondary = deriveSecondary(dark, dark = false)
    val tertiary = deriveTertiary(dark, dark = false)
    return lightColorScheme(
        primary = accent,
        onPrimary = onAccent(accent),
        primaryContainer = accent.copy(alpha = 0.14f).compositeOver(PageLight),
        onPrimaryContainer = InkLight,
        secondary = secondary,
        onSecondary = onAccent(secondary),
        secondaryContainer = secondary.copy(alpha = 0.14f).compositeOver(PageLight),
        onSecondaryContainer = InkLight,
        tertiary = tertiary,
        onTertiary = onAccent(tertiary),
        tertiaryContainer = tertiary.copy(alpha = 0.14f).compositeOver(PageLight),
        onTertiaryContainer = InkLight,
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

/** Animates the colours that follow the accent, using M3 Expressive slow effects spring (zero overshoot). */
@Composable
private fun animated(target: ColorScheme): ColorScheme {
    @Composable fun a(c: Color) = animateColorAsState(c, Motion.slowEffects(), label = "theme").value
    return target.copy(
        primary = a(target.primary),
        onPrimary = a(target.onPrimary),
        primaryContainer = a(target.primaryContainer),
        onPrimaryContainer = a(target.onPrimaryContainer),
        secondary = a(target.secondary),
        onSecondary = a(target.onSecondary),
        secondaryContainer = a(target.secondaryContainer),
        onSecondaryContainer = a(target.onSecondaryContainer),
        tertiary = a(target.tertiary),
        onTertiary = a(target.onTertiary),
        tertiaryContainer = a(target.tertiaryContainer),
        onTertiaryContainer = a(target.onTertiaryContainer),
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
    uiStyle: UiStyle = UiStyle.MODERN,
    amoledBlack: Boolean = false,
    accentPreset: AccentPreset = AccentPreset.TARANE,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val context = LocalContext.current
    val accent = colors?.accent
        ?: if (accentPreset != AccentPreset.TARANE) Color(accentPreset.argb)
        else if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(context).primary
        else Color(ArtAccent.DEFAULT)
    val scheme = animated(if (dark) darkScheme(accent, amoled = amoledBlack) else lightScheme(accent))
    val glow = animateColorAsState(vivid(accent), Motion.slowEffects(), label = "glow").value
    CompositionLocalProvider(
        LocalNowPlayingColors provides colors,
        LocalGlass provides glass(dark, glow, rememberBlurAllowed(), rememberMotionAllowed(reduceMotion), uiStyle, amoled = amoledBlack),
    ) {
        MaterialTheme(colorScheme = scheme, typography = Type, shapes = AppShapes, content = content)
    }
}

/** Now Playing always draws dark, over the album art, as on desktop. */
@Composable
internal fun NowPlayingTheme(content: @Composable () -> Unit) {
    val outer = LocalGlass.current
    val accent = LocalNowPlayingColors.current?.accent ?: Color(ArtAccent.DEFAULT)
    CompositionLocalProvider(LocalGlass provides glass(true, outer.glow, outer.blur, outer.motion, outer.style)) {
        MaterialTheme(colorScheme = animated(darkScheme(accent)), typography = Type, shapes = AppShapes, content = content)
    }
}

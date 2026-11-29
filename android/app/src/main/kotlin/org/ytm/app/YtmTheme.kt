package org.ytm.app

import android.net.Uri
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ytm.app.core.ArtAccent
import org.ytm.app.core.ThemeMode

// The desktop's base colours (crates/ytm-desktop/src/theme.rs).
private val Bg = Color(0xFF0C0A0E)
private val Text = Color(0xFFF2F0F5)
private val TextDim = Color(0xFFB2ACBA)
private val TextFaint = Color(0xFF827C8C)
private val BgLight = Color(0xFFF6F4F8)
private val TextLight = Color(0xFF16141A)
private val TextDimLight = Color(0xFF56525E)
private val TextFaintLight = Color(0xFF7C7684)

/** The current song's accent, readable on dark surfaces; null while nothing is playing. */
internal val LocalArtAccent = staticCompositionLocalOf<Color?> { null }

/** The accent of the cover at [uri], picked as the desktop does; null until it's known. */
@Composable
internal fun rememberArtAccent(uri: Uri?): Color? {
    val context = LocalContext.current
    var accent by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(uri) {
        if (uri == null) { accent = null; return@LaunchedEffect }
        val request = ImageRequest.Builder(context).data(uri)
            .size(ArtAccent.SIZE).allowHardware(false).build()
        val picked = try {
            (context.imageLoader.execute(request) as? SuccessResult)?.drawable?.let { drawable ->
                withContext(Dispatchers.Default) { ArtAccent.of(drawable.toBitmap()) }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        // A cover that can't be read keeps the last accent rather than flashing back.
        if (picked != null) accent = Color(picked)
    }
    return accent
}

/** White or near-black on the accent, whichever has more contrast (WCAG ratio). */
private fun onAccent(accent: Color): Color {
    val l = accent.luminance()
    return if ((l + 0.05f) / 0.05f > 1.05f / (l + 0.05f)) Color(0xFF101010) else Color.White
}

private fun darkScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = onAccent(accent),
    primaryContainer = accent.copy(alpha = 0.28f).compositeOver(Bg),
    onPrimaryContainer = Text,
    secondary = accent,
    onSecondary = onAccent(accent),
    secondaryContainer = accent.copy(alpha = 0.22f).compositeOver(Bg),
    onSecondaryContainer = Text,
    tertiary = accent,
    background = Bg,
    onBackground = Text,
    surface = Bg,
    onSurface = Text,
    surfaceVariant = Color.White.copy(alpha = 0.08f).compositeOver(Bg),
    onSurfaceVariant = TextDim,
    surfaceContainerLowest = Bg,
    surfaceContainerLow = Color.White.copy(alpha = 0.03f).compositeOver(Bg),
    surfaceContainer = Color.White.copy(alpha = 0.05f).compositeOver(Bg),
    surfaceContainerHigh = Color.White.copy(alpha = 0.08f).compositeOver(Bg),
    surfaceContainerHighest = Color.White.copy(alpha = 0.11f).compositeOver(Bg),
    outline = TextFaint,
    outlineVariant = Color.White.copy(alpha = 0.12f).compositeOver(Bg),
)

private fun lightScheme(dark: Color): ColorScheme {
    val accent = Color(ArtAccent.forLight(dark.toArgb()))
    return lightColorScheme(
        primary = accent,
        onPrimary = Color.White,
        primaryContainer = accent.copy(alpha = 0.16f).compositeOver(BgLight),
        onPrimaryContainer = TextLight,
        secondary = accent,
        onSecondary = Color.White,
        secondaryContainer = accent.copy(alpha = 0.14f).compositeOver(BgLight),
        onSecondaryContainer = TextLight,
        tertiary = accent,
        background = BgLight,
        onBackground = TextLight,
        surface = BgLight,
        onSurface = TextLight,
        surfaceVariant = Color.Black.copy(alpha = 0.06f).compositeOver(BgLight),
        onSurfaceVariant = TextDimLight,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color.Black.copy(alpha = 0.02f).compositeOver(BgLight),
        surfaceContainer = Color.Black.copy(alpha = 0.04f).compositeOver(BgLight),
        surfaceContainerHigh = Color.Black.copy(alpha = 0.06f).compositeOver(BgLight),
        surfaceContainerHighest = Color.Black.copy(alpha = 0.09f).compositeOver(BgLight),
        outline = TextFaintLight,
        outlineVariant = Color.Black.copy(alpha = 0.12f).compositeOver(BgLight),
    )
}

private val Type = Typography().let { base ->
    base.copy(
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold, fontSize = 30.sp),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Medium),
    )
}

/** Animates every colour of [target] so a new song's accent fades in instead of snapping. */
@Composable
private fun animated(target: ColorScheme): ColorScheme {
    @Composable fun a(c: Color) = animateColorAsState(c, tween(700), label = "theme").value
    return target.copy(
        primary = a(target.primary),
        onPrimary = a(target.onPrimary),
        primaryContainer = a(target.primaryContainer),
        secondary = a(target.secondary),
        secondaryContainer = a(target.secondaryContainer),
        tertiary = a(target.tertiary),
        background = a(target.background),
        surface = a(target.surface),
        onSurface = a(target.onSurface),
        onSurfaceVariant = a(target.onSurfaceVariant),
    )
}

/** The app theme: the playing song's accent, or Material You (else the desktop's red) when idle. */
@Composable
internal fun YtmTheme(accent: Color?, mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val context = LocalContext.current
    val scheme = when {
        accent != null -> if (dark) darkScheme(accent) else lightScheme(accent)
        // Material You's wallpaper colour, in the same app-wide scheme a cover would get.
        Build.VERSION.SDK_INT >= 31 -> dynamicDarkColorScheme(context).primary.let {
            if (dark) darkScheme(it) else lightScheme(it)
        }
        else -> Color(ArtAccent.DEFAULT).let { if (dark) darkScheme(it) else lightScheme(it) }
    }
    CompositionLocalProvider(LocalArtAccent provides accent) {
        MaterialTheme(colorScheme = animated(scheme), typography = Type, content = content)
    }
}

/** Now Playing always draws dark, over the album art, as on desktop. */
@Composable
internal fun NowPlayingTheme(content: @Composable () -> Unit) {
    val accent = LocalArtAccent.current ?: MaterialTheme.colorScheme.primary.let {
        if (it.luminance() < 0.25f) Color(ArtAccent.DEFAULT) else it
    }
    MaterialTheme(colorScheme = animated(darkScheme(accent)), typography = Type, content = content)
}

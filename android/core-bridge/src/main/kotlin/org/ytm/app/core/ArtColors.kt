package org.ytm.app.core

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A cover's colours: the accent the desktop would pick, and four for a mesh backdrop. */
@Immutable
data class ArtColors(val accent: Color, val mesh: List<Color>)

/**
 * The colours of the cover at [model] (a URL or Uri); null until known. A cover that
 * can't be read keeps the last colours rather than flashing back to none.
 */
@Composable
fun rememberArtColors(model: Any?): ArtColors? {
    val context = LocalContext.current
    var colors by remember { mutableStateOf<ArtColors?>(null) }
    LaunchedEffect(model) {
        if (model == null || (model is Uri && model == Uri.EMPTY)) { colors = null; return@LaunchedEffect }
        val request = ImageRequest.Builder(context).data(model)
            .size(ArtAccent.SIZE * 2).allowHardware(false).build()
        val picked = try {
            (context.imageLoader.execute(request) as? SuccessResult)?.drawable?.let { drawable ->
                withContext(Dispatchers.Default) {
                    val bitmap = drawable.toBitmap()
                    ArtColors(Color(ArtAccent.of(bitmap)), ArtAccent.mesh(bitmap).map(::Color))
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        if (picked != null) colors = picked
    }
    return colors
}

/** The playing song's cover colours, provided by the app; null while nothing plays. */
val LocalNowPlayingColors = androidx.compose.runtime.staticCompositionLocalOf<ArtColors?> { null }

/** The playing song's video id, so rows can mark it; null while nothing plays. */
val LocalNowPlayingId = androidx.compose.runtime.compositionLocalOf<String?> { null }

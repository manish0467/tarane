package org.ytm.app.core

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.YtmException

sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Ready<T>(val value: T) : LoadState<T>
    data class Failed(val message: String) : LoadState<Nothing>
}

suspend fun <T> load(block: suspend () -> T): LoadState<T> = try {
    LoadState.Ready(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    LoadState.Failed(error.readableMessage())
}

fun Throwable.readableMessage(): String = when (this) {
    is YtmException.InvalidArgument -> "This item or request is no longer valid."
    is YtmException.SignInRequired -> "Sign in from Account to continue."
    is YtmException.PermissionDenied -> "YouTube Music denied access."
    is YtmException.Unavailable -> "This item is unavailable."
    is YtmException.Offline -> "Could not connect. Check your network and try again."
    is YtmException.Timeout -> "YouTube Music took too long to respond."
    is YtmException.RateLimited -> "Too many requests. Try again in a moment."
    is YtmException.Storage -> "Could not access saved credentials."
    is YtmException.ChallengeFailed -> "Sign-in could not be completed. Try again."
    is YtmException.AccountChanged -> "Your account changed. Refresh and try again."
    is YtmException.Service -> status?.let { "YouTube Music returned HTTP $it." }
        ?: "YouTube Music could not complete this request."
    else -> "Something went wrong. Try again."
}

@Composable
fun ScreenHeading(title: String, subtitle: String? = null) {
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineLarge)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun LoadingRow() {
    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
    }
}

@Composable
fun MessageRow(message: String, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (retry != null) TextButton(onClick = retry) { Text("Try again") }
    }
}

@Composable
fun SectionTitle(title: String) {
    if (title.isNotBlank()) {
        Text(title, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
fun Artwork(thumbs: List<Thumb>, modifier: Modifier, round: Boolean = false) {
    AsyncImage(
        model = thumbs.maxByOrNull { it.width }?.url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .clip(if (round) CircleShape else RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
fun TrackRow(track: Track, onSong: (Track) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onSong(track) }.padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track.thumbs, Modifier.size(54.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            val artists = track.artists.joinToString { it.name }
            if (artists.isNotBlank()) {
                Text(artists, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun CardShelf(title: String, cards: List<Card>, onTarget: (Target) -> Unit) {
    if (cards.isEmpty()) return
    Column {
        SectionTitle(title)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(cards) { card ->
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier.size(width = 144.dp, height = 201.dp).clip(shape)
                        .clickable { onTarget(card.target) },
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Artwork(card.thumbs, Modifier.size(144.dp), round = card.round)
                    Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    if (card.subtitle.isNotBlank()) {
                        Text(card.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

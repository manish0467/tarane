package org.ytm.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ytm.app.core.Dimens
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.Shapes
import org.ytm.app.core.aiMessage
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiAboutResult
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.aiAboutText

/** About this song: documented facts apart from an interpretation of the lyrics, clearly labelled AI. */
@Composable
internal fun AboutSongScreen(music: MusicRepository, track: Track, close: () -> Unit) {
    val glass = LocalGlass.current
    var result by remember(track.id) { mutableStateOf<LoadState<AiAboutResult>?>(null) }
    LaunchedEffect(track.id) {
        result = load {
            music.client().aiAboutSong(
                track.id, track.title, track.artists.joinToString { it.name }, track.album?.name, null,
            )
        }
    }
    LazyColumn(contentPadding = chromePadding()) {
        item {
            ScreenHeading(aiAboutText("title")) {
                IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
            Text("${track.title} · ${track.artists.joinToString { it.name }}", Modifier.padding(horizontal = Dimens.gutter),
                style = MaterialTheme.typography.titleMedium, color = glass.ink)
        }
        item {
            when (val response = result) {
                null, LoadState.Loading -> LoadingRow()
                is LoadState.Failed -> MessageRow(response.message)
                is LoadState.Ready -> when (val answer = response.value) {
                    is AiAboutResult.About -> Column(
                        Modifier.padding(Dimens.gutter).glassFill(Shapes.card).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (answer.article.facts.isNotEmpty()) {
                            Text(aiAboutText("facts"), style = MaterialTheme.typography.titleSmall, color = glass.ink)
                            answer.article.facts.forEach { fact ->
                                Text("• $fact", style = MaterialTheme.typography.bodyMedium, color = glass.ink)
                            }
                        }
                        answer.article.interpretation?.let { text ->
                            Text(aiAboutText("interpretation"), style = MaterialTheme.typography.titleSmall, color = glass.ink)
                            Text(text, style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
                        }
                        Text(aiAboutText("label"), style = MaterialTheme.typography.labelMedium, color = glass.inkFaint)
                    }
                    AiAboutResult.NotEnough -> MessageRow(aiAboutText("not-enough"))
                    is AiAboutResult.Failed -> MessageRow(answer.status.aiMessage())
                }
            }
        }
    }
}

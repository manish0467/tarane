package org.ytm.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import org.ytm.app.core.ArtistInstagramFeed
import org.ytm.app.core.ArtistSocials
import org.ytm.app.core.Artwork
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.Shapes
import org.ytm.app.core.aiMessage
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiAboutResult
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.aiAboutText

/**
 * About this song & artist: works cleanly for both YouTube Music and Spotify tracks (with or without AI).
 * Shows track details, artist socials (Wikidata), live Instagram posts (when enabled & connected),
 * and AI facts + lyric interpretation when AI About is enabled.
 */
@Composable
internal fun AboutSongScreen(
    music: MusicRepository,
    track: Track,
    onTarget: (Target) -> Unit,
    close: () -> Unit,
) {
    val glass = LocalGlass.current
    val context = LocalContext.current
    val settings by music.settings.values.collectAsStateWithLifecycle()
    val igConnected by music.instagramConnected.collectAsStateWithLifecycle()
    val aiOn = settings?.aiEnabled == true && settings?.aiAbout == true
    val showSocials = settings?.artistSocials != false
    val showLiveInsta = settings?.artistInstagramPosts == true
    val instaBridgeUrl = settings?.instagramBridgeUrl.orEmpty()
    val primaryArtist = track.artists.firstOrNull()
    val artistName = primaryArtist?.name?.trim().orEmpty()
    val isSpotify = track.id.startsWith("sp:t:")

    var result by remember(track.id, aiOn) { mutableStateOf<LoadState<AiAboutResult>?>(null) }
    var socials by remember(artistName, showSocials) { mutableStateOf<ArtistSocials?>(null) }
    var instaFeed by remember(artistName, showLiveInsta, igConnected, instaBridgeUrl) {
        mutableStateOf<ArtistInstagramFeed?>(null)
    }
    var loadingArtist by remember(artistName, showSocials, showLiveInsta) { mutableStateOf(false) }

    LaunchedEffect(track.id, aiOn) {
        if (!aiOn) {
            result = null
            return@LaunchedEffect
        }
        result = load {
            music.client().aiAboutSong(
                track.id, track.title, track.artists.joinToString { it.name }, track.album?.name, null,
            )
        }
    }

    LaunchedEffect(artistName, showSocials, showLiveInsta, igConnected, instaBridgeUrl) {
        if (artistName.isBlank() || (!showSocials && !showLiveInsta)) {
            socials = null
            instaFeed = null
            loadingArtist = false
            return@LaunchedEffect
        }
        loadingArtist = true
        val fetchedSocials = music.artistInstagram.fetchSocials(artistName)
        socials = if (showSocials) fetchedSocials else null
        if (showLiveInsta) {
            val session = music.getInstagramSession()
            val direct = if (session != null) {
                music.artistInstagram.fetchDirectPosts(
                    artistName = artistName,
                    cookieHeader = session.first,
                    csrfToken = session.second,
                    knownHandle = fetchedSocials?.instagramHandle,
                )
            } else null
            instaFeed = direct ?: if (instaBridgeUrl.isNotBlank()) {
                music.artistInstagram.fetch(
                    baseUrl = instaBridgeUrl,
                    artistName = artistName,
                    bearerToken = music.getInstagramBridgeToken(),
                )
            } else null
        } else {
            instaFeed = null
        }
        loadingArtist = false
    }

    val openExternal: (String) -> Unit = { url ->
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    LazyColumn(
        contentPadding = chromePadding(extraBottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = Dimens.gap, end = Dimens.gutter, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = close)
                Text(
                    aiAboutText("title"),
                    style = MaterialTheme.typography.headlineSmall,
                    color = glass.ink,
                )
            }
        }
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.gutter)
                    .glassFill(Shapes.card, strong = true)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Artwork(track.thumbs, Modifier.size(64.dp), shape = Shapes.art)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = glass.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (track.artists.isNotEmpty()) {
                            Text(
                                track.artists.joinToString { it.name },
                                style = MaterialTheme.typography.bodyMedium,
                                color = glass.inkDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val metaLine = listOfNotNull(
                            track.album?.name?.takeIf { it.isNotBlank() },
                            if (isSpotify) "Spotify" else "YouTube Music",
                        ).joinToString(" · ")
                        Text(
                            metaLine,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSpotify) Color(0xFF1ED760) else glass.glow,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                primaryArtist?.id?.takeIf { it.isNotBlank() }?.let { artistId ->
                    GlassButton(
                        text = "Open ${primaryArtist.name}",
                        icon = Icons.Filled.Person,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        close()
                        onTarget(Target.Artist(artistId))
                    }
                }
            }
        }
        if (loadingArtist && socials == null && instaFeed == null) {
            item { LoadingRow() }
        }
        socials?.takeUnless { it.isEmpty }?.let { s ->
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.gutter)
                        .glassFill(Shapes.card)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Artist socials", style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.instagramUrl?.let { url ->
                            item { GlassChip("@${s.instagramHandle} · Instagram", selected = false) { openExternal(url) } }
                        }
                        s.twitterUrl?.let { url ->
                            item { GlassChip("@${s.twitterHandle} · X", selected = false) { openExternal(url) } }
                        }
                        s.websiteUrl?.let { url ->
                            item { GlassChip("Official site", selected = false) { openExternal(url) } }
                        }
                    }
                }
            }
        }
        instaFeed?.takeIf { it.posts.isNotEmpty() }?.let { feed ->
            item {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Dimens.gutter),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.PhotoCamera, null, Modifier.size(18.dp), tint = glass.glow)
                            Text(
                                "@${feed.username}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = glass.ink,
                            )
                            if (feed.isVerified) {
                                Icon(Icons.Filled.Verified, "Verified", Modifier.size(15.dp), tint = Color(0xFF3897F0))
                            }
                        }
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .clickable { openExternal(feed.profileUrl) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("Open Instagram", style = MaterialTheme.typography.labelMedium, color = glass.inkDim)
                            Icon(Icons.Filled.OpenInNew, null, Modifier.size(13.dp), tint = glass.inkDim)
                        }
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Dimens.gutter),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(feed.posts, key = { it.id }) { post ->
                            Column(
                                Modifier
                                    .width(156.dp)
                                    .clip(Shapes.art)
                                    .glassFill(Shapes.art)
                                    .border(1.dp, glass.hairline, Shapes.art)
                                    .clickable { openExternal(post.url) },
                            ) {
                                Box(Modifier.fillMaxWidth().height(156.dp)) {
                                    AsyncImage(
                                        model = post.thumbnailUrl,
                                        contentDescription = post.caption.ifBlank { "Instagram post" },
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    if (post.isVideo) {
                                        Box(
                                            Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.65f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, "Reel", Modifier.size(15.dp), tint = Color.White)
                                        }
                                    }
                                }
                                if (post.caption.isNotBlank()) {
                                    Text(
                                        post.caption,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glass.inkDim,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (aiOn) {
            item {
                when (val response = result) {
                    null, LoadState.Loading -> LoadingRow()
                    is LoadState.Failed -> MessageRow(response.message)
                    is LoadState.Ready -> when (val answer = response.value) {
                        is AiAboutResult.About -> Column(
                            Modifier
                                .padding(horizontal = Dimens.gutter)
                                .glassFill(Shapes.card)
                                .padding(16.dp),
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
}

package org.ytm.app.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.ytm.app.core.Corners
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import org.ytm.app.core.LocalGlass
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import org.ytm.app.core.Dimens
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ytm.app.core.Artwork
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.load
import uniffi.ytm_ffi.Account
import uniffi.ytm_ffi.Channels
import uniffi.ytm_ffi.SignInResult
import uniffi.ytm_ffi.SignInSite
import uniffi.ytm_ffi.Thumb

private data class AccountState(
    val account: LoadState<Account?> = LoadState.Loading,
    val channels: LoadState<Channels>? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

private class AccountViewModel(private val music: MusicRepository) : ViewModel() {
    private val mutable = MutableStateFlow(AccountState())
    val state = mutable.asStateFlow()
    private var refreshJob: Job? = null

    init {
        viewModelScope.launch { music.accountRevision.collect { refresh() } }
    }

    fun refresh() {
        if (mutable.value.busy) return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch { readAccount() }
    }

    private suspend fun readAccount() {
        mutable.update { it.copy(account = LoadState.Loading, channels = null) }
        val account = load { music.client().account() }
        val signedIn = account is LoadState.Ready && account.value != null
        if (signedIn) {
            val acc = (account as LoadState.Ready).value!!
            music.profiles.updateProfileInfo(music.profiles.activeId, acc.name, acc.photo)
        }
        mutable.update { it.copy(account = account, channels = if (signedIn) LoadState.Loading else null) }
        if (signedIn) {
            val channels = load { music.client().channels() }
            mutable.update { it.copy(channels = channels) }
        }
    }

    fun signIn() = mutate {
        val site = if (music.profiles.activeProfile().provider == org.ytm.app.core.ProfileProvider.SPOTIFY) {
            SignInSite.SPOTIFY
        } else {
            SignInSite.GOOGLE
        }
        (music.client().signIn(site) == SignInResult.SIGNED_IN).also {
            if (it) {
                music.sessionReplaced()
                music.settings.signInOffered()
            }
        }
    }

    fun signOut() = mutate {
        val site = if (music.profiles.activeProfile().provider == org.ytm.app.core.ProfileProvider.SPOTIFY) {
            SignInSite.SPOTIFY
        } else {
            SignInSite.GOOGLE
        }
        music.client().signOut(site)
        music.sessionReplaced()
        true
    }

    fun switch(pageId: String?, epoch: ULong) = mutate {
        music.client().switchChannel(pageId, epoch)
        true
    }

    fun switchProfile(profileId: String) = mutate {
        music.switchProfile(profileId)
    }

    fun addProfileAndSignIn(provider: org.ytm.app.core.ProfileProvider) = mutate {
        music.createAndSwitchProfile(provider)
        val site = if (provider == org.ytm.app.core.ProfileProvider.SPOTIFY) SignInSite.SPOTIFY else SignInSite.GOOGLE
        val ok = music.client().signIn(site) == SignInResult.SIGNED_IN
        if (ok) {
            music.sessionReplaced()
            music.settings.signInOffered()
        }
        true
    }

    fun removeProfile(profileId: String) = mutate {
        music.removeProfile(profileId)
    }

    private fun mutate(action: suspend () -> Boolean) {
        if (mutable.value.busy) return
        refreshJob?.cancel()
        mutable.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            when (val result = load(action)) {
                is LoadState.Ready -> if (result.value) {
                    music.accountChanged()
                    readAccount()
                }
                is LoadState.Failed -> mutable.update { it.copy(message = result.message) }
                LoadState.Loading -> Unit
            }
            mutable.update { it.copy(busy = false) }
        }
    }
}

/** The signed-in account's photo, or a person icon, as the button that opens Settings. */
@Composable
fun AccountButton(music: MusicRepository, open: () -> Unit) {
    val model = viewModel { AccountViewModel(music) }
    val state by model.state.collectAsStateWithLifecycle()
    val photo = ((state.account as? LoadState.Ready)?.value)?.photo
    val rejected by music.sessionRejected.collectAsStateWithLifecycle()
    // One label whichever picture is shown, for TalkBack.
    IconButton(onClick = open, modifier = Modifier.semantics {
        contentDescription = if (rejected) "Account and settings: sign in again" else "Account and settings"
    }) {
        Box {
            // Signed in: the photo inside a thin ring of the accent.
            if (photo != null) Artwork(listOf(Thumb(photo, 80u, 80u)),
                Modifier.size(36.dp).border(2.dp, LocalGlass.current.glow, CircleShape).padding(3.dp), round = true)
            else Icon(Icons.Outlined.AccountCircle, contentDescription = null, Modifier.size(30.dp))
            // YouTube turned the saved sign-in down: a dot until it's signed in again (in Settings).
            if (rejected) Box(Modifier.align(Alignment.TopEnd).size(10.dp)
                .background(MaterialTheme.colorScheme.error, CircleShape))
        }
    }
}

/**
 * Home's offer to sign in, for someone who isn't: once, until they sign in or say "Not now"
 * (Settings › Account still has it after that).
 */
@Composable
fun SignInOffer(music: MusicRepository) {
    val model = viewModel { AccountViewModel(music) }
    val state by model.state.collectAsStateWithLifecycle()
    val prefs by music.settings.values.collectAsStateWithLifecycle(null)
    val signedOut = (state.account as? LoadState.Ready)?.value == null && state.account is LoadState.Ready
    if (!signedOut || prefs?.signInOffered != false) return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = Dimens.gapSmall)
            .glassFill(Shapes.card, strong = true).padding(Dimens.gap),
        verticalArrangement = Arrangement.spacedBy(Dimens.gapSmall),
    ) {
        Text("Bring your YouTube Music", style = MaterialTheme.typography.titleMedium)
        Text("Sign in with the Google account you use on YouTube Music, and your library, likes, playlists and mixes come with you.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.gapSmall), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = model::signIn, enabled = !state.busy) { Text("Sign in with Google") }
            TextButton(onClick = { scope.launch { music.settings.signInOffered() } }, enabled = !state.busy) { Text("Not now") }
        }
    }
}

/** The account at the top of Settings: who is signed in, sign in or out, and the channel in use. */
@Composable
fun AccountSection(music: MusicRepository) {
    val model = viewModel { AccountViewModel(music) }
    val state by model.state.collectAsStateWithLifecycle()
    val rejected by music.sessionRejected.collectAsStateWithLifecycle()
    val glass = LocalGlass.current
    // The account card sits on a soft glow of the accent, like the website's hero.
    Box(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = Dimens.gapSmall)
            .glassFill(Shapes.card, strong = true)
            .drawBehind {
                drawRect(Brush.radialGradient(listOf(glass.glow.copy(alpha = 0.30f), Color.Transparent),
                    center = Offset(size.width * 0.1f, 0f), radius = size.width * 0.9f))
            },
    ) {
        Column(Modifier.padding(vertical = Dimens.gap)) {
            state.message?.let { MessageRow(it) }
            // YouTube turned the saved sign-in down: signing in again replaces it.
            if (rejected) {
                MessageRow("YouTube no longer accepts the saved sign-in. Sign in again to carry on.")
                Button(onClick = model::signIn, enabled = !state.busy,
                    modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = Dimens.gapSmall).fillMaxWidth()) {
                    Text("Sign in again")
                }
            }
            when (val result = state.account) {
                LoadState.Loading -> LoadingRow()
                is LoadState.Failed -> {
                    MessageRow(result.message, model::refresh)
                    OutlinedButton(onClick = model::signOut, enabled = !state.busy, modifier = Modifier.padding(horizontal = Dimens.gutter)) {
                        Text("Sign out")
                    }
                }
                is LoadState.Ready -> {
                    val account = result.value
                    val activeProfile = music.profiles.activeProfile()
                    val isSpotify = activeProfile.provider == org.ytm.app.core.ProfileProvider.SPOTIFY
                    if (account == null) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(Icons.Outlined.AccountCircle, null, Modifier.size(44.dp),
                                    tint = if (isSpotify) Color(0xFF1ED760) else glass.inkDim)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(if (isSpotify) "Spotify · Not signed in" else "Not signed in", style = MaterialTheme.typography.titleMedium, color = glass.ink)
                                    Text(
                                        if (isSpotify) "Sign in with Spotify to browse your Spotify Home, Search, recommendations, playlists & like songs."
                                        else "Sign in with your Google account to bring your YouTube Music library, likes and mixes.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glass.inkDim,
                                    )
                                }
                            }
                            org.ytm.app.core.GlowButton(
                                text = if (isSpotify) "Sign in with Spotify" else "Sign in with Google",
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = model::signIn,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            account.photo?.let { Artwork(listOf(Thumb(it, 80u, 80u)), Modifier.size(48.dp), round = true) }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    account.name ?: activeProfile.provider.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = glass.ink,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                                Text(
                                    "Signed in · ${activeProfile.provider.label}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSpotify) Color(0xFF1ED760) else glass.glow,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                            org.ytm.app.core.GlassChip("Sign out", selected = false) {
                                if (!state.busy) model.signOut()
                            }
                        }
                        Channels(state, model)
                    }
                }
            }
            ProfilesSection(music, state, model)
            if (state.busy && state.account !is LoadState.Loading) LoadingRow()
        }
    }
}

@Composable
private fun Channels(state: AccountState, model: AccountViewModel) {
    when (val channels = state.channels) {
        LoadState.Loading -> LoadingRow()
        is LoadState.Failed -> MessageRow(channels.message, model::refresh)
        is LoadState.Ready -> {
            val data = channels.value
            // A single channel has nothing to switch to.
            if (data.list.size < 2) return
            Text("Channel", Modifier.padding(start = Dimens.gutter, end = Dimens.gutter, top = Dimens.gap),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            data.list.forEach { channel ->
                val selected = channel.pageId == data.current
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !state.busy && !selected) { model.switch(channel.pageId, data.epoch) }
                        .padding(horizontal = Dimens.gutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Column {
                        Text(channel.name)
                        channel.handle?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        null -> Unit
    }
}

@Composable
private fun ProfilesSection(music: MusicRepository, state: AccountState, model: AccountViewModel) {
    val profilesState by music.profiles.state.collectAsStateWithLifecycle()
    val glass = org.ytm.app.core.LocalGlass.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Profiles",
            style = MaterialTheme.typography.labelLarge,
            color = glass.inkDim,
        )
        profilesState.profiles.forEach { profile ->
            val selected = profile.id == profilesState.activeId
            val isSpotify = profile.provider == org.ytm.app.core.ProfileProvider.SPOTIFY
            val badgeTint = if (isSpotify) Color(0xFF1ED760) else Color(0xFFFF4D67)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        with(org.ytm.app.core.LocalGlass.current) {
                            Modifier
                        },
                    )
                    .clickable(enabled = !state.busy && !selected) { model.switchProfile(profile.id) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RadioButton(selected = selected, onClick = null)
                if (profile.photo != null) {
                    Artwork(listOf(Thumb(profile.photo!!, 64u, 64u)), Modifier.size(34.dp), round = true)
                } else {
                    Icon(
                        Icons.Outlined.AccountCircle,
                        null,
                        Modifier.size(34.dp),
                        tint = badgeTint,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(profile.name, style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    Text(
                        if (selected) "${profile.provider.label} · Active" else profile.provider.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) badgeTint else glass.inkDim,
                    )
                }
                if (profile.id != org.ytm.app.core.DEFAULT_PROFILE_ID && !selected) {
                    IconButton(onClick = { model.removeProfile(profile.id) }, enabled = !state.busy) {
                        Icon(Icons.Filled.DeleteOutline, "Remove profile", tint = glass.inkDim)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            org.ytm.app.core.GlassButton(
                text = "YouTube",
                icon = Icons.Filled.Add,
                enabled = !state.busy,
                modifier = Modifier.weight(1f),
            ) { model.addProfileAndSignIn(org.ytm.app.core.ProfileProvider.YOUTUBE_MUSIC) }
            org.ytm.app.core.GlassButton(
                text = "Spotify",
                icon = Icons.Filled.Add,
                enabled = !state.busy,
                modifier = Modifier.weight(1f),
            ) { model.addProfileAndSignIn(org.ytm.app.core.ProfileProvider.SPOTIFY) }
        }
    }
}

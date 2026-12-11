package org.ytm.app.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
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
        mutable.update { it.copy(account = account, channels = if (signedIn) LoadState.Loading else null) }
        if (signedIn) {
            val channels = load { music.client().channels() }
            mutable.update { it.copy(channels = channels) }
        }
    }

    fun signIn() = mutate {
        (music.client().signIn(SignInSite.GOOGLE) == SignInResult.SIGNED_IN).also {
            if (it) {
                music.signedIn()
                music.sessionReplaced()
                music.settings.signInOffered()
            }
        }
    }

    fun signOut() = mutate {
        music.client().signOut(SignInSite.GOOGLE)
        music.sessionReplaced()
        true
    }

    fun switch(pageId: String?, epoch: ULong) = mutate {
        music.client().switchChannel(pageId, epoch)
        true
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
                    if (account == null) {
                        Row(Modifier.padding(horizontal = Dimens.gutter), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.gap)) {
                            Icon(Icons.Outlined.AccountCircle, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f)) {
                                Text("Not signed in", style = MaterialTheme.typography.titleMedium)
                                Text("Sign in with the Google account you use on YouTube Music to bring your library, likes and mixes.", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Button(onClick = model::signIn, enabled = !state.busy,
                            modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = Dimens.gapSmall).fillMaxWidth()) {
                            Text("Sign in with Google")
                        }
                    } else {
                        Row(Modifier.padding(horizontal = Dimens.gutter), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.gap)) {
                            account.photo?.let { Artwork(listOf(Thumb(it, 80u, 80u)), Modifier.size(52.dp), round = true) }
                            Column(Modifier.weight(1f)) {
                                Text(account.name ?: "YouTube Music account", style = MaterialTheme.typography.titleMedium)
                                Text("Signed in", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = model::signOut, enabled = !state.busy) { Text("Sign out") }
                        }
                        Channels(state, model)
                    }
                }
            }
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

package org.ytm.app.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionTitle
import org.ytm.app.core.load
import uniffi.ytm_ffi.Account
import uniffi.ytm_ffi.Channels
import uniffi.ytm_ffi.ClientEvent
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
        viewModelScope.launch {
            music.events.collect { event ->
                if (event == ClientEvent.SESSION_REJECTED) {
                    mutable.update { it.copy(message = "YouTube rejected the saved sign-in. Sign out and sign in again.") }
                }
            }
        }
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
        music.client().signIn(SignInSite.GOOGLE) == SignInResult.SIGNED_IN
    }

    fun signOut() = mutate {
        music.client().signOut(SignInSite.GOOGLE)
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

@Composable
fun AccountScreen(music: MusicRepository, openSettings: () -> Unit) {
    val model = viewModel { AccountViewModel(music) }
    val state by model.state.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item { ScreenHeading("Account") }
        item { TextButton(onClick = openSettings, modifier = Modifier.padding(horizontal = 20.dp)) { Text("Settings") } }
        state.message?.let { message -> item { MessageRow(message) } }
        when (val result = state.account) {
            LoadState.Loading -> item { LoadingRow() }
            is LoadState.Failed -> item {
                MessageRow(result.message, model::refresh)
                OutlinedButton(onClick = model::signOut, enabled = !state.busy, modifier = Modifier.padding(horizontal = 20.dp)) {
                    Text("Sign out")
                }
            }
            is LoadState.Ready -> {
                val account = result.value
                if (account == null) {
                    item {
                        MessageRow("Sign in to see your library and channels.")
                        Button(onClick = model::signIn, enabled = !state.busy, modifier = Modifier.padding(horizontal = 20.dp)) {
                            Text("Sign in with Google")
                        }
                    }
                } else {
                    item {
                        Row(
                            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            account.photo?.let { Artwork(listOf(Thumb(it, 80u, 80u)), Modifier.size(64.dp), round = true) }
                            Column {
                                Text(account.name ?: "YouTube Music account")
                                OutlinedButton(onClick = model::signOut, enabled = !state.busy) { Text("Sign out") }
                            }
                        }
                    }
                    when (val channels = state.channels) {
                        LoadState.Loading -> item { LoadingRow() }
                        is LoadState.Failed -> item { MessageRow(channels.message, model::refresh) }
                        is LoadState.Ready -> {
                            item { SectionTitle("Channels") }
                            val data = channels.value
                            if (data.list.isEmpty()) item { MessageRow("No channels were found.") }
                            items(data.list) { channel ->
                                val selected = channel.pageId == data.current
                                val choose = { model.switch(channel.pageId, data.epoch) }
                                Row(
                                    Modifier.fillMaxWidth().clickable(enabled = !state.busy && !selected, onClick = choose)
                                        .padding(horizontal = 20.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    RadioButton(selected = selected, onClick = null)
                                    Column {
                                        Text(channel.name)
                                        channel.handle?.let { Text(it) }
                                    }
                                }
                            }
                        }
                        null -> Unit
                    }
                }
            }
        }
        if (state.busy && state.account !is LoadState.Loading) item { LoadingRow() }
    }
}

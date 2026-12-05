package org.ytm.app

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JamSheet(model: PlayerModel, invitation: String) {
    val room by model.jam.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var input by rememberSaveable(invitation) { mutableStateOf(invitation) }
    var name by rememberSaveable { mutableStateOf("") }
    val online by model.online.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = model::closeJam) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Jam", style = MaterialTheme.typography.titleLarge)
            if (room.code == null) {
                // Everyone in a room hears the same song through the server: no connection, no Jam.
                if (!online) Text("Jam needs a connection. Connect to host or join a room.",
                    color = MaterialTheme.colorScheme.error)
                OutlinedTextField(name, { name = it.take(32) }, label = { Text("Your name") }, singleLine = true)
                Button({ model.openJam(null, name) }, enabled = online) { Text("Host a room") }
                OutlinedTextField(input, { input = it }, label = { Text("Room code or link") }, singleLine = true)
                Button({ model.openJam(input, name) }, enabled = online && input.isNotBlank()) { Text("Join") }
            } else {
                when {
                    room.reconnecting -> Text("Reconnecting…")
                    room.you.isEmpty() -> Text("Connecting…")
                    else -> {
                        Text("Room code · ${room.code}")
                        TextButton({
                            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, room.link)
                            context.startActivity(Intent.createChooser(share, "Share Jam"))
                        }) { Text("Share invitation") }
                        for (member in room.members) {
                            val role = if (member.id == room.hostId) " · Host" else ""
                            val you = if (member.id == room.you) " (you)" else ""
                            Text("${member.name}$you$role")
                        }
                        if (room.host) {
                            Row { Checkbox(room.control, { model.permissions(it, room.queue) }); Text("Guests control playback") }
                            Row { Checkbox(room.queue, { model.permissions(room.control, it) }); Text("Guests can add songs") }
                        } else Text(if (room.control) "Everyone controls playback" else "The host controls playback")
                    }
                }
                if (invitation.isNotEmpty() && invitation != room.code) Text("Leave this room to join $invitation.")
                Button({ model.leaveJam() }) { Text(if (room.host) "End room" else "Leave room") }
            }
            room.message?.let { Text(it) }
        }
    }
}

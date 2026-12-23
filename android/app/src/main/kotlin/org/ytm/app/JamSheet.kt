package org.ytm.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import org.ytm.app.core.Dimens
import org.ytm.app.core.FeedbackMessage
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalFeedback
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import org.ytm.app.core.listenTime
import org.ytm.app.core.pressable
import org.ytm.app.playback.JamStatus
import uniffi.ytm_ffi.JamMember
import uniffi.ytm_ffi.aiJamText

/** Jam: host or join a room, then the room itself (its code, who's in it, the host's switches). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JamSheet(model: PlayerModel, invitation: String) {
    val room by model.jam.collectAsStateWithLifecycle()
    val online by model.online.collectAsStateWithLifecycle()
    val glass = LocalGlass.current
    val feedback = LocalFeedback.current
    val sheetSnackbars = remember { SnackbarHostState() }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(model, feedback, sheetSnackbars, accessibility) {
        merge(model.messages.map { FeedbackMessage(it) }, feedback.messages).collectLatest { msg ->
            sheetSnackbars.showFeedback(msg, accessibility)
        }
    }
    ModalBottomSheet(
        onDismissRequest = model::closeJam,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = glass.raised,
        contentColor = glass.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 4.dp).size(36.dp, 4.dp).background(glass.hairlineStrong, CircleShape))
        },
    ) {
        Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                // A soft glow of the accent behind the header, like the account card.
                .drawBehind {
                    drawRect(Brush.radialGradient(listOf(glass.glow.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(size.width * 0.15f, 0f), radius = size.width * 0.8f))
                }
                .padding(horizontal = Dimens.gutter).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Header(room)
            if (room.code == null) {
                LastJam(model)
                Lobby(model, invitation, online)
            }
            else Room(model, room, invitation)
            room.message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = glass.inkDim,
                    modifier = Modifier.fillMaxWidth().glassFill(Shapes.small).padding(12.dp))
            }
        }
        SnackbarHost(sheetSnackbars, Modifier.align(Alignment.BottomCenter).padding(12.dp)) { data ->
            Snackbar(
                snackbarData = data,
                shape = Shapes.small,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                actionColor = MaterialTheme.colorScheme.primary,
            )
        }
        }
    }
}

@Composable
private fun Header(room: JamStatus) {
    val glass = LocalGlass.current
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(48.dp).background(glass.glow.copy(alpha = 0.22f), CircleShape).border(1.dp, glass.glow.copy(alpha = 0.5f), CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Groups, null, Modifier.size(24.dp), tint = glass.ink)
        }
        Column(Modifier.weight(1f)) {
            Text("Jam", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = glass.ink)
            Text(
                when {
                    room.code == null -> "Listen together, in sync, from anywhere"
                    room.reconnecting -> "Reconnecting…"
                    room.you.isEmpty() -> "Connecting…"
                    room.host -> "You're hosting"
                    else -> "You're a guest"
                },
                style = MaterialTheme.typography.bodyMedium, color = glass.inkDim,
            )
        }
        if (room.code != null) LiveBadge(live = !room.reconnecting && room.you.isNotEmpty())
    }
}

/** A dot that breathes while the room is live, and waits in grey while it connects. */
@Composable
private fun LiveBadge(live: Boolean) {
    val glass = LocalGlass.current
    val pulse by rememberInfiniteTransition(label = "live").animateFloat(0.35f, 1f,
        infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dot")
    val color = if (live) Color(0xFF4ADE80) else glass.inkFaint
    Row(Modifier.glassFill(CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).graphicsLayer { alpha = if (live) pulse else 1f }.background(color, CircleShape))
        Text(if (live) "LIVE" else "SYNCING", style = MaterialTheme.typography.labelSmall, color = glass.ink, letterSpacing = 0.1.em)
    }
}

/** The Jam that ended in the last few hours, with its recap to share. */
@Composable
private fun LastJam(model: PlayerModel) {
    val glass = LocalGlass.current
    val jams by remember { model.plays.observeJams() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val plays by remember { model.plays.observeJamPlays() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val last = jams.maxByOrNull { it.startedAt } ?: return
    val ended = last.endedAt ?: return
    if (System.currentTimeMillis() - ended > 12 * 60 * 60_000L) return
    val heard = plays.count { it.jamId == last.id }
    if (heard == 0) return
    Column(Modifier.fillMaxWidth().glassFill(Shapes.card, strong = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Your last Jam", style = MaterialTheme.typography.titleMedium, color = glass.ink)
        Text("Room ${last.code} · $heard ${if (heard == 1) "song" else "songs"} · ${listenTime(ended - last.startedAt)} together",
            style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
        ShareRecapWideButton(model, last.id, Modifier.fillMaxWidth())
    }
}

/** Before a room: your name, then host one or join one by code or link. */
@Composable
private fun Lobby(model: PlayerModel, invitation: String, online: Boolean) {
    val glass = LocalGlass.current
    var input by rememberSaveable(invitation) { mutableStateOf(invitation) }
    var name by rememberSaveable { mutableStateOf("") }
    // Everyone in a room hears the same song through the server: no connection, no Jam.
    if (!online) Row(
        Modifier.fillMaxWidth().glassFill(Shapes.small).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.CloudOff, null, Modifier.size(18.dp), tint = Color(0xFFFFB347))
        Text("Jam needs a connection to host or join a room.", style = MaterialTheme.typography.bodyMedium, color = glass.ink)
    }
    GlassField(name, { name = it.take(32) }, "Your name", "Shown to everyone in the room")
    Column(Modifier.fillMaxWidth().glassFill(Shapes.card, strong = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Start a room", style = MaterialTheme.typography.titleMedium, color = glass.ink)
        Text("Friends join with a code and hear what you play, as you play it.", style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
        GlowButton("Host a room", Icons.Filled.Groups, Modifier.fillMaxWidth(), enabled = online) { model.openJam(null, name) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f).height(1.dp).background(glass.hairline))
        Text("or join one", style = MaterialTheme.typography.labelMedium, color = glass.inkFaint)
        Box(Modifier.weight(1f).height(1.dp).background(glass.hairline))
    }
    GlassField(input, { input = it }, "Room code or link", "Like 555HZK", capitals = true)
    GlassButton("Join", Icons.AutoMirrored.Filled.Login, Modifier.fillMaxWidth(), enabled = online && input.isNotBlank()) { model.openJam(input, name) }
}

/** In a room: the code to share, what's played so far, who's here, and the host's switches. */
@Composable
private fun Room(model: PlayerModel, room: JamStatus, invitation: String) {
    val glass = LocalGlass.current
    val context = LocalContext.current
    val feedback = LocalFeedback.current
    if (room.you.isNotEmpty()) {
        // The code, big enough to read out across a room.
        Column(Modifier.fillMaxWidth().glassFill(Shapes.card, strong = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("ROOM CODE", style = MaterialTheme.typography.labelSmall, color = glass.inkFaint, letterSpacing = 0.14.em)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(room.code.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.displaySmall.copy(fontSize = 38.sp),
                    color = glass.ink, letterSpacing = 0.18.em, maxLines = 1)
                GlassIconButton(Icons.Filled.ContentCopy, "Copy room code", size = 40.dp) {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Jam code", room.code))
                    feedback.show("Room code copied")
                }
            }
            GlowButton("Invite friends", Icons.Filled.Share, Modifier.fillMaxWidth()) {
                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, room.link)
                context.startActivity(Intent.createChooser(share, "Share Jam"))
            }
        }
        if (room.chat) JamChatPanel(room)
        SoFar(model, room)
        Text("Listening · ${room.members.size}", style = MaterialTheme.typography.titleMedium, color = glass.ink, modifier = Modifier.padding(top = 4.dp))
        Column(Modifier.fillMaxWidth().glassFill(Shapes.card), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            room.members.forEach { MemberRow(it, you = it.id == room.you, host = it.id == room.hostId, onCall = it.id in room.onCall) }
        }
        if (room.host) {
            Text("Guests can", style = MaterialTheme.typography.titleMedium, color = glass.ink, modifier = Modifier.padding(top = 4.dp))
            Column(Modifier.fillMaxWidth().glassFill(Shapes.card)) {
                SwitchRow(Icons.Filled.TouchApp, "Control playback", "Play, pause, skip and seek for everyone", room.control) {
                    model.permissions(it, room.queue)
                }
                Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(glass.hairline))
                SwitchRow(Icons.AutoMirrored.Filled.QueueMusic, "Add songs", "Guests can add songs to the queue", room.queue) {
                    model.permissions(room.control, it)
                }
                val limit = room.queueLimit
                if (room.queue && limit != null) {
                    val limits = (listOf(1, 3, 5, 10) + limit).distinct().sorted()
                    Text("Songs waiting per guest", Modifier.padding(start = 16.dp, top = 6.dp),
                        style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
                    org.ytm.app.core.PillSegmentedControl(limits.map(Int::toString), limits.indexOf(limit),
                        Modifier.fillMaxWidth().padding(12.dp)) { model.guestQueueLimit(limits[it]) }
                }
            }
            val pauses = model.settings.values.collectAsStateWithLifecycle().value?.jamPausesForCalls == true
            Text("When someone gets a call", style = MaterialTheme.typography.titleMedium, color = glass.ink, modifier = Modifier.padding(top = 4.dp))
            Column(Modifier.fillMaxWidth().glassFill(Shapes.card)) {
                SwitchRow(Icons.Filled.Call, "Pause for everyone",
                    if (pauses) "The music stops until the call ends, yours or a guest's"
                    else "Off: the music plays on, and they come back in where it is", pauses) {
                    model.jamPausesForCalls(it)
                }
            }
            if (model.settings.values.collectAsStateWithLifecycle().value?.aiJam == true) {
                val blending by model.blending.collectAsStateWithLifecycle()
                GlowButton(if (blending) aiJamText("working") else aiJamText("blend"), Icons.Filled.AutoAwesome,
                    Modifier.fillMaxWidth(), enabled = !blending) { model.blendJam() }
                Text(aiJamText("disclosure"), style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
            }
        } else Row(
            Modifier.fillMaxWidth().glassFill(Shapes.small).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.TouchApp, null, Modifier.size(18.dp), tint = glass.inkDim)
            Text(
                (if (room.control) "Everyone controls playback" else "The host controls playback") +
                    (if (room.queue) " · you can add songs" else " · the host picks the songs"),
                style = MaterialTheme.typography.bodyMedium, color = glass.inkDim,
            )
        }
    } else Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = glass.ink)
    }
    if (invitation.isNotEmpty() && invitation != room.code) Text("Leave this room to join $invitation.", color = glass.inkDim)
    // Leaving is the one way out, so it stands apart in red.
    Row(
        Modifier.fillMaxWidth().height(48.dp).padding(top = 4.dp).border(1.dp, Color(0xFFFF6B6B).copy(alpha = 0.6f), CircleShape)
            .pressable(haptic = true) { model.leaveJam() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) { Text(if (room.host) "End room for everyone" else "Leave room", style = MaterialTheme.typography.labelLarge, color = Color(0xFFFF8A8A)) }
}

/** Songs heard and time in this room, from the play log, ticking up as songs count. */
@Composable
private fun SoFar(model: PlayerModel, room: JamStatus) {
    val glass = LocalGlass.current
    val log = room.logId
    val plays by remember(log) { if (log == null) flowOf(emptyList()) else model.plays.observeJamPlays() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val heard = plays.filter { it.jamId == log }
    val jams by remember { model.plays.observeJams() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val started = jams.firstOrNull { it.id == log }?.startedAt
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); now = System.currentTimeMillis() } }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile("${heard.size}", if (heard.size == 1) "song played" else "songs played", Modifier.weight(1f))
        Tile(started?.let { listenTime(now - it) } ?: "just now", "together", Modifier.weight(1f))
        Tile("${heard.count { it.addedBy != null }}", "guest picks", Modifier.weight(1f))
    }
    if (heard.isNotEmpty()) Text(
        "Just played: " + heard.take(3).joinToString { it.title },
        style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Tile(value: String, label: String, modifier: Modifier) {
    val glass = LocalGlass.current
    Column(modifier.glassFill(Shapes.card).padding(vertical = 12.dp, horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = glass.ink, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = glass.inkDim, maxLines = 1)
    }
}

@Composable
private fun MemberRow(member: JamMember, you: Boolean, host: Boolean, onCall: Boolean) {
    val glass = LocalGlass.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Initials(member.name)
        Text(member.name + if (you) " (you)" else "", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onCall) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Filled.Call, null, Modifier.size(12.dp), tint = glass.inkDim)
            Text("On a call", style = MaterialTheme.typography.labelSmall, color = glass.inkDim)
        }
        if (host) Row(Modifier.background(glass.glow.copy(alpha = 0.25f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Filled.Star, null, Modifier.size(12.dp), tint = glass.ink)
            Text("Host", style = MaterialTheme.typography.labelSmall, color = glass.ink)
        }
    }
}

/** A round badge with someone's initials, in a colour of their own (the same name, the same colour). */
@Composable
internal fun Initials(name: String, size: androidx.compose.ui.unit.Dp = 36.dp) {
    val hue = ((name.trim().lowercase().hashCode() % 360) + 360) % 360f
    val letters = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
    Box(Modifier.size(size).background(Brush.linearGradient(listOf(Color.hsv(hue, 0.55f, 0.85f), Color.hsv((hue + 40f) % 360f, 0.7f, 0.5f))), CircleShape),
        contentAlignment = Alignment.Center) {
        Text(letters, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, detail: String, on: Boolean, change: (Boolean) -> Unit) {
    val glass = LocalGlass.current
    Row(Modifier.fillMaxWidth().pressable { change(!on) }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = glass.inkDim)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = glass.ink)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
        }
        Switch(on, change, colors = SwitchDefaults.colors(
            checkedThumbColor = glass.page, checkedTrackColor = glass.ink,
            uncheckedThumbColor = glass.inkDim, uncheckedTrackColor = glass.fillStrong, uncheckedBorderColor = glass.hairlineStrong,
        ))
    }
}

/** A text field on glass: a label above, the hint inside while it's empty. */
@Composable
private fun GlassField(value: String, change: (String) -> Unit, label: String, hint: String, capitals: Boolean = false) {
    val glass = LocalGlass.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = glass.inkDim)
        BasicTextField(
            value, change, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = glass.ink),
            cursorBrush = SolidColor(glass.glow),
            keyboardOptions = KeyboardOptions(
                capitalization = if (capitals) KeyboardCapitalization.Characters else KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().height(50.dp).glassFill(Shapes.small, strong = true).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = glass.inkFaint)
                    field()
                }
            },
        )
    }
}

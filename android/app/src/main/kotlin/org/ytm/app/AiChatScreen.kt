package org.ytm.app

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import org.ytm.app.core.*
import uniffi.ytm_ffi.*

internal enum class AiChatMode(val label: String, val placeholder: String) {
    MIX("Make a mix", "Describe a mix…"),
    SEARCH("Search in plain words", "Describe a song…"),
    HELP("Ask Tarane", "Ask a question…"),
    REFINE("Refine my mix", "Refine the queue…"),
    VERSION("Find this version", "Describe a version…"),
    CLEANUP("Playlist cleanup", "Describe playlist edits…"),
    OFFLINE("Offline trip mix", "Describe an offline mix…"),
    JAM("Jam DJ", "Describe the room’s mix…"),
}

private val extraSkills = listOf(AiChatMode.REFINE, AiChatMode.VERSION, AiChatMode.CLEANUP, AiChatMode.OFFLINE, AiChatMode.JAM)

private data class ChatTurn(
    val id: Int,
    val mode: AiChatMode,
    val prompt: String,
    val answer: String? = null,
    val actions: List<String> = emptyList(),
    val matches: List<AiSong> = emptyList(),
    val mix: List<Track> = emptyList(),
    val saved: Boolean = false,
    val helpAnswered: Boolean = false,
    val queuePreview: ChatQueuePreview? = null,
    val cleanup: PlaylistCleanup? = null,
    val offline: OfflineTrip? = null,
    val applied: Boolean = false,
)

private class AiChatSession : ViewModel() {
    val turns = mutableStateListOf<ChatTurn>()
    private var nextId = 0

    fun begin(mode: AiChatMode, prompt: String) = ChatTurn(nextId++, mode, prompt).also { turns.add(it) }

    fun update(turn: ChatTurn) {
        val index = turns.indexOfFirst { it.id == turn.id }
        if (index >= 0) turns[index] = turn
    }
}

@Composable
internal fun AiChatScreen(
    music: MusicRepository,
    model: PlayerModel,
    settings: () -> Unit,
    openHelp: (String) -> Unit,
    openSing: () -> Unit,
    initialMode: AiChatMode = AiChatMode.MIX,
    close: (() -> Unit)? = null,
) {
    val chat = viewModel { AiChatSession() }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val glass = LocalGlass.current
    val prefs by music.settings.values.collectAsStateWithLifecycle()
    val online by music.isOnline.collectAsStateWithLifecycle()
    val room by model.jam.collectAsStateWithLifecycle()
    val account by music.accountRevision.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val tabReselect = LocalTabReselect.current
    LaunchedEffect(tabReselect, list) {
        tabReselect.collectLatest { route ->
            if (route == "ai-mix" && chat.turns.isNotEmpty()) list.animateScrollToItem(0)
        }
    }
    val modes = buildList {
        if (prefs?.aiMix == true) add(AiChatMode.MIX)
        if (prefs?.aiSearch == true) add(AiChatMode.SEARCH)
        if (prefs?.aiHelp == true) add(AiChatMode.HELP)
    }
    var selected by rememberSaveable { mutableStateOf(initialMode.name) }
    val mode = (modes + extraSkills).firstOrNull { it.name == selected } ?: modes.firstOrNull()
    var skillsOpen by remember { mutableStateOf(false) }
    var playlistTarget by rememberSaveable { mutableStateOf("") }
    var applying by remember { mutableStateOf<ChatTurn?>(null) }
    var offlineConsent by remember { mutableStateOf<String?>(null) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var usingListening by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var consent by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<ChatTurn?>(null) }
    var playlistName by remember { mutableStateOf("") }
    var signedIn by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    val chrome = LocalChromePadding.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(account) {
        signedIn = (load { music.client().account() != null } as? LoadState.Ready)?.value == true
    }
    LaunchedEffect(chat.turns.size, chat.turns.lastOrNull()?.answer, keyboardVisible) {
        if (chat.turns.isNotEmpty()) list.scrollToItem(chat.turns.lastIndex)
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val words = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (words.isNotEmpty()) prompt = listOf(prompt.trim(), words).filter(String::isNotEmpty).joinToString(" ").take(500)
    }

    fun send(active: AiChatMode, text: String, listening: Boolean, offlineRanking: Boolean = false) {
        if (busy || (!online && active != AiChatMode.OFFLINE) || text.isBlank() ||
            (active == AiChatMode.MIX && room.guest)) return
        val target = playlistTarget.trim()
        val currentSong = model.state.value.current?.mediaMetadata?.let { metadata ->
            listOfNotNull(metadata.title, metadata.artist).joinToString(" by ")
        }.orEmpty()
        keyboard?.hide()
        val previous = chat.turns.lastOrNull { it.helpAnswered }
        val turn = chat.begin(active, text)
        prompt = ""
        usingListening = false
        error = null
        busy = true
        scope.launch {
            try {
                when (val result = loadChatSkill {
                    when (active) {
                        AiChatMode.REFINE, AiChatMode.JAM -> {
                            val preview = model.previewChatQueue(text, forJam = active == AiChatMode.JAM)
                            val action = if (active == AiChatMode.JAM) "add after the current queue" else "use for the new upcoming queue"
                            turn.copy(answer = "${preview.tracks.size} songs to $action. ${preview.keptCount} upcoming songs stay in place.",
                                queuePreview = preview)
                        }
                        AiChatMode.CLEANUP -> {
                            val plan = music.previewCleanup(target, text)
                            turn.copy(answer = "Proposed changes to ${plan.title}", cleanup = plan)
                        }
                        AiChatMode.OFFLINE -> {
                            val trip = music.offlineTrip(text, offlineRanking)
                            val detail = if (trip.seconds < trip.targetSeconds) " · Shorter than requested" else ""
                            turn.copy(answer = "${trip.tracks.size} downloaded songs · ${trip.seconds / 60} min$detail", offline = trip)
                        }
                        AiChatMode.VERSION -> {
                            val query = if (currentSong.isBlank()) text else
                                "$text. Use $currentSong only if the request refers to the current song."
                            when (val answer = music.client().aiSearchWords(query.take(500), music.settings.current.hideExplicit)) {
                                is AiSongSearch.Failed -> turn.copy(answer = answer.status.aiMessage())
                                is AiSongSearch.Songs -> turn.copy(
                                    answer = if (answer.songs.isEmpty()) aiSearchText("empty") else "Versions that matched your description",
                                    matches = answer.songs)
                            }
                        }
                        AiChatMode.MIX -> {
                            val artists = if (listening) music.topArtistsForMix() else emptyList()
                            when (val answer = music.client().aiMakeMix(text, artists, music.settings.current.hideExplicit)) {
                                is AiMixResult.Failed -> turn.copy(answer = answer.status.aiMessage())
                                is AiMixResult.Songs -> turn.copy(
                                    answer = if (answer.tracks.isEmpty()) aiMixText("empty") else
                                        "Mix ready · ${answer.tracks.size} tracks",
                                    mix = answer.tracks,
                                )
                            }
                        }
                        AiChatMode.SEARCH -> when (val answer = music.client().aiSearchWords(text, music.settings.current.hideExplicit)) {
                            is AiSongSearch.Failed -> turn.copy(answer = answer.status.aiMessage())
                            is AiSongSearch.Songs -> turn.copy(
                                answer = if (answer.songs.isEmpty()) aiSearchText("empty") else "Songs that match your description",
                                matches = answer.songs,
                            )
                        }
                        AiChatMode.HELP -> {
                            val question = if (previous == null || text.length > 300) text else
                                "Previous question: ${previous.prompt.take(65)}\nPrevious answer: ${previous.answer.orEmpty().take(75)}\nQuestion: $text"
                            when (val answer = music.client().aiAsk(question)) {
                                is AiHelpResult.Failed -> turn.copy(answer = answer.status.aiMessage())
                                is AiHelpResult.Answer -> turn.copy(answer = answer.reply.answer, actions = answer.reply.actions, helpAnswered = true)
                            }
                        }
                    }
                }) {
                    is LoadState.Ready -> {
                        val answer = result.value
                        chat.update(answer)
                        if (answer.mix.isNotEmpty() && music.settings.current.aiMix && !model.jam.value.guest) {
                            model.play(answer.mix, 0, null)
                        }
                    }
                    is LoadState.Failed -> chat.update(turn.copy(answer = result.message))
                    LoadState.Loading -> Unit
                }
            } finally {
                if (chat.turns.lastOrNull()?.let { it.id == turn.id && it.answer == null } == true) {
                    chat.update(turn.copy(answer = "Request canceled"))
                }
                busy = false
            }
        }
    }

    fun submit() {
        val active = mode ?: return
        val text = prompt.trim()
        if (text.isEmpty()) return
        when {
            active == AiChatMode.MIX && usingListening -> consent = text
            active == AiChatMode.OFFLINE && online -> offlineConsent = text
            active == AiChatMode.CLEANUP && playlistTarget.isBlank() -> error = "Enter the playlist name or link."
            else -> send(active, text, false)
        }
    }

    Column(Modifier.fillMaxSize().padding(top = chrome.calculateTopPadding())
        .imePadding().padding(bottom = if (keyboardVisible) 0.dp else chrome.calculateBottomPadding())) {
        ScreenHeading("AI chat · BETA") {
            Row {
                if (close != null) GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", size = 36.dp, onClick = close)
                if (chat.turns.isNotEmpty()) GlassIconButton(Icons.Filled.DeleteOutline, "Clear chat", size = 36.dp, enabled = !busy) { clear = true }
            }
        }
        val activeSkill = mode?.takeIf { it in extraSkills }
        Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                modes.forEach { item ->
                    val label = when (item) {
                        AiChatMode.MIX -> "Mix"
                        AiChatMode.SEARCH -> "Find a song"
                        else -> item.label
                    }
                    GlassChip(label, mode == item) { selected = item.name; usingListening = false; error = null }
                }
                if (prefs?.aiSing == true) GlassChip("Sing", selected = false, onClick = openSing)
            }
            GlassChip("Skills", selected = activeSkill != null) { skillsOpen = true }
        }
        if (activeSkill != null) Text(activeSkill.label, Modifier.padding(start = Dimens.gutter, top = 6.dp),
            style = MaterialTheme.typography.labelLarge, color = glass.glow)

        if (chat.turns.isEmpty()) {
            if (mode != null) {
                ChatStarters(mode, Modifier.weight(1f), enabled = !busy) { prompt = it; error = null }
            } else {
                Box(Modifier.weight(1f).padding(Dimens.gutter), contentAlignment = Alignment.CenterStart) {
                    GlassButton("AI settings", onClick = settings)
                }
            }
        } else {
            LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = Dimens.gutter, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(chat.turns, key = { it.id }) { turn ->
                    ChatMessage(turn, model, openHelp, canPlayMix = !room.guest && prefs?.aiMix == true,
                        canSaveMix = !busy && prefs?.aiMix == true, canApply = !busy,
                        apply = { applying = turn }, playOffline = {
                            scope.launch {
                                val ids = music.downloads.rows.first().filter { it.status == DownloadStatus.DONE }.map { it.videoId }.toSet()
                                val tracks = turn.offline?.tracks.orEmpty().filter { it.id in ids }
                                if (tracks.isEmpty()) error = "Those songs are no longer downloaded."
                                else if (!model.jam.value.guest) model.play(tracks, 0, null)
                                else error = "The Jam host controls playback."
                            }
                        }) {
                        if (signedIn) { naming = turn; playlistName = turn.prompt.take(80) } else settings()
                    }
                }
            }
        }

        if (mode != null) {
            val blocked = (!online && mode != AiChatMode.OFFLINE) || (mode == AiChatMode.MIX && room.guest)
            Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (mode == AiChatMode.MIX && online && !room.guest) {
                    GlassChip("Use my listening", usingListening) { usingListening = !usingListening }
                }
                if (mode == AiChatMode.CLEANUP) OutlinedTextField(playlistTarget, { playlistTarget = it.take(300) },
                    label = { Text("Playlist name or YouTube Music link") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), enabled = !busy)
                val status = error ?: when {
                    !online && mode != AiChatMode.OFFLINE -> "Connect to the internet to use AI."
                    mode == AiChatMode.MIX && room.guest -> "The Jam host controls playback."
                    else -> null
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = glass.inkDim) }
                val canSend = !busy && !blocked && prompt.isNotBlank()
                Row(Modifier.fillMaxWidth().glassFill(Shapes.card, strong = true).padding(end = 5.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextField(prompt, { prompt = it.take(500) }, modifier = Modifier.weight(1f),
                        placeholder = { Text(mode.placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) }, shape = Shapes.card, enabled = !busy,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            cursorColor = glass.glow,
                            unfocusedPlaceholderColor = glass.inkDim,
                        ),
                        maxLines = 3, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (!blocked) submit() }))
                    IconButton(enabled = !busy, modifier = Modifier.size(48.dp), onClick = {
                        error = null
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(RecognizerIntent.EXTRA_PROMPT, mode.placeholder)
                        runCatching { voice.launch(intent) }.onFailure { error = "Voice typing is unavailable on this device." }
                    }) {
                        Icon(Icons.Filled.Mic, "Dictate message", tint = if (busy) glass.inkFaint else glass.inkDim)
                    }
                    FilledIconButton(onClick = ::submit, enabled = canSend, modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = glass.ink, contentColor = glass.page,
                            disabledContainerColor = glass.fill, disabledContentColor = glass.inkFaint,
                        )) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Send", Modifier.size(20.dp))
                    }
                }
            }
        }
    }

    if (skillsOpen) AlertDialog(onDismissRequest = { skillsOpen = false }, title = { Text("AI skills") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                extraSkills.forEach { skill ->
                    GlassButton(skill.label, modifier = Modifier.fillMaxWidth()) {
                        selected = skill.name
                        usingListening = false
                        error = null
                        skillsOpen = false
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { skillsOpen = false }) { Text("Close") } })
    offlineConsent?.let { text ->
        AlertDialog(onDismissRequest = { offlineConsent = null }, title = { Text("Build a mix from downloads?") },
            text = { Text("Your prompt and downloaded song titles, artists, and albums are sent to your configured AI provider to find matches.") },
            confirmButton = { TextButton(onClick = { offlineConsent = null; send(AiChatMode.OFFLINE, text, false, offlineRanking = true) }) { Text("Find songs") } },
            dismissButton = {
                TextButton(onClick = { offlineConsent = null; send(AiChatMode.OFFLINE, text, false) }) { Text("Match on device") }
            })
    }
    applying?.let { turn ->
        AlertDialog(onDismissRequest = { applying = null },
            title = { Text(if (turn.cleanup != null) "Apply playlist changes?" else "Apply queue changes?") },
            text = { Text(turn.answer.orEmpty()) },
            confirmButton = { TextButton(onClick = {
                applying = null
                busy = true
                error = null
                scope.launch {
                    try {
                        when (val result = loadChatSkill {
                            turn.cleanup?.let { music.applyCleanup(it) } ?: model.applyChatQueue(requireNotNull(turn.queuePreview))
                        }) {
                            is LoadState.Ready -> chat.update(turn.copy(applied = true, answer = result.value))
                            is LoadState.Failed -> error = result.message
                            LoadState.Loading -> Unit
                        }
                    } finally { busy = false }
                }
            }) { Text("Apply") } },
            dismissButton = { TextButton(onClick = { applying = null }) { Text("Cancel") } })
    }

    consent?.let { text ->
        AlertDialog(onDismissRequest = { consent = null; usingListening = false },
            title = { Text(aiMixText("listening")) }, text = { Text(aiMixText("consent")) },
            confirmButton = { TextButton(onClick = { consent = null; send(AiChatMode.MIX, text, true) }) { Text(aiMixText("accept")) } },
            dismissButton = { TextButton(onClick = { consent = null; send(AiChatMode.MIX, text, false) }) { Text(aiMixText("decline")) } })
    }
    naming?.let { turn ->
        AlertDialog(onDismissRequest = { naming = null },
            title = { Text(aiMixText("save")) },
            text = { OutlinedTextField(playlistName, { playlistName = it.take(80) }, label = { Text(aiMixText("name")) }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = playlistName.isNotBlank() && !busy, onClick = {
                    val name = playlistName.trim()
                    naming = null
                    busy = true
                    scope.launch {
                        try {
                            when (val result = load { music.client().createPlaylist(name, turn.mix.map { it.id }) }) {
                                is LoadState.Ready -> { music.playlistsChanged(); chat.update(turn.copy(saved = true)) }
                                is LoadState.Failed -> error = result.message
                                LoadState.Loading -> Unit
                            }
                        } finally { busy = false }
                    }
                }) { Text(aiMixText("save")) }
            }, dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } })
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Clear this chat?") },
        confirmButton = { TextButton(onClick = { chat.turns.clear(); clear = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } })
}

@Composable
private fun ChatStarters(mode: AiChatMode, modifier: Modifier, enabled: Boolean, fill: (String) -> Unit) {
    val glass = LocalGlass.current
    val prompts = when (mode) {
        AiChatMode.MIX -> listOf("Rainy evening Hindi indie", "Upbeat songs for a night drive")
        AiChatMode.SEARCH -> listOf(aiSearchText("example"), "A mellow Punjabi song with acoustic guitar")
        AiChatMode.HELP -> listOf("How do I use the sleep timer?", "Where can I change my AI settings?")
        AiChatMode.REFINE -> listOf("More upbeat, keep the first three songs", "Keep the next two tracks and skip remixes")
        AiChatMode.VERSION -> listOf("Find a live version of this song", "Find an acoustic version of this song")
        AiChatMode.CLEANUP -> listOf("Remove duplicate tracks", "Move slower songs to the end")
        AiChatMode.OFFLINE -> listOf("Two hours of Hindi indie from my downloads", "An hour of mellow music")
        AiChatMode.JAM -> listOf("Start chill and build the energy", "Add upbeat songs inspired by the guest picks")
    }
    val note = when (mode) {
        AiChatMode.REFINE -> "Shares candidate song details with your provider."
        AiChatMode.VERSION -> "Can use the current song’s title and artist."
        AiChatMode.CLEANUP -> "Reordering shares candidate song details with your provider."
        AiChatMode.JAM -> "Shares guest song picks without member names."
        else -> null
    }
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = Dimens.gutter), contentAlignment = Alignment.CenterStart) {
        if (maxHeight >= 176.dp) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Try a prompt", style = MaterialTheme.typography.titleMedium, color = glass.ink)
                prompts.forEach { example ->
                    OutlinedButton(onClick = { fill(example) }, enabled = enabled) {
                        Text(example, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = glass.inkDim) }
            }
        }
    }
}

@Composable
private fun ChatMessage(turn: ChatTurn, model: PlayerModel, openHelp: (String) -> Unit,
    canPlayMix: Boolean, canSaveMix: Boolean, canApply: Boolean,
    apply: () -> Unit, playOffline: () -> Unit, save: () -> Unit) {
    val glass = LocalGlass.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.align(Alignment.End).widthIn(max = 330.dp).glassFill(Shapes.card, strong = true).padding(12.dp)) {
            Text(turn.mode.label, style = MaterialTheme.typography.labelMedium, color = glass.glow)
            Text(turn.prompt, color = glass.ink)
        }
        Column(Modifier.fillMaxWidth().glassFill(Shapes.card).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (turn.answer == null) LoadingRow() else Text(turn.answer, color = glass.ink)
            if (turn.mix.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (canPlayMix) GlassButton("Play mix") { model.play(turn.mix, 0, null) }
                    if (turn.saved) Text(aiMixText("saved"), color = glass.glow)
                    else GlassButton("Save playlist", enabled = canSaveMix, onClick = save)
                }
            }
            turn.queuePreview?.let { plan ->
                if (!turn.applied) {
                    plan.tracks.forEach { Text(it.title, style = MaterialTheme.typography.bodyMedium) }
                    GlassButton(if (turn.mode == AiChatMode.JAM) "Add to Jam queue" else "Apply queue", enabled = canApply, onClick = apply)
                }
            }
            turn.cleanup?.let { plan ->
                if (!turn.applied) {
                    if (plan.duplicates.isNotEmpty()) {
                        Text("Remove ${plan.duplicates.size} duplicate entries", style = MaterialTheme.typography.titleSmall)
                        plan.duplicates.forEach { Text(it.track.title, style = MaterialTheme.typography.bodyMedium) }
                    }
                    if (plan.moveToEnd.isNotEmpty()) {
                        Text("Move ${plan.moveToEnd.size} songs to the end", style = MaterialTheme.typography.titleSmall)
                        plan.moveToEnd.forEach { Text(it.track.title, style = MaterialTheme.typography.bodyMedium) }
                    }
                    GlassButton("Apply playlist changes", enabled = canApply, onClick = apply)
                }
            }
            if (turn.offline != null) GlassButton("Play downloaded mix", onClick = playOffline)
            if (turn.actions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                turn.actions.forEach { id ->
                    helpDestinations[id]?.let { label -> GlassChip("Open $label", false) { openHelp(id) } }
                }
            }
            if (turn.matches.isNotEmpty()) {
                val tracks = turn.matches.map { it.track }
                turn.matches.forEachIndexed { index, match ->
                    TrackRow(tracks, index, radioOnTap = true)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(match.reason, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                        GlassIconButton(Icons.AutoMirrored.Filled.QueueMusic, "Add ${match.track.title} to queue", size = 36.dp) {
                            model.enqueue(match.track, next = false)
                        }
                    }
                }
            }
        }
    }
}

private suspend fun MusicRepository.topArtistsForMix(): List<String> {
    val since = System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(90)
    return plays.since(since).filter { it.artist.isNotBlank() && it.listenedMs > 0 }
        .groupingBy { it.artist.trim() }.fold(0L) { total, play -> total + play.listenedMs }
        .entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        .take(15).map { it.key }
}

private val helpDestinations: Map<String, String> = mapOf(
    "home" to "Home", "search" to "Search", "library" to "Library", "downloads" to "Downloads",
    "settings" to "Settings", "replay" to "Replay", "history" to "History", "jam" to "Jam",
    "smart-offline" to "Smart Offline", "on-phone" to "On this phone",
    "offline-playlist" to "Offline playlist", "saved-sessions" to "Saved sessions",
    "account" to "Account",
)

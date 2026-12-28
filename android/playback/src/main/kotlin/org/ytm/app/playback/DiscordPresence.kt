package org.ytm.app.playback

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.ytm.app.core.MusicRepository
import java.util.concurrent.TimeUnit

/**
 * Opt-in Discord Rich Presence over Discord's Gateway WebSocket.
 * Uses the user's encrypted token from Android Keystore; never transmits anything while off.
 */
internal class DiscordPresence(
    private val player: ExoPlayer,
    private val music: MusicRepository,
    private val scope: CoroutineScope,
) : Player.Listener {
    private val http = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    @Volatile private var enabled = false
    @Volatile private var socket: WebSocket? = null
    @Volatile private var seq: Int? = null
    private var heartbeatJob: Job? = null
    private var settingsJob: Job? = null
    private var reconnectJob: Job? = null

    fun start() {
        player.addListener(this)
        settingsJob = scope.launch {
            music.settings.values.filterNotNull().map { it.discordRpc }.distinctUntilChanged().collect { on ->
                enabled = on
                if (on) connectIfReady() else disconnect()
            }
        }
    }

    fun stop() {
        player.removeListener(this)
        settingsJob?.cancel()
        disconnect()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!enabled) return
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY,
            )
        ) {
            if (socket == null) connectIfReady() else sendCurrentPresence()
        }
    }

    private fun connectIfReady() {
        if (!enabled) return
        val token = music.getDiscordToken() ?: return
        if (socket != null) {
            sendCurrentPresence()
            return
        }
        reconnectJob?.cancel()
        val request = Request.Builder().url("wss://gateway.discord.gg/?v=10&encoding=json").build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val msg = JSONObject(text)
                    if (!msg.isNull("s")) seq = msg.optInt("s")
                    when (msg.optInt("op", -1)) {
                        10 -> {
                            val interval = msg.optJSONObject("d")?.optLong("heartbeat_interval", 41250L) ?: 41250L
                            startHeartbeat(webSocket, interval)
                            webSocket.send(buildDiscordIdentifyPayload(token))
                        }
                        0 -> {
                            if (msg.optString("t") == "READY") {
                                scope.launch(Dispatchers.Main.immediate) { sendCurrentPresence() }
                            }
                        }
                        7, 9 -> {
                            webSocket.close(1000, "reconnect")
                        }
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                cleanupSocket(webSocket)
                if (enabled && code != 4004) scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w("TaraneDiscord", "Gateway failure: ${t.javaClass.simpleName}")
                cleanupSocket(webSocket)
                if (enabled) scheduleReconnect()
            }
        })
    }

    private fun startHeartbeat(webSocket: WebSocket, intervalMs: Long) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && socket === webSocket) {
                val payload = JSONObject().put("op", 1).put("d", seq ?: JSONObject.NULL)
                webSocket.send(payload.toString())
                delay(intervalMs.coerceAtLeast(15_000L))
            }
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(15_000L)
            if (enabled) connectIfReady()
        }
    }

    private fun sendCurrentPresence() {
        val ws = socket ?: return
        val item = player.currentMediaItem
        val playing = player.isPlaying && item != null
        val payload = if (playing) {
            val title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { "Tarane" }
            val artist = item.mediaMetadata.artist?.toString().orEmpty()
            val posMs = player.currentPosition.coerceAtLeast(0L)
            val durMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            val now = System.currentTimeMillis()
            val startEpoch = now - posMs
            val endEpoch = durMs?.let { startEpoch + it }
            buildDiscordPresencePayload(title = title, artist = artist, startEpochMs = startEpoch, endEpochMs = endEpoch)
        } else {
            buildDiscordClearPresencePayload()
        }
        ws.send(payload)
    }

    private fun cleanupSocket(ws: WebSocket) {
        if (socket === ws) {
            socket = null
            heartbeatJob?.cancel()
        }
    }

    private fun disconnect() {
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        val ws = socket
        socket = null
        if (ws != null) {
            runCatching { ws.send(buildDiscordClearPresencePayload()) }
            runCatching { ws.close(1000, "disabled") }
        }
    }
}

internal fun buildDiscordIdentifyPayload(token: String): String =
    JSONObject()
        .put("op", 2)
        .put(
            "d",
            JSONObject()
                .put("token", token)
                .put("intents", 0)
                .put(
                    "properties",
                    JSONObject()
                        .put("os", "android")
                        .put("browser", "Discord Android")
                        .put("device", "Tarane"),
                ),
        )
        .toString()

internal fun buildDiscordPresencePayload(
    title: String,
    artist: String,
    startEpochMs: Long,
    endEpochMs: Long?,
): String {
    val timestamps = JSONObject().put("start", startEpochMs)
    if (endEpochMs != null && endEpochMs > startEpochMs) {
        timestamps.put("end", endEpochMs)
    }
    val activity = JSONObject()
        .put("name", "Tarane")
        .put("type", 2) // Listening
        .put("details", title.take(128))
        .put("state", artist.ifBlank { "Music" }.take(128))
        .put("timestamps", timestamps)
    return JSONObject()
        .put("op", 3)
        .put(
            "d",
            JSONObject()
                .put("since", JSONObject.NULL)
                .put("activities", JSONArray().put(activity))
                .put("status", "online")
                .put("afk", false),
        )
        .toString()
}

internal fun buildDiscordClearPresencePayload(): String =
    JSONObject()
        .put("op", 3)
        .put(
            "d",
            JSONObject()
                .put("since", JSONObject.NULL)
                .put("activities", JSONArray())
                .put("status", "online")
                .put("afk", false),
        )
        .toString()

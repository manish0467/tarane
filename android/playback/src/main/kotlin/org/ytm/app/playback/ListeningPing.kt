package org.ytm.app.playback

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ytm.app.core.ListeningCount
import org.ytm.app.core.ListeningCount.Say
import org.ytm.app.core.MusicRepository
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Tells the Jam server this app is playing music, for the website's "listening now" count. */
internal class ListeningPing(
    private val player: Player,
    private val music: MusicRepository,
    private val scope: CoroutineScope,
) : Player.Listener {
    private val id = ListeningCount.newId()
    private var counted = false
    private var lastSaidAt: Long? = null
    private var loop: Job? = null

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        loop?.cancel()
        tick()
        if (isPlaying) {
            loop = scope.launch {
                while (isActive) {
                    delay(CHECK_MS)
                    tick()
                }
            }
        }
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        // Always on: every phone playing counts in the website's "listening now".
        when (ListeningCount.next(player.isPlaying, true, counted, lastSaidAt, now)) {
            Say.PLAYING -> { counted = true; lastSaidAt = now; send(stop = false) }
            Say.STOPPED -> { counted = false; lastSaidAt = null; send(stop = true) }
            Say.NOTHING -> {}
        }
    }

    private fun send(stop: Boolean) {
        val body = ListeningCount.body(id, stop).toByteArray()
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val connection = URL(ListeningCount.URL).openConnection() as HttpURLConnection
                    try {
                        connection.requestMethod = "POST"
                        connection.connectTimeout = TIMEOUT_MS
                        connection.readTimeout = TIMEOUT_MS
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", "application/json")
                        connection.outputStream.use { it.write(body) }
                        connection.responseCode
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: IOException) {
                    // Offline or the server is away: the count misses this phone for a few minutes.
                    Log.d(TAG, "listening count not sent: ${e.message}")
                }
            }
        }
    }

    private companion object {
        const val TAG = "ListeningPing"
        const val CHECK_MS = 30_000L
        const val TIMEOUT_MS = 10_000
    }
}

package org.ytm.app.playback

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ytm.app.core.ListeningCount
import org.ytm.app.core.ListeningCount.Say
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Tells the Jam server this app is playing music, for the website's "listening now" count. */
internal class ListeningPing(
    private val player: Player,
    private val serviceScope: CoroutineScope,
    private val appScope: CoroutineScope,
) : Player.Listener {
    private var id = ListeningCount.newId()
    private var lastSaidAt: Long? = null
    private var loop: Job? = null
    private val sendLock = Mutex()

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        loop?.cancel()
        tick(isPlaying)
        if (isPlaying) {
            loop = serviceScope.launch {
                while (player.isPlaying) {
                    delay(ListeningCount.INTERVAL_MS)
                    tick(player.isPlaying)
                }
            }
        }
    }

    fun close() {
        player.removeListener(this)
        onIsPlayingChanged(false)
    }

    private fun tick(playing: Boolean) {
        val now = SystemClock.elapsedRealtime()
        when (ListeningCount.next(playing, lastSaidAt, now)) {
            Say.PLAYING -> { lastSaidAt = now; send(stop = false) }
            Say.STOPPED -> {
                lastSaidAt = null
                send(stop = true)
                id = ListeningCount.newId()
            }
            Say.NOTHING -> {}
        }
    }

    private fun send(stop: Boolean) {
        val body = ListeningCount.body(id, stop)
        // Preserve start/stop order on rapid pauses. A final stop can outlive the service.
        appScope.launch {
            sendLock.withLock {
                withContext(Dispatchers.IO) {
                    val request = Request.Builder().url(ListeningCount.URL)
                        .post(body.toRequestBody("application/json".toMediaType())).build()
                    try {
                        client.newCall(request).execute().close()
                    } catch (_: IOException) {
                        Log.d(TAG, "Listening count unavailable")
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "ListeningPing"
        // No account cookies, authentication headers, or redirects.
        val client = OkHttpClient.Builder().followRedirects(false).callTimeout(10, TimeUnit.SECONDS).build()
    }
}

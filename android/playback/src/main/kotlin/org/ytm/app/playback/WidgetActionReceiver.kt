package org.ytm.app.playback

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ytm.app.core.EditKind
import org.ytm.app.core.PendingEdit
import org.ytm.app.core.YtmApplication
import uniffi.ytm_ffi.SongRating
import java.util.concurrent.TimeUnit

/**
 * Non-exported receiver for all Now Playing widget buttons (play/pause, previous, next, like).
 *
 * Routing widget clicks here instead of the exported [PlaybackService] prevents third-party apps
 * from triggering account mutations or unauthorized actions, avoids Android 8+/12+ background
 * service start crashes, and bypasses Media3's legacy-controller rejection on [Intent.ACTION_MEDIA_BUTTON].
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext
        val music = (appContext as? YtmApplication)?.music ?: return
        when (action) {
            ACTION_PLAY_PAUSE, ACTION_PREVIOUS, ACTION_NEXT -> {
                if (PlaybackService.handleWidgetTransport(action)) return
                val pending = goAsync()
                music.scope.launch {
                    var future: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
                    try {
                        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
                        val f = MediaController.Builder(appContext, token).buildAsync()
                        future = f
                        val controller = withContext(Dispatchers.IO) { f.get(5, TimeUnit.SECONDS) }
                        applyTransport(controller, action)
                        // Give the IPC command a beat before disconnecting the temporary controller.
                        delay(250)
                    } catch (_: Exception) {
                        // Service unavailable or timed out.
                    } finally {
                        future?.let { MediaController.releaseFuture(it) }
                        pending.finish()
                    }
                }
            }
            ACTION_LIKE -> {
                val targetVideoId = intent.getStringExtra(EXTRA_VIDEO_ID)?.takeIf { it.isNotBlank() } ?: return
                val pending = goAsync()
                music.scope.launch {
                    var optimisticApplied = false
                    var previousLiked: Boolean? = null
                    try {
                        val completed = withTimeoutOrNull(LIKE_TIMEOUT_MS) {
                            val accountRevision = music.accountRevision.value
                            val wasLiked = music.edits.pendingLike(targetVideoId)
                                ?: NowPlayingWidget.knownLiked(targetVideoId)
                                ?: withContext(Dispatchers.IO) {
                                    try {
                                        music.client().songRating(targetVideoId) == SongRating.LIKE
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            // Never assume unknown/failed rating means unliked.
                            if (wasLiked == null || music.accountRevision.value != accountRevision) return@withTimeoutOrNull
                            val wanted = !wasLiked
                            previousLiked = NowPlayingWidget.setLikedOptimistic(appContext, targetVideoId, wanted)
                            optimisticApplied = true
                            var failed = false
                            val sent = withContext(Dispatchers.IO) {
                                try {
                                    if (music.accountRevision.value != accountRevision) return@withContext null
                                    music.edits.sendOrKeep(
                                        PendingEdit(
                                            kind = if (wanted) EditKind.LIKE else EditKind.UNLIKE,
                                            videoId = targetVideoId,
                                        ),
                                    ) { music.client().like(targetVideoId, wanted) }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    failed = true
                                    null
                                }
                            }
                            if (failed) {
                                NowPlayingWidget.restoreLiked(appContext, targetVideoId, previousLiked)
                            } else if (sent != null) {
                                music.markLiked(targetVideoId, wanted)
                                if (sent) music.likedSongsChanged()
                            }
                        }
                        if (completed == null && optimisticApplied) {
                            NowPlayingWidget.restoreLiked(appContext, targetVideoId, previousLiked)
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "org.ytm.app.playback.WIDGET_PLAY_PAUSE"
        const val ACTION_PREVIOUS = "org.ytm.app.playback.WIDGET_PREVIOUS"
        const val ACTION_NEXT = "org.ytm.app.playback.WIDGET_NEXT"
        const val ACTION_LIKE = "org.ytm.app.playback.WIDGET_LIKE"
        const val EXTRA_VIDEO_ID = "videoId"
        private const val LIKE_TIMEOUT_MS = 8_000L

        internal fun applyTransport(player: Player, action: String) {
            when (action) {
                ACTION_PLAY_PAUSE -> {
                    val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null
                    if (playing) {
                        player.pause()
                    } else {
                        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                        if (player.playbackState == Player.STATE_IDLE) player.prepare()
                        player.play()
                    }
                }
                ACTION_PREVIOUS -> player.seekToPrevious()
                ACTION_NEXT -> player.seekToNextMediaItem()
            }
        }
    }
}

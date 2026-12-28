package org.ytm.app.playback

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

internal data class PlaybackTileSnapshot(
    val title: String? = null,
    val playing: Boolean = false,
    val hasTrack: Boolean = false,
)

/**
 * Android Quick Settings tile for toggling Tarane playback from the notification shade.
 * Warm taps toggle the live service directly; cold taps resume the saved session if available
 * or open Tarane otherwise.
 */
class PlaybackTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        if (PlaybackService.handleWidgetTransport(WidgetActionReceiver.ACTION_PLAY_PAUSE)) {
            render()
            return
        }
        val saved = PlaybackResumeStore(this).load()
        if (saved != null) {
            val intent = Intent(this, WidgetActionReceiver::class.java)
                .setAction(WidgetActionReceiver.ACTION_PLAY_PAUSE)
            sendBroadcast(intent)
            return
        }
        openApp()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(launch)
        }
    }

    private fun render() {
        val tile = qsTile ?: return
        val snap = currentSnapshot(this)
        tile.state = if (snap.playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = snap.title?.takeIf { it.isNotBlank() } ?: "Tarane"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                snap.playing -> "Playing"
                snap.hasTrack -> "Paused"
                else -> "Tap to open"
            }
        }
        tile.updateTile()
    }

    internal companion object {
        @Volatile
        private var snapshot = PlaybackTileSnapshot()

        internal fun currentSnapshot(context: Context): PlaybackTileSnapshot {
            val current = snapshot
            if (current.hasTrack) return current
            val saved = PlaybackResumeStore(context).load() ?: return current
            val title = saved.items.getOrNull(saved.index)?.title
            return PlaybackTileSnapshot(title = title, playing = false, hasTrack = title != null)
        }

        internal fun publish(context: Context, next: PlaybackTileSnapshot) {
            if (snapshot == next) return
            snapshot = next
            runCatching {
                requestListeningState(context, ComponentName(context, PlaybackTileService::class.java))
            }
        }
    }
}

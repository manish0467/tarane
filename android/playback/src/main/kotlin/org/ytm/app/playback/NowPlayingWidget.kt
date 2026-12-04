package org.ytm.app.playback

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.Player
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import org.ytm.app.core.Covers

/**
 * The home-screen widget: the song playing, its cover, and previous, play/pause and next.
 *
 * [PlaybackService] pushes what it plays here. With no service there is nothing to control,
 * so the widget says so and a tap opens the app; its buttons only show while a song is loaded.
 */
class NowPlayingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // A new widget, or the launcher asking again: show the last thing pushed.
        manager.updateAppWidget(ids, views(context, last))
    }

    /** What the widget shows. */
    internal data class NowPlaying(val title: String, val artist: String?, val playing: Boolean, val cover: Bitmap?)

    internal companion object {
        @Volatile private var last: NowPlaying? = null
        private var coverUrl: String? = null
        private var coverBitmap: Bitmap? = null

        /** Shows [player]'s song, loading its cover if it changed. Call on the main thread. */
        suspend fun show(context: Context, player: Player) {
            val item = player.currentMediaItem
            if (item == null) {
                clear(context)
                return
            }
            val metadata = player.mediaMetadata
            val title = metadata.title?.toString() ?: item.mediaMetadata.title?.toString().orEmpty()
            val artist = (metadata.artist ?: item.mediaMetadata.artist)?.toString()
            val url = (metadata.artworkUri ?: item.mediaMetadata.artworkUri)?.toString()
            // Text and buttons first, so a slow cover doesn't hold up play/pause.
            push(context, NowPlaying(title, artist, player.playWhenReady, coverBitmap.takeIf { url == coverUrl }))
            if (url != coverUrl) {
                coverUrl = url
                coverBitmap = url?.let { cover(context, it) }
                val now = last ?: return
                if (coverUrl == url) push(context, now.copy(cover = coverBitmap))
            }
        }

        /** Back to "nothing playing", when the player stops for good. */
        fun clear(context: Context) {
            coverUrl = null
            coverBitmap = null
            push(context, null)
        }

        private fun push(context: Context, now: NowPlaying?) {
            last = now
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NowPlayingWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context, now))
        }

        private suspend fun cover(context: Context, url: String): Bitmap? {
            // The widget's cover is small, and a widget's whole update must stay well under 1 MB.
            val request = ImageRequest.Builder(context).data(Covers.sized(url, Covers.SMALL))
                .size(Covers.SMALL).allowHardware(false).build()
            val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
            return result.drawable.toBitmap(Covers.SMALL, Covers.SMALL)
        }

        private fun views(context: Context, now: NowPlaying?): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_now_playing)
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
            views.setOnClickPendingIntent(R.id.widget_root, open)
            if (now == null) {
                views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_nothing_playing))
                views.setTextViewText(R.id.widget_artist, context.getString(R.string.widget_tap_to_open))
                views.setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_placeholder)
                views.setViewVisibility(R.id.widget_controls, View.GONE)
                return views
            }
            views.setTextViewText(R.id.widget_title, now.title)
            views.setTextViewText(R.id.widget_artist, now.artist.orEmpty())
            views.setViewVisibility(R.id.widget_artist, if (now.artist.isNullOrEmpty()) View.GONE else View.VISIBLE)
            if (now.cover != null) views.setImageViewBitmap(R.id.widget_cover, now.cover)
            else views.setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_placeholder)
            views.setViewVisibility(R.id.widget_controls, View.VISIBLE)
            views.setImageViewResource(R.id.widget_play, if (now.playing) R.drawable.widget_pause else R.drawable.widget_play)
            views.setContentDescription(R.id.widget_play, context.getString(if (now.playing) R.string.widget_pause else R.string.widget_play))
            views.setOnClickPendingIntent(R.id.widget_previous, button(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS, false))
            // Resuming must be allowed to bring the service back to the foreground.
            views.setOnClickPendingIntent(R.id.widget_play, button(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, !now.playing))
            views.setOnClickPendingIntent(R.id.widget_next, button(context, KeyEvent.KEYCODE_MEDIA_NEXT, false))
            return views
        }

        /** A media button sent to the playback service, as Media3's own notification sends it. */
        private fun button(context: Context, key: Int, foreground: Boolean): PendingIntent {
            val intent = Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, PlaybackService::class.java)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, key))
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            return if (foreground) PendingIntent.getForegroundService(context, key, intent, flags)
                else PendingIntent.getService(context, key, intent, flags)
        }
    }
}

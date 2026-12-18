package org.ytm.app.playback

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.Player
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ytm.app.core.ArtAccent
import org.ytm.app.core.Covers
import org.ytm.app.core.YtmApplication
import uniffi.ytm_ffi.SongRating
import kotlin.math.max

/** Responsive layout buckets for the Now Playing widget across 2x1, 4x1, and 3x2/4x2+ spans. */
internal enum class WidgetBucket { COMPACT, BAR, EXPANDED }

/**
 * Responsive Material 3 Expressive home-screen widget:
 * - Adapts between compact pill (2x1/3x1), bar (4x1), and expanded card (3x2/4x2+) via Android 12+
 *   [SizeF] responsive RemoteViews (and [onAppWidgetOptionsChanged] on API 26–30).
 * - Uses Material You dynamic colors when idle and live [ArtAccent] cover tinting while playing.
 * - Shares a single downsampled [Bitmap] across all responsive layouts to stay well below
 *   Android 17's widget bitmap memory cap (`6 * width * height`).
 */
class NowPlayingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateWidgets(context, manager, ids, last)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        updateWidgets(context, manager, intArrayOf(appWidgetId), last)
    }

    /** What the widget shows. */
    internal data class NowPlaying(
        val videoId: String,
        val title: String,
        val artist: String?,
        val playing: Boolean,
        val liked: Boolean,
        val cover: Bitmap?,
        val accentArgb: Int?,
    )

    internal companion object {
        const val ACTION_WIDGET_LIKE = "org.ytm.app.playback.WIDGET_LIKE"
        const val EXTRA_VIDEO_ID = "videoId"
        private const val COVER_PX = 192

        @Volatile private var last: NowPlaying? = null
        private var coverUrl: String? = null
        private var coverBitmap: Bitmap? = null
        private var coverAccent: Int? = null
        private var likedVideoId: String? = null
        private var likedValue: Boolean = false

        internal fun selectBucket(widthDp: Int, heightDp: Int): WidgetBucket = when {
            heightDp >= 125 -> WidgetBucket.EXPANDED
            widthDp >= 230 -> WidgetBucket.BAR
            else -> WidgetBucket.COMPACT
        }

        internal fun widgetMemoryCapBytes(widthPx: Int, heightPx: Int): Long =
            6L * max(1, widthPx).toLong() * max(1, heightPx).toLong()

        private fun calculateWidgetMemoryCapBytes(context: Context): Long {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = runCatching {
                    context.getSystemService(WindowManager::class.java)?.currentWindowMetrics?.bounds
                }.getOrNull()
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    return widgetMemoryCapBytes(bounds.width(), bounds.height())
                }
            }
            val dm = context.resources.displayMetrics
            return widgetMemoryCapBytes(dm.widthPixels, dm.heightPixels)
        }

        /** Shows [player]'s song, loading its cover and liked status if they changed. Call on main thread. */
        suspend fun show(context: Context, player: Player, likedOverride: Boolean? = null) {
            val item = player.currentMediaItem
            if (item == null) {
                clear(context)
                return
            }
            val videoId = item.mediaId.substringBefore('/')
            val metadata = player.mediaMetadata
            val title = metadata.title?.toString() ?: item.mediaMetadata.title?.toString().orEmpty()
            val artist = (metadata.artist ?: item.mediaMetadata.artist)?.toString()
            val url = (metadata.artworkUri ?: item.mediaMetadata.artworkUri)?.toString()
            val music = (context.applicationContext as? YtmApplication)?.music
            val useCoverColors = music?.settings?.current?.coverColors != false

            if (likedOverride != null) {
                likedVideoId = videoId
                likedValue = likedOverride
            } else if (likedVideoId != videoId) {
                likedVideoId = videoId
                likedValue = music?.edits?.pendingLike(videoId) ?: false
            }

            // Text and controls first, so a slow cover or rating lookup never delays play/pause feedback.
            push(
                context,
                NowPlaying(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    playing = player.playWhenReady,
                    liked = likedValue,
                    cover = coverBitmap.takeIf { url == coverUrl },
                    accentArgb = coverAccent.takeIf { url == coverUrl && useCoverColors },
                ),
            )

            if (likedOverride == null && music != null && music.edits.pendingLike(videoId) == null) {
                val remoteLiked = withContext(Dispatchers.IO) {
                    runCatching { music.client().songRating(videoId) == SongRating.LIKE }.getOrNull()
                }
                if (remoteLiked != null && likedVideoId == videoId && remoteLiked != likedValue) {
                    likedValue = remoteLiked
                    last?.takeIf { it.videoId == videoId }?.let { push(context, it.copy(liked = remoteLiked)) }
                }
            }

            if (url != coverUrl) {
                coverUrl = url
                val loaded = url?.let { cover(context, it) }
                coverBitmap = loaded?.first
                coverAccent = loaded?.second
                val now = last ?: return
                if (coverUrl == url) {
                    push(
                        context,
                        now.copy(
                            cover = coverBitmap,
                            accentArgb = coverAccent.takeIf { useCoverColors },
                        ),
                    )
                }
            }
        }

        /** Back to "nothing playing", when the player stops for good. */
        fun clear(context: Context) {
            coverUrl = null
            coverBitmap = null
            coverAccent = null
            likedVideoId = null
            likedValue = false
            push(context, null)
        }

        private fun push(context: Context, now: NowPlaying?) {
            last = now
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NowPlayingWidget::class.java))
            if (ids.isNotEmpty()) updateWidgets(context, manager, ids, now)
        }

        private fun updateWidgets(context: Context, manager: AppWidgetManager, ids: IntArray, now: NowPlaying?) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Decode once in show(), share the single Bitmap reference across all responsive SizeF buckets.
                val responsive = RemoteViews(
                    mapOf(
                        SizeF(140f, 56f) to buildLayout(context, now, WidgetBucket.COMPACT),
                        SizeF(230f, 56f) to buildLayout(context, now, WidgetBucket.BAR),
                        SizeF(230f, 125f) to buildLayout(context, now, WidgetBucket.EXPANDED),
                    ),
                )
                manager.updateAppWidget(ids, responsive)
            } else {
                for (id in ids) {
                    val options = manager.getAppWidgetOptions(id)
                    val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                    val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 64)
                    manager.updateAppWidget(id, buildLayout(context, now, selectBucket(w, h)))
                }
            }
        }

        private suspend fun cover(context: Context, url: String): Pair<Bitmap, Int>? {
            val capBytes = calculateWidgetMemoryCapBytes(context)
            // Keep well below half the boot-time IPC bitmap cap; RGB_565 uses 2 bytes/pixel for opaque covers.
            var side = COVER_PX
            while (side > 64 && side.toLong() * side.toLong() * 2L > capBytes / 4L) {
                side /= 2
            }
            val request = ImageRequest.Builder(context)
                .data(Covers.sized(url, Covers.SMALL))
                .size(side)
                .allowHardware(false)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .build()
            val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
            val bitmap = result.drawable.toBitmap(side, side, Bitmap.Config.RGB_565)
            val accent = withContext(Dispatchers.Default) { ArtAccent.of(bitmap) }
            return bitmap to accent
        }

        private fun contrastingInk(argb: Int): Int {
            val r = Color.red(argb) / 255f
            val g = Color.green(argb) / 255f
            val b = Color.blue(argb) / 255f
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            return if (lum > 0.45f) 0xFF120A0A.toInt() else Color.WHITE
        }

        private fun buildLayout(context: Context, now: NowPlaying?, bucket: WidgetBucket): RemoteViews {
            val layoutId = when (bucket) {
                WidgetBucket.COMPACT -> R.layout.widget_now_playing_compact
                WidgetBucket.BAR -> R.layout.widget_now_playing
                WidgetBucket.EXPANDED -> R.layout.widget_now_playing_expanded
            }
            val views = RemoteViews(context.packageName, layoutId)
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
            views.setOnClickPendingIntent(R.id.widget_root, open)
            if (now == null) {
                views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_nothing_playing))
                views.setTextViewText(R.id.widget_artist, context.getString(R.string.widget_tap_to_open))
                views.setViewVisibility(R.id.widget_artist, View.VISIBLE)
                views.setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_placeholder)
                views.setViewVisibility(R.id.widget_controls, View.GONE)
                if (bucket == WidgetBucket.EXPANDED) {
                    views.setViewVisibility(R.id.widget_like, View.GONE)
                }
                return views
            }
            views.setTextViewText(R.id.widget_title, now.title)
            views.setTextViewText(R.id.widget_artist, now.artist.orEmpty())
            views.setViewVisibility(R.id.widget_artist, if (now.artist.isNullOrEmpty()) View.GONE else View.VISIBLE)
            if (now.cover != null) views.setImageViewBitmap(R.id.widget_cover, now.cover)
            else views.setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_placeholder)

            views.setViewVisibility(R.id.widget_controls, View.VISIBLE)
            // Morph Play/Pause container between full pill (paused) and expressive squircle (playing).
            views.setInt(
                R.id.widget_play,
                "setBackgroundResource",
                if (now.playing) R.drawable.widget_pause_button else R.drawable.widget_play_button,
            )
            views.setImageViewResource(R.id.widget_play, if (now.playing) R.drawable.widget_pause else R.drawable.widget_play)
            views.setContentDescription(R.id.widget_play, context.getString(if (now.playing) R.string.widget_pause else R.string.widget_play))
            // Resuming must be allowed to bring the service back to the foreground.
            views.setOnClickPendingIntent(R.id.widget_play, button(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, !now.playing))

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val accent = now.accentArgb
                if (accent != null) {
                    views.setColorStateList(R.id.widget_play, "setBackgroundTintList", ColorStateList.valueOf(accent))
                    views.setColorStateList(R.id.widget_play, "setImageTintList", ColorStateList.valueOf(contrastingInk(accent)))
                } else {
                    views.setColorStateList(R.id.widget_play, "setBackgroundTintList", null)
                    views.setColorStateList(R.id.widget_play, "setImageTintList", null)
                }
            }

            if (bucket != WidgetBucket.COMPACT) {
                views.setOnClickPendingIntent(R.id.widget_previous, button(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS, false))
                views.setOnClickPendingIntent(R.id.widget_next, button(context, KeyEvent.KEYCODE_MEDIA_NEXT, false))
                if (bucket == WidgetBucket.EXPANDED) {
                    views.setViewVisibility(R.id.widget_like, View.VISIBLE)
                }
                views.setImageViewResource(
                    R.id.widget_like,
                    if (now.liked) R.drawable.widget_heart_filled else R.drawable.widget_heart_outline,
                )
                views.setContentDescription(
                    R.id.widget_like,
                    context.getString(if (now.liked) R.string.widget_unlike else R.string.widget_like),
                )
                views.setOnClickPendingIntent(R.id.widget_like, likeButton(context, now.videoId))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val heartTint = if (now.liked) ColorStateList.valueOf(now.accentArgb ?: ArtAccent.DEFAULT) else null
                    views.setColorStateList(R.id.widget_like, "setImageTintList", heartTint)
                }
            }
            return views
        }

        private fun likeButton(context: Context, videoId: String): PendingIntent {
            val intent = Intent(ACTION_WIDGET_LIKE)
                .setClass(context, PlaybackService::class.java)
                .putExtra(EXTRA_VIDEO_ID, videoId)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            return PendingIntent.getService(context, 901, intent, flags)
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

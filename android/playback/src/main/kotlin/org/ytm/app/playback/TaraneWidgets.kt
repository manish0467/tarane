package org.ytm.app.playback

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import org.ytm.app.core.SmartPlaylistKind
import java.util.Calendar
import kotlin.math.roundToInt

/** Deep-link intent extra read by MainActivity to open a Smart Auto-Playlist directly from the widget. */
const val EXTRA_OPEN_SMART_PLAYLIST = "org.ytm.app.OPEN_SMART_PLAYLIST"

internal fun smartMixesGreeting(hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String = when (hourOfDay) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Late night listening"
}

/**
 * Shared coordinator that keeps all four extra Tarane home-screen widgets synchronized with
 * [NowPlayingWidget] without duplicating artwork downloads or rating fetches.
 */
internal object TaraneWidgets {

    fun hasAnyPlaced(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        return listOf(
            ArtworkPosterWidget::class.java,
            GlassCapsuleWidget::class.java,
            LiveLyricsWidget::class.java,
            SmartMixesWidget::class.java,
        ).any { cls -> manager.getAppWidgetIds(ComponentName(context, cls)).isNotEmpty() }
    }

    fun hasLyricsWidgetPlaced(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        return manager.getAppWidgetIds(ComponentName(context, LiveLyricsWidget::class.java)).isNotEmpty()
    }

    fun updateAll(context: Context, now: NowPlayingWidget.NowPlaying?) {
        val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
        ArtworkPosterWidget.update(context, manager, now)
        GlassCapsuleWidget.update(context, manager, now)
        LiveLyricsWidget.update(context, manager, now)
        SmartMixesWidget.update(context, manager, now)
    }

    fun updateLyricsOnly(context: Context, now: NowPlayingWidget.NowPlaying?) {
        val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
        LiveLyricsWidget.update(context, manager, now)
    }

    internal fun launchIntent(context: Context, smartPlaylistId: String? = null, requestCode: Int = 910): PendingIntent? {
        val base = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        if (smartPlaylistId != null) {
            base.putExtra(EXTRA_OPEN_SMART_PLAYLIST, smartPlaylistId)
            base.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            base,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    internal fun transportIntent(context: Context, requestCode: Int, action: String): PendingIntent {
        val intent = Intent(action).setClass(context, WidgetActionReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    internal fun likeIntent(context: Context, videoId: String, requestCode: Int = 921): PendingIntent {
        val intent = Intent(WidgetActionReceiver.ACTION_LIKE)
            .setClass(context, WidgetActionReceiver::class.java)
            .putExtra(WidgetActionReceiver.EXTRA_VIDEO_ID, videoId)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    internal fun dpToPx(context: Context, dp: Int): Int =
        (dp * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    internal fun stylePlayButton(views: RemoteViews, context: Context, now: NowPlayingWidget.NowPlaying) {
        views.setInt(
            R.id.widget_play,
            "setBackgroundResource",
            if (now.playing) R.drawable.widget_pause_button else R.drawable.widget_play_button,
        )
        views.setImageViewResource(R.id.widget_play, if (now.playing) R.drawable.widget_pause else R.drawable.widget_play)
        views.setContentDescription(R.id.widget_play, context.getString(if (now.playing) R.string.widget_pause else R.string.widget_play))
        views.setOnClickPendingIntent(R.id.widget_play, transportIntent(context, 902, WidgetActionReceiver.ACTION_PLAY_PAUSE))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val accent = now.accentArgb?.let { WidgetArtRenderer.vividAccent(it) }
            if (accent != null) {
                views.setColorStateList(R.id.widget_play, "setBackgroundTintList", ColorStateList.valueOf(accent))
                views.setColorStateList(R.id.widget_play, "setImageTintList", ColorStateList.valueOf(NowPlayingWidget.contrastingInk(accent)))
            } else {
                views.setColorStateList(R.id.widget_play, "setBackgroundTintList", R.color.widget_accent)
                views.setColorStateList(R.id.widget_play, "setImageTintList", R.color.widget_on_accent)
            }
        }
    }

    internal fun styleLikeButton(views: RemoteViews, context: Context, now: NowPlayingWidget.NowPlaying, requestCode: Int) {
        views.setViewVisibility(R.id.widget_like, View.VISIBLE)
        views.setImageViewResource(
            R.id.widget_like,
            if (now.liked) R.drawable.widget_heart_filled else R.drawable.widget_heart_outline,
        )
        views.setContentDescription(
            R.id.widget_like,
            context.getString(if (now.liked) R.string.widget_unlike else R.string.widget_like),
        )
        views.setOnClickPendingIntent(R.id.widget_like, likeIntent(context, now.videoId, requestCode))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val tint = if (now.liked) WidgetArtRenderer.vividAccent(now.accentArgb) else 0xE6FFFFFF.toInt()
            views.setColorStateList(R.id.widget_like, "setImageTintList", ColorStateList.valueOf(tint))
        }
    }
}

/**
 * Full-bleed edge-to-edge album artwork poster with a CPU progressive-blur bottom band and
 * floating glass transport controls (inspired by BitChord's artwork poster widget).
 */
class ArtworkPosterWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        update(context, manager, NowPlayingWidget.currentSnapshot(), ids)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        update(context, manager, NowPlayingWidget.currentSnapshot(), intArrayOf(appWidgetId))
    }

    internal companion object {
        fun update(
            context: Context,
            manager: AppWidgetManager,
            now: NowPlayingWidget.NowPlaying?,
            specificIds: IntArray? = null,
        ) {
            val ids = specificIds ?: manager.getAppWidgetIds(ComponentName(context, ArtworkPosterWidget::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                val opts = manager.getAppWidgetOptions(id)
                val wDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 220).coerceIn(120, 420)
                val hDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 220).coerceIn(120, 420)
                val wPx = (TaraneWidgets.dpToPx(context, wDp) * 0.85f).roundToInt().coerceIn(220, 560)
                val hPx = (TaraneWidgets.dpToPx(context, hDp) * 0.85f).roundToInt().coerceIn(220, 560)
                val bandPx = (hPx * 0.34f).roundToInt().coerceIn(72, 220)
                val radiusPx = TaraneWidgets.dpToPx(context, 24).toFloat().coerceAtMost(minOf(wPx, hPx) * 0.25f)
                val poster = WidgetArtRenderer.renderPoster(
                    cover = now?.cover,
                    widthPx = wPx,
                    heightPx = hPx,
                    bandPx = bandPx,
                    cornerRadiusPx = radiusPx,
                    cacheKey = now?.videoId?.takeIf { now.cover != null },
                    accentArgb = now?.accentArgb,
                )
                val views = RemoteViews(context.packageName, R.layout.widget_poster)
                views.setImageViewBitmap(R.id.widget_poster_art, poster)
                views.setOnClickPendingIntent(R.id.widget_root, TaraneWidgets.launchIntent(context, requestCode = 930))
                if (now == null) {
                    views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_nothing_playing))
                    views.setTextViewText(R.id.widget_artist, context.getString(R.string.widget_tap_to_open))
                    views.setViewVisibility(R.id.widget_artist, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_controls, View.GONE)
                    views.setViewVisibility(R.id.widget_like, View.GONE)
                } else {
                    views.setTextViewText(R.id.widget_title, now.title)
                    views.setTextViewText(R.id.widget_artist, now.artist.orEmpty())
                    views.setViewVisibility(R.id.widget_artist, if (now.artist.isNullOrEmpty()) View.GONE else View.VISIBLE)
                    views.setViewVisibility(R.id.widget_controls, View.VISIBLE)
                    TaraneWidgets.stylePlayButton(views, context, now)
                    TaraneWidgets.styleLikeButton(views, context, now, requestCode = 931)
                    views.setOnClickPendingIntent(R.id.widget_previous, TaraneWidgets.transportIntent(context, 903, WidgetActionReceiver.ACTION_PREVIOUS))
                    views.setOnClickPendingIntent(R.id.widget_next, TaraneWidgets.transportIntent(context, 904, WidgetActionReceiver.ACTION_NEXT))
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}

/**
 * 4×1 liquid-blurred translucent glass capsule with a circular artwork disc and full transport +
 * like controls (inspired by BitChord's capsule pill widget).
 */
class GlassCapsuleWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        update(context, manager, NowPlayingWidget.currentSnapshot(), ids)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        update(context, manager, NowPlayingWidget.currentSnapshot(), intArrayOf(appWidgetId))
    }

    internal companion object {
        fun update(
            context: Context,
            manager: AppWidgetManager,
            now: NowPlayingWidget.NowPlaying?,
            specificIds: IntArray? = null,
        ) {
            val ids = specificIds ?: manager.getAppWidgetIds(ComponentName(context, GlassCapsuleWidget::class.java))
            if (ids.isEmpty()) return
            val discPx = TaraneWidgets.dpToPx(context, 48).coerceIn(72, 160)
            val disc = WidgetArtRenderer.renderCircleDisc(now?.cover, discPx, now?.videoId?.takeIf { now.cover != null })
            for (id in ids) {
                val opts = manager.getAppWidgetOptions(id)
                val wDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320).coerceIn(220, 480)
                val hDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 64).coerceIn(56, 100)
                val wPx = (TaraneWidgets.dpToPx(context, wDp) * 0.85f).roundToInt().coerceIn(320, 760)
                val hPx = (TaraneWidgets.dpToPx(context, hDp) * 0.85f).roundToInt().coerceIn(96, 200)
                val body = WidgetArtRenderer.renderGlassCapsule(
                    cover = now?.cover,
                    widthPx = wPx,
                    heightPx = hPx,
                    cacheKey = now?.videoId?.takeIf { now.cover != null },
                    accentArgb = now?.accentArgb,
                )
                val views = RemoteViews(context.packageName, R.layout.widget_capsule)
                views.setImageViewBitmap(R.id.widget_capsule_bg, body)
                views.setOnClickPendingIntent(R.id.widget_root, TaraneWidgets.launchIntent(context, requestCode = 940))
                if (disc != null) views.setImageViewBitmap(R.id.widget_disc, disc)
                else views.setImageViewResource(R.id.widget_disc, R.drawable.widget_cover_placeholder)

                if (now == null) {
                    views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_nothing_playing))
                    views.setTextViewText(R.id.widget_artist, context.getString(R.string.widget_tap_to_open))
                    views.setViewVisibility(R.id.widget_artist, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_controls, View.GONE)
                } else {
                    views.setTextViewText(R.id.widget_title, now.title)
                    views.setTextViewText(R.id.widget_artist, now.artist.orEmpty())
                    views.setViewVisibility(R.id.widget_artist, if (now.artist.isNullOrEmpty()) View.GONE else View.VISIBLE)
                    views.setViewVisibility(R.id.widget_controls, View.VISIBLE)
                    TaraneWidgets.stylePlayButton(views, context, now)
                    TaraneWidgets.styleLikeButton(views, context, now, requestCode = 941)
                    views.setOnClickPendingIntent(R.id.widget_previous, TaraneWidgets.transportIntent(context, 903, WidgetActionReceiver.ACTION_PREVIOUS))
                    views.setOnClickPendingIntent(R.id.widget_next, TaraneWidgets.transportIntent(context, 904, WidgetActionReceiver.ACTION_NEXT))
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}

/**
 * Dedicated Live Lyrics home-screen widget displaying synced 3-line karaoke lyrics (previous,
 * active bold line, next) over a dreamy blurred album-cover glass card (inspired by Spotishit).
 */
class LiveLyricsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        NowPlayingWidget.invalidatePlacedCache()
        update(context, manager, NowPlayingWidget.currentSnapshot(), ids)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        NowPlayingWidget.invalidatePlacedCache()
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        update(context, manager, NowPlayingWidget.currentSnapshot(), intArrayOf(appWidgetId))
    }

    internal companion object {
        fun update(
            context: Context,
            manager: AppWidgetManager,
            now: NowPlayingWidget.NowPlaying?,
            specificIds: IntArray? = null,
        ) {
            val ids = specificIds ?: manager.getAppWidgetIds(ComponentName(context, LiveLyricsWidget::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                val opts = manager.getAppWidgetOptions(id)
                val wDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300).coerceIn(200, 460)
                val hDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 150).coerceIn(110, 360)
                val wPx = (TaraneWidgets.dpToPx(context, wDp) * 0.8f).roundToInt().coerceIn(280, 620)
                val hPx = (TaraneWidgets.dpToPx(context, hDp) * 0.8f).roundToInt().coerceIn(180, 460)
                val radiusPx = TaraneWidgets.dpToPx(context, 24).toFloat()
                val bg = WidgetArtRenderer.renderLyricsBackdrop(
                    cover = now?.cover,
                    widthPx = wPx,
                    heightPx = hPx,
                    cornerRadiusPx = radiusPx,
                    cacheKey = now?.videoId?.takeIf { now.cover != null },
                    accentArgb = now?.accentArgb,
                )
                val views = RemoteViews(context.packageName, R.layout.widget_live_lyrics)
                views.setImageViewBitmap(R.id.widget_lyrics_bg, bg)
                views.setOnClickPendingIntent(R.id.widget_root, TaraneWidgets.launchIntent(context, requestCode = 950))
                if (now == null) {
                    views.setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_placeholder)
                    views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_nothing_playing))
                    views.setTextViewText(R.id.widget_artist, context.getString(R.string.widget_tap_to_open))
                    views.setViewVisibility(R.id.widget_controls, View.GONE)
                    views.setViewVisibility(R.id.widget_lyric_prev, View.GONE)
                    views.setTextViewText(R.id.widget_lyric_current, context.getString(R.string.widget_lyrics_placeholder))
                    views.setViewVisibility(R.id.widget_lyric_next, View.GONE)
                } else {
                    if (now.cover != null) views.setImageViewBitmap(R.id.widget_cover, now.cover)
                    else views.setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_placeholder)
                    views.setTextViewText(R.id.widget_title, now.title)
                    views.setTextViewText(R.id.widget_artist, now.artist.orEmpty())
                    views.setViewVisibility(R.id.widget_controls, View.VISIBLE)
                    TaraneWidgets.stylePlayButton(views, context, now)
                    views.setOnClickPendingIntent(R.id.widget_previous, TaraneWidgets.transportIntent(context, 903, WidgetActionReceiver.ACTION_PREVIOUS))
                    views.setOnClickPendingIntent(R.id.widget_next, TaraneWidgets.transportIntent(context, 904, WidgetActionReceiver.ACTION_NEXT))

                    val prev = now.prevLyric?.takeIf { it.isNotBlank() }
                    val cur = now.lyric?.takeIf { it.isNotBlank() }
                    val next = now.nextLyric?.takeIf { it.isNotBlank() }
                    if (prev != null) {
                        views.setTextViewText(R.id.widget_lyric_prev, prev)
                        views.setViewVisibility(R.id.widget_lyric_prev, View.VISIBLE)
                    } else {
                        views.setViewVisibility(R.id.widget_lyric_prev, View.GONE)
                    }
                    views.setTextViewText(
                        R.id.widget_lyric_current,
                        cur ?: if (now.playing) "♪  ${now.title}" else context.getString(R.string.widget_lyrics_placeholder),
                    )
                    if (next != null) {
                        views.setTextViewText(R.id.widget_lyric_next, next)
                        views.setViewVisibility(R.id.widget_lyric_next, View.VISIBLE)
                    } else {
                        views.setViewVisibility(R.id.widget_lyric_next, View.GONE)
                    }
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}

/**
 * For You & Smart Mixes home-screen launcher with time-of-day greeting, mini Play/Pause control,
 * and 4 one-tap glass cards for Tarane's dynamic Smart Auto-Playlists (inspired by Spotishit's For You).
 */
class SmartMixesWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        update(context, manager, NowPlayingWidget.currentSnapshot(), ids)
    }

    internal companion object {
        fun update(
            context: Context,
            manager: AppWidgetManager,
            now: NowPlayingWidget.NowPlaying?,
            specificIds: IntArray? = null,
        ) {
            val ids = specificIds ?: manager.getAppWidgetIds(ComponentName(context, SmartMixesWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.widget_smart_mixes)
            views.setTextViewText(R.id.widget_greeting, smartMixesGreeting())
            views.setOnClickPendingIntent(R.id.widget_root, TaraneWidgets.launchIntent(context, requestCode = 960))
            if (now == null) {
                views.setTextViewText(R.id.widget_now_summary, "Jump right back into your mixes")
                views.setViewVisibility(R.id.widget_play, View.GONE)
            } else {
                val summary = if (!now.artist.isNullOrBlank()) "${now.title} · ${now.artist}" else now.title
                views.setTextViewText(R.id.widget_now_summary, summary)
                views.setViewVisibility(R.id.widget_play, View.VISIBLE)
                TaraneWidgets.stylePlayButton(views, context, now)
            }

            views.setOnClickPendingIntent(
                R.id.widget_mix_most_played,
                TaraneWidgets.launchIntent(context, SmartPlaylistKind.MOST_PLAYED.id, requestCode = 961),
            )
            views.setOnClickPendingIntent(
                R.id.widget_mix_forgotten,
                TaraneWidgets.launchIntent(context, SmartPlaylistKind.FORGOTTEN_FAVORITES.id, requestCode = 962),
            )
            views.setOnClickPendingIntent(
                R.id.widget_mix_recent,
                TaraneWidgets.launchIntent(context, SmartPlaylistKind.RECENTLY_ADDED.id, requestCode = 963),
            )
            views.setOnClickPendingIntent(
                R.id.widget_mix_offline,
                TaraneWidgets.launchIntent(context, SmartPlaylistKind.OFFLINE_READY.id, requestCode = 964),
            )

            manager.updateAppWidget(ids, views)
        }
    }
}

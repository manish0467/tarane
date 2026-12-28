package org.ytm.app.playback

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.view.WindowManager
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.Player
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ytm.app.core.ArtAccent
import org.ytm.app.core.Covers
import org.ytm.app.core.YtmApplication
import uniffi.ytm_ffi.SongRating
import kotlin.math.max

/** Responsive layout buckets for the Now Playing widget across 2x1, 4x1, 3x2/4x2, and vertical 2x3/3x3+ spans. */
internal enum class WidgetBucket { COMPACT, BAR, EXPANDED, VERTICAL }

/**
 * Responsive Material 3 Expressive home-screen widget:
 * - Adapts between compact pill (2x1/3x1), bar (4x1+), expanded card (3x2/4x2), and vertical/tall
 *   poster card (2x3, 2x4, 3x3, 4x3+) via Android 12+ [SizeF] responsive RemoteViews (and
 *   [onAppWidgetOptionsChanged] on API 26–30).
 * - Uses Material You dynamic colors when idle and live [ArtAccent] cover tinting while playing.
 * - Shares a single downsampled [Bitmap] across all responsive layouts to stay well below
 *   Android 17's widget bitmap memory cap (`6 * width * height`).
 */
class NowPlayingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        invalidatePlacedCache()
        updateWidgets(context, manager, ids, last)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        invalidatePlacedCache()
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
        val lyric: String? = null,
        val prevLyric: String? = null,
        val nextLyric: String? = null,
    )

    internal companion object {
        private const val COVER_PX = 384
        internal const val BAR_MIN_WIDTH_DP = 300
        internal const val EXPANDED_MIN_WIDTH_DP = 200
        internal const val EXPANDED_MIN_HEIGHT_DP = 112
        internal const val VERTICAL_MIN_HEIGHT_DP = 180

        // Anchor points for Android 12+ RemoteViews(Map<SizeF, RemoteViews>) so wide 4x2/5x2 cards
        // stay EXPANDED while portrait/square-tall cards (2x3, 2x4, 3x3, 4x3+) pick VERTICAL.
        internal val RESPONSIVE_SIZE_BUCKETS = listOf(
            Triple(140f, 56f, WidgetBucket.COMPACT),
            Triple(BAR_MIN_WIDTH_DP.toFloat(), 56f, WidgetBucket.BAR),
            Triple(EXPANDED_MIN_WIDTH_DP.toFloat(), EXPANDED_MIN_HEIGHT_DP.toFloat(), WidgetBucket.EXPANDED),
            Triple(BAR_MIN_WIDTH_DP.toFloat(), EXPANDED_MIN_HEIGHT_DP.toFloat(), WidgetBucket.EXPANDED),
            Triple(360f, 160f, WidgetBucket.EXPANDED),
            Triple(140f, VERTICAL_MIN_HEIGHT_DP.toFloat(), WidgetBucket.VERTICAL),
            Triple(220f, 220f, WidgetBucket.VERTICAL),
            Triple(BAR_MIN_WIDTH_DP.toFloat(), 260f, WidgetBucket.VERTICAL),
        )

        @Volatile private var last: NowPlaying? = null
        private var coverUrl: String? = null
        private var coverBitmap: Bitmap? = null
        private var coverAccent: Int? = null
        private var likedVideoId: String? = null
        private var likedValue: Boolean? = null
        private var ratingFetchedVideoId: String? = null
        private var ratingAccountRevision: Long = -1L
        private var ratingGeneration: Long = 0L
        @Volatile private var placedCacheValue: Boolean = false
        @Volatile private var placedCacheCheckedAtMs: Long = 0L

        internal fun invalidatePlacedCache() {
            placedCacheCheckedAtMs = 0L
        }

        internal fun selectBucket(widthDp: Int, heightDp: Int): WidgetBucket = when {
            heightDp >= VERTICAL_MIN_HEIGHT_DP &&
                (widthDp < EXPANDED_MIN_WIDTH_DP || heightDp * 100 >= widthDp * 85) -> WidgetBucket.VERTICAL
            heightDp >= EXPANDED_MIN_HEIGHT_DP && widthDp >= EXPANDED_MIN_WIDTH_DP -> WidgetBucket.EXPANDED
            widthDp >= BAR_MIN_WIDTH_DP -> WidgetBucket.BAR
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

        /** Returns the last known liked state for [videoId], or null if unknown. Call on main thread. */
        internal fun knownLiked(videoId: String): Boolean? =
            if (likedVideoId == videoId) likedValue else null

        /**
         * Optimistically applies a widget like tap for [videoId], invalidating older in-flight rating reads.
         * Returns the previous known state so it can be restored if the write fails. Call on main thread.
         */
        internal fun setLikedOptimistic(context: Context, videoId: String, wanted: Boolean): Boolean? {
            val previous = if (likedVideoId == videoId) likedValue else null
            ratingGeneration++
            likedVideoId = videoId
            likedValue = wanted
            ratingFetchedVideoId = videoId
            last?.takeIf { it.videoId == videoId }?.let { push(context, it.copy(liked = wanted)) }
            return previous
        }

        /** Latest snapshot for sibling widgets ([ArtworkPosterWidget], [GlassCapsuleWidget], [LiveLyricsWidget], [SmartMixesWidget]). */
        internal fun currentSnapshot(): NowPlaying? = last

        /** Updates the live synced lyric lines shown on Now Playing and Live Lyrics widgets. */
        internal fun updateLyric(
            context: Context,
            videoId: String,
            line: String?,
            prevLine: String? = null,
            nextLine: String? = null,
        ) {
            val clean = line?.trim()?.takeIf { it.isNotEmpty() && it != "♪" }
            val cleanPrev = prevLine?.trim()?.takeIf { it.isNotEmpty() && it != "♪" }
            val cleanNext = nextLine?.trim()?.takeIf { it.isNotEmpty() && it != "♪" }
            val current = last ?: return
            if (current.videoId != videoId) return
            if (current.lyric == clean && current.prevLyric == cleanPrev && current.nextLyric == cleanNext) return
            val updated = current.copy(lyric = clean, prevLyric = cleanPrev, nextLyric = cleanNext)
            last = updated
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NowPlayingWidget::class.java))
            if (ids.isNotEmpty()) updateWidgets(context, manager, ids, updated)
            TaraneWidgets.updateLyricsOnly(context, updated)
        }

        internal fun hasPlacedWidgets(context: Context): Boolean {
            val now = android.os.SystemClock.elapsedRealtime()
            val lastCheck = placedCacheCheckedAtMs
            if (lastCheck > 0L && now - lastCheck < 30_000L) {
                return placedCacheValue
            }
            val manager = AppWidgetManager.getInstance(context)
            val placed = manager.getAppWidgetIds(ComponentName(context, NowPlayingWidget::class.java)).isNotEmpty() ||
                TaraneWidgets.hasLyricsWidgetPlaced(context)
            placedCacheValue = placed
            placedCacheCheckedAtMs = now
            return placed
        }

        /** Restores the heart after a failed like mutation, if [videoId] is still the active track. */
        internal fun restoreLiked(context: Context, videoId: String, previous: Boolean?) {
            if (likedVideoId != videoId) return
            ratingGeneration++
            likedValue = previous
            if (previous == null) ratingFetchedVideoId = null
            last?.takeIf { it.videoId == videoId }?.let { push(context, it.copy(liked = previous == true)) }
        }

        /** Shows [player]'s song, loading its cover and liked status if they changed. Call on main thread. */
        suspend fun show(context: Context, player: Player) {
            val item = player.currentMediaItem
            if (item == null) {
                clear(context)
                return
            }
            val videoId = item.mediaId.substringBefore('/')
            val metadata = player.mediaMetadata
            val title = metadata.title?.toString()?.takeIf { it.isNotBlank() }
                ?: item.mediaMetadata.title?.toString().orEmpty()
            val artist = metadata.artist?.toString()?.takeIf { it.isNotBlank() }
                ?: item.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }
            val url = (metadata.artworkUri ?: item.mediaMetadata.artworkUri)?.toString()
            val music = (context.applicationContext as? YtmApplication)?.music
            val useCoverColors = music?.settings?.current?.coverColors != false

            val accountRev = music?.accountRevision?.value ?: -1L
            val trackChanged = likedVideoId != videoId || ratingAccountRevision != accountRev
            if (trackChanged) {
                likedVideoId = videoId
                likedValue = music?.edits?.pendingLike(videoId)
                ratingFetchedVideoId = null
                ratingAccountRevision = accountRev
                ratingGeneration++
            } else {
                music?.edits?.pendingLike(videoId)?.let { likedValue = it }
            }

            val snapshot = NowPlaying(
                videoId = videoId,
                title = title,
                artist = artist,
                playing = player.playWhenReady,
                liked = likedValue == true,
                cover = coverBitmap.takeIf { url == coverUrl },
                accentArgb = coverAccent.takeIf { url == coverUrl && useCoverColors },
                lyric = last?.takeIf { it.videoId == videoId }?.lyric,
                prevLyric = last?.takeIf { it.videoId == videoId }?.prevLyric,
                nextLyric = last?.takeIf { it.videoId == videoId }?.nextLyric,
            )
            last = snapshot

            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NowPlayingWidget::class.java))
            val extraPlaced = TaraneWidgets.hasAnyPlaced(context)
            // Avoid network rating lookups and bitmap decoding when zero widgets are placed.
            if (ids.isEmpty() && !extraPlaced) return

            // Text and controls first, so a slow cover or rating lookup never delays play/pause feedback.
            if (ids.isNotEmpty()) updateWidgets(context, manager, ids, snapshot)
            if (extraPlaced) TaraneWidgets.updateAll(context, snapshot)

            val shouldFetchRating = music != null &&
                ratingFetchedVideoId != videoId &&
                music.edits.pendingLike(videoId) == null
            val shouldLoadCover = url != coverUrl
            if (!shouldFetchRating && !shouldLoadCover) return

            val ratingGen = ratingGeneration
            coroutineScope {
                if (shouldFetchRating) {
                    launch {
                        val remoteLiked = withContext(Dispatchers.IO) {
                            runCatching { music.client().songRating(videoId) == SongRating.LIKE }.getOrNull()
                        }
                        if (remoteLiked != null && ratingGeneration == ratingGen &&
                            likedVideoId == videoId && music.accountRevision.value == accountRev) {
                            ratingFetchedVideoId = videoId
                            val changed = likedValue != remoteLiked
                            likedValue = remoteLiked
                            if (changed) {
                                last?.takeIf { it.videoId == videoId }?.let { push(context, it.copy(liked = remoteLiked)) }
                            }
                        }
                    }
                }
                if (shouldLoadCover) {
                    launch {
                        if (url == null) {
                            coverUrl = null
                            coverBitmap = null
                            coverAccent = null
                            last?.takeIf { it.videoId == videoId }?.let {
                                push(context, it.copy(cover = null, accentArgb = null))
                            }
                        } else {
                            val loaded = cover(context, url) ?: return@launch
                            if (last?.videoId != videoId) return@launch
                            // Commit coverUrl only after decoding succeeds so cancellations never pin stale art.
                            coverUrl = url
                            coverBitmap = loaded.first
                            coverAccent = loaded.second
                            val now = last ?: return@launch
                            if (now.videoId == videoId) {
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
                }
            }
        }

        /** Back to "nothing playing", when the player stops for good. */
        fun clear(context: Context) {
            coverUrl = null
            coverBitmap = null
            coverAccent = null
            likedVideoId = null
            likedValue = null
            ratingFetchedVideoId = null
            ratingGeneration++
            WidgetArtRenderer.clear()
            push(context, null)
        }

        private fun push(context: Context, now: NowPlaying?) {
            last = now
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NowPlayingWidget::class.java))
            if (ids.isNotEmpty()) updateWidgets(context, manager, ids, now)
            TaraneWidgets.updateAll(context, now)
        }

        internal fun <K, V> buildResponsiveMap(
            key: (Float, Float) -> K,
            value: (WidgetBucket) -> V,
        ): Map<K, V> = RESPONSIVE_SIZE_BUCKETS.associate { (w, h, bucket) ->
            key(w, h) to value(bucket)
        }

        private fun updateWidgets(context: Context, manager: AppWidgetManager, ids: IntArray, now: NowPlaying?) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // RemoteViews(Map<SizeF, RemoteViews>) mutates each value's mIdealSize in place,
                // so every SizeF anchor needs its own RemoteViews instance (the single decoded
                // Bitmap reference is still deduplicated via RemoteViews' unified BitmapCache).
                val responsive = RemoteViews(
                    buildResponsiveMap(::SizeF) { bucket -> buildLayout(context, now, bucket) },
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
                .data(Covers.sized(url, Covers.LARGE))
                .size(side)
                .allowHardware(false)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .build()
            val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
            val bitmap = result.drawable.toBitmap(side, side, Bitmap.Config.RGB_565)
            val accent = withContext(Dispatchers.Default) { ArtAccent.of(bitmap) }
            return bitmap to accent
        }

        internal fun contrastingInk(argb: Int): Int {
            val r = ((argb ushr 16) and 0xFF) / 255f
            val g = ((argb ushr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            return if (lum > 0.45f) 0xFF120A0A.toInt() else 0xFFFFFFFF.toInt()
        }

        private fun buildLayout(context: Context, now: NowPlaying?, bucket: WidgetBucket): RemoteViews {
            val layoutId = when (bucket) {
                WidgetBucket.COMPACT -> R.layout.widget_now_playing_compact
                WidgetBucket.BAR -> R.layout.widget_now_playing
                WidgetBucket.EXPANDED -> R.layout.widget_now_playing_expanded
                WidgetBucket.VERTICAL -> R.layout.widget_now_playing_vertical
            }
            val placeholder = if (bucket == WidgetBucket.VERTICAL) {
                R.drawable.widget_cover_placeholder_vertical
            } else {
                R.drawable.widget_cover_placeholder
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
                views.setImageViewResource(R.id.widget_cover, placeholder)
                views.setViewVisibility(R.id.widget_controls, View.GONE)
                if (bucket == WidgetBucket.EXPANDED || bucket == WidgetBucket.VERTICAL) {
                    views.setViewVisibility(R.id.widget_like, View.GONE)
                    views.setViewVisibility(R.id.widget_lyric, View.GONE)
                }
                return views
            }
            views.setTextViewText(R.id.widget_title, now.title)
            views.setTextViewText(R.id.widget_artist, now.artist.orEmpty())
            views.setViewVisibility(R.id.widget_artist, if (now.artist.isNullOrEmpty()) View.GONE else View.VISIBLE)
            if (bucket == WidgetBucket.EXPANDED || bucket == WidgetBucket.VERTICAL) {
                val lyric = now.lyric
                if (!lyric.isNullOrBlank()) {
                    views.setTextViewText(R.id.widget_lyric, "“$lyric”")
                    views.setViewVisibility(R.id.widget_lyric, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.widget_lyric, View.GONE)
                }
            }
            if (now.cover != null) views.setImageViewBitmap(R.id.widget_cover, now.cover)
            else views.setImageViewResource(R.id.widget_cover, placeholder)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && now.accentArgb != null) {
                // Subtle translucent cover-tinted dark frosted glass wash over the widget card.
                val a = now.accentArgb
                val r = (((a ushr 16) and 0xFF) * 0.24f + 12f).toInt().coerceIn(0, 255)
                val g = (((a ushr 8) and 0xFF) * 0.24f + 12f).toInt().coerceIn(0, 255)
                val b = ((a and 0xFF) * 0.24f + 18f).toInt().coerceIn(0, 255)
                val glassTint = (0xCC shl 24) or (r shl 16) or (g shl 8) or b
                views.setColorStateList(R.id.widget_root, "setBackgroundTintList", ColorStateList.valueOf(glassTint))
            }

            views.setViewVisibility(R.id.widget_controls, View.VISIBLE)
            // Morph Play/Pause container between full pill (paused) and expressive squircle (playing).
            views.setInt(
                R.id.widget_play,
                "setBackgroundResource",
                if (now.playing) R.drawable.widget_pause_button else R.drawable.widget_play_button,
            )
            views.setImageViewResource(R.id.widget_play, if (now.playing) R.drawable.widget_pause else R.drawable.widget_play)
            views.setContentDescription(R.id.widget_play, context.getString(if (now.playing) R.string.widget_pause else R.string.widget_play))
            views.setOnClickPendingIntent(R.id.widget_play, broadcastAction(context, 902, WidgetActionReceiver.ACTION_PLAY_PAUSE))

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val accent = now.accentArgb
                if (accent != null) {
                    views.setColorStateList(R.id.widget_play, "setBackgroundTintList", ColorStateList.valueOf(accent))
                    views.setColorStateList(R.id.widget_play, "setImageTintList", ColorStateList.valueOf(contrastingInk(accent)))
                } else {
                    views.setColorStateList(R.id.widget_play, "setBackgroundTintList", R.color.widget_accent)
                    views.setColorStateList(R.id.widget_play, "setImageTintList", R.color.widget_on_accent)
                }
            }

            if (bucket != WidgetBucket.COMPACT) {
                views.setOnClickPendingIntent(R.id.widget_previous, broadcastAction(context, 903, WidgetActionReceiver.ACTION_PREVIOUS))
                views.setOnClickPendingIntent(R.id.widget_next, broadcastAction(context, 904, WidgetActionReceiver.ACTION_NEXT))
                if (bucket == WidgetBucket.EXPANDED || bucket == WidgetBucket.VERTICAL) {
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
                    if (now.liked) {
                        val accent = now.accentArgb
                        if (accent != null) {
                            views.setColorStateList(R.id.widget_like, "setImageTintList", ColorStateList.valueOf(accent))
                        } else {
                            views.setColorStateList(R.id.widget_like, "setImageTintList", R.color.widget_accent)
                        }
                    } else {
                        views.setColorStateList(R.id.widget_like, "setImageTintList", R.color.widget_icon)
                    }
                }
            }
            return views
        }

        private fun likeButton(context: Context, videoId: String): PendingIntent {
            val intent = Intent(WidgetActionReceiver.ACTION_LIKE)
                .setClass(context, WidgetActionReceiver::class.java)
                .putExtra(WidgetActionReceiver.EXTRA_VIDEO_ID, videoId)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            return PendingIntent.getBroadcast(context, 901, intent, flags)
        }

        private fun broadcastAction(context: Context, requestCode: Int, action: String): PendingIntent {
            val intent = Intent(action).setClass(context, WidgetActionReceiver::class.java)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            return PendingIntent.getBroadcast(context, requestCode, intent, flags)
        }
    }
}

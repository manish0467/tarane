package org.ytm.app.playback

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.ytm.app.core.MusicRepository

/**
 * Optional frosted-glass interactive music player shown over the lock screen while music plays.
 * Only activates when enabled in Settings AND Android overlay permission is granted.
 */
internal class LockScreenPlayerOverlay(
    private val context: Context,
    private val player: ExoPlayer,
    private val liveLyrics: StateFlow<LiveLine?>,
    private val music: MusicRepository,
    private val scope: CoroutineScope,
) : Player.Listener {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)

    private var enabled = false
    private var dismissedForLock = false
    private var rootView: View? = null
    private var titleView: TextView? = null
    private var artistView: TextView? = null
    private var lyricView: TextView? = null
    private var playPauseBtn: ImageButton? = null
    private var settingsJob: Job? = null
    private var lyricsJob: Job? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_USER_PRESENT -> {
                    dismissedForLock = false
                    hide()
                }
                Intent.ACTION_SCREEN_ON -> refreshVisibility()
                Intent.ACTION_SCREEN_OFF -> hide()
            }
        }
    }

    fun start() {
        player.addListener(this)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(screenReceiver, filter)
        }
        settingsJob = scope.launch {
            music.settings.values.filterNotNull().map { it.lockScreenPlayer }.distinctUntilChanged().collect { on ->
                enabled = on
                refreshVisibility()
            }
        }
        lyricsJob = scope.launch {
            liveLyrics.collect { line ->
                if (rootView != null) updateContent(line)
            }
        }
    }

    fun stop() {
        player.removeListener(this)
        settingsJob?.cancel()
        lyricsJob?.cancel()
        runCatching { context.unregisterReceiver(screenReceiver) }
        hide()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
            )
        ) {
            refreshVisibility()
        }
    }

    private fun refreshVisibility() {
        val locked = keyguard?.isKeyguardLocked == true
        val hasSong = player.currentMediaItem != null &&
            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
        val canDraw = Settings.canDrawOverlays(context)
        if (enabled && locked && hasSong && canDraw && !dismissedForLock) {
            show()
            updateContent(liveLyrics.value)
        } else {
            hide()
        }
    }

    private fun show() {
        if (rootView != null || windowManager == null) return
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 16, 16, 22))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.argb(65, 255, 255, 255))
            }
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val metaCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val artist = TextView(context).apply {
            setTextColor(Color.argb(180, 255, 255, 255))
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaCol.addView(title)
        metaCol.addView(artist)

        val closeBtn = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setBackgroundColor(Color.TRANSPARENT)
            setColorFilter(Color.argb(180, 255, 255, 255))
            contentDescription = "Dismiss lock screen player"
            setOnClickListener {
                dismissedForLock = true
                hide()
            }
        }
        header.addView(metaCol)
        header.addView(closeBtn)
        card.addView(header)

        val lyric = TextView(context).apply {
            setTextColor(Color.argb(235, 255, 255, 255))
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, dp(10))
        }
        card.addView(lyric)

        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun controlBtn(iconRes: Int, desc: String, onClick: () -> Unit) = ImageButton(context).apply {
            setImageResource(iconRes)
            setBackgroundColor(Color.TRANSPARENT)
            setColorFilter(Color.WHITE)
            contentDescription = desc
            setPadding(dp(18), dp(6), dp(18), dp(6))
            setOnClickListener { onClick() }
        }
        val prevBtn = controlBtn(android.R.drawable.ic_media_previous, "Previous") { player.seekToPrevious() }
        val playBtn = controlBtn(android.R.drawable.ic_media_pause, "Play or pause") {
            if (player.isPlaying) player.pause() else player.play()
        }
        val nextBtn = controlBtn(android.R.drawable.ic_media_next, "Next") { player.seekToNext() }
        controls.addView(prevBtn)
        controls.addView(playBtn)
        controls.addView(nextBtn)
        card.addView(controls)

        val params = WindowManager.LayoutParams(
            (context.resources.displayMetrics.widthPixels * 0.90f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            y = dp(96)
        }

        runCatching {
            windowManager.addView(card, params)
            rootView = card
            titleView = title
            artistView = artist
            lyricView = lyric
            playPauseBtn = playBtn
        }
    }

    private fun updateContent(live: LiveLine?) {
        val item = player.currentMediaItem ?: return
        titleView?.text = item.mediaMetadata.title?.toString().orEmpty().ifBlank { "Tarane" }
        artistView?.text = item.mediaMetadata.artist?.toString().orEmpty()
        val lineText = live?.line?.takeIf { it.isNotBlank() && it != "♪" }
        lyricView?.apply {
            visibility = if (lineText != null) View.VISIBLE else View.GONE
            text = lineText.orEmpty()
        }
        playPauseBtn?.setImageResource(
            if (player.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        )
    }

    private fun hide() {
        val view = rootView ?: return
        rootView = null
        titleView = null
        artistView = null
        lyricView = null
        playPauseBtn = null
        runCatching { windowManager?.removeViewImmediate(view) }
    }
}

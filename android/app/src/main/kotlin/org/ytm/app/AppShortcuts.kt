package org.ytm.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target

/** Publishes capacity-aware dynamic launcher shortcuts from the listener's pinned Home items. */
internal object AppShortcuts {
    private const val STATIC_COUNT = 3
    private const val MAX_DYNAMIC = 2

    internal fun dynamicShortcutLimit(maxPerActivity: Int): Int =
        (maxPerActivity - STATIC_COUNT).coerceIn(0, MAX_DYNAMIC)

    fun sync(context: Context, pins: List<Card>) {
        val limit = dynamicShortcutLimit(ShortcutManagerCompat.getMaxShortcutCountPerActivity(context))
        val shortcuts = if (limit == 0) {
            emptyList()
        } else {
            pins.mapNotNull { card -> buildShortcut(context, card) }
                .distinctBy { it.id }
                .take(limit)
        }
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
            .onFailure { Log.w("AppShortcuts", "Failed to publish dynamic shortcuts", it) }
    }

    private fun buildShortcut(context: Context, card: Card): ShortcutInfoCompat? {
        val title = card.title.trim()
        val label = title.take(24).ifBlank { return null }
        val (id, uri) = when (val target = card.target) {
            is Target.Playlist -> {
                val playlistId = target.id.trim().ifBlank { return null }
                "pin-pl-$playlistId" to Uri.parse("ytm-app://playlist/${Uri.encode(playlistId)}")
            }
            is Target.Song -> {
                val track = target.track
                val trackId = track.id.trim().ifBlank { return null }
                val artists = track.artists.joinToString(" ") { it.name }.trim()
                val link = Uri.Builder()
                    .scheme("ytm-app")
                    .authority("song")
                    .appendPath(trackId)
                    .appendQueryParameter("t", track.title)
                    .apply { if (artists.isNotEmpty()) appendQueryParameter("a", artists) }
                    .build()
                "pin-song-$trackId" to link
            }
            else -> return null
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).setClass(context, MainActivity::class.java)
        return ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(label)
            .setLongLabel(title.take(48))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_library))
            .setIntent(intent)
            .build()
    }
}

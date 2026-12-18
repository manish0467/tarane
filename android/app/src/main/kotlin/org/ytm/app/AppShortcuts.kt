package org.ytm.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target

/** Publishes up to two dynamic launcher shortcuts from the listener's pinned Home items. */
internal object AppShortcuts {
    private const val MAX_DYNAMIC = 2

    fun sync(context: Context, pins: List<Card>) {
        val shortcuts = pins.mapNotNull { card -> buildShortcut(context, card) }.take(MAX_DYNAMIC)
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
    }

    private fun buildShortcut(context: Context, card: Card): ShortcutInfoCompat? {
        val label = card.title.trim().take(24).ifBlank { return null }
        val (id, uri) = when (val target = card.target) {
            is Target.Playlist -> "pin-pl-${target.id}" to Uri.parse("ytm-app://playlist/${Uri.encode(target.id)}")
            is Target.Song -> {
                val track = target.track
                val artists = track.artists.joinToString(" ") { it.name }.trim()
                val query = "$label $artists".trim()
                val link = Uri.Builder()
                    .scheme("tarane")
                    .authority("play")
                    .appendQueryParameter("q", query)
                    .appendQueryParameter("t", track.title)
                    .apply { if (artists.isNotEmpty()) appendQueryParameter("a", artists) }
                    .build()
                "pin-song-${track.id}" to link
            }
            else -> return null
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).setClass(context, MainActivity::class.java)
        return ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(label)
            .setLongLabel(card.title.trim().take(48))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_library))
            .setIntent(intent)
            .build()
    }
}

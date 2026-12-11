package org.ytm.app.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.SessionCommand
import java.security.MessageDigest

@androidx.annotation.OptIn(UnstableApi::class)
object SteeredQueue {
    val command = SessionCommand("org.ytm.app.STEER_QUEUE", Bundle.EMPTY)
    private const val MAX_PICKS = 15

    fun snapshot(player: Player): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(player.currentMediaItemIndex.toString().encodeToByteArray())
        digest.update(if (player.shuffleModeEnabled) 1.toByte() else 0.toByte())
        for (index in 0 until player.mediaItemCount) {
            digest.update(0.toByte())
            digest.update(player.getMediaItemAt(index).mediaId.encodeToByteArray())
        }
        return android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP)
    }

    fun request(snapshot: String, songs: List<MediaItem>, keepUpcoming: Int? = null, roomCode: String? = null, roomLog: String? = null) = Bundle().apply {
        keepUpcoming?.let { putInt("keepUpcoming", it) }
        putString("roomCode", roomCode)
        putString("roomLog", roomLog)
        putString("snapshot", snapshot)
        putInt("count", songs.size)
        songs.forEachIndexed { index, item -> putBundle(index.toString(), item.toBundle()) }
    }

    internal fun matches(player: Player, args: Bundle): Boolean = args.getString("snapshot") == snapshot(player)

    internal fun songs(args: Bundle): List<MediaItem> {
        val count = args.getInt("count")
        if (count !in 1..MAX_PICKS) return emptyList()
        return (0 until count).mapNotNull { index ->
            val item = args.getBundle(index.toString())?.let(MediaItem::fromBundle) ?: return@mapNotNull null
            item.buildUpon().setUri("ytm://song/${item.videoId}").build()
        }
    }
}

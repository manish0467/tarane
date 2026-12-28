// Stands in for Media3's ExoPlayer, which it marks unstable.
@file:OptIn(UnstableApi::class)

package org.ytm.app.playback

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.FlagSet
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Two real players behind one: [player] is what the whole service holds (the session, the
 * queue, Jam, the widget, the listeners), and it is always whichever of the two is [active].
 * The other, [standby], is where [Crossfader] starts the next song before it's heard; at the
 * handoff [swap] makes it the active one and tells every listener the song moved on, as if
 * one player had played through. Events from the standby never reach the listeners.
 *
 * (A crossfade with the outgoing song on the second player instead means both play the same
 * audio for a moment, and two players can't be started in step: the join stutters. BitChord's
 * CrossfadeController found and explains this; this follows its fix, the incoming song on the
 * second player and a role swap.)
 */
internal class PlayerSwitch(
    private val first: ExoPlayer,
    private val createStandby: () -> ExoPlayer,
    initialHandleAudioFocus: Boolean = true,
) {
    private var secondInstance: ExoPlayer? = null
    var active: ExoPlayer = first
        private set

    /** Standby player if already instantiated, without eagerly allocating a second ExoPlayer. */
    val standbyOrNull: ExoPlayer? get() = if (active === first) secondInstance else first

    /** Standby player, lazily created only when a crossfade actually arms the next song. */
    val standby: ExoPlayer
        get() = if (active === first) {
            secondInstance ?: createStandby().also { created ->
                created.addListener(gate(created))
                secondInstance = created
            }
        } else {
            first
        }
    private var handleAudioFocus: Boolean = initialHandleAudioFocus

    fun setHandleAudioFocus(handle: Boolean) {
        if (handleAudioFocus == handle) return
        handleAudioFocus = handle
        active.setAudioAttributes(AudioAttributes.DEFAULT, handle)
        standbyOrNull?.setAudioAttributes(AudioAttributes.DEFAULT, false)
    }

    fun setWakeMode(wakeMode: Int) {
        active.setWakeMode(wakeMode)
        standbyOrNull?.setWakeMode(wakeMode)
    }

    private val listeners = CopyOnWriteArrayList<Player.Listener>()

    /** The one player the rest of the service sees. */
    val player: ExoPlayer = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java),
        object : InvocationHandler {
            override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
                val arguments = args ?: emptyArray()
                when (method.name) {
                    "addListener" -> if (arguments.singleOrNull() is Player.Listener) {
                        listeners.addIfAbsent(arguments[0] as Player.Listener)
                        return null
                    }
                    "removeListener" -> if (arguments.singleOrNull() is Player.Listener) {
                        listeners.remove(arguments[0])
                        return null
                    }
                    "release" -> if (arguments.isEmpty()) {
                        first.release()
                        secondInstance?.release()
                        secondInstance = null
                        return null
                    }
                    "equals" -> return proxy === arguments.firstOrNull()
                    "hashCode" -> return System.identityHashCode(proxy)
                    "toString" -> return "PlayerSwitch(active=$active)"
                }
                return try { method.invoke(active, *arguments) } catch (e: InvocationTargetException) { throw e.targetException }
            }
        }) as ExoPlayer

    init {
        first.addListener(gate(first))
    }

    /** Passes a real player's events on to the listeners while it's the active one, as [player]'s. */
    private fun gate(source: ExoPlayer): Player.Listener =
        Proxy.newProxyInstance(Player.Listener::class.java.classLoader, arrayOf(Player.Listener::class.java),
            object : InvocationHandler {
                override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
                    when (method.name) {
                        "equals" -> return proxy === args?.firstOrNull()
                        "hashCode" -> return System.identityHashCode(proxy)
                        "toString" -> return "PlayerSwitch.gate"
                    }
                    if (source !== active) return null
                    val arguments = args?.map { if (it === source) player else it }?.toTypedArray() ?: emptyArray()
                    for (listener in listeners) {
                        try { method.invoke(listener, *arguments) } catch (e: InvocationTargetException) { throw e.targetException }
                    }
                    return null
                }
            }) as Player.Listener

    /**
     * Makes the standby the active player, and tells the listeners what changed: a new song,
     * its tracks and details, and where playback stands, as a song ending on its own would.
     */
    fun swap() {
        val outgoing = active
        active = standby
        outgoing.setAudioAttributes(AudioAttributes.DEFAULT, false)
        active.setAudioAttributes(AudioAttributes.DEFAULT, handleAudioFocus)
        val now = active
        val item = now.currentMediaItem
        val events = Player.Events(FlagSet.Builder().addAll(
            Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_TRACKS_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_TIMELINE_CHANGED,
        ).build())
        for (listener in listeners) {
            listener.onTimelineChanged(now.currentTimeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
            listener.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            listener.onMediaMetadataChanged(now.mediaMetadata)
            listener.onTracksChanged(now.currentTracks)
            listener.onPlaybackStateChanged(now.playbackState)
            listener.onIsPlayingChanged(now.isPlaying)
            listener.onEvents(player, events)
        }
    }
}

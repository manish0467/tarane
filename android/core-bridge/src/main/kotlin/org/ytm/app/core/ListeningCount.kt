package org.ytm.app.core

import java.util.UUID

/**
 * The automatic "listening now" count on the Tarane website. While music plays, the app tells the Jam
 * server about every four minutes using a random ID. The server discards inactive IDs after
 * ten minutes and retains aggregate counts.
 */
object ListeningCount {
    const val URL = "https://jam.gettarane.workers.dev/listening"
    const val INTERVAL_MS = 4 * 60 * 1000L

    enum class Say { PLAYING, STOPPED, NOTHING }

    /** Null means there is no active session. */
    fun next(playing: Boolean, lastSaidAt: Long?, now: Long): Say = when {
        !playing && lastSaidAt != null -> Say.STOPPED
        playing && (lastSaidAt == null || now - lastSaidAt >= INTERVAL_MS) -> Say.PLAYING
        else -> Say.NOTHING
    }

    /** A new ID for each uninterrupted playback session. */
    fun newId(): String = UUID.randomUUID().toString()

    fun body(id: String, stop: Boolean): String = """{"id":"$id","stop":$stop}"""
}

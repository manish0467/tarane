package org.ytm.app.core

import java.util.UUID

/**
 * The "listening now" count on the Tarane website. While music plays, and the switch in Settings
 * is on (it is by default), the app tells the Jam server so about every two minutes, under a random
 * ID it makes up each time the app starts. Nothing else is sent; the server keeps only the count and
 * forgets an ID five minutes after it last heard it.
 */
object ListeningCount {
    const val URL = "https://jam.gettarane.workers.dev/listening"
    const val INTERVAL_MS = 2 * 60 * 1000L

    enum class Say { PLAYING, STOPPED, NOTHING }

    /**
     * What to tell the server now. [counted] is whether it was last told PLAYING, at [lastSaidAt].
     */
    fun next(playing: Boolean, enabled: Boolean, counted: Boolean, lastSaidAt: Long?, now: Long): Say = when {
        playing && enabled ->
            if (!counted || lastSaidAt == null || now - lastSaidAt >= INTERVAL_MS) Say.PLAYING else Say.NOTHING
        counted -> Say.STOPPED
        else -> Say.NOTHING
    }

    /** A new ID for this run of the app: letters, digits and dashes, as the server accepts. */
    fun newId(): String = UUID.randomUUID().toString()

    fun body(id: String, stop: Boolean): String = """{"id":"$id","stop":$stop}"""
}

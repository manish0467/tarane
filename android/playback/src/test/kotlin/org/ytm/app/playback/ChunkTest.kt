package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ChunkTest {
    private val line = "I'm a zombie in my body, I'm a train off of the track"

    @Test fun shortLinesStayWhole() = assertEquals("Hello there", chunkAt("Hello there", 0.9f))

    @Test fun longLinesStepThroughWordChunks() {
        assertEquals("I'm a zombie in my body, I'm", chunkAt(line, 0f))
        assertEquals("a train off of the track", chunkAt(line, 0.99f))
    }

    @Test fun everyChunkFits() {
        (0..100).map { chunkAt(line, it / 100f) }.forEach { assert(it.length <= 28) { it } }
    }
}

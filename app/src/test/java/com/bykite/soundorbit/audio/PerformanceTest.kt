package com.bykite.soundorbit.audio

import com.bykite.soundorbit.Loop
import com.bykite.soundorbit.Score
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class PerformanceTest {
    private fun cue(value: Float): Cue {
        val s = Score()
        val audio = FloatArray(s.frames) { value }
        return Cue(Part(Loop(List(3) { audio }, s, emptyList()), 0), 0)
    }

    @Test fun printsAudibleChangesWithoutInsertingPrefillOrRepeatedFrames() {
        val start = 50_000L
        val a = cue(.18f)
        val b = a.swap(cue(-.18f).part.loop, start + 3271, true)
        val reel = Performance(start, a, 10_001)
        reel.advance(start + 1022)
        reel.schedule(b)
        reel.advance(start + 7001)
        reel.advance(start + 2000)
        reel.advance(start + 7999, true)
        assertEquals(7999, reel.frames)
        val bytes = ByteArrayOutputStream().also { reel.wav(it) }.toByteArray()
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 7999 * 4, bytes.size)
        assertEquals(bytes.size - 44, data.getInt(40))
        assertTrue(data.getShort(44 + 3271 * 4) > 0)
        assertTrue(data.getShort(44 + (3271 + 144) * 4) < 0)
        assertEquals(0, data.getInt(44))
        assertEquals(0, data.getInt(bytes.size - 4))
        assertArrayEquals(bytes, ByteArrayOutputStream().also { reel.wav(it) }.toByteArray())
        reel.advance(start + 90000)
        assertTrue(reel.full)
        assertEquals(10001, reel.frames)
    }
}

package com.bykite.soundorbit.music

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class SustainTest {
    @Test fun lengthensVoicedSoundsWithoutTransposingTheTailOrChangingTheAttack() {
        for (hz in listOf(110f, 220f, 261.63f, 440f, 880f)) {
            val tone = FloatArray(28993) { (sin(2*PI*hz*it/RATE)*.78).toFloat() }
            val held = sustain(tone,hz)
            assertEquals(tone.size*3/2, held.size)
            assertArrayEquals(tone.copyOf(2880), held.copyOf(2880), 0f)
            assertTrue(held.all { it.isFinite() && abs(it) < .781f })
            assertEquals(0f, held.last(), 0f)
            val tail = held.copyOfRange(30000, 42000)
            assertEquals(hz,pitch(tail),3f)
            assertTrue(tail.map { it*it }.average() > .27)
            for (i in 1 until held.size) assertTrue(abs(held[i]-held[i-1]) < .15f)
        }
    }

    @Test fun leavesPercussionAndVeryShortGrainsUntouched() {
        val clap = Music.preset(1)
        assertSame(clap,sustain(clap,0f))
        val tiny = FloatArray(768)
        assertSame(tiny,sustain(tiny,220f))
    }
}

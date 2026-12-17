package com.bykite.soundorbit.music

import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class InputQualityTest {
    private val frames = 48_000 * 16 / 10

    @Test fun quietPcm16TapIsAudibleAndLaterSpikeIsExcluded() {
        val random = Random(81)
        val input = FloatArray(frames) { random.nextInt(-2, 3) / 32768f }
        Music.preset(0).forEachIndexed { i, v -> input[11431 + i] += (v * 70).roundToInt() / 32768f }
        input[73001] = .002f
        val copy = input.copyOf()
        val take = Music.analyze(input)
        assertEquals(1, take.hits.count { it > 0 })
        assertTrue(take.sample.size in 6000..18000)
        assertTrue(take.sample.take(960).any { abs(it) > .5f })
        assertEquals(0f, take.sample.last(), 0f)
        assertArrayEquals(copy, input, 0f)
    }

    @Test fun fanAndDcOffsetAreRejectedUntilKnocksArrive() {
        for (hz in listOf(50, 60)) {
            val random = Random(hz)
            val x = FloatArray(frames) {
                val a = .42 + 2*PI*hz*it/RATE
                (.016 + .02*sin(a) + .008*sin(2*a) + (random.nextDouble() - .5) * .004).toFloat()
            }
            assertTrue(Music.analyze(x).sample.isEmpty())
            val knock = Music.preset(0)
            for ((i, gain) in listOf(.06f, .032f, .052f).withIndex()) {
                knock.forEachIndexed { j, value -> x[12040 + i*14400 + j] += value * gain }
            }
            val hits = Music.analyze(x).hits
            assertEquals(listOf(0, 2, 4), hits.indices.filter { hits[it] > 0 })
        }
    }

    @Test fun slowVibratoFindsPitchThatWillAlsoBeUsedByTheArranger() {
        val random = Random(12)
        val x = FloatArray(frames) { random.nextFloat() * .008f - .004f }
        for (i in 0 until RATE) {
            val t = i.toDouble() / RATE
            val phase = 2*PI*196*t + .4*sin(2*PI*5*t)
            x[12345 + i] += ((sin(phase) + .3*sin(phase*2)) * .027 * min(1.0, t/.16)).toFloat()
        }
        val take = Music.analyze(x)
        assertEquals(1, take.hits.count { it > 0 })
        assertTrue(take.sample.size in 38000..53500)
        assertEquals(196f, take.hz, 5f)
        assertEquals(take.hz, pitch(take.sample), 1f)
    }

    @Test fun startupSilenceDoesNotLowerTheNoiseGate() {
        val random = Random(122)
        val x = FloatArray(frames) { if (it < 13000) 0f else random.nextFloat() * .02f - .01f }
        assertTrue(Music.analyze(x).sample.isEmpty())
        x[39000] = Float.NaN
        assertTrue(Music.analyze(x).sample.isEmpty())
    }

    @Test fun abruptNoteEndIsNotASecondInstrument() {
        for (hz in listOf(220, 110, 196, 247, 330)) {
            val clip = FloatArray(105600) {
                if (it in 12000..46000) (.3 * sin(it * 2 * PI * hz / RATE)).toFloat() else 0f
            }
            val take = Music.analyze(clip)
            assertEquals("frequency=$hz sample=${take.sample.size} grid=${take.hits}", 1, take.hits.count { it > 0f })
            assertEquals(hz.toFloat(), take.hz, 3f)
            assertTrue(take.sample.size in 30000..37000)
        }
    }

    @Test fun softRoundSecondAttackKeepsItsSlotWithoutBleedingIntoTheFirstHit() {
        val x = FloatArray(frames)
        for ((i, v) in listOf(.5f,.145f,.3f).withIndex()) {
            for (n in 0 until 9600) {
                val t = n.toDouble() / RATE
                x[12901 + i * 7200 + n] += (v*sin(2*PI*117*t)*(1-exp(-60*t))*exp(-18*t)).toFloat()
            }
        }
        val take = Music.analyze(x)
        assertEquals(listOf(0,1,2), take.hits.indices.filter { take.hits[it] > 0 })
        assertTrue(take.hits[1] < take.hits[0])
        assertTrue(take.sample.size in 2500..7600)
    }
}

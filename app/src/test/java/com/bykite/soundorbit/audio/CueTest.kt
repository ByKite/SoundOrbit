package com.bykite.soundorbit.audio

import com.bykite.soundorbit.Loop
import com.bykite.soundorbit.Score
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToLong

class CueTest {
    private fun clip(bpm: Int, value: Float): Loop {
        val score = Score(bpm = bpm)
        val stem = FloatArray(score.frames) { value }
        return Loop(List(3) { stem }, score, emptyList())
    }

    @Test fun fourBarDownbeatsUseAbsoluteTimeForThirtyMinutes() {
        val origin = Int.MAX_VALUE.toLong() + 123
        for (bpm in 80..125) {
            val score = Score(bpm = bpm)
            val part = Part(Loop(emptyList(), score, emptyList()), origin)
            val length = 16 * 60.0 * 48_000 / bpm
            for (cycle in 0..(1800 * 48_000 / length).toInt()) {
                val at = origin + (cycle * length).roundToLong()
                assertEquals("bpm=$bpm cycle=$cycle", 0, part.index(at))
                assertTrue(part.index(at - 1) in score.frames - 2 until score.frames)
                assertEquals(1, part.index(at + 1))
            }
        }
    }

    @Test fun allThreeVoicesCrossfadeAtTheSameSample() {
        val a = Part(clip(97, .25f), 0)
        val b = Part(clip(97, -.25f), 0)
        val at = 48_000L * 1800
        val cue = Cue(b, at, a)
        for (lane in 0..2) {
            assertEquals(.25f, cue.sample(lane, at - 1), 0f)
            assertEquals(0f, cue.sample(lane, at + 72), 0f)
            assertEquals(-.25f, cue.sample(lane, at + 144), 0f)
        }
    }

    @Test fun queueSkewWithinOnePrefillIsNotPlaybackDrift() {
        assertTrue(!clocksDiverged(6924,false,13848))
        assertTrue(!clocksDiverged(13848,false,13848))
        assertTrue(clocksDiverged(18000,false,13848))
        assertTrue(clocksDiverged(241,true,13848))
    }

    @Test fun callbackBurstsDoNotFreezeOrJumpThePlayhead() {
        val zero = 14808L
        var last = 0L
        for (ms in 0L..12000L step 20) {
            val queued = ((ms / 144 + 2) * 6912 - zero).coerceAtLeast(0L)
            val head = estimatedHead(ms * 1_000_000L, zero, queued)
            assertTrue(head in last..queued)
            if (ms >= 340L) assertEquals(960L,head-last)
            last = head
        }
        assertEquals(999L,estimatedHead(1_000_000_000L,zero,999L))
    }

    @Test fun tempoChangePreservesPhaseWithinOneSampleAndSameTempoRetainsOrigin() {
        val old = Cue(Part(clip(97, .3f), 10_000L), 10_000L)
        val at = 48_000L * 1800
        val same = old.swap(clip(97, .4f), at, true)
        assertEquals(old.part.origin, same.part.origin)
        val faster = same.swap(clip(113, .5f), at + 1000, true)
        val expected = old.part.index(faster.at).toDouble() / old.part.frames
        val actual = faster.part.index(faster.at).toDouble() / faster.part.frames
        assertEquals(expected, actual, 1.0 / faster.part.frames)
        val stopped = faster.swap(old.part.loop, at + 5000, false)
        assertEquals(null, stopped.previous)
    }
}

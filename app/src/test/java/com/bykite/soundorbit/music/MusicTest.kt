package com.bykite.soundorbit.music

import com.bykite.soundorbit.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import kotlin.random.Random

class MusicTest {
    private val sources = List(3) { Music.preset(it) }

    @Test fun presetsHaveDistinctAttacksAndPitch() {
        sources.forEachIndexed { i, x ->
            assertArrayEquals(x, Music.preset(i), 0f)
            assertTrue(x.all { it.isFinite() && abs(it) <= 1f })
            assertTrue(x.any { abs(it) > .6f })
            assertEquals(1, Music.analyze(x).hits.count { it > 0 })
        }
        assertEquals(0f, Music.analyze(sources[1]).hz, 0f)
        assertEquals(587.33f, Music.analyze(sources[2]).hz, 6f)
    }

    @Test fun threeKnocksRetainPausesAndAccents() {
        val random = Random(9)
        for (bpm in listOf(80, 100, 125)) {
            val input = FloatArray(120000) { random.nextFloat() * .02f - .01f }
            for ((step, gain) in listOf(0 to 1f, 3 to .55f, 6 to .8f)) {
                val offset = 12013 + step * 720000 / bpm
                sources.first().forEachIndexed { i, x -> input[offset + i] += gain * x }
            }
            val take = Music.analyze(input, bpm)
            assertEquals(listOf(0, 3, 6), take.hits.indices.filter { take.hits[it] > 0 })
            assertEquals(.55f, take.hits[3], .08f)
            assertEquals(.80f, take.hits[6], .08f)
            assertTrue(take.sample.size in 4000..21600)
            assertTrue(take.sample.take(720).any { abs(it) > .3f })
        }
    }

    @Test fun aSofterGlassAttackIsNotLostUnderThePreviousRing() {
        val glass = sources.last()
        val input = FloatArray(120000)
        for ((i, level) in listOf(1f, .45f, .78f).withIndex()) {
            val offset = 14046 + i * 7200
            glass.forEachIndexed { j, v -> input[offset + j] += v * level }
        }
        val take = Music.analyze(input)
        assertEquals(listOf(0, 1, 2), take.hits.indices.filter { take.hits[it] > 0f })
        assertEquals(.45f, take.hits[1], .08f)
        assertEquals(.78f, take.hits[2], .08f)
        assertEquals(587.33f, take.hz, 6f)
    }

    @Test fun silenceAndStationaryNoiseDoNotBecomeInstruments() {
        val rng = Random(11)
        for (input in listOf(floatArrayOf(), FloatArray(96000), FloatArray(120000) { rng.nextFloat() * .05f - .025f })) {
            val take = Music.analyze(input)
            assertTrue(take.sample.isEmpty())
            assertEquals(List(8) { 0f }, take.hits)
            assertEquals(0f, take.hz)
        }
    }

    @Test fun pitchedVoiceSurvivesLeadingQuiet() {
        val voice = FloatArray(96000) { if (it < 12113) 0f else (.34 * sin(2 * PI * 220 * it / 48000)).toFloat() }
        val take = Music.analyze(voice)
        assertEquals(220f, take.hz, 2f)
        assertEquals(1, take.hits.count { it > 0f })
        assertTrue(take.sample.size > 24000)
    }

    @Test fun fftFollowsAudioAndSilence() {
        for ((index, hz) in listOf(110, 900, 6600).withIndex()) {
            val bands = Spectrum.bands(FloatArray(48000) { (.14 * sin(2 * PI * hz * it / 48000)).toFloat() })
            assertTrue(bands[90 + index] > .3f)
            for (other in 0..2) if (other != index) assertTrue(bands[90 + other] < .16f)
        }
        assertTrue(Spectrum.bands(FloatArray(1081)).all { it == 0f })
    }

    @Test fun startsAlignOnAbsoluteGridAndAnswersInheritRhythm() {
        val impulse = FloatArray(4800) { if (it == 12) 1f else 0f }
        for (bpm in listOf(100, 97, 123)) {
            val score = Score(bpm = bpm, style = 0)
            val loop = Music.render(score, List(3) { impulse })
            assertEquals((64 * 720000.0 / bpm).roundToInt(), score.frames)
            for (track in 0..2) {
                assertEquals(score.frames, loop.pcm[track].size)
                assertEquals((score.frames + 479) / 480 * 3, loop.bands[track].size)
                assertTrue(loop.bands[track].all { it in 0f..1f })
            }
            for (bar in 0..3) for (step in 0..7) {
                for (track in listOf(score.call, score.reply)) {
                    val tick = bar * 16 + step + if (track == score.reply) 8 else 0
                    val frame = (tick * 720000.0 / bpm).roundToInt()
                    val peak = (frame until frame + 120).maxOf { abs(loop.pcm[track][it]) }
                    assertEquals("tick $tick", score.hits[step] > 0f, peak > .03f)
                }
            }
        }
    }

    @Test fun isolationAndEmptyScoreAreSilent() {
        val score = Score(bpm = 125)
        val muted = Music.render(score.copy(muted = listOf(false, true, false)), sources)
        val solo = Music.render(score.copy(solo = 2), sources)
        assertArrayEquals(muted.pcm[2], solo.pcm[2], 0f)
        assertTrue(muted.pcm[1].all { it == 0f })
        assertTrue(solo.bands[0].all { it == 0f })
        assertTrue(solo.pcm[2].any { abs(it) > .15f })
        val empty = Music.render(score.copy(hits = List(8) { 0f }), sources)
        assertTrue(empty.pcm.all { track -> track.all { it == 0f } })
    }

    @Test fun mixdownIsPlayableInterleavedPcm() {
        val loop = Music.render(Score(), sources)
        val out = ByteArrayOutputStream()
        Music.wav(loop, out)
        val bytes = out.toByteArray()
        val h = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4))
        assertEquals("WAVEfmt ", String(bytes, 8, 8))
        assertEquals(bytes.size - 8, h.getInt(4))
        assertEquals(48000, h.getInt(24))
        assertEquals(2, h.getShort(22).toInt())
        assertEquals(16, h.getShort(34).toInt())
        assertEquals(loop.score.frames * 4, h.getInt(40))
        assertEquals(loop.score.frames * 4 + 44, bytes.size)
        assertTrue((44 until bytes.size step 4).any { h.getShort(it) != h.getShort(it + 2) })
        assertTrue(loop.pcm.all { track -> track.all { it.isFinite() && abs(it) <= 1f } })
    }

    @Test fun lastGlassVoiceWrapsAcrossTheFourBarBoundary() {
        val loop = Music.render(Score(solo = 2, style = 0), sources)
        val x = loop.pcm[2]
        assertTrue(x.take(480).any { abs(it) > .01f })
        assertTrue(x.takeLast(480).any { abs(it) > .01f })
        assertTrue(abs(x.first() - x.last()) < .025f)
    }

    @Test fun changingAnswerKeepsCallAndRhythmButChangesSound() {
        val score = Score(style = 0)
        val glass = Music.render(score, sources)
        val clap = Music.render(score.copy(reply = 1), sources)
        assertArrayEquals(glass.pcm[0], clap.pcm[0], 0f)
        assertFalse(glass.pcm[1].contentEquals(clap.pcm[1]))
        assertFalse(glass.pcm[2].contentEquals(clap.pcm[2]))
        for (i in score.hits.indices) {
            val onset = (8 + i) * 7200
            val peak = (onset until onset + 1200).maxOf { abs(clap.pcm[1][it]) }
            assertEquals(score.hits[i] > 0f, peak > .10f)
        }
    }

    @Test fun denseGlassAtMaximumGainDoesNotClipStereoMaster() {
        val score = Score(call=2,reply=1,hits=List(8){1f},gains=List(3){1.25f},style=0)
        val loop = Music.render(score,List(3){sources[2]})
        val out = ByteArrayOutputStream()
        Music.wav(loop,out)
        val data = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
        data.position(44)
        var peak = 0
        while (data.hasRemaining()) peak = max(peak,abs(data.short.toInt()))
        assertTrue("peak = $peak", peak in 25000..32600)
    }

    @Test fun wavSurfacesWriteFailure() {
        val silent = Music.render(Score(gains = listOf(0f, 0f, 0f)), sources)
        val broken = object : java.io.OutputStream() {
            override fun write(value: Int) = throw java.io.IOException("full")
        }
        assertThrows(java.io.IOException::class.java) { Music.wav(silent, broken) }
    }

    @Test fun theAnswerRetracesTheCallInThreeDimensions() {
        val s = Score(path = listOf(Point(-.8f, .4f, .2f), Point(0f, -.6f, -.1f), Point(.7f, 0f, .9f)))
        for (i in 1..7) {
            val q = i / 16f
            assertEquals(s.at(s.call, q), s.at(s.reply, 1f - q))
        }
        assertTrue(Music.left(s.path.first()) > Music.right(s.path.first()))
        assertTrue(Music.left(s.path.last()) < Music.right(s.path.last()))
    }

    @Test fun newArrangementsAreIndependentAndPreserveTheCallerWhenSwitching() {
        val basic = Music.render(Score(style = 0), sources)
        val tide = Music.render(Score(style = 1), sources)
        val night = Music.render(Score(style = 2), sources)
        for (i in 0..2) {
            assertFalse(basic.pcm[i].contentEquals(tide.pcm[i]))
            assertFalse(tide.pcm[i].contentEquals(night.pcm[i]))
        }
        for (mix in listOf(tide, night)) {
            val swap = Music.render(mix.score.copy(reply = 1), sources)
            assertArrayEquals(mix.pcm[0], swap.pcm[0], 0f)
            assertFalse(mix.pcm[2].contentEquals(swap.pcm[2]))
            assertFalse(mix.pcm[1].contentEquals(swap.pcm[1]))
            // The new arrangements permit a soft trailing resonance between successive claps.
            val peaks = List(8) { i ->
                val at = (8 + i) * 7200
                (at until at + 1200).maxOf { abs(swap.pcm[1][it]) }
            }
            assertTrue(peaks[0] > peaks[6] && peaks[6] > peaks[3])
            for (i in listOf(1, 2, 4, 5, 7)) assertTrue(peaks[i] < peaks[3] * .55f)
            val solo = Music.render(mix.score.copy(solo = 1), sources)
            assertArrayEquals(mix.pcm[1], solo.pcm[1], 0f)
            assertTrue(solo.pcm[0].all { it == 0f } && solo.pcm[2].all { it == 0f })
        }
    }

    @Test fun newStylesKeepAttackOrderAndTheGapBeforeALateFirstHit() {
        val tap = FloatArray(3500) { if (it == 16) .85f else 0f }
        for (style in 1..2) {
            val score = Score(bpm = 117, style = style, hits = listOf(0f,1f,0f,.34f,0f,0f,.7f,0f))
            val mix = Music.render(score, List(3) { tap })
            for (i in listOf(0, 2)) for (bar in 0..3) {
                fun peak(step: Int): Float {
                    val tick = 16 * bar + (if (i == 2) 8 else 0) + step
                    val f = (tick * 720000.0 / score.bpm).roundToInt()
                    return (f until f + 60).maxOf { abs(mix.pcm[i][it]) }
                }
                assertTrue(peak(0) < .04f)
                assertTrue(peak(1) > peak(6) && peak(6) > peak(3) && peak(3) > .12f)
            }
        }
    }

    @Test fun noBackingLayerSurvivesSilenceOrZeroGain() {
        for (style in 1..2) {
            val score = Score(style = style, gains = listOf(1f, 0f, 1f), muted = listOf(false, false, true))
            val mix = Music.render(score, listOf(FloatArray(4800), sources[1], sources[2]))
            assertTrue(mix.pcm.all { x -> x.all { it == 0f } })
            assertTrue(mix.bands.all { x -> x.all { it == 0f } })
            val empty = Music.render(Score(style=style, hits=List(8){0f}), sources)
            assertTrue(empty.pcm.all { x -> x.all { it == 0f } })
        }
    }

    @Test fun customVoiceReplacesOnlyItsOwnPartAndRespondsToGain() {
        val clip = FloatArray(105600) { if (it in 12000..46000) (.3 * sin(it * 2 * PI * 220 / RATE)).toFloat() else 0f }
        val take = Music.analyze(clip)
        assertEquals(220f, take.hz, 2f)
        val replacement = listOf(sources[0], sources[1], take.sample)
        for (style in 1..2) {
            val score = Score(style = style)
            val before = Music.render(score, sources)
            val after = Music.render(score, replacement)
            assertArrayEquals(before.pcm[0], after.pcm[0], 0f)
            assertArrayEquals(before.pcm[1], after.pcm[1], 0f)
            assertFalse(before.pcm[2].contentEquals(after.pcm[2]))
            val soft = Music.render(score.copy(gains = listOf(1f,1f,.4f)), replacement)
            fun energy(loop: Loop) = loop.pcm[2].sumOf { it.toDouble() * it }
            assertTrue(energy(soft) in .001..(.5 * energy(after)))
        }
    }

    @Test fun finalArrangementsKeepTheirTailsAndStayBelowDigitalFullScale() {
        for (style in 1..2) {
            val mix = Music.render(Score(style = style), sources)
            for (x in mix.pcm) {
                assertTrue(x.all { it in -1f..1f })
                assertTrue(abs(x.first() - x.last()) < .04f)
            }
            assertTrue(mix.pcm.any { x -> x.takeLast(480).any { abs(it) > .01f } })
            val bytes = ByteArrayOutputStream().also { Music.wav(mix, it) }.toByteArray()
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(mix.score.frames * 4 + 44, bytes.size)
            val peak = (44 until bytes.size step 2).maxOf { abs(b.getShort(it).toInt()) }
            assertTrue("peak=$peak", peak in 12000..32120)
        }
    }

    @Test fun drawnHeightOnlyRetunesTheAnswerInModernArrangements() {
        for (style in 0..2) for (reply in 1..2) {
            val s = Score(style = style, reply = reply)
            fun path(arch: Float): Score {
                val a = s.positions[s.call]
                val b = s.positions[s.reply]
                return s.copy(path = List(33) { i ->
                    val t = i / 32f
                    val p = a.mix(b, t)
                    p.copy(y = p.y + arch * sin(t * PI).toFloat())
                })
            }
            val up = Music.render(path(.53f), sources)
            val down = Music.render(path(-.53f), sources)
            for (track in 0..2) {
                val changed = !up.pcm[track].contentEquals(down.pcm[track])
                assertEquals("style=$style answer=$reply track=$track", track == reply && style != 0, changed)
            }
        }
    }
}

package com.bykite.soundorbit.music

import com.bykite.soundorbit.*
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

object Music {
    private val kit by lazy { List(3, ::strike) }

    fun preset(i: Int): FloatArray = kit[i].copyOf()

    fun analyze(raw: FloatArray, bpm: Int = 100): Take {
        require(bpm in 80..125)
        return detect(raw, bpm)
    }

    fun render(score: Score, samples: List<FloatArray>): Loop = remix(score, samples, null)

    internal fun remix(score: Score, samples: List<FloatArray>, previous: Loop?): Loop {
        require(score.valid() && samples.size == 3)
        val reuse = BooleanArray(3) { previous?.reusable(it,score,samples) == true }
        val pcm = List(3) { if (reuse[it]) previous!!.pcm[it] else FloatArray(score.frames) }
        val meters = List(3) { track ->
            if (reuse[track]) return@List previous!!.bands[track]
            val x = samples[track]
            val gain = score.gains[track]
            val muted = score.muted[track] || score.solo >= 0 && score.solo != track
            if (muted || gain == 0f || x.isEmpty() || score.hits.none { it > 0f }) {
                FloatArray((score.frames + 479) / 480 * 3)
            } else {
                require(x.size <= RATE * 3 && x.all { it.isFinite() })
                val stem = pcm[track]
                val source = if (score.sustain) sustain(x, pitch(x)) else x
                if (score.style == 0) arrange(score, track, source, stem)
                else arrangeSession(score, track, source, stem)
                for (n in stem.indices) {
                    val y = stem[n] * gain * 1.54f
                    stem[n] = y / sqrt(1f + y * y)
                }
                Spectrum.bands(stem)
            }
        }
        return Loop(pcm, score, meters, samples)
    }

    fun left(p: Point) = (.8f + .2f * p.z) * sqrt(.5f * (1f - .9f * p.x))
    fun right(p: Point) = (.8f + .2f * p.z) * sqrt(.5f * (1f + .9f * p.x))
    fun pcm16(x: Float) = (x.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()

    // Leave ordinary sums untouched and approach 0.98 smoothly on overlapping transients.
    fun mix16(x: Float): Short {
        val excess = abs(x) - .88f
        return pcm16(if (excess <= 0f) x else sign(x) * (.98f - .01f / (.10f + excess)))
    }

    internal fun wavHeader(out: OutputStream, frames: Int) {
        val bytes = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bytes.putInt(0x46464952).putInt(36 + frames * 4).putInt(0x45564157)
        bytes.putInt(0x20746d66).putInt(16).putShort(1).putShort(2)
        bytes.putInt(RATE).putInt(RATE * 4).putShort(4).putShort(16)
        bytes.putInt(0x61746164).putInt(frames * 4)
        out.write(bytes.array(), 0, bytes.position())
    }

    fun wav(loop: Loop, out: OutputStream) {
        val frames = loop.score.frames
        wavHeader(out, frames)
        val bytes = ByteBuffer.allocate(480 * 4).order(ByteOrder.LITTLE_ENDIAN)
        val l = FloatArray(3)
        val r = FloatArray(3)
        val dl = FloatArray(3)
        val dr = FloatArray(3)
        for (start in 0 until frames step 480) {
            val end = min(start + 480, frames)
            for (i in 0..2) {
                val a = loop.score.at(i, start * 4f / frames % 1f)
                val b = loop.score.at(i, end * 4f / frames % 1f)
                l[i] = left(a)
                r[i] = right(a)
                dl[i] = (left(b) - l[i]) / (end - start)
                dr[i] = (right(b) - r[i]) / (end - start)
            }
            bytes.clear()
            for (n in start until end) {
                var a = 0f
                var b = 0f
                for (i in 0..2) {
                    val v = loop.pcm[i][n]
                    a += v * l[i]
                    b += v * r[i]
                    l[i] += dl[i]
                    r[i] += dr[i]
                }
                bytes.putShort(mix16(a)).putShort(mix16(b))
            }
            out.write(bytes.array(), 0, bytes.position())
        }
    }
}

// D, Bm, G, A resolving to D. Keep the two-beat rhythm and its accent order on both sides.
private val phrases = arrayOf(
    intArrayOf(74, 76, 78), intArrayOf(74, 71, 69),
    intArrayOf(79, 81, 78), intArrayOf(76, 73, 74)
)
private val roots = intArrayOf(38, 35, 31, 33)

private fun arrange(s: Score, track: Int, x: FloatArray, stem: FloatArray) {
    val hz = pitch(x)
    var attack = 0f
    var sustain = 0f
    for (i in 0 until min(3840, x.size)) attack += x[i] * x[i]
    for (i in 5760 until min(9600, x.size)) sustain += x[i] * x[i]
    val melodic = hz > 0 && sustain > attack * .045f
    val woody = !melodic && hz > 0f
    val fundamental = if (hz > 0) hz else 146.83f
    val register = (log2(fundamental / 587.33).roundToInt() + s.tone) * 12
    val steps = s.hits.indices.filter { s.hits[it] > 0 }
    val reply = s.reply == track
    fun ratio(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0) / fundamental
    fun note(tick: Int, gain: Float, rate: Double = 1.0, seconds: Double = .46,
             cutoff: Int = 15000, lag: Int = 0) {
        val pos = (tick * 720000.0 / s.bpm).roundToInt() + lag
        play(x, stem, pos, gain, rate, seconds, cutoff)
    }
    for (bar in 0..3) {
        val start = bar * 16
        if (track != s.call && !reply) {
            if (melodic) {
                note(start, .37f, ratio(roots[bar]), 1.02, 275)
                note(start + 8, .25f, ratio(roots[bar] + 12), .84, 640)
                note(start + 11, .17f, ratio(phrases[bar][1] + register), .52, 3700)
            } else {
                for (k in listOf(4, 12)) note(start + k, .63f, .96, .28, 11000)
                for (k in listOf(2, 7, 10, 15)) {
                    note(start + k, if (k == 7) .19f else .27f, 1.65, .073, 12800, 672)
                }
            }
            continue
        }
        for ((rank, k) in steps.withIndex()) {
            val tick = start + k + if (reply) 8 else 0
            val accent = s.hits[k]
            when {
                melodic -> {
                    val index = (rank * 2f / max(1, steps.lastIndex)).roundToInt()
                    val midi = phrases[bar][index] + register
                    val rate = ratio(midi)
                    note(tick, .46f * accent, rate, .91, 9400)
                    note(tick, .16f * accent, rate * .5, .63, 2200)
                    note(tick + 3, .072f * accent, rate, .52, 3900)
                    if (rank == 0) note(tick, .35f * accent, ratio(roots[bar]), .96, 245)
                }
                woody -> {
                    note(tick, .74f * accent)
                    val bass = if (rank == 0) roots[bar] else roots[bar] + 12
                    note(tick, .65f * accent, ratio(bass), .41, 385)
                }
                else -> note(tick, .76f * accent, seconds = .31, cutoff = 12500)
            }
        }
    }
    // Early reflections from this voice only. Wrap effect tails into the next pass.
    val dry = stem.copyOf()
    for (n in stem.indices) {
        stem[(n + 1397) % stem.size] += .080f * dry[n]
        stem[(n + 2361) % stem.size] += .045f * dry[n]
        stem[(n + 3731) % stem.size] += .025f * dry[n]
    }
}

internal fun play(sample: FloatArray, output: FloatArray, start: Int, gain: Float,
                 rate: Double, seconds: Double, cutoff: Int, release: Int = 1200) {
    val size = min((RATE * seconds).toInt(), ((sample.size - 1) / rate).toInt())
    val fade = min(size / 4, release).coerceAtLeast(1)
    val a = (1 - exp(-2 * PI * cutoff / RATE)).toFloat()
    var lo = 0f
    var filtered = 0f
    var pos = start % output.size
    for (i in 0 until size) {
        val t = i * rate
        val k = t.toInt()
        val y = sample[k] + (sample[k + 1] - sample[k]) * (t - k).toFloat()
        lo += a * (y - lo)
        filtered += a * (lo - filtered)
        output[pos] += gain * filtered * min(1f, (size - 1 - i).toFloat() / fade)
        if (++pos == output.size) pos = 0
    }
}

package com.bykite.soundorbit.music

import com.bykite.soundorbit.Score
import kotlin.math.*

// Root, close voicing, and three landmarks in the sung response. Durations are sixteenth notes.
private data class Bar(val root: Int, val keys: IntArray, val hook: IntArray) {
    // Moving at least a whole tone makes a deliberate bend audible above an overlapping tail.
    fun follow(note: Int, direction: Int): Int {
        if (direction == 0) return note
        for (step in 2..12) {
            val candidate = note + step * direction
            val pitchClass = candidate % 12
            if (pitchClass == root % 12 || pitchClass == (root + 7) % 12 ||
                keys.any { it % 12 == pitchClass }) return candidate
        }
        return note
    }
}

private val tide = arrayOf(
    Bar(38, intArrayOf(54, 61, 64), intArrayOf(74, 81, 78)), // Dmaj9
    Bar(35, intArrayOf(54, 57, 62), intArrayOf(74, 81, 76)), // Bm11
    Bar(31, intArrayOf(55, 59, 66), intArrayOf(71, 78, 74)), // Gmaj7
    Bar(33, intArrayOf(55, 61, 64), intArrayOf(73, 71, 74))  // A9 -> D
)
private val night = arrayOf(
    Bar(35, intArrayOf(50, 57, 61), intArrayOf(69, 71, 66)), // Bm9
    Bar(31, intArrayOf(50, 59, 66), intArrayOf(71, 69, 66)), // Gmaj7
    Bar(38, intArrayOf(54, 57, 64), intArrayOf(69, 76, 73)), // Dmaj9
    Bar(33, intArrayOf(52, 59, 62), intArrayOf(71, 69, 64))  // Asus4
)

internal fun arrangeSession(s: Score, track: Int, source: FloatArray, stem: FloatArray) {
    val peak = source.maxOf { abs(it) }
    if (peak < .0001f) return
    val calm = s.style == 2
    val bars = if (calm) night else tide
    val grid = 720000.0 / s.bpm
    fun frame(tick: Double) = (tick * grid).roundToInt()
    val hz = pitch(source)
    var attack = 0f
    var ring = 0f
    for (i in 0 until min(3840, source.size)) attack += source[i] * source[i]
    for (i in 5760 until min(9600, source.size)) ring += source[i] * source[i]
    val tuned = hz > 0f && ring > attack * .045f
    val octave = if (tuned) log2(hz / 587.33).roundToInt().coerceIn(-2, 1) else 0
    val taps = s.hits.indices.filter { s.hits[it] > 0 }
    val support = track != s.call && track != s.reply
    val accents = s.hits.max() * min(1f, peak * 1.1f)
    val level = min(1f, sqrt(3f / taps.size))
    val offset = if (track == s.reply) 8 else 0
    for ((bar, chord) in bars.withIndex()) {
        val first = bar * 16
        if (support) {
            // Backbeat on 2 and 4, or a single late brush on the half-time version.
            val beats = if (calm) intArrayOf(10) else if (bar == 3) intArrayOf(4) else intArrayOf(4, 12)
            for (beat in beats) {
                val note = chord.hook[if (beat > 8) 2 else 0] + 12 * (octave + s.tone)
                val rate = if (tuned) hzFor(note) / hz else if (beat == 4) .944 else 1.025
                val volume = if (tuned) .235f else if (calm) .32f else if (beat == 4) .54f else .44f
                play(source, stem, frame(first + beat + .045), volume * accents, rate, .46, if (calm) 4250 else 10500)
            }
            if (!tuned) {
                val hats = when {
                    calm -> intArrayOf(5, 14)
                    bar == 3 -> intArrayOf(2, 7, 10)
                    else -> intArrayOf(2, 7, 10, 15)
                }
                for (k in hats) {
                    val weight = if (calm) .11f else if (k % 2 == 0) .205f else .115f
                    play(source, stem, frame(first + k + .115), weight * accents, 1.82, .058, 14000)
                }
            }
            if (bar == 3) swell(source, stem, frame(64.0), accents * if (calm) .14f else .19f)
        } else {
            for ((rank, k) in taps.withIndex()) {
                val tick = first + offset + k
                val volume = s.hits[k] * level
                val anchor = (2f * rank / max(1, taps.lastIndex)).roundToInt()
                val bend = if (track == s.reply) s.contour(k) else 0
                val midi = chord.follow(chord.hook[anchor] + 12 * s.tone, bend)
                val pos = frame(tick.toDouble())
                val space = (taps.getOrNull(rank + 1) ?: (8 + taps.first())) - k
                if (tuned) {
                    val ratio = hzFor(midi + 12 * octave) / hz
                    val hold = min(1.12, grid * space / RATE + .18)
                    play(source, stem, pos, .39f * volume, ratio, hold, 9600, 7200)
                    play(source, stem, pos, .12f * volume, ratio * .5, hold * .85, 2400, 5400)
                } else {
                    play(source, stem, pos, .77f * volume, 2.0.pow(bend / 12.0), .32, 14500)
                }
                // The short dry attack always leads. A quiet pitched shadow also works with unvoiced samples.
                val note = if (track == s.call) chord.keys[anchor] else midi
                val echo = if (tuned) .078f else if (track == s.call) .064f else .091f
                key(stem, pos + 685, note, echo * volume * peak, frame(min(5, space + 1).toDouble()), false)
                if (tuned && (rank == taps.lastIndex || bar == 2)) {
                    key(stem, pos + 1702, note + 12, volume * peak * .042f, frame(5.0), false)
                }
            }
        }
    }
    space(stem, calm, grid, support, tuned)
    if (!support) return

    // The spare voice owns the harmony section. Muting it leaves the two original phrases alone.
    for ((bar, chord) in bars.withIndex()) {
        val first = bar * 16
        val down = first + taps.first()
        fun piano(tick: Double, beats: Double, weight: Float) {
            for ((i, note) in chord.keys.withIndex()) {
                key(stem, frame(tick) + i * 446, note, accents * weight, frame(beats), false)
            }
        }
        fun pulse(tick: Int, pitch: Int, length: Double, velocity: Float) {
            val at = frame(tick.toDouble())
            val v = accents * velocity
            bass(stem, at, pitch, v, frame(length), calm)
        }
        for ((i, note) in chord.keys.withIndex()) {
            val volume = if (calm) .123f else if (bar == 2) .093f else .076f
            key(stem, frame(first + .31 * i), note, volume * accents, frame(if (bar == 3) 15.7 else 18.0), true)
        }
        if (calm) {
            if (bar == 2) piano(first + 6.0, 6.0, .052f)
            pulse(down, chord.root, 7.4, .84f)
            if (bar % 2 == 0) pulse(first + 11, chord.root + 7, 3.6, .41f)
        } else {
            piano(first + .28, 6.0, .094f)
            if (bar != 3) piano(first + 9.1, 4.4, .070f)
            pulse(down, chord.root, 4.8, 1f)
            if (bar != 3 && down < first + 5) pulse(first + 6, chord.root + 12, 1.8, .57f)
            pulse(first + 8, chord.root, if (bar == 3) 3.0 else 4.9, .79f)
            if (bar == 1 || bar == 3) pulse(first + 14, bars[(bar + 1) % 4].root + 7, 1.8, .45f)
        }
    }
}

private fun hzFor(note: Int) = 440.0 * 2.0.pow((note - 69) / 12.0)
private val table = FloatArray(8192) { sin(it * 2 * PI / 8192).toFloat() }
private fun wave(phase: Int) = table[phase ushr 19]
private fun delta(hz: Double) = (hz * 4294967296.0 / RATE).roundToInt()

// Two slightly detuned tines with a faster-decaying bright partial.
private fun key(out: FloatArray, pos: Int, midi: Int, gain: Float, length: Int, pad: Boolean) {
    val step = delta(hzFor(midi))
    val detune = (step * if (pad) 1.0041 else 1.0018).roundToInt()
    val attack = if (pad) length / 4 else 422
    val release = min(length / 3, if (pad) 46000 else 5400)
    val rate = if (pad) .999997f else .999939f
    var envelope = gain
    var tine = if (pad) .41f else .37f
    var a = 0
    var b = 0
    var j = pos % out.size
    for (i in 0 until length) {
        val ramp = min(1f, i.toFloat() / attack) * min(1f, (length - 1 - i).toFloat() / release)
        val tone = .67f * wave(a) + .33f * wave(b) + tine * (wave(a * 2) + .64f * wave(b * 3) + .33f * wave(a * 5))
        out[j] += envelope * ramp * tone
        a += step
        b += detune
        envelope *= rate
        tine *= if (pad) .999996f else .99987f
        if (++j == out.size) j = 0
    }
}

private fun swell(x: FloatArray, out: FloatArray, end: Int, gain: Float) {
    val n = min(x.size, RATE / 3)
    for (i in 0 until n) {
        val ramp = min(1f, i / 1550f) * (1f - i.toFloat() / n)
        out[end - 1 - i] += x[i] * gain * ramp
    }
}

// A short descending membrane leaves room for the slowly rising bass fundamental.
private fun bass(out: FloatArray, pos: Int, midi: Int, gain: Float, length: Int, pad: Boolean) {
    val step = delta(hzFor(midi))
    val base = delta(49.0)
    var bend = delta(if (pad) 72.0 else 129.0).toFloat()
    var thud = if (pad) .18f else .36f
    var body = .248f
    var a = 0
    var b = 0
    var j = pos % out.size
    val release = min(length / 3, 4200)
    for (i in 0 until length) {
        val pluck = wave(a) + .31f * wave(a * 2) + .16f * wave(a * 3)
        val tone = body * min(1f, i / 2650f) * pluck + thud * min(1f, i / 72f) * wave(b)
        out[j] += gain * tone * min(1f, (length - 1 - i).toFloat() / release)
        a += step
        b += base + bend.toInt()
        bend *= .9985f
        thud *= .99967f
        body *= if (pad) .999976f else .999957f
        if (++j == out.size) j = 0
    }
}

// Circular, darkening reflections. Reading the dry signal avoids feeding the wrap back into itself.
private fun space(out: FloatArray, calm: Boolean, grid: Double, support: Boolean, tuned: Boolean) {
    val dry = out.copyOf()
    val wet = if (support) .56f else if (calm) 1.25f else .84f
    fun reflect(delay: Int, level: Float, smoothing: Float) {
        var j = delay % out.size
        var low = 0f
        for (i in dry.size - 100 until dry.size) low += smoothing * (dry[i] - low)
        for (v in dry) {
            low += smoothing * (v - low)
            out[j] += low * level * wet
            if (++j == out.size) j = 0
        }
    }
    reflect(1271, .087f, .48f)
    reflect((grid * 3).roundToInt(), .098f, .24f)
    if (calm) reflect((grid * 5).roundToInt(), .088f, .15f)
    if (!tuned && !calm) return

    // A four-line orthogonal feedback network, primed from the preceding pass for a continuous tail.
    val a = FloatArray(1361)
    val b = FloatArray(1583)
    val c = FloatArray(1787)
    val d = FloatArray(2017)
    val feedback = if (calm) .404f else .352f
    var ia = 0
    var ib = 0
    var ic = 0
    var id = 0
    val send = wet * if (tuned) .095f else .036f
    for (i in -RATE * 2 until dry.size) {
        val x = dry[if (i < 0) i + dry.size else i] * send
        val u = a[ia] + b[ib]
        val v = a[ia] - b[ib]
        val w = c[ic] + d[id]
        val z = c[ic] - d[id]
        if (i >= 0) out[i] += v - z
        a[ia] = x + (u + w) * feedback
        b[ib] = x + (v + z) * feedback
        c[ic] = x + (u - w) * feedback
        d[id] = x + (v - z) * feedback
        if (++ia == a.size) ia = 0
        if (++ib == b.size) ib = 0
        if (++ic == c.size) ic = 0
        if (++id == d.size) id = 0
    }
}

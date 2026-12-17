package com.bykite.soundorbit.music

import com.bykite.soundorbit.Take
import com.bykite.soundorbit.hitCell
import kotlin.math.*
import kotlin.random.Random

internal const val RATE = 48_000
private const val HOP = 240

// Each instrument is one dry, reusable strike. Timbre and pitch are independent of the score.
internal fun strike(i: Int): FloatArray {
    val rng = Random(0x1930 + i)
    var last = 0.0
    var low = 0.0
    val sound = FloatArray(intArrayOf(21600, 19200, 81600)[i]) { n ->
        val t = n.toDouble() / RATE
        val w = t * 2 * PI
        val noise = rng.nextDouble() * 2 - 1
        low += .32 * (noise - low)
        val air = noise - last
        last = noise
        val y = when (i) {
            0 -> {
                val bend = 1.65 * (1 - exp(-t * 115))
                .76 * sin(146.83 * w + bend) * exp(-t * 17) +
                    .35 * sin(339.7 * w + bend) * exp(-t * 32) +
                    .19 * sin(853.2 * w) * exp(-t * 74) +
                    .75 * low * exp(-t * 214)
            }
            1 -> {
                val burst = when (n) {
                    in 0..429 -> t
                    in 430..936 -> t - .00895
                    in 937..1391 -> t - .0195
                    else -> t - .02898
                }
                (.69 * low + .24 * air + .16 * sin(w * 928)) *
                    (.84 * exp(-burst * 197) + .72 * exp(-t * 16))
            }
            else -> .64 * sin(587.33 * w) * exp(-t * 3.15) +
                .16 * sin(589.42 * w) * exp(-t * 3.8) +
                .20 * sin(1597.4 * w) * exp(-t * 6.6) +
                .12 * sin(2802.7 * w) * exp(-t * 14) +
                (.18 * sin(4633 * w) + .30 * air) * exp(-t * 134)
        }
        (y * min(1.0, n / 35.0)).toFloat()
    }
    normalize(sound)
    return sound
}

private fun normalize(x: FloatArray) {
    val peak = x.maxOf { abs(it) }
    if (peak == 0f) return
    val tail = min(1200, x.size / 4).coerceAtLeast(1)
    val gain = .91f / peak
    for (n in x.indices) x[n] *= gain * min(1f, (x.lastIndex - n).toFloat() / tail)
}

// YIN on a 12 kHz mono window. A low-confidence period never forces a clap onto a scale.
internal fun pitch(x: FloatArray): Float {
    val start = min(720, x.size / 8)
    val len = min(960, (x.size - start) / 4)
    if (len < 320) return 0f
    val y = FloatArray(len) {
        val j = start + it * 4
        (x[j] + x[j + 1] + x[j + 2] + x[j + 3]) * .25f
    }
    val diff = DoubleArray(152)
    var sum = 0.0
    for (lag in 1..diff.lastIndex) {
        var d = 0.0
        for (i in 0 until len - diff.size) {
            val v = y[i] - y[i + lag]
            d += v * v
        }
        sum += d
        diff[lag] = if (sum < 1e-8) 1.0 else d * lag / sum
        val k = lag - 1
        if (k >= 7 && diff[k] < .16 && diff[k] < diff[k - 1] && diff[k] <= diff[lag]) {
            // Isolate the fundamental before refining a cup's period. Its partials need not be harmonic.
            val width = max(1, k / 3)
            var acc = 0f
            for (j in 0 until width) acc += y[j]
            for (j in 0 until len - width) {
                val next = acc + y[j + width] - y[j]
                y[j] = acc / width
                acc = next
            }
            for (p in k - 1..k + 1) {
                var residual = 0.0
                for (j in 0 until len - width - k - 1) {
                    val e = y[j] - y[j + p]
                    residual += e * e
                }
                diff[p] = residual
            }
            val curve = diff[k - 1] - 2 * diff[k] + diff[lag]
            val offset = if (curve > 1e-8) (.5 * (diff[k - 1] - diff[lag]) / curve).coerceIn(-1.0, 1.0) else 0.0
            return (12000.0 / (k + offset)).toFloat()
        }
    }
    return 0f
}

internal fun detect(raw: FloatArray, bpm: Int): Take {
    val empty = Take(FloatArray(0), List(8) { 0f }, 0f)
    val count = raw.size / HOP
    if (count < 4) return empty
    val energy = FloatArray(count)
    val edge = FloatArray(count)
    val signal = FloatArray(raw.size)
    var prev = raw[0]
    var high = 0f
    var body = 0f
    for (n in raw.indices) {
        val value = raw[n]
        if (!value.isFinite()) return empty
        val change = value - prev
        prev = value
        // A gentle DC blocker for playback, a steeper one for measuring knocks above fan rumble.
        val first = .992f * (high + change)
        body = .982f * (body + first - high)
        high = first
        signal[n] = high
        if (n < count * HOP) {
            energy[n / HOP] += body * body / HOP
            edge[n / HOP] += change * change / HOP
        }
    }
    fun gate(x: FloatArray, factor: Float): Float {
        val sorted = x.sortedArray()
        // Initial zero-filled mic packets are not representative of room noise.
        return maxOf(sorted[count / 4] * factor, sorted.last() * .0004f, 6e-9f)
    }
    // A 20 ms envelope averages out the 5 ms energy swings of room hum.
    val envelope = FloatArray(count) { f ->
        var total = 0f
        for (j in f until min(f + 4, count)) total += energy[j]
        total / min(4, count - f)
    }
    val floor = gate(envelope, 3.2f)
    val edgeFloor = gate(edge, 2.6f)
    if (energy.max() < 6e-9f && edge.max() < 6e-9f) return empty
    fun rises(x: FloatArray, f: Int, gate: Float): Boolean {
        if (x[f] < gate || x[f + 1] < gate) return false
        var before = 0f
        for (j in max(0, f - 4) until f) before += x[j] * .25f
        // An isolated cut click after a fading note has no rising first frame.
        return x[f] > before * 1.45f && x[f] + x[f + 1] >= before * 4.5f
    }
    val onsets = mutableListOf<Int>()
    var last = -15
    for (f in 0 until count - 1) {
        if (f - last < 15) continue
        val knock = envelope[f] >= floor && energy[f] >= floor * .6f &&
            (f < 4 || envelope[f] > envelope[f - 4] * 1.85f)
        if (!knock && !rises(edge, f, edgeFloor)) continue
        last = f
        onsets += f
    }
    val sustained = onsets.isEmpty()
    if (sustained) {
        // Constant notes can fill the whole recording and have no isolated attack.
        val gate = envelope.max() * .12f
        val first = envelope.indexOfFirst { it >= gate }.coerceAtLeast(0)
        val start = first * HOP
        if (pitch(signal.copyOfRange(start, min(start + RATE / 6, signal.size))) == 0f) return empty
        onsets += first
    }

    // A long recording supplies the rhythm, but a single isolated hit becomes the playable sample.
    val hits = MutableList(8) { 0f }
    var strongest = 0f
    var chosen = 0
    val weight = if (onsets.all { edge[it] + edge[it + 1] > 4 * edgeFloor }) edge else energy
    for ((i, f) in onsets.withIndex()) {
        val tick = hitCell((f - onsets.first()) * 5L, bpm)
        if (tick < 0) break
        var power = 0f
        for (j in f until min(count, f + 6)) power += weight[j]
        hits[tick] = max(hits[tick], sqrt(power))
        if (power > strongest) {
            strongest = power
            chosen = i
        }
    }
    if (strongest == 0f) return empty
    val hit = onsets[chosen]
    val start = max(0, hit * HOP - 96)
    val limit = onsets.getOrNull(chosen + 1)?.let { it - 3 } ?: count
    // End after sustained quiet instead of retaining unrelated clicks later in the recording.
    val release = if (sustained) envelope.max() * .04f else floor * .55f
    var stop = hit + 4
    for (j in hit + 4 until limit) {
        if (envelope[j] >= release) stop = j + 1
        if (j - stop >= 8) break
    }
    var sample = signal.copyOfRange(start, min(limit, stop + 5) * HOP)
    var hz = pitch(sample)
    if (hz == 0f && sample.size > RATE / 3) {
        // A hummed note may need a short breath before its first stable period.
        val steady = sample.copyOfRange(RATE / 16, sample.size)
        val note = pitch(steady)
        if (note > 0f) {
            hz = note
            sample = steady
        }
    }
    for (n in 0 until min(24, sample.size)) sample[n] *= n / 24f
    normalize(sample)
    return Take(sample, hits.map { it / sqrt(strongest) }, hz)
}

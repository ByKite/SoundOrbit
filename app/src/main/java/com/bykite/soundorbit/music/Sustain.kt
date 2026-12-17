package com.bykite.soundorbit.music

import kotlin.math.*

// WSOLA at 48 kHz. Copy the attack intact. Each subsequent 20 ms of output advances
// the source by about 13.3 ms. Search a little over one period for a coherent splice.
internal fun sustain(source: FloatArray, hz: Float): FloatArray {
    if (hz !in 80f..1650f || source.size < 9600) return source
    val hop = 960
    val seek = (RATE * .62 / hz).roundToInt()
    val out = FloatArray(source.size * 3 / 2)
    val start = 3 * hop
    source.copyInto(out, 0, 0, start + hop)
    val inputSpan = source.size - start - 2 * hop
    val outputSpan = out.size - start - 2 * hop
    var dest = start
    while (dest + hop < out.size) {
        val ideal = start + ((dest - start).toLong() * inputSpan / outputSpan).toInt()
        val end = min(source.size - 2 * hop, ideal + seek)
        val begin = min(end, ideal - seek)
        var best = begin
        var quality = Double.NEGATIVE_INFINITY
        fun compare(pos: Int) {
            var dot = 0.0
            var norm = 1e-10
            for (j in 0 until hop step 6) {
                val x = source[pos+j].toDouble()
                dot += x * out[dest+j]
                norm += x * x
            }
            val similarity = dot / sqrt(norm)
            if (similarity > quality) {
                best = pos
                quality = similarity
            }
        }
        for (pos in begin..end step 4) compare(pos)
        for (pos in max(begin, best - 3)..min(end, best + 3)) compare(pos)
        for (j in 0 until hop) {
            val t = j.toFloat()/hop
            val k = dest+j
            out[k] += (source[best+j] - out[k]) * (t*t*(3f-2f*t))
        }
        source.copyInto(out, dest + hop, best + hop, best + min(2*hop, out.size - dest))
        dest += hop
    }
    for (j in 0 until 480) out[out.lastIndex - j] *= j/480f
    return out
}

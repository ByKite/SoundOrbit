package com.bykite.soundorbit

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.roundToInt

data class Point(val x: Float, val y: Float, val z: Float) {
    fun valid() = x in -1f..1f && y in -1f..1f && z in -1f..1f
    fun mix(b: Point, t: Float) = Point(x + (b.x-x)*t, y + (b.y-y)*t, z + (b.z-z)*t)
}

data class Score(
    val call: Int = 0,
    val reply: Int = 2,
    val hits: List<Float> = listOf(1f,0f,0f,.55f,0f,0f,.8f,0f),
    val gains: List<Float> = List(3) { 1f },
    val muted: List<Boolean> = List(3) { false },
    val solo: Int = -1,
    val bpm: Int = 100,
    val path: List<Point> = emptyList(),
    val positions: List<Point> = listOf(Point(-.60f,-.18f,0f), Point(0f,.42f,-.16f), Point(.60f,-.08f,.10f)),
    val tone: Int = 0,
    val style: Int = 1,
    val sustain: Boolean = false
) {
    val frames: Int get() = (48000.0 * 60 * 16 / bpm).roundToInt()

    fun valid() = call in 0..2 && reply in 0..2 && call != reply &&
        bpm in 80..125 && tone in -1..1 && solo in -1..2 && style in 0..2 &&
        hits.size == 8 && hits.all { it in 0f..1f } &&
        gains.size == 3 && gains.all { it in 0f..1.25f } && muted.size == 3 &&
        positions.size == 3 && positions.all(Point::valid) &&
        (path.isEmpty() || path.size in 2..64 && path.all(Point::valid))

    fun route(fraction: Float): Point {
        val t = fraction.coerceIn(0f,1f)
        if (t == 0f) return positions[call]
        if (t == 1f) return positions[reply]
        if (path.size >= 2) {
            val x = t * path.lastIndex
            val i = x.toInt().coerceAtMost(path.lastIndex - 1)
            return path[i].mix(path[i+1], x-i)
        }
        val p = positions[call].mix(positions[reply], t)
        val arc = sin(PI*t).toFloat()
        return Point(p.x, (p.y - .19f*arc).coerceAtLeast(-1f), (p.z+.22f*arc).coerceAtMost(1f))
    }

    // Read the return trip at the centre of each sixteenth. Subtract the straight
    // chord so simply moving either star does not transpose an existing drawing.
    fun contour(step: Int): Int {
        if (path.isEmpty() || style == 0) return 0
        val t = 1f - (step + .5f) / 8f
        val bend = route(t).y - positions[call].mix(positions[reply],t).y
        return when {
            bend > .12f -> 1
            bend < -.12f -> -1
            else -> 0
        }
    }

    // Keep the silent half at the home position, so a new attack starts at the star.
    fun at(i: Int, phase: Float): Point {
        val q = phase.coerceIn(0f, 1f)
        return when {
            i == call && q < .5f -> route(q*2)
            i == reply && q >= .5f -> route(2-2*q)
            else -> positions[i]
        }
    }
}
// A strike in the last half-cell belongs to this phrase until the next downbeat.
internal fun hitCell(elapsedMs: Long, bpm: Int): Int {
    val scaled = elapsedMs * bpm
    return if (scaled in 0L until 120000L) minOf(7, ((scaled + 7500) / 15000).toInt()) else -1
}

data class Take(val sample: FloatArray, val hits: List<Float>, val hz: Float)
data class Loop(
    val pcm: List<FloatArray>, val score: Score, val bands: List<FloatArray>,
    private val sources: List<FloatArray> = emptyList()
) {
    internal fun reusable(i: Int, next: Score, samples: List<FloatArray>): Boolean {
        val a = score
        if (sources.getOrNull(i) !== samples[i] || a.bpm != next.bpm || a.tone != next.tone ||
            a.style != next.style || a.sustain != next.sustain || a.hits != next.hits || a.gains[i] != next.gains[i]) return false
        if ((a.call == i) != (next.call == i) || (a.reply == i) != (next.reply == i)) return false
        fun silent(s: Score) = s.muted[i] || s.solo >= 0 && s.solo != i
        if (silent(a) != silent(next)) return false
        return i != a.reply || a.hits.indices.none { a.hits[it] > 0 && a.contour(it) != next.contour(it) }
    }

    // Reuse stems when a spatial edit leaves all sounding pitches untouched.
    fun reroute(next: Score, samples: List<FloatArray>): Loop? {
        if (sources != samples || score.copy(path=next.path,positions=next.positions) != next) return null
        if (next == score) return this
        if (score.hits.indices.any { score.hits[it] > 0 && score.contour(it) != next.contour(it) }) return null
        return copy(score=next)
    }
}

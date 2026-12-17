package com.bykite.soundorbit

import kotlin.math.sqrt
import kotlin.math.roundToInt

// One long/short interval from an imprecise tap should not set the tempo.
internal fun tempo(times: List<Long>): Int? {
    if (times.size != 4) return null
    val gaps = times.zipWithNext { a, b -> b - a }.sorted()
    if (gaps.any { it !in 200L..1200L } || gaps[1] !in 460L..780L) return null
    return (60000.0/gaps[1]).roundToInt().coerceIn(80,125)
}

fun <T> List<T>.changing(i: Int, v: T) = toMutableList().also { it[i] = v }.toList()

private fun distance(a: Point, b: Point): Float {
    val x = a.x-b.x
    val y = a.y-b.y
    val z = a.z-b.z
    return sqrt(x*x + y*y + z*z)
}

// Preserve the shape as offsets from the line between the two stars.
private fun Score.retarget(next: Score): Score {
    if (path.isEmpty()) return next
    val points = path.mapIndexed { k, p ->
        val t = k.toFloat()/path.lastIndex
        val old = positions[call].mix(positions[reply],t)
        val new = next.positions[next.call].mix(next.positions[next.reply],t)
        Point((p.x-old.x+new.x).coerceIn(-1f,1f),(p.y-old.y+new.y).coerceIn(-1f,1f),
            (p.z-old.z+new.z).coerceIn(-1f,1f))
    }
    return next.copy(path=points.changing(0,next.positions[next.call]).changing(points.lastIndex,next.positions[next.reply]))
}

fun Score.connecting(from: Int, to: Int, stroke: List<Point>): Score {
    if (from !in 0..2 || to !in 0..2 || from == to) return this
    val pair = copy(call = from, reply = to, path = emptyList())
    if (stroke.size < 2 || !stroke.all(Point::valid)) return retarget(pair)
    val points = listOf(positions[from]) + stroke + positions[to]
    val lengths = FloatArray(points.size)
    for (i in 1..points.lastIndex) lengths[i] = lengths[i-1] + distance(points[i-1],points[i])
    if (lengths.last() < .01f) return pair
    var i = 1
    val sample = List(33) { k ->
        val d = lengths.last() * k / 32
        while (i < points.lastIndex && lengths[i] < d) i++
        val segment = lengths[i] - lengths[i-1]
        if (segment == 0f) points[i] else points[i-1].mix(points[i], ((d-lengths[i-1])/segment).coerceIn(0f,1f))
    }
    return pair.copy(path = sample.changing(0,positions[from]).changing(32,positions[to]))
}

fun Score.moving(index: Int, point: Point): Score {
    if (index !in 0..2 || !point.valid()) return this
    val next = Point(point.x.coerceIn(-.78f,.78f), point.y.coerceIn(-.62f,.70f), point.z.coerceIn(-.72f,.72f))
    if (positions.indices.any { it != index && distance(positions[it],next) < .38f }) return this
    val moved = copy(positions = positions.changing(index,next))
    return if (index==call || index==reply) retarget(moved) else moved
}

fun Score.tapped(timesMs: List<Long>): Score {
    if (timesMs.isEmpty()) return this
    val steps = MutableList(8) { 0f }
    for (time in timesMs) {
        val tick = hitCell(time - timesMs.first(), bpm)
        if (tick in steps.indices) steps[tick] = if (tick == 0) 1f else if (tick % 2 == 0) .83f else .62f
    }
    return copy(hits = steps)
}

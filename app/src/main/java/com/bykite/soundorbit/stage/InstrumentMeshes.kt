package com.bykite.soundorbit.stage

import com.bykite.soundorbit.Loop
import com.bykite.soundorbit.Point
import com.bykite.soundorbit.Score
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

internal const val WIDTH = .46f
internal const val HEIGHT = .33f
internal const val DEPTH = .25f
internal fun Point.world() = Vector3(x * WIDTH, y * HEIGHT + .045f, z * DEPTH)
private const val TAU = 6.2831853f

// Each surface shares vertices with its neighbours. All surfaces of one finish form one draw.
private class Surface {
    private val vertices = ArrayList<Vector3>()
    private val normals = ArrayList<Vector3>()
    private val uv = ArrayList<Vector2>()
    private val faces = ArrayList<Int>()

    fun grid(columns: Int, rows: Int, point: (Float, Float) -> Vector3) {
        val base = vertices.size
        val stride = columns + 1
        for (y in 0..rows) for (x in 0..columns) {
            val u = x.toFloat() / columns
            val v = y.toFloat() / rows
            vertices.add(point(u, v))
            uv.add(Vector2(u, v))
        }
        for (y in 0..rows) for (x in 0..columns) {
            val i = base + y * stride + x
            val a = vertices[if (x < columns) i + 1 else i] - vertices[if (x > 0) i - 1 else i]
            val b = vertices[if (y < rows) i + stride else i] - vertices[if (y > 0) i - stride else i]
            val n = Vector3.cross(a, b)
            normals.add(if (n.length() > 1e-13f) n * (1f / n.length()) else Vector3(0f, 0f, 1f))
            if (x < columns && y < rows) {
                faces.add(i); faces.add(i + 1); faces.add(i + stride)
                faces.add(i + stride); faces.add(i + 1); faces.add(i + stride + 1)
            }
        }
    }

    fun wire(steps: Int, radius: Float, sides: Int = 5, curve: (Float) -> Vector3) {
        var last = Vector3(0f, 0f, 1f)
        val centers = List(steps + 1) { curve(it.toFloat() / steps) }
        val rings = centers.indices.map { i ->
            val tangent = centers[min(i + 1, steps)] - centers[max(i - 1, 0)]
            val forward = if (tangent.length() > 1e-8f) tangent.normalize() else Vector3(1f, 0f, 0f)
            val axis = if (abs(Vector3.dot(last, forward)) > .98f) {
                if (abs(forward.y) < .9f) Vector3(0f, 1f, 0f) else Vector3(1f, 0f, 0f)
            } else last
            val side = Vector3.cross(forward, axis).normalize()
            last = Vector3.cross(side, forward)
            last to side
        }
        grid(sides, steps) { u, v ->
            val i = (v * steps).roundToInt()
            centers[i] + rings[i].first * (radius * cos(TAU * u)) + rings[i].second * (radius * sin(TAU * u))
        }
    }

    // Keep cut edges sharp. Smooth normals would turn a small faceted gem into a ball.
    fun facet(a: Vector3, b: Vector3, c: Vector3) {
        val n = Vector3.cross(b - a, c - a).normalize()
        val start = vertices.size
        vertices.add(a); vertices.add(b); vertices.add(c)
        uv.add(Vector2(0f, 0f)); uv.add(Vector2(1f, 0f)); uv.add(Vector2(0f, 1f))
        repeat(3) { faces.add(start + it); normals.add(n) }
    }

    fun model(): MeshModel {
        check(vertices.size in 3..65535 && faces.size % 3 == 0 && normals.size == vertices.size)
        return MeshModel(positions = vertices, triangleIndices = faces, normals = normals, uv0 = uv)
    }
}

private fun polar(angle: Float, r: Float, z: Float) = Vector3(r * cos(angle), r * sin(angle), z)

// The same two staggered cuts sit under all three instruments, each with a different glaze.
internal fun brilliant(): MeshModel = Surface().apply {
    val tip = Vector3(0f, 0f, .028f)
    val back = Vector3(0f, 0f, -.032f)
    fun crown(i: Int) = polar(TAU * (i + .5f) / 9, .017f, .021f)
    fun girdle(i: Int) = polar(TAU * i / 9, .031f, .002f)
    for (i in 0..8) {
        facet(tip, crown(i), crown(i + 1))
        facet(crown(i), girdle(i + 1), crown(i + 1))
        facet(girdle(i), girdle(i + 1), crown(i))
        facet(back, girdle(i + 1), girdle(i))
    }
}.model()

// Three independent axes leave open air between the machined bands.
private fun gimbal(axis: Int, angle: Float, dr: Float, dz: Float): Vector3 {
    val pitch = when (axis) { 0 -> .72f; 1 -> -.99f; else -> .51f }
    val roll = when (axis) { 0 -> .52f; 1 -> -.68f; else -> 1.38f }
    val r = .082f - axis * .017f + dr
    val x = r * cos(angle)
    val y = r * sin(angle) * cos(pitch) - dz * sin(pitch)
    val z = r * sin(angle) * sin(pitch) + dz * cos(pitch)
    return Vector3(x * cos(roll) - y * sin(roll), x * sin(roll) + y * cos(roll), z)
}

internal fun brass(): MeshModel = Surface().apply {
    for (axis in 0..2) {
        grid(72, 12) { u, v ->
            gimbal(axis, TAU * u, .0054f * cos(TAU * v), .0105f * sin(TAU * v))
        }
    }
}.model()

internal fun engraving(): MeshModel = Surface().apply {
    for (axis in 0..2) {
        wire(72, .00135f) { t -> gimbal(axis, TAU * t, .0053f, 0f) }
        for (j in 0..23) {
            val width = if (j % 3 == 0) .008f else .005f
            wire(2, .00093f, 4) { t ->
                val offset = (2 * t - 1) * width
                gimbal(axis, TAU * j / 24, .0054f * sqrt(1 - (offset / .0105f).pow(2)), offset)
            }
        }
    }
}.model()

internal fun goldLip(): MeshModel = Surface().apply {
    for (axis in 0..2) {
        wire(72, .00118f) { t -> gimbal(axis, TAU * t, .0006f, .0105f) }
    }
}.model()

// Curled shells with a sloping, convex face. The glazes follow the same edge as the porcelain.
private fun petal(index: Int, u: Float, t: Float): Vector3 {
    val a = TAU * index / 7 + .85f * t
    val arch = sin(t * PI).toFloat()
    val width = .012f + .988f * arch * (1.55f - .55f * arch)
    val side = .022f * width * cos(u * TAU)
    val radius = .020f + .065f * t
    val z = .019f - .037f * arch + .62f * side +
        width * (.0051f * sin(u * TAU) - .0021f * cos(u * TAU * 2))
    return polar(a + side / radius, radius, z)
}

internal fun porcelain(): MeshModel = Surface().apply {
    for (index in 0..6) grid(16, 22) { u, t -> petal(index, u + .03125f, t) }
}.model()

internal fun blushLip(): MeshModel = Surface().apply {
    for (index in 0..6) wire(28, .00155f) { t -> petal(index, .035f, t) }
    wire(60, .0026f, 7) { t -> polar(TAU * t, .028f, .021f) }
}.model()

// The cover is glass. The inner contours are opaque so they read against a bright room.
internal fun glassRim(): MeshModel = Surface().apply {
    wire(100, .00165f) { t -> polar(t * TAU, .086f, 0f) }
    for (i in 0..2) {
        val r = when (i) { 0 -> .079f; 1 -> .074f; else -> .083f }
        val z = sqrt(.086f * .086f - r * r)
        wire(32, if (i == 0) .0024f else .00105f) { t ->
            val a = when (i) {
                0 -> 2.04f + .61f * t
                1 -> 2.27f + .26f * t
                else -> 4.3f + 1.22f * t
            }
            polar(a, r, z)
        }
    }
}.model()

internal fun resonator(): MeshModel = Surface().apply {
    for (j in 0..2) grid(84, 8) { t, v ->
        val a = TAU * t
        val ripples = 3 * a + j * 1.04f
        polar(a, .066f - j * .0135f + .006f * sin(ripples) + .0036f * cos(TAU * v),
            .026f * cos(ripples) + .0065f * sin(TAU * v))
    }
}.model()

internal fun waveCore(): MeshModel = Surface().apply {
    for (j in -3..3) {
        wire(56, if (j == 0) .00185f else .00094f) { t ->
            val w = sin(t * PI).toFloat()
            val a = t * TAU * 1.45f + j * .42f
            Vector3(.159f * (t - .5f), .016f * sin(a) * w + .024f * (t - .5f),
                .044f * w + .008f * cos(a) * w)
        }
    }
}.model()

internal fun orbit(i: Int, t: Float, scale: Float = 1f): Vector3 {
    val r = when (i) { 0 -> .175f; 1 -> .166f; else -> .187f } * scale
    val roll = when (i) { 0 -> .18f; 1 -> .25f; else -> .36f }
    // Tip the upper and left tracks toward the viewer so the body cannot intercept a rear bead.
    val tilt = when (i) { 0 -> .67f; 1 -> .58f; else -> .60f }
    val a = TAU * (t + if (i == 1) .0625f else 0f)
    val x = r * cos(a)
    val y = -tilt * r * sin(a)
    val z = sqrt(1f - tilt * tilt) * r * sin(a)
    return Vector3(x * cos(roll) - y * sin(roll), x * sin(roll) + y * cos(roll), if (i == 2) z else -z)
}

internal fun dial(i: Int): MeshModel = Surface().apply {
    wire(112, .00315f, 8) { orbit(i, it) }
}.model()

internal fun inlay(i: Int): MeshModel = Surface().apply {
    val lift = Vector3(0f, 0f, .003f)
    wire(112, .00148f) { orbit(i, it) + lift }
    for (step in 0 until 16) {
        val mark = if (step % 2 == 0) .058f else .026f
        wire(1, .0014f, 4) { orbit(i, step / 16f, 1f + (it - .5f) * 2f * mark) + lift }
    }
}.model()

// Fold the four bars onto the dial. Reply runs backwards, just like its moving playhead.
// A single mesh carries all 96 readings. It changes with the stem, never on an animation tick.
internal fun spectrumDial(i: Int, loop: Loop?): MeshModel = Surface().apply {
    val n = 96
    val peaks = FloatArray(n)
    val treble = FloatArray(n)
    val values = loop?.bands?.get(i)
    if (loop != null && values != null) {
        val score = loop.score
        for (sample in values.indices step 3) {
            val t = (sample / 3) * (4 * 480f) / score.frames % 1f
            val arc = when (i) {
                score.call -> if (t < .5f) 2 * t else continue
                score.reply -> if (t >= .5f) 2 - 2 * t else continue
                else -> t
            }
            val bin = (arc * n).roundToInt() % n
            peaks[bin] = max(peaks[bin], max(values[sample], values[sample + 1]))
            treble[bin] = max(treble[bin], values[sample + 2])
        }
    }
    for (j in 0 until n) {
        val t = j.toFloat() / n
        val p = max(peaks[j], treble[j])
        val end = 1.092f + .128f * p
        wire(1, .00102f, 4) { orbit(i, t, 1.067f + it * (end - 1.067f)) }
        if (j % 4 == 0 && p > .14f) {
            val c = orbit(i, t, end + .036f + .068f * treble[j])
            val width = .0013f + .0017f * p
            val h = Vector3(width, 0f, 0f)
            val v = Vector3(0f, width, 0f)
            facet(c - h, c + h, c + v * 2.5f)
            facet(c + h, c - h, c - v * 2.5f)
            facet(c - v, c + h * 1.8f, c + v)
            facet(c + v, c - h * 1.8f, c - v)
        }
    }
}.model()

// One twin wavefront for all three instruments. Opacity and radius are sampled in audio frames.
internal fun echoWave(): MeshModel = Surface().apply {
    for (j in 0..1) {
        val r = .096f - j * .008f
        wire(88, if (j == 0) .00114f else .00063f) { t ->
            val a = TAU * t
            Vector3(r * cos(a), r * .91f * sin(a), r * .414f * sin(a))
        }
    }
}.model()

internal fun pathWire(score: Score, loop: Loop?): MeshModel = Surface().apply {
    // Include every control point exactly, including sharp corners on hand-drawn paths.
    val segments = score.path.lastIndex.coerceAtLeast(1)
    val perSegment = (112 + segments - 1) / segments
    val count = segments * perSegment
    val points = List(count + 1) { j ->
        val knot = if (j % perSegment == 0) score.path.getOrNull(j / perSegment) else null
        (knot ?: score.route(j.toFloat() / count)).world()
    }
    wire(count, .00265f) { points[(it * count).roundToInt()] }
    val band = loop?.bands?.get(score.call)
    for (k in -1..1 step 2) {
        wire(count, .00132f) { t ->
            val p = points[(t * count).roundToInt()]
            val step = (t * 8).toInt().coerceAtMost(7)
            val sample = (t * score.frames / (8 * 480)).toInt() * 3
            val strength = if (band != null && sample + 2 < band.size)
                maxOf(band[sample], band[sample + 1], band[sample + 2]) else score.hits[step]
            val h = strength * .034f * sin(PI * t).toFloat()
            Vector3(p.x, p.y + k * h * sin(TAU * 10 * t), p.z + k * h * cos(TAU * 10 * t))
        }
    }
}.model()

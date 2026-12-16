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

    fun model(): MeshModel {
        check(vertices.size in 3..65535 && faces.size % 3 == 0 && normals.size == vertices.size)
        return MeshModel(positions = vertices, triangleIndices = faces, normals = normals, uv0 = uv)
    }
}

internal fun brass(): MeshModel = Surface().apply {
    val profile = floatArrayOf(.012f, .86f, .978f, .996f, 1f, .996f, .978f, .86f, .012f)
    val edge = floatArrayOf(-1f, -1f, -.90f, -.70f, 0f, .70f, .90f, 1f, 1f)
    for (i in -6..6) {
        val radius = .079f * sqrt(1f - (i / 6.92f).pow(2))
        grid(56, 8) { u, v ->
            val row = (v * 8).roundToInt()
            val x = i * .01165f + edge[row] * .00355f
            val r = radius * profile[row]
            val z = r * sin(TAU * u)
            Vector3(.81f * x - .5864f * z, r * cos(TAU * u), .5864f * x + .81f * z)
        }
    }
}.model()

internal fun porcelain(): MeshModel = Surface().apply {
    for (petal in 0 until 15) {
        grid(14, 24) { u, v ->
            val lat = (v - .5f) * 3.139f
            val angle = TAU * petal / 15 + .18f * sin(lat + .3f)
            val r = .073f * cos(lat)
            val radial = (.49f + .51f * cos(TAU * u)) * r
            val side = .148f * sin(TAU * u) * r
            Vector3(radial * sin(angle) + side * cos(angle), .078f * sin(lat),
                radial * cos(angle) - side * sin(angle))
        }
    }
}.model()

// Fine blown-glass rim and two curved highlights run along the sphere itself.
internal fun glassRim(): MeshModel = Surface().apply {
    wire(100, .0014f) { t -> Vector3(.086f * cos(t * TAU), .086f * sin(t * TAU), 0f) }
    for (i in 0..2) {
        val r = floatArrayOf(.079f, .075f, .083f)[i]
        val z = sqrt(.086f * .086f - r * r)
        wire(32, if (i == 0) .0021f else .00075f) { t ->
            val a = when (i) {
                0 -> 2.04f + .61f * t
                1 -> 2.27f + .26f * t
                else -> 4.3f + 1.22f * t
            }
            Vector3(r * cos(a), r * sin(a), z)
        }
    }
}.model()

internal fun waveCore(): MeshModel = Surface().apply {
    for (j in -4..4) {
        wire(64, if (j == 0) .00145f else .00053f) { t ->
            val w = sin(t * PI).toFloat()
            val a = t * TAU * 1.74f + j * .33f
            Vector3(.161f * (t - .5f), .015f * sin(a) * w + .019f * (t - .5f), .019f * cos(a) * w)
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
    wire(112, .00113f, 6) { orbit(i, it) }
    for (step in 0 until 48) {
        val mark = if (step % 6 == 0) .043f else .018f
        wire(1, .00084f, 4) { orbit(i, step / 48f, 1f + (it - .5f) * 2f * mark) }
    }
}.model()

internal fun pathWire(score: Score, loop: Loop?): MeshModel = Surface().apply {
    val points = List(113) { score.route(it / 112f).world() }
    wire(112, .00125f) { points[(it * 112).roundToInt()] }
    val band = loop?.bands?.get(score.call)
    for (k in -1..1 step 2) {
        wire(112, .00086f) { t ->
            val p = points[(t * 112).roundToInt()]
            val step = (t * 8).toInt().coerceAtMost(7)
            val sample = (t * score.frames / (8 * 480)).toInt() * 3
            val strength = if (band != null && sample + 2 < band.size)
                maxOf(band[sample], band[sample + 1], band[sample + 2]) else score.hits[step]
            val h = strength * .021f * sin(PI * t).toFloat()
            Vector3(p.x, p.y + k * h * sin(TAU * 10 * t), p.z + k * h * cos(TAU * 10 * t))
        }
    }
}.model()

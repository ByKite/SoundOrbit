package com.bykite.soundorbit.audio

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.bykite.soundorbit.Loop
import com.bykite.soundorbit.music.RATE
import com.pico.spatial.core.ecs.Entity

private const val FOUR_BARS = RATE * 60L * 16

// Both outputs use one absolute sample clock. A new loop inherits the previous musical phase.
internal class Part(val loop: Loop, val origin: Long) {
    val frames = loop.score.frames
    private val bpm = loop.score.bpm

    fun index(time: Long): Int {
        val t = time - origin
        // Round each downbeat once. Fractional loop lengths need an occasional one-frame trim or hold.
        val cycle = Math.floorDiv(t * bpm + (bpm - 1) / 2, FOUR_BARS)
        val start = Math.floorDiv(cycle * FOUR_BARS + bpm / 2, bpm.toLong())
        return minOf((t - start).toInt(), frames - 1)
    }
}

internal class Cue(val part: Part, val at: Long, val previous: Part? = null) {
    fun audible(time: Long) = if (time < at && previous != null) previous else part

    fun swap(loop: Loop, time: Long, live: Boolean): Cue {
        val old = audible(time)
        val origin = if (old.loop.score.bpm == loop.score.bpm) old.origin
            else time - old.index(time).toLong() * loop.score.frames / old.frames
        return Cue(Part(loop, origin), time, if (live) old else null)
    }

    fun sample(lane: Int, time: Long): Float {
        val x = part.loop.pcm[lane][part.index(time)]
        if (previous == null || time >= at + 144) return x
        val y = previous.loop.pcm[lane][previous.index(time)]
        return if (time <= at) y else y + (x - y) * ((time - at) / 144f)
    }
}

internal interface Output {
    val heard: Long
    val queued: Long
    val status: String
    fun start(finished: (String?) -> Unit)
    fun stop()
}

class OrbitAudio(private val onFailure: (String) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var stars: List<Entity> = emptyList()
    private var spatial = true
    private var playing = false
    private var parked = 0L
    private var output: Output? = null
    private var reason = ""
    @Volatile private var cue: Cue? = null

    val mode: String get() = when {
        output is SpatialOutput -> "空间声"
        output != null && !playing -> "原声"
        output != null -> "立体声"
        reason.isNotEmpty() -> "无输出"
        spatial && stars.size == 3 -> "空间声"
        else -> "立体声"
    }
    internal fun audible(time: Long) = cue?.audible(time)
    val frame: Int get() {
        val now = head
        return audible(now)?.index(now) ?: 0
    }
    val diagnostic: String get() = reason + (output?.status ?: "")

    fun attach(entities: List<Entity>) {
        if (stars == entities) return
        stars = entities.toList()
        if (playing && spatial) route()
    }

    fun detach() = attach(emptyList())

    fun preferSpatial(enabled: Boolean) {
        spatial = enabled
        if (playing) route()
    }

    private var capture: Performance? = null
    internal val head get() = if (playing) output?.heard ?: parked else parked

    internal fun startPerformance(): Performance? {
        if (!playing) return null
        val take = Performance(head, cue ?: return null)
        capture = take
        return take
    }

    internal fun endPerformance() { capture = null }

    fun play(loop: Loop) {
        require(loop.pcm.size == 3 && loop.pcm.all { it.size == loop.score.frames && it.isNotEmpty() })
        if (!playing) stopOutput()
        val old = cue
        if (old?.part?.loop !== loop) {
            val switch = if (playing) (output?.queued ?: parked) + 240 else parked
            val next = old?.swap(loop, switch, playing) ?: Cue(Part(loop, switch), switch)
            capture?.schedule(next)
            cue = next
        }
        if (!playing) {
            playing = true
            route()
        }
    }

    fun pause() {
        stopOutput()
        playing = false
        reason = ""
    }

    fun preview(sample: FloatArray) {
        if (sample.isEmpty()) return
        pause()
        start(StereoOutput(0L, { cue }, sample))
    }

    fun rewind() {
        pause()
        parked = 0L
        cue = null
    }

    private fun stopOutput() {
        val out = output ?: return
        if (playing) parked = out.heard
        output = null
        out.stop()
    }

    private fun route() {
        stopOutput()
        reason = ""
        if (spatial && stars.size == 3) {
            start(SpatialOutput(stars, parked) { cue })
        } else {
            if (spatial) reason = "等待声源 · "
            start(StereoOutput(parked, { cue }))
        }
    }

    private fun start(out: Output) {
        output = out
        fun finish(error: String?) {
            if (output !== out) return
            stopOutput()
            if (error != null && out is SpatialOutput) {
                reason = "$error · "
                Log.w("OrbitAudio", "Fallback: $error")
                start(StereoOutput(parked, { cue }))
            } else {
                playing = false
                reason = error.orEmpty()
                if (error != null) onFailure(error)
            }
        }
        try {
            out.start { error -> handler.post { finish(error) } }
        } catch (e: Exception) {
            Log.w("OrbitAudio", "Output startup failed", e)
            finish(if (out is SpatialOutput) "空间声启动失败" else "音频输出不可用")
        } catch (e: LinkageError) {
            Log.w("OrbitAudio", "Spatial audio API unavailable", e)
            finish("空间声不支持")
        }
    }
}

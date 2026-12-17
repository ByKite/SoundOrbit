package com.bykite.soundorbit.audio

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.bykite.soundorbit.music.Music
import com.bykite.soundorbit.music.RATE
import com.pico.spatial.core.annotation.ExperimentalSpatialApi
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.audio.AudioChannelLayout
import com.pico.spatial.core.ecs.audio.AudioFormat
import com.pico.spatial.core.ecs.audio.AudioStreamBufferData
import com.pico.spatial.core.ecs.audio.AudioStreamConfig
import com.pico.spatial.core.ecs.audio.AudioStreamDataCallback
import com.pico.spatial.core.ecs.audio.AudioStreamPlayerController
import java.nio.ByteOrder

// A callback is a request for future PCM, not a playback timestamp. Interpolate between bursts.
internal fun estimatedHead(elapsedNs: Long, zero: Long, queued: Long): Long =
    (elapsedNs * RATE / 1_000_000_000L - zero).coerceIn(0L, queued)

// The SDK may split one prefill into several unequal callbacks. Only a hardware timestamp
// measures playback skew. Without one, look for a sustained gap larger than a full prefill.
internal fun clocksDiverged(spread: Long, stamped: Boolean, prefill: Long): Boolean =
    spread > if (stamped) RATE / 200L else maxOf(RATE / 50L, prefill)

internal class SpatialOutput(
    private val entities: List<Entity>,
    private val base: Long,
    private val getCue: () -> Cue?
) : Output, Runnable {
    private val handler = Handler(Looper.getMainLooper())
    private val streams = Array(3) { Stem(it) }
    private var slowChecks = 0
    private var prefill = 0L
    private var ticks = 0
    private var mounted = 0
    private var armedAt = 0L
    @Volatile private var live = false
    private lateinit var failed: (String?) -> Unit
    override var status = "三轨校时"
        private set
    override val heard get() = base + streams[0].head
    override val queued get() = base + streams.maxOf { it.next }

    private inner class Stem(val index: Int) : AudioStreamDataCallback {
        var player: AudioStreamPlayerController? = null
        @Volatile var zero = Long.MAX_VALUE
        @Volatile var wrote = 0L
        @Volatile var last = 0L
        @Volatile var late = 0
        @Volatile var nonSilent = 0
        @Volatile var invalid = false
        var measuredAt = 0L
        var measured = 0L
        var stamped = false
        val next get() = (wrote - zero).coerceAtLeast(0L)
        val head: Long get() {
            if (zero == Long.MAX_VALUE) return 0
            if (!stamped) return estimatedHead(System.nanoTime() - armedAt, zero, next)
            val elapsed = (System.nanoTime() - measuredAt).coerceIn(0L, 700_000_000L)
            return (measured - zero + elapsed * RATE / 1_000_000_000L).coerceIn(0L, next)
        }

        override fun onMoreData(bufferData: AudioStreamBufferData) {
            val begin = System.nanoTime()
            val b = bufferData.buffer
            b.clear()
            b.order(ByteOrder.LITTLE_ENDIAN)
            val n = bufferData.frameCount.toInt()
            if (bufferData.frameSize != 2L || n <= 0 || n > b.capacity() / 2) {
                invalid = true
                while (b.hasRemaining()) b.put(0)
            } else {
                val cue = if (live) getCue() else null
                var f = wrote - zero
                var signal = 0
                for (i in 0 until n) {
                    val sample = if (f < 0 || cue == null) 0.toShort() else Music.pcm16(cue.sample(index, base + f))
                    b.putShort(sample)
                    signal = signal or sample.toInt()
                    f++
                }
                if (signal != 0) nonSilent++
                if (System.nanoTime() - begin > n * 1_000_000_000L / RATE) late++
                wrote += n
                last = begin
            }
            b.flip()
        }

        @OptIn(ExperimentalSpatialApi::class)
        fun measure(now: Long) {
            measuredAt = now
            val stamp = try { player?.getStreamTimestamp() } catch (_: IllegalStateException) { null }
            val age = if (stamp != null) now - stamp.timeNs else Long.MAX_VALUE
            stamped = stamp != null && stamp.framePosition in 0L..wrote && age in -50_000_000L..500_000_000L
            measured = if (stamped && stamp != null) stamp.framePosition + age * RATE / 1_000_000_000L
                else wrote
        }
    }

    override fun start(finished: (String?) -> Unit) {
        failed = finished
        live = true
        for (stem in streams) {
            val entity = entities[stem.index]
            check(entity.valid)
            entity.components.set(ObjectAudioComponent(reverbVolume = .09f, soundRadiusLevel = 1f))
            mounted++
            val config = AudioStreamConfig(
                channelLayout = AudioChannelLayout.OUTPUT_LAYOUT_MONO,
                audioFormat = AudioFormat(sampleRate = RATE)
            )
            val controller = entity.prepareAudioStream(config, stem)
            stem.player = controller
            check(controller.valid)
        }
        for (stem in streams) check(stem.player!!.play())
        armedAt = System.nanoTime()
        handler.postDelayed(this, 24)
    }

    override fun run() {
        if (!live) return
        val now = System.nanoTime()
        if (streams.any { it.invalid }) return failed("空间声格式异常")
        if (streams.any { now - maxOf(it.last, armedAt) > 700_000_000L }) return failed("空间声无回调")
        if (streams.any { it.wrote == 0L }) {
            handler.postDelayed(this, 24)
            return
        }
        try {
            for (stem in streams) stem.measure(now)
        } catch (e: Exception) {
            Log.w("OrbitAudio", "Spatial clock failed", e)
            return failed("空间声异常")
        } catch (_: LinkageError) {
            return failed("空间时钟不支持")
        }
        val stamped = streams.all { it.stamped }
        if (!stamped) for (stem in streams) {
            stem.stamped = false
            stem.measured = stem.wrote
        }
        if (streams[0].zero == Long.MAX_VALUE) {
            // All three streams first render silence, then schedule beat one at the same future instant.
            val lead = streams.maxOf { it.wrote - it.measured } + RATE / 50
            prefill = streams.maxOf { it.wrote }
            val start = prefill + RATE / 50
            for (stem in streams) stem.zero = if (stamped) stem.measured + lead else start
            Log.i("OrbitAudio", "armed stamps=$stamped firstFrames=${streams.map { it.zero }}")
            handler.postDelayed(this, 250)
            return
        }
        val spread = streams.maxOf { it.measured - it.zero } - streams.minOf { it.measured - it.zero }
        val ms = spread * 1000 / RATE
        val late = streams.sumOf { it.late }
        status = (if (stamped) "时戳差 ${ms}ms" else "无时戳 · 缓冲差 ${ms}ms") + " · 超时 $late"
        if (ticks++ % 20 == 0) Log.i("OrbitAudio", "spatial stamps=$stamped deltaFrames=$spread late=$late " +
            "timeMs=${android.os.SystemClock.elapsedRealtime()} cpuMs=${android.os.Process.getElapsedCpuTime()} " +
            "frames=${streams.map { it.wrote }} nonSilentBlocks=${streams.map { it.nonSilent }}")
        slowChecks = if (clocksDiverged(spread, stamped, prefill)) slowChecks + 1 else 0
        if (slowChecks >= 3) return failed(if (stamped) "空间声不同步" else "空间声缓冲落后")
        handler.postDelayed(this, 250)
    }

    override fun stop() {
        live = false
        handler.removeCallbacks(this)
        Log.i("OrbitAudio", "spatial stop frames=${streams.map { it.wrote }} nonSilentBlocks=${streams.map { it.nonSilent }}")
        for (i in 0 until mounted) {
            val stem = streams[i]
            val controller = stem.player
            stem.player = null
            runCatching { controller?.stop() }
            runCatching { controller?.close() }.onFailure { Log.w("OrbitAudio", "Stream release failed", it) }
            runCatching { if (entities[i].valid) entities[i].components.remove(ObjectAudioComponent::class.java) }
                .onFailure { Log.w("OrbitAudio", "Object audio cleanup failed", it) }
        }
        mounted = 0
    }
}

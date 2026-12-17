package com.bykite.soundorbit.audio

import com.bykite.soundorbit.music.Music
import com.bykite.soundorbit.music.RATE
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

// Main thread queues only score changes. A worker prints the same stereo mix as the fallback
// output, advancing to the playback head (not SDK prefill). No work runs on PCM callbacks.
internal class Performance(
    private val start: Long, initial: Cue, private val limit: Int = RATE * 90
) {
    private val pending = ArrayDeque<Cue>()
    private var current = initial
    private val mixer = StereoMixer()
    private val block = ShortArray(BLOCK * 2)
    private val bytes = ByteBuffer.allocate(4 * limit).order(ByteOrder.LITTLE_ENDIAN)
    var frames = 0
        private set
    val full get() = frames == limit

    @Synchronized fun schedule(cue: Cue) {
        while (pending.isNotEmpty() && pending.last().at >= cue.at) pending.removeLast()
        pending.addLast(cue)
    }

    @Synchronized private fun span(time: Long, count: Int): Int {
        while (pending.isNotEmpty() && pending.first().at <= time) current = pending.removeFirst()
        return minOf(count.toLong(), pending.firstOrNull()?.let { it.at - time } ?: BLOCK.toLong()).toInt()
    }

    fun advance(head: Long, finish: Boolean = false) {
        val target = (head - start).coerceIn(0, limit.toLong()).toInt()
        while (frames < target) {
            val time = start + frames
            val count = span(time, minOf(BLOCK, target - frames))
            if (count < BLOCK && frames + count == target && !finish && target < limit) break
            mixer.render(current, time, block, count)
            for (i in 0 until count * 2) bytes.putShort(block[i])
            frames += count
        }
    }

    fun wav(out: OutputStream) {
        require(frames > 0)
        Music.wavHeader(out, frames)
        // A performance can end mid-note. Taper only its boundaries and leave the loop exporter lossless.
        val edge = minOf(frames / 2, 480)
        val fade = ByteBuffer.allocate(4 * edge).order(ByteOrder.LITTLE_ENDIAN)
        fun taper(first: Int, enter: Boolean) {
            fade.clear()
            for (i in 0 until edge) {
                val weight = (if (enter) i else edge - 1 - i).toFloat() / edge
                for (ch in 0..1) fade.putShort((bytes.getShort((first + i) * 4 + ch * 2) * weight).roundToInt().toShort())
            }
            out.write(fade.array())
        }
        taper(0, true)
        out.write(bytes.array(), 4 * edge, 4 * (frames - 2 * edge))
        taper(frames - edge, false)
    }
}

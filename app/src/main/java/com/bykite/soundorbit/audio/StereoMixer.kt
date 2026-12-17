package com.bykite.soundorbit.audio

import com.bykite.soundorbit.music.Music

internal const val BLOCK = 480

internal class StereoMixer {
    private val left = FloatArray(3)
    private val right = FloatArray(3)
    private val dl = FloatArray(3)
    private val dr = FloatArray(3)

    fun render(cue: Cue, queued: Long, block: ShortArray, count: Int = BLOCK) {
        val part = if (queued < cue.at) cue.previous ?: cue.part else cue.part
        val from = part.index(queued) * 4f / part.frames % 1f
        val to = part.index(queued + count) * 4f / part.frames % 1f
        for (i in 0..2) {
            val a = part.loop.score.at(i, from)
            val b = part.loop.score.at(i, to)
            left[i] = Music.left(a)
            right[i] = Music.right(a)
            dl[i] = (Music.left(b) - left[i]) / count
            dr[i] = (Music.right(b) - right[i]) / count
        }
        for (f in 0 until count) {
            var l = 0f
            var r = 0f
            for (i in 0..2) {
                val x = cue.sample(i, queued + f)
                l += x * left[i]
                r += x * right[i]
                left[i] += dl[i]
                right[i] += dr[i]
            }
            block[2 * f] = Music.mix16(l)
            block[2 * f + 1] = Music.mix16(r)
        }
    }
}

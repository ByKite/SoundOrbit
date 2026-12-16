package com.bykite.soundorbit.music

import kotlin.math.*

// 512-point Hann FFT, centered on the same 10 ms ticks as the playback meter.
internal object Spectrum {
    private const val N = 512
    private val window = FloatArray(N) { (.5 - .5 * cos(2 * PI * it / N)).toFloat() }
    private val cosine = FloatArray(N / 2) { cos(2 * PI * it / N).toFloat() }
    private val sine = FloatArray(N / 2) { -sin(2 * PI * it / N).toFloat() }
    private val reversed = IntArray(N) { Integer.reverse(it) ushr 23 }

    fun bands(pcm: FloatArray): FloatArray {
        val result = FloatArray((pcm.size + 479) / 480 * 3)
        val re = FloatArray(N)
        val im = FloatArray(N)
        for (frame in pcm.indices step 480) {
            for (i in 0 until N) {
                val p = (frame + pcm.size - N / 2 + i) % pcm.size
                re[reversed[i]] = pcm[p] * window[i]
            }
            im.fill(0f)
            var size = 2
            while (size <= N) {
                val half = size / 2
                val stride = N / size
                for (k in 0 until N step size) for (j in 0 until half) {
                    val a = k + j
                    val b = a + half
                    val c = cosine[j * stride]
                    val s = sine[j * stride]
                    val x = c * re[b] - s * im[b]
                    val y = s * re[b] + c * im[b]
                    re[b] = re[a] - x
                    im[b] = im[a] - y
                    re[a] += x
                    im[a] += y
                }
                size *= 2
            }
            val base = frame / 480 * 3
            for (i in 0..N / 2) {
                val band = if (i <= 2) 0 else if (i <= 25) 1 else 2
                result[base + band] += re[i] * re[i] + im[i] * im[i]
            }
            for (i in base..base + 2) result[i] = (sqrt(result[i]) * .039f).coerceAtMost(1f)
        }
        // One circular release pass lets the last beat decay into the first.
        for (i in 3 until result.size) result[i] = max(result[i], result[i - 3] * .83f)
        for (i in result.indices) {
            val prev = if (i >= 3) i - 3 else result.size - 3 + i
            result[i] = max(result[i], result[prev] * .83f)
        }
        return result
    }
}

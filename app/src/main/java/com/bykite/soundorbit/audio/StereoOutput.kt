package com.bykite.soundorbit.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.bykite.soundorbit.music.Music
import com.bykite.soundorbit.music.RATE

private const val BLOCK = 480

internal class StereoOutput(
    private val base: Long,
    private val getCue: () -> Cue?,
    private val preview: FloatArray? = null
) : Output {
    @Volatile private var running = false
    private var nonSilent = 0
    @Volatile override var heard = base
        private set
    @Volatile override var queued = base
        private set
    @Volatile override var status = ""
        private set
    private val left = FloatArray(3)
    private val right = FloatArray(3)
    private val dl = FloatArray(3)
    private val dr = FloatArray(3)
    private val block = ShortArray(BLOCK * 2)

    override fun start(finished: (String?) -> Unit) {
        running = true
        Thread({
            var track: AudioTrack? = null
            var error: String? = null
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val size = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                check(size > 0)
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(size, BLOCK * 4 * 3))
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
                check(track.state == AudioTrack.STATE_INITIALIZED)
                if (running) pump(track)
            } catch (e: Exception) {
                Log.w("OrbitAudio", "Stereo output stopped", e)
                error = "音频输出不可用"
            } finally {
                track?.let {
                    runCatching { it.pause() }
                    it.release()
                }
                Log.i("OrbitAudio", "stereo stop preview=${preview != null} played=${heard - base} nonSilentBlocks=$nonSilent")
                if (running) finished(error)
            }
        }, "OrbitStereo").start()
    }

    override fun stop() { running = false }

    private fun pump(track: AudioTrack) {
        var underruns = -1
        var offset = block.size
        track.play()
        while (running) {
            heard = base + (track.playbackHeadPosition.toLong() and 0xffffffffL)
            if (preview != null && heard >= preview.size) break
            if (offset == block.size) {
                if (preview == null) {
                    render(getCue() ?: break)
                } else {
                    for (i in 0 until BLOCK) {
                        val f = queued.toInt() + i
                        val v = if (f < preview.size) Music.pcm16(preview[f] * .7f) else 0.toShort()
                        block[i * 2] = v
                        block[i * 2 + 1] = v
                    }
                }
                queued += BLOCK
                if (block.any { it != 0.toShort() }) nonSilent++
                offset = 0
                val count = track.underrunCount
                if (count != underruns) {
                    underruns = count
                    status = "48 kHz · 欠载 $count"
                    Log.i("OrbitAudio", "stereo underrunCount=$count")
                }
            }
            if (!running) break
            val n = track.write(block, offset, block.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            check(n >= 0) { "AudioTrack write: $n" }
            if (n == 0) Thread.sleep(2) else offset += n
        }
    }

    private fun render(cue: Cue) {
        val part = cue.part
        val from = part.index(queued) * 4f / part.frames % 1f
        val to = part.index(queued + BLOCK) * 4f / part.frames % 1f
        for (i in 0..2) {
            val a = part.loop.score.at(i, from)
            val b = part.loop.score.at(i, to)
            left[i] = Music.left(a)
            right[i] = Music.right(a)
            dl[i] = (Music.left(b) - left[i]) / BLOCK
            dr[i] = (Music.right(b) - right[i]) / BLOCK
        }
        for (f in 0 until BLOCK) {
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

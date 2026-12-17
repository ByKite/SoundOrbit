package com.bykite.soundorbit.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import com.bykite.soundorbit.music.RATE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

class Sampler {
    private var busy = false
    @Volatile private var cancelled = false

    @Synchronized
    fun cancel() { cancelled = true }

    @SuppressLint("MissingPermission") // The foreground capture action requests permission.
    suspend fun record(durationMs: Int = 2200, onStarted: () -> Unit = {}): FloatArray {
        require(durationMs == 2200 || durationMs == 4800)
        synchronized(this) {
            check(!busy) { "正在录音" }
            busy = true
            cancelled = false
        }
        var input: AudioRecord? = null
        try {
            currentCoroutineContext().ensureActive()
            val size = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(size > 0) { "当前设备不支持 48 kHz 录音" }
            val clip = FloatArray(RATE / 1000 * durationMs)
            // Bound each JNI transfer even when recording all three voices.
            val packet = ShortArray(RATE / 50)
            val mic = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(size * 2, RATE / 5)
            )
            input = mic
            check(mic.state == AudioRecord.STATE_INITIALIZED) { "麦克风不可用，请选预置音色" }
            if (cancelled) throw CancellationException()
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "录音未启动，请检查权限" }
            currentCoroutineContext().ensureActive()
            if (cancelled) throw CancellationException()
            val deadline = SystemClock.elapsedRealtime() + durationMs + 1800L
            onStarted()
            var at = 0
            var active = 0
            while (at < clip.size) {
                currentCoroutineContext().ensureActive()
                if (cancelled) throw CancellationException()
                check(SystemClock.elapsedRealtime() < deadline) { "没有收到麦克风数据，请选预置音色" }
                val n = mic.read(packet, 0, minOf(packet.size, clip.size - at), AudioRecord.READ_NON_BLOCKING)
                check(n >= 0) { "录音中断，请重试" }
                if (n == 0) delay(5)
                for (i in 0 until n) {
                    if (abs(packet[i].toInt()) > 8) active++
                    clip[at++] = packet[i] / 32768f
                }
            }
            currentCoroutineContext().ensureActive()
            if (cancelled) throw CancellationException()
            check(mic.activeRecordingConfiguration?.isClientSilenced != true) { "麦克风已被系统静音" }
            // Silence only. The per-take noise floor and onset checks run after capture.
            val detected = active >= 16
            Log.i("OrbitAudio", "capture rate=${mic.sampleRate} frames=$at signal=$detected")
            check(detected) { "声音太轻，请靠近麦克风重录或选预置音色" }
            return clip
        } finally {
            try {
                input?.let {
                    if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { it.stop() }
                    it.release()
                }
            } finally {
                synchronized(this) { busy = false }
            }
        }
    }
}

package com.bykite.soundorbit

import com.bykite.soundorbit.music.Music
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

internal const val SINGLE_MS = 2200
internal const val WINDOW_MS = 1600
internal const val RELAY_MS = WINDOW_MS * 3

internal data class Capture(val project: Project, val count: Int, val detail: String)

// Both local import and live input enter the same analyzer. Windows are independent so
// a quiet or missing hit never wipes out another instrument. The whole take is one undo.
internal fun capture(before: Project, raw: FloatArray, target: Int): Capture {
    val all = raw.size == RELAY_MS * 48
    require(all || raw.size == SINGLE_MS * 48)
    require(target in 0..2)
    val tracks = if (all) 0..2 else target..target
    var score = before.score
    val samples = before.samples.toMutableList()
    val recorded = before.recorded.toMutableList()
    var changed = 0
    var detail = "原节奏"
    for (track in tracks) {
        val start = track * WINDOW_MS * 48
        val window = if (all) raw.copyOfRange(start, start + WINDOW_MS * 48) else raw
        val take = Music.analyze(window, score.bpm)
        if (take.sample.isEmpty()) continue
        changed++
        samples[track] = take.sample
        recorded[track] = true
        if (track == score.call && take.hits.count { it > 0f } >= 2) {
            score = score.copy(hits = take.hits)
            detail = "沿用敲击节奏"
        } else if (!all && take.hz > 0f) {
            detail = "${take.hz.toInt()} Hz"
        }
    }
    if (changed == 0) return Capture(before, 0, "没听清，已保留全部音色")
    if (all && changed < 3) detail = "其余音色保留"
    if (all) score = score.copy(solo = -1, muted = List(3) { false })
    return Capture(Project(score, samples, recorded), changed, detail)
}

internal fun consumeImport(dir: File): FloatArray {
    val file = dir.resolve("reading.pcm")
    Files.move(dir.resolve("pending.pcm").toPath(), file.toPath(), ATOMIC_MOVE)
    try {
        val size = file.length()
        require(size == SINGLE_MS * 96L || size == RELAY_MS * 96L)
        val bytes = ByteArray(size.toInt())
        file.inputStream().use { DataInputStream(it).readFully(bytes) }
        val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 2) { pcm.short / 32768f }
    } finally {
        file.delete()
    }
}

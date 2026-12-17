package com.bykite.soundorbit

import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.zip.CRC32

data class Project(val score: Score, val samples: List<FloatArray>, val recorded: List<Boolean>)

class Vault(private val dir: File) {
    private val gson = Gson()

    private fun file(slot: Int): File {
        require(slot in 0..3)
        return File(dir, "slot-$slot.sov")
    }

    fun exists(slot: Int) = file(slot).isFile

    fun delete(slot: Int) {
        Files.deleteIfExists(file(slot).toPath())
    }

    fun save(slot: Int, project: Project) {
        val target = file(slot)
        val (score, samples, recorded) = project
        require(samples.size == 3 && recorded.size == 3)
        require(samples.all { it.size in 1..MAX_FRAMES })
        val json = encode(score).toByteArray()
        require(json.size <= MAX_JSON)
        val bytes = ByteArray(FIXED + samples.sumOf { it.size } * 4 + json.size)
        with(ByteBuffer.wrap(bytes)) {
            putInt(0)
            putInt(VERSION)
            putInt(RATE)
            samples.forEachIndexed { i, pcm ->
                put(if (recorded[i]) 1 else 0)
                putInt(pcm.size)
                for (v in pcm) putFloat(checked(v))
            }
            put(json)
            putInt(0, checksum(bytes))
        }

        dir.mkdirs()
        val temp = File.createTempFile("slot-$slot-", ".tmp", dir)
        try {
            temp.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    fun load(slot: Int): Project {
        val bytes = file(slot).inputStream().use { input ->
            val size = input.channel.size()
            require(size in FIXED.toLong()..(FIXED + 3 * MAX_FRAMES * 4 + MAX_JSON).toLong())
            ByteArray(size.toInt()).also { DataInputStream(input).readFully(it) }
        }
        val data = ByteBuffer.wrap(bytes)
        require(data.int == checksum(bytes))
        val version = data.int
        require(version in 1..VERSION && data.int == RATE)
        val recorded = mutableListOf<Boolean>()
        val samples = List(3) {
            val flag = data.get().toInt()
            require(flag in 0..1)
            recorded.add(flag == 1)
            val frames = data.int
            require(frames in 1..MAX_FRAMES && frames * 4 <= data.remaining())
            FloatArray(frames) { checked(data.float) }
        }
        require(data.remaining() in 1..MAX_JSON)
        val json = String(bytes, data.position(), data.remaining(), Charsets.UTF_8)
        val fields = JsonParser.parseString(json).asJsonObject
        require(gson.toJson(fields) == json)
        val decoded = gson.fromJson(fields, Score::class.java)
        val score = if (version == 1) decoded.copy(style = 0, sustain = false) else decoded
        // ART and the JVM can enumerate fields in different orders. Compare by name
        // after validating the strict wire representation and the domain constraints.
        val expected = JsonParser.parseString(encode(score)).asJsonObject
        if (version == 1) {
            expected.remove("style")
            expected.remove("sustain")
        }
        require(expected == fields)
        return Project(score, samples, recorded)
    }

    private fun encode(score: Score): String {
        require(score.valid())
        score.muted.requireNoNulls()
        return gson.toJson(score)
    }

    private fun checked(v: Float): Float {
        require(v in -1f..1f)
        return v
    }

    private fun checksum(bytes: ByteArray) = CRC32().run {
        update(bytes, 4, bytes.size - 4)
        value.toInt()
    }

    private companion object {
        const val VERSION = 2
        const val RATE = 48_000
        const val MAX_FRAMES = RATE * 3
        const val MAX_JSON = 8192
        // Big endian: CRC32, version, Hz, then three (flag, length, float PCM), then UTF-8 Score.
        const val FIXED = 4 + 4 + 4 + 3 * (1 + 4)
    }
}

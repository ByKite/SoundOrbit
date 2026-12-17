package com.bykite.soundorbit

import com.google.gson.Gson
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultTest {
    @get:Rule val folder = TemporaryFolder()
    private val vault get() = Vault(folder.root)
    private val project = Project(
        Score(bpm = 125, path = List(64) { Point(it / 64f, -1f, 0.25f) }),
        listOf(floatArrayOf(-1f), floatArrayOf(0f, -0f), floatArrayOf(.125f, -.5f, 1f)),
        listOf(true, false, true)
    )

    private fun assertProject(expected: Project, actual: Project) {
        assertEquals(expected.score, actual.score)
        assertEquals(expected.recorded, actual.recorded)
        assertEquals(3, actual.samples.size)
        expected.samples.forEachIndexed { i, pcm ->
            assertTrue(pcm.contentEquals(actual.samples[i]))
        }
    }

    @Test fun roundTripOverwriteAndDeleteAreSlotLocal() {
        assertFalse(vault.exists(0))
        assertThrows(IOException::class.java) { vault.load(0) }
        for (slot in 0..3) vault.save(slot, project)
        val full = Project(Score(), List(3) { FloatArray(144_000) { it / 144_000f } }, List(3) { false })
        vault.save(3, full)
        assertProject(full, vault.load(3))
        vault.delete(3)
        vault.delete(3)
        assertFalse(vault.exists(3))
        for (slot in 0..2) {
            assertTrue(vault.exists(slot))
            assertProject(project, vault.load(slot))
        }
        assertEquals(3, folder.root.listFiles()!!.size)
    }

    @Test fun v1OpensWithOriginalArrangementWithoutChangingUserFile() {
        vault.save(1, project)
        val file = folder.root.listFiles()!!.single()
        val bytes = file.readBytes().toString(Charsets.ISO_8859_1)
            .replace(",\"style\":1,\"sustain\":false}", "}").toByteArray(Charsets.ISO_8859_1)
        val buf = ByteBuffer.wrap(bytes)
        buf.putInt(4, 1)
        buf.putInt(0, CRC32().apply { update(bytes, 4, bytes.size - 4) }.value.toInt())
        file.writeBytes(bytes)
        assertProject(project.copy(score = project.score.copy(style = 0)), vault.load(1))
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun androidFieldOrderIsIndependentOfJvmDeclarationOrder() {
        vault.save(0,project)
        val file = folder.root.listFiles()!!.single()
        val original = file.readBytes()
        val pos = original.indexOf('{'.code.toByte())
        val fields = Gson().toJsonTree(project.score).asJsonObject
        fields.remove("style")
        fields.remove("sustain")
        val android = fields.entrySet().sortedBy { it.key }.joinToString(",", "{", "}") { "\""+it.key+"\":"+it.value }
        val bytes = original.copyOf(pos) + android.toByteArray()
        val buf = ByteBuffer.wrap(bytes)
        buf.putInt(4,1)
        buf.putInt(0,CRC32().apply { update(bytes,4,bytes.size-4) }.value.toInt())
        file.writeBytes(bytes)
        assertProject(project.copy(score=project.score.copy(style=0)),vault.load(0))
        assertArrayEquals(bytes,file.readBytes())
    }

    @Test fun everyOperationChecksSlot() {
        for (slot in listOf(-1, 4)) {
            assertThrows(IllegalArgumentException::class.java) { vault.save(slot, project) }
            assertThrows(IllegalArgumentException::class.java) { vault.load(slot) }
            assertThrows(IllegalArgumentException::class.java) { vault.exists(slot) }
            assertThrows(IllegalArgumentException::class.java) { vault.delete(slot) }
        }
    }

    @Test fun invalidSavesLeavePreviousFileIntact() {
        vault.save(0, project)
        val invalid = listOf(
            project.copy(score = Score(bpm = 79)),
            project.copy(score = Gson().fromJson("""{"muted":[false,null,true]}""", Score::class.java)),
            project.copy(recorded = listOf(true, false)),
            project.copy(samples = project.samples.take(2))
        ) + listOf(
            FloatArray(0), FloatArray(144_001), floatArrayOf(Float.NaN),
            floatArrayOf(Float.POSITIVE_INFINITY), floatArrayOf(-1.01f), floatArrayOf(1.01f)
        ).map { project.copy(samples = project.samples.take(2) + it) }
        for (bad in invalid) {
            assertThrows(IllegalArgumentException::class.java) { vault.save(0, bad) }
            assertProject(project, vault.load(0))
        }
        assertEquals(1, folder.root.listFiles()!!.size)
    }

    @Test fun failedMoveCleansTemporaryFile() {
        val target = folder.newFolder("slot-0.sov")
        target.resolve("marker").writeText("keep")
        assertThrows(IOException::class.java) { vault.save(0, project) }
        assertEquals("keep", target.resolve("marker").readText())
        assertEquals(1, folder.root.listFiles()!!.size)
    }

    @Test fun rejectsBitFlipTruncationAndTrailingData() {
        vault.save(0, project)
        val file = folder.root.listFiles()!!.single()
        val bytes = file.readBytes()
        for (bad in listOf(
            bytes.copyOf(8), bytes.copyOf(bytes.size - 1), bytes + 0,
            bytes.clone().apply { this[17] = 0 }
        )) {
            file.writeBytes(bad)
            assertThrows(IllegalArgumentException::class.java) { vault.load(0) }
        }
    }

    @Test fun rejectsInvalidDataEvenWithMatchingChecksum() {
        vault.save(0, project)
        val file = folder.root.listFiles()!!.single()
        val original = file.readBytes()
        fun reject(edit: ByteBuffer.() -> Unit) {
            val bytes = original.clone()
            val data = ByteBuffer.wrap(bytes)
            data.edit()
            val crc = CRC32().apply { update(bytes, 4, bytes.size - 4) }
            data.putInt(0, crc.value.toInt())
            file.writeBytes(bytes)
            assertThrows(IllegalArgumentException::class.java) { vault.load(0) }
        }
        reject { putInt(4, 1) }
        reject { putInt(4, 3) }
        reject { putInt(8, 44_100) }
        reject { put(12, 2) }
        reject { putInt(13, Int.MAX_VALUE) }
        reject { putFloat(17, Float.NaN) }
        reject { putFloat(17, 1.1f) }
        val bpm = String(original, Charsets.ISO_8859_1).indexOf("\"bpm\":125")
        assertTrue(bpm > 0)
        reject { put(bpm + 6, '9'.code.toByte()) }
    }
}

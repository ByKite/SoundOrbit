package com.bykite.soundorbit

import com.bykite.soundorbit.music.Music
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CaptureTest {
    @get:Rule val folder = TemporaryFolder()
    private val before = Project(Score(), List(3) { Music.preset(it) }, List(3) { false })

    @Test fun missingMiddleDoesNotShiftOrEraseParts() {
        val raw = FloatArray(RELAY_MS * 48)
        before.samples[0].copyInto(raw, 12000, 0, minOf(12000, before.samples[0].size))
        before.samples[2].copyInto(raw, WINDOW_MS * 96 + 12000, 0, minOf(48000, before.samples[2].size))
        val result = capture(before, raw, 1)
        assertEquals(2, result.count)
        assertEquals(listOf(true, false, true), result.project.recorded)
        assertSame(before.samples[1], result.project.samples[1])
        assertFalse(before.recorded.any { it })
    }

    @Test fun emptyAndTruncatedInputsCannotDestroyAProject() {
        for (ms in listOf(SINGLE_MS, RELAY_MS))
            assertSame(before, capture(before, FloatArray(ms * 48), 0).project)
        assertThrows(IllegalArgumentException::class.java) { capture(before, FloatArray(13), 1) }
    }

    @Test fun localTransferReadsBoundedLittleEndianAndConsumesOnlyOnce() {
        val input = folder.newFile("pending.pcm")
        input.writeBytes(ByteArray(SINGLE_MS * 96).apply { this[1] = -128; this[3] = 64 })
        val samples = consumeImport(folder.root)
        assertEquals(-1f, samples[0], 0f)
        assertEquals(.5f, samples[1], 0f)
        assertFalse(input.exists())
        input.writeBytes(ByteArray(42))
        assertThrows(IllegalArgumentException::class.java) { consumeImport(folder.root) }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}

package app.atelier.core.input

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.ByteOrder

class InputSampleBatchTest {

    private fun InputSampleBatch.addSample(x: Float, phase: InputPhase = InputPhase.Move) = add(
        timestampNanos = 123_456_789L, x = x, y = 2f, pressure = 0.5f, tilt = 0.25f, orientation = -1f,
        pointerId = 7, tool = ToolType.Stylus, phase = phase, flags = InputFlags.HISTORICAL,
    )

    @Test
    fun `Felder liegen an den Offsets der Native-Struktur`() {
        val batch = InputSampleBatch(2)
        batch.addSample(x = 1f)
        batch.addSample(x = 10f, phase = InputPhase.Up)
        val b = batch.buffer
        val second = InputSampleLayout.SIZE_BYTES

        assertEquals(ByteOrder.nativeOrder(), b.order())
        assertTrue(b.isDirect)
        assertEquals(123_456_789L, b.getLong(InputSampleLayout.TIMESTAMP_NANOS))
        assertEquals(1f, b.getFloat(InputSampleLayout.X))
        assertEquals(2f, b.getFloat(InputSampleLayout.Y))
        assertEquals(0.5f, b.getFloat(InputSampleLayout.PRESSURE))
        assertEquals(0.25f, b.getFloat(InputSampleLayout.TILT))
        assertEquals(-1f, b.getFloat(InputSampleLayout.ORIENTATION))
        assertEquals(7, b.getInt(InputSampleLayout.POINTER_ID))
        assertEquals(2, b.getInt(InputSampleLayout.TOOL))
        assertEquals(1, b.getInt(InputSampleLayout.PHASE))
        assertEquals(1, b.getInt(InputSampleLayout.FLAGS))
        assertEquals(10f, b.getFloat(second + InputSampleLayout.X))
        assertEquals(2, b.getInt(second + InputSampleLayout.PHASE))
    }

    @Test
    fun `Puffergroesse entspricht Kapazitaet mal 48 Byte`() {
        assertEquals(48, InputSampleLayout.SIZE_BYTES)
        assertEquals(10 * 48, InputSampleBatch(10).buffer.capacity())
    }

    @Test
    fun `Codes stimmen mit atelier input h ueberein`() {
        assertEquals(listOf(0, 1, 2, 3, 4), ToolType.entries.map { it.code })
        assertEquals(listOf("Unknown", "Finger", "Stylus", "Eraser", "Mouse"), ToolType.entries.map { it.name })
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), InputPhase.entries.map { it.code })
        assertEquals(
            listOf(1, 2, 4, 8, 16, 32, 64, 128),
            listOf(
                InputFlags.HISTORICAL, InputFlags.STYLUS_PRIMARY, InputFlags.STYLUS_SECONDARY, InputFlags.PREDICTED,
                InputFlags.SHAPE_PERFECT, InputFlags.TOOL_SMUDGE, InputFlags.TOOL_ERASE, InputFlags.ASSISTED,
            ),
        )
    }

    @Test
    fun `voller Stapel nimmt nichts mehr an und clear leert ihn`() {
        val batch = InputSampleBatch(2)
        assertTrue(batch.addSample(1f))
        assertTrue(batch.addSample(2f))
        assertTrue(batch.isFull)
        assertFalse(batch.addSample(3f))
        assertEquals(2, batch.count)

        batch.clear()
        assertTrue(batch.isEmpty)
        assertTrue(batch.addSample(4f))
        assertEquals(4f, batch.xAt(0))
    }

    @Test
    fun `Lesezugriffe liefern geschriebene Werte`() {
        val batch = InputSampleBatch(1)
        batch.addSample(x = 3f, phase = InputPhase.Cancel)
        assertEquals(ToolType.Stylus, batch.toolAt(0))
        assertEquals(InputPhase.Cancel, batch.phaseAt(0))
        assertEquals(7, batch.pointerIdAt(0))
        assertEquals(InputFlags.HISTORICAL, batch.flagsAt(0))
        assertThrows<IndexOutOfBoundsException> { batch.xAt(1) }
    }

    @Test
    fun `Kapazitaet muss positiv sein`() {
        assertThrows<IllegalArgumentException> { InputSampleBatch(0) }
    }
}

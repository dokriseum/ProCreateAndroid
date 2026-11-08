package app.atelier.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class LatencyStatsTest {

    @Test
    fun `Felder werden in der Reihenfolge des Native-Kerns gelesen`() {
        val stats = LatencyStats.fromArray(doubleArrayOf(3.0, 8.5, 9.0, 12.0, 2.0, 18.0, 19.5, 21.0, 1.0, 1.0, 4.0, 2.0))
        assertEquals(LatencySummary(3, 8.5, 9.0, 12.0), stats.toSwap)
        assertEquals(LatencySummary(2, 18.0, 19.5, 21.0), stats.toPresent)
        assertTrue(stats.frontBuffer)
        assertEquals(4L, stats.droppedSamples)
        assertEquals(RenderBackend.Vulkan, stats.backend)
    }

    @Test
    fun `ohne Anzeigezeitpunkte ist toPresent null`() {
        val stats = LatencyStats.fromArray(DoubleArray(LatencyStats.FIELD_COUNT))
        assertNull(stats.toPresent)
        assertFalse(stats.frontBuffer)
        assertEquals(RenderBackend.None, stats.backend)
    }

    @Test
    fun `unbekannter Backend-Code wird zu None`() {
        assertEquals(RenderBackend.Gles, RenderBackend.fromCode(1))
        assertEquals(RenderBackend.None, RenderBackend.fromCode(7))
    }

    @Test
    fun `zu kurzes Array wird abgelehnt`() {
        assertThrows<IllegalArgumentException> { LatencyStats.fromArray(DoubleArray(5)) }
    }
}

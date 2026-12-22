package app.atelier.engine

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Halbfloat der 16-Bit-Leinwand, wie atelier/half.h (native HalfTest). */
class HalfFloatTest {

    @Test
    fun `bekannte Werte und Rundung`() {
        assertEquals(0x3C00, HalfFloat.fromFloat(1f))
        assertEquals(0x3800, HalfFloat.fromFloat(0.5f))
        assertEquals(0x7BFF, HalfFloat.fromFloat(65504f))
        assertEquals(0x7C00, HalfFloat.fromFloat(1e6f))
        assertEquals(0x0001, HalfFloat.fromFloat(Math.scalb(1f, -24)))
        assertEquals(0x3C00, HalfFloat.fromFloat(1f + 1f / 2048f))
        assertEquals(0.333251953125f, HalfFloat.toFloat(0x3555))
        assertTrue(HalfFloat.toFloat(HalfFloat.fromFloat(Float.NaN)).isNaN())
        for (h in 0 until 0x7C00) assertEquals(h, HalfFloat.fromFloat(HalfFloat.toFloat(h)), "$h")
    }

    @Test
    fun `RGBA16F nach RGBA8`() {
        // 0,50048828125 → 128; 1,5 → 255; −0,25 → 0; 1 → 255
        val half = byteArrayOf(0x01, 0x38, 0x00, 0x3E, 0x00, -0x4C, 0x00, 0x3C)
        assertArrayEquals(byteArrayOf(-128, -1, 0, -1), HalfFloat.toRgba8(half))
    }
}

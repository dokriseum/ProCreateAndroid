package app.atelier.core.brushes

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class BrushTexturesTest {

    private fun gray(bytes: ByteArray, size: Int, x: Int, y: Int) = bytes[y * size + x].toInt() and 0xFF

    @Test
    fun `Bilder sind deterministisch`() {
        for (name in BrushTextures.names) {
            assertArrayEquals(BrushTextures.generate(name)!!.gray, BrushTextures.generate(name)!!.gray, name)
        }
        assertNull(BrushTextures.generate("gibt-es-nicht"))
    }

    @Test
    fun `Formen haben Inhalt und einen dunklen Rand`() {
        for (name in BrushTextures.names.filter(BrushTextures::isShape)) {
            val image = BrushTextures.generate(name)!!
            val size = BrushTextures.SHAPE_SIZE
            assertEquals(size, image.width)
            val bright = image.gray.count { (it.toInt() and 0xFF) > 128 }
            assertTrue(bright > size * size / 100, "$name: zu wenig Form ($bright)")
            var border = 0
            for (i in 0 until size) {
                border = maxOf(border, gray(image.gray, size, i, 0), gray(image.gray, size, 0, i),
                    gray(image.gray, size, i, size - 1), gray(image.gray, size, size - 1, i))
            }
            assertTrue(border < 16, "$name: Rand nicht dunkel ($border)")
        }
    }

    @Test
    fun `Koernungen kacheln ohne Naht und haben Struktur`() {
        for (name in BrushTextures.names.filterNot(BrushTextures::isShape)) {
            val image = BrushTextures.generate(name)!!
            val size = BrushTextures.GRAIN_SIZE
            assertEquals(size, image.width)
            // Sprung über die Naht (letzte → erste Spalte/Zeile) ist nicht größer als zwischen Nachbarn innen.
            var seam = 0.0
            var inner = 0.0
            for (i in 0 until size) {
                seam += abs(gray(image.gray, size, size - 1, i) - gray(image.gray, size, 0, i))
                seam += abs(gray(image.gray, size, i, size - 1) - gray(image.gray, size, i, 0))
                inner += abs(gray(image.gray, size, size / 2, i) - gray(image.gray, size, size / 2 + 1, i))
                inner += abs(gray(image.gray, size, i, size / 2) - gray(image.gray, size, i, size / 2 + 1))
            }
            assertTrue(seam <= inner * 1.5 + size, "$name: Naht $seam gegen innen $inner")
            val values = image.gray.map { it.toInt() and 0xFF }
            assertTrue(values.max() - values.min() > 60, "$name: zu wenig Kontrast")
        }
    }

    @Test
    fun `Ids sind fest und beginnen bei eins`() {
        val ids = BrushImageIds.all()
        assertEquals(BrushTextures.names.size, ids.size)
        assertEquals("kreide", ids[1])
        assertEquals(0, BrushImageIds.idOf(null))
        assertEquals(1, BrushImageIds.idOf("kreide"))
    }
}

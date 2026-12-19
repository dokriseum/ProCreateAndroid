package app.atelier.color

import app.atelier.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ColorNamingTest {
    @Test
    fun `Grundton und Zusatz fuer die Farbbeschreibung`() {
        assertEquals(R.string.color_name_red to null, ColorNaming.of(0xFFFF0000.toInt()))
        assertEquals(R.string.color_name_blue to R.string.color_name_dark, ColorNaming.of(0xFF000050.toInt()))
        assertEquals(R.string.color_name_black to null, ColorNaming.of(0xFF050505.toInt()))
        val text = ColorNaming.describe(0xFF000050.toInt(), { if (it == R.string.color_name_blue) "Blau" else "dunkel" }) { a, b -> "$a, $b" }
        assertEquals("Blau, dunkel", text)
    }
}

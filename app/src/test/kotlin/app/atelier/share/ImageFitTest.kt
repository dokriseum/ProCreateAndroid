package app.atelier.share

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImageFitTest {

    @Test
    fun `kleines Bild mittig in Originalgroesse`() {
        assertEquals(Placement(924, 924, 200, 200), ImageFit.place(200, 200, 2048, 2048))
    }

    @Test
    fun `grosses Bild passend verkleinert, Seitenverhaeltnis bleibt`() {
        assertEquals(Placement(0, 512, 2048, 1024), ImageFit.place(4000, 2000, 2048, 2048))
        assertEquals(Placement(274, 0, 1500, 2000), ImageFit.place(3000, 4000, 2048, 2000))
        assertEquals(Placement(0, 49, 100, 1), ImageFit.place(10000, 1, 100, 100), "nie unter 1 px")
    }

    @Test
    fun `neue Leinwand aus Bild`() {
        assertEquals(1200 to 800, ImageFit.canvasSize(1200, 800, 4096))
        assertEquals(4096 to 3072, ImageFit.canvasSize(8000, 6000, 4096))
        assertEquals(1 to 4096, ImageFit.canvasSize(1, 9000, 4096))
    }

    @Test
    fun `viele Seiten werden kleiner, bis sie in den Speicher passen`() {
        // A4 bei 144 DPI: 1190 × 1684, gut 8 MB je Seite.
        assertEquals(1684, ImageFit.pagedSide(1190, 1684, 10, 4096, 200L shl 20))
        val side = ImageFit.pagedSide(1190, 1684, 100, 4096, 200L shl 20)
        val (w, h) = ImageFit.canvasSize(1190, 1684, side)
        assertTrue(100L * w * h * 4 <= 200L shl 20)
        assertTrue(side > 800, "nur so weit wie nötig: $side")
        assertEquals(512, ImageFit.pagedSide(1190, 1684, 1000, 4096, 10L shl 20), "nie unter die Untergrenze")
    }

    @Test
    fun `Dateiname ohne unzulaessige Zeichen`() {
        assertEquals("Skizze 1_2.png", ImageFit.fileName("Skizze 1/2", "Unbenannt", "png"))
        assertEquals("Unbenannt.jpg", ImageFit.fileName("  ", "Unbenannt", "jpg"))
        assertEquals("a_b.png", ImageFit.fileName("a:b.", "x", "png"))
    }
}

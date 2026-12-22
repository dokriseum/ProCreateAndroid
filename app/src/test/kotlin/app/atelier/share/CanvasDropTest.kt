package app.atelier.share

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CanvasDropTest {
    @Test
    fun nachTypUndEndung() {
        assertEquals(CanvasDrop.Image, CanvasDrop.of("image/png", "a.png"))
        assertEquals(CanvasDrop.Image, CanvasDrop.of("application/octet-stream", "Foto.JPG"))
        assertEquals(CanvasDrop.Image, CanvasDrop.of("image/webp", null))
        assertEquals(CanvasDrop.Font, CanvasDrop.of("application/octet-stream", "Sans.ttf"))
        assertEquals(CanvasDrop.Font, CanvasDrop.of("font/otf", null))
        assertEquals(CanvasDrop.Brush, CanvasDrop.of("application/octet-stream", "Spitzen.abr"))
        assertEquals(CanvasDrop.Brush, CanvasDrop.of("application/zip", "Set.brushset"))
        assertEquals(CanvasDrop.None, CanvasDrop.of("image/vnd.adobe.photoshop", "a.psd"))
        assertEquals(CanvasDrop.None, CanvasDrop.of("application/pdf", "a.pdf"))
        assertEquals(CanvasDrop.None, CanvasDrop.of(null, null))
    }

    @Test
    fun annehmen() {
        assertTrue(CanvasDrop.accepts("image/jpeg"))
        assertTrue(CanvasDrop.accepts("application/octet-stream"))
        assertTrue(CanvasDrop.accepts("font/ttf"))
        assertFalse(CanvasDrop.accepts("text/plain"))
    }
}

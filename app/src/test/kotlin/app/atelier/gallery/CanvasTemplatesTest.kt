package app.atelier.gallery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CanvasTemplatesTest {

    @Test
    fun `Vorlagen in Pixeln wie im Referenzprodukt`() {
        val all = CanvasTemplates.all(2560, 1600).associateBy { it.kind }
        assertEquals(CanvasTemplate(TemplateKind.Screen, 2560, 1600, 132), all[TemplateKind.Screen])
        assertEquals(CanvasTemplate(TemplateKind.Square, 2048, 2048, 132), all[TemplateKind.Square])
        assertEquals(CanvasTemplate(TemplateKind.FourK, 4096, 1714, 132), all[TemplateKind.FourK])
        assertEquals(CanvasTemplate(TemplateKind.A4, 2480, 3508, 300), all[TemplateKind.A4])
        assertEquals(CanvasTemplate(TemplateKind.Photo4x6, 1800, 1200, 300), all[TemplateKind.Photo4x6])
        assertEquals(CanvasTemplate(TemplateKind.UsLetter, 2550, 3300, 300), all[TemplateKind.UsLetter])
        assertEquals(CanvasTemplate(TemplateKind.FacePaint, 2048, 2048, 132), all[TemplateKind.FacePaint])
        assertTrue(all.values.all { CanvasTemplates.valid(it.width, it.height) })
        assertEquals(4096, CanvasTemplates.all(5000, 3000).first().width, "Bildschirm auf die Höchstgröße begrenzt")
    }

    @Test
    fun `Einheiten umrechnen und Grenzen`() {
        assertEquals(1181, CanvasTemplates.toPixels(10f, SizeUnit.Cm, 300))
        assertEquals(600, CanvasTemplates.toPixels(2f, SizeUnit.In, 300))
        assertEquals(1234, CanvasTemplates.toPixels(1234.4f, SizeUnit.Px, 300))
        assertEquals(210f, CanvasTemplates.fromPixels(2480, SizeUnit.Mm, 300), 0.1f)
        assertFalse(CanvasTemplates.valid(0, 10))
        assertFalse(CanvasTemplates.valid(10, 4097))
        assertTrue(CanvasTemplates.valid(1, 4096))
    }
}

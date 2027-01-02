package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DrawingGuideTest {

    @Test
    fun fluchtpunkteHoechstensDrei() {
        var g = DrawingGuide(type = GuideType.Perspective)
        repeat(5) { g = g.addVanishing(GuidePoint(it.toFloat(), 0f)) }
        assertEquals(3, g.vanishing.size)
        g = g.moveVanishing(1, GuidePoint(9f, 9f)).removeVanishing(0)
        assertEquals(listOf(GuidePoint(9f, 9f), GuidePoint(2f, 0f)), g.vanishing)
        assertEquals(g, g.removeVanishing(7))
        assertThrows<IllegalArgumentException> { DrawingGuide(vanishing = List(4) { GuidePoint(0f, 0f) }) }
    }

    @Test
    fun ursprungStandardMitteUndZuruecksetzen() {
        val g = DrawingGuide(origin = GuidePoint(10f, 20f), rotation = 1f)
        assertEquals(GuidePoint(10f, 20f), g.originOr(100, 50))
        val reset = g.resetOrigin()
        assertEquals(GuidePoint(50f, 25f), reset.originOr(100, 50))
        assertEquals(0f, reset.rotation)
    }

    @Test
    fun segmenteBeimSpiegelnNurGerade() {
        val g = DrawingGuide()
        assertEquals(8, g.sectors)
        assertEquals(6, g.withSectors(5).sectors, "gespiegelt: nächste gerade Zahl")
        val five = g.withRotational(true).withSectors(5)
        assertEquals(5, five.sectors)
        assertEquals(6, five.withRotational(false).sectors, "zurück zum Spiegeln")
        assertEquals(32, g.withRotational(true).withSectors(31).withRotational(false).sectors)
        assertEquals(2, g.withSectors(0).sectors)
        assertEquals(32, g.withSectors(99).sectors)
        assertThrows<IllegalArgumentException> { DrawingGuide(sectors = 33) }
    }

    @Test
    fun unterstuetztNurFuerRasterebenen() {
        val doc = Document.create(DocumentId.random(), 100, 100, "Ebene 1")
        val id = doc.activeLayerId
        val on = doc.setAssisted(id, true)
        assertTrue(on.layer(id)!!.assisted)
        assertFalse(on.setAssisted(id, false).layer(id)!!.assisted)
        assertThrows<IllegalArgumentException> { Layer(LayerId(9), "G", kind = LayerKind.Group, assisted = true) }
    }
}

package app.atelier.guide

import androidx.compose.ui.geometry.Offset
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.GuidePoint
import app.atelier.core.document.GuideType
import app.atelier.core.document.SymmetryMode
import app.atelier.transform.CanvasMapping
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI

class GuideUiTest {

    /** Bildschirm = Leinwand. */
    private val identity = object : CanvasMapping {
        override fun toCanvas(screen: Offset) = screen
        override fun toScreen(canvas: Offset) = canvas
        override val scale = 1f
    }

    @Test
    fun rasterHatLinienInBeidenRichtungen() {
        val lines = guideLines(DrawingGuide(type = GuideType.Grid, gridSize = 100f), 400, 200)
        // Ursprung (200, 100): waagerecht y = 0, 100, 200 und senkrecht x = 0 … 400, jeweils mit Rand.
        val horizontal = lines.count { (a, b) -> kotlin.math.abs(a.y - b.y) < 1e-2f }
        val vertical = lines.count { (a, b) -> kotlin.math.abs(a.x - b.x) < 1e-2f }
        assertTrue(horizontal in 3..5, "waagerecht: $horizontal")
        assertTrue(vertical in 5..7, "senkrecht: $vertical")
    }

    @Test
    fun symmetrieAchsenJeModus() {
        val g = DrawingGuide(type = GuideType.Symmetry)
        assertEquals(1, guideLines(g, 100, 100).size)
        assertEquals(2, guideLines(g.copy(symmetry = SymmetryMode.Quadrant), 100, 100).size)
        assertEquals(4, guideLines(g.copy(symmetry = SymmetryMode.Radial), 100, 100).size)
    }

    @Test
    fun radialLinienFolgenDerSegmentzahl() {
        val g = DrawingGuide(type = GuideType.Symmetry, symmetry = SymmetryMode.Radial, origin = GuidePoint(40f, 30f))
        assertEquals(6, guideLines(g.withSectors(12), 100, 100).size, "12 Segmente = 6 Geraden")
        assertEquals(1, guideLines(g.withSectors(2), 100, 100).size)
        val rays = guideLines(g.withRotational(true).withSectors(5), 100, 100)
        assertEquals(5, rays.size, "ungerade: Strahlen ab dem Ursprung")
        assertTrue(rays.all { (a, _) -> a == GuidePoint(40f, 30f) })
        assertEquals(GuidePoint(rays[0].second.x, 30f), rays[0].second)
    }

    @Test
    fun ursprungZiehenUndDrehen() {
        val t = GuideEditTouch(grabPx = 20f, rotatePx = 50f, slopPx = 5f)
        val g = DrawingGuide(type = GuideType.Grid)
        t.down(Offset(100f, 50f), g, 200, 100, identity)  // Ursprung = Mitte
        val moved = t.move(Offset(140f, 60f), g, 200, 100, identity)!!
        assertEquals(GuidePoint(140f, 60f), moved.origin)
        assertNull(t.up(Offset(140f, 60f), moved, identity))

        t.down(Offset(150f, 50f), g, 200, 100, identity)  // grüner Knoten 50 px rechts
        val rotated = t.move(Offset(100f, 100f), g, 200, 100, identity)!!
        assertEquals((PI / 2).toFloat(), rotated.rotation, 1e-4f)
    }

    @Test
    fun knotenAntippenSetztZurueck() {
        val t = GuideEditTouch(grabPx = 20f, rotatePx = 50f, slopPx = 5f)
        val g = DrawingGuide(type = GuideType.Symmetry, origin = GuidePoint(30f, 30f), rotation = 1f)
        t.down(Offset(31f, 30f), g, 200, 100, identity)
        assertEquals(g.resetOrigin(), t.up(Offset(31f, 30f), g, identity))
    }

    @Test
    fun perspektiveTippenSetztUndLoeschtFluchtpunkte() {
        val t = GuideEditTouch(grabPx = 20f, rotatePx = 50f, slopPx = 5f)
        var g = DrawingGuide(type = GuideType.Perspective)
        t.down(Offset(10f, 10f), g, 200, 100, identity)
        g = t.up(Offset(10f, 10f), g, identity)!!
        assertEquals(listOf(GuidePoint(10f, 10f)), g.vanishing)
        t.down(Offset(12f, 9f), g, 200, 100, identity)
        g = t.up(Offset(12f, 9f), g, identity)!!
        assertTrue(g.vanishing.isEmpty())
    }
}

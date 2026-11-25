package app.atelier.transform

import androidx.compose.ui.geometry.Offset
import app.atelier.core.document.Interpolation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI

class TransformModelTest {

    private val source = CanvasRect(100f, 100f, 200f, 100f)
    private val start = TransformModel.initial(source)

    private fun assertNear(expected: Offset, actual: Offset, tolerance: Float = 1e-3f) {
        assertEquals(expected.x, actual.x, tolerance, "x von $actual")
        assertEquals(expected.y, actual.y, tolerance, "y von $actual")
    }

    @Test
    fun `Ausgangslage ist das Quellrechteck und unveraendert`() {
        assertEquals(listOf(Offset(100f, 100f), Offset(300f, 100f), Offset(300f, 200f), Offset(100f, 200f)), start.corners)
        assertTrue(start.isIdentity)
        assertFalse(start.translated(1f, 0f).isIdentity)
        assertNear(Offset(200f, 150f), start.center)
    }

    @Test
    fun `Netz bildet die Knoten des Quellrechtecks ab`() {
        val mesh = start.translated(10f, 20f).mesh(Interpolation.Bicubic, divisions = 2)
        assertEquals(2, mesh.cols)
        assertEquals(Interpolation.Bicubic, mesh.interpolation)
        // Knoten (1, 1) = Mitte, verschoben.
        assertEquals(210f, mesh.points[8], 1e-3f)
        assertEquals(170f, mesh.points[9], 1e-3f)
    }

    @Test
    fun `Freiform-Ecke skaliert mit fester Gegenecke, Gleichmaessig haelt das Verhaeltnis`() {
        val free = start.withHandle(2, Offset(400f, 300f), TransformMode.Freeform)
        assertNear(Offset(100f, 100f), free.corners[0])
        assertNear(Offset(400f, 300f), free.corners[2])
        val uniform = start.withHandle(2, Offset(500f, 200f), TransformMode.Uniform)
        val w = uniform.corners[1].x - uniform.corners[0].x
        val h = uniform.corners[3].y - uniform.corners[0].y
        assertEquals(2f, w / h, 1e-3f)
        assertNear(Offset(100f, 100f), uniform.corners[0])
    }

    @Test
    fun `Seitengriff in Freiform skaliert nur eine Achse`() {
        val m = start.withHandle(5, Offset(500f, 170f), TransformMode.Freeform)  // rechte Seite
        assertNear(Offset(500f, 100f), m.corners[1])
        assertNear(Offset(500f, 200f), m.corners[2])
        assertNear(Offset(100f, 200f), m.corners[3])
    }

    @Test
    fun `Verzerren bewegt eine Ecke frei und schert an der Seite`() {
        val corner = start.withHandle(1, Offset(350f, 60f), TransformMode.Distort)
        assertNear(Offset(350f, 60f), corner.corners[1])
        assertNear(Offset(100f, 100f), corner.corners[0])
        val shear = start.withHandle(4, Offset(240f, 100f), TransformMode.Distort)  // obere Seite um 40 nach rechts
        assertNear(Offset(140f, 100f), shear.corners[0])
        assertNear(Offset(340f, 100f), shear.corners[1])
        assertNear(Offset(300f, 200f), shear.corners[2])
        // Die Homographie trifft die Ecken.
        val h = corner.homography()
        assertNear(Offset(350f, 60f), h(1f, 0f))
        assertNear(Offset(100f, 200f), h(0f, 1f))
        assertNear(Offset(300f, 200f), h(1f, 1f))
    }

    @Test
    fun `Drehen Spiegeln und Einpassen`() {
        val r = start.rotated((PI / 2).toFloat())
        assertNear(Offset(250f, 50f), r.corners[0])  // (100,100) um (200,150) gedreht
        val flipped = start.flippedHorizontally()
        assertNear(Offset(300f, 100f), flipped.corners[0])
        assertNear(Offset(100f, 100f), flipped.corners[1])
        val v = start.flippedVertically()
        assertNear(Offset(100f, 200f), v.corners[0])
        val fit = start.fittedTo(1000, 1000)
        assertNear(Offset(0f, 250f), fit.corners[0])
        assertNear(Offset(1000f, 750f), fit.corners[2])
    }

    @Test
    fun `Verkruemmen beginnt mit gleichmaessigem Netz und biegt bei verschobenem Punkt`() {
        val warp = start.withWarpGrid()
        val grid = warp.warp!!
        assertEquals(16, grid.size)
        assertNear(Offset(100f, 100f), grid[0])
        assertNear(Offset(300f, 200f), grid[15])
        // Unverändertes Netz = dieselbe Abbildung wie ohne.
        assertNear(start.homography()(0.5f, 0.5f), TransformModel.bezier(grid, 0.5f, 0.5f))
        val bent = warp.withWarpPoint(5, grid[5] + Offset(0f, -60f))
        val mid = TransformModel.bezier(bent.warp!!, 1f / 3f, 1f / 3f)
        assertTrue(mid.y < TransformModel.bezier(grid, 1f / 3f, 1f / 3f).y - 10f)
        // Ecken der Fläche bleiben.
        assertNear(Offset(100f, 100f), TransformModel.bezier(bent.warp!!, 0f, 0f))
        assertNull(start.warp)
    }
}

class TransformToolTest {

    private val identity = object : CanvasMapping {
        override fun toCanvas(screen: Offset) = screen
        override fun toScreen(canvas: Offset) = canvas
        override val scale = 1f
    }
    private val changes = mutableListOf<TransformModel>()
    private val tool: TransformTool = TransformTool(1000, 800, { m: TransformModel -> changes.add(m) })

    init {
        tool.begin(TransformModel.initial(CanvasRect(100f, 100f, 200f, 100f)))
    }

    @Test
    fun `Ziehen im Rahmen verschiebt, Antippen daneben schiebt um ein Pixel`() {
        tool.onDown(Offset(200f, 150f), identity)
        tool.onMove(Offset(260f, 170f), identity)
        tool.onUp(Offset(260f, 170f), identity)
        assertEquals(Offset(160f, 120f), tool.model!!.corners[0])
        tool.onDown(Offset(900f, 140f), identity)
        tool.onUp(Offset(900f, 140f), identity)
        assertEquals(Offset(161f, 120f), tool.model!!.corners[0])
    }

    @Test
    fun `Griff ziehen skaliert, gruener Griff dreht`() {
        tool.onDown(Offset(300f, 200f), identity)  // Ecke unten rechts
        tool.onMove(Offset(400f, 300f), identity)
        tool.onUp(Offset(400f, 300f), identity)
        assertEquals(Offset(400f, 300f), tool.model!!.corners[2])
        val handle = tool.rotateHandle(identity)!!
        val center = tool.model!!.center
        tool.onDown(handle, identity)
        // Viertel im Uhrzeigersinn um die Mitte.
        val d = handle - center
        tool.onMove(Offset(center.x - d.y, center.y + d.x), identity)
        tool.onUp(Offset(center.x - d.y, center.y + d.x), identity)
        val c = tool.model!!.corners
        assertEquals(c[0].x, c[1].x, 0.5f)  // obere Seite steht jetzt senkrecht
    }

    @Test
    fun `Einrasten an der Leinwandmitte zeigt eine Hilfslinie`() {
        tool.snapping = true
        tool.onDown(Offset(200f, 150f), identity)
        tool.onMove(Offset(497f, 150f), identity)  // Mitte bei x = 497 → rastet auf 500
        assertEquals(500f, tool.model!!.center.x, 1e-3f)
        assertTrue(tool.guides.any { it.vertical && it.position == 500f })
        tool.onUp(Offset(497f, 150f), identity)
        assertTrue(tool.guides.isEmpty())
    }

    @Test
    fun `Magnetik dreht in 15-Grad-Schritten und zwei Finger skalieren`() {
        assertEquals((PI / 12).toFloat(), TransformTool.snapAngle(0.3f), 1e-4f)
        val d = TransformTool.snapDirection(Offset(100f, 3f))
        assertEquals(0f, d.y, 1e-3f)
        tool.onDown(Offset(150f, 150f), identity)
        tool.onPinch(Offset(150f, 150f), Offset(250f, 150f), identity)
        tool.onPinch(Offset(100f, 150f), Offset(300f, 150f), identity)
        tool.onUp(Offset(100f, 150f), identity)
        val c = tool.model!!.corners
        assertEquals(400f, c[1].x - c[0].x, 1e-2f)  // doppelt so breit
    }
}

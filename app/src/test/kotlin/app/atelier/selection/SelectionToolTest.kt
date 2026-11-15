package app.atelier.selection

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelectionToolTest {

    private val calls = mutableListOf<String>()
    private val polygons = mutableListOf<FloatArray>()
    private val tool = SelectionTool(
        object : SelectionActions {
            override fun selectPolygon(points: FloatArray, subtract: Boolean) {
                polygons += points
                calls += "polygon(${points.size / 2}${if (subtract) ",sub" else ""})"
            }

            override fun selectFlood(x: Float, y: Float, threshold: Float, subtract: Boolean, continuing: Boolean) {
                calls += "flood($x,$y,${"%.2f".format(java.util.Locale.ROOT, threshold)}${if (continuing) ",cont" else ""})"
            }

            override fun selectionGestureEnded() {
                calls += "end"
            }
        },
        slop = 10f,
        closeRadius = 30f,
        thresholdRange = 100f,
    )

    private fun drag(vararg points: Pair<Float, Float>) {
        tool.onDown(points[0].first, points[0].second)
        for (p in points.drop(1)) tool.onMove(p.first, p.second)
        tool.onUp(points.last().first, points.last().second)
    }

    private fun tap(x: Float, y: Float) {
        tool.onDown(x, y)
        tool.onUp(x, y)
    }

    @Test
    fun `Freihand-Lasso schliesst beim Loslassen`() {
        drag(0f to 0f, 100f to 0f, 100f to 100f, 0f to 100f)
        assertEquals(listOf("polygon(5)", "end"), calls)
        assertTrue(tool.preview.isEmpty())
    }

    @Test
    fun `Freihand-Polygon aus getippten Punkten schliesst am Startpunkt`() {
        tap(0f, 0f)
        tap(200f, 0f)
        tap(200f, 200f)
        assertTrue(calls.isEmpty())
        assertEquals(3, tool.preview.size)
        tap(10f, 10f)  // nahe am Start
        assertEquals(listOf("polygon(3)", "end"), calls)
    }

    @Test
    fun `Rechteck und Ellipse werden aufgezogen, Entfernen gilt`() {
        tool.selectMode(SelectionMode.Rectangle)
        tool.subtract = true
        drag(10f to 20f, 60f to 50f, 110f to 220f)
        assertEquals("polygon(4,sub)", calls[0])
        assertEquals(listOf(10f, 20f, 110f, 20f, 110f, 220f, 10f, 220f), polygons[0].toList())
        tool.selectMode(SelectionMode.Ellipse)
        tool.subtract = false
        tool.onDown(0f, 0f)
        tool.onMove(50f, 50f)
        tool.onSecondPointer()  // zweiter Finger: Kreis
        tool.onMove(200f, 100f)
        tool.onUp(200f, 100f)
        val circle = polygons[1]
        val xs = circle.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = circle.filterIndexed { i, _ -> i % 2 == 1 }
        assertEquals(xs.max() - xs.min(), ys.max() - ys.min(), 1f)
        assertEquals(200f, xs.max() - xs.min(), 1f)
    }

    @Test
    fun `Tippen ohne Ziehen waehlt bei Rechteck nichts`() {
        tool.selectMode(SelectionMode.Rectangle)
        tap(5f, 5f)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `Automatisch tippt die Flaeche an und aendert den Schwellwert beim Ziehen`() {
        tool.selectMode(SelectionMode.Automatic)
        drag(50f to 50f, 70f to 50f, 90f to 50f)
        assertEquals(
            listOf("flood(50.0,50.0,0.10)", "flood(50.0,50.0,0.30,cont)", "flood(50.0,50.0,0.50,cont)", "end"),
            calls,
        )
        assertEquals(0.5f, tool.threshold, 1e-4f)
    }

    @Test
    fun `Moduswechsel verwirft offene Punkte`() {
        tap(0f, 0f)
        tap(100f, 0f)
        tool.selectMode(SelectionMode.Ellipse)
        assertTrue(tool.preview.isEmpty())
        tool.selectMode(SelectionMode.Freehand)
        tap(0f, 0f)
        assertEquals(1, tool.preview.size)
    }
}

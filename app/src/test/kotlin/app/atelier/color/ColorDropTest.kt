package app.atelier.color

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColorDropTest {

    private val calls = mutableListOf<String>()
    private var fillable = true
    private val drop = ColorDrop(
        object : ColorDrop.Actions {
            override fun preview(x: Float, y: Float, threshold: Float): Boolean {
                calls += "preview($x,$y,$threshold)"
                return fillable
            }
            override fun commit() {
                calls += "commit"
            }
            override fun cancel() {
                calls += "cancel"
            }
        },
        holdMillis = 400, spanPx = 100f, slopPx = 5f,
    )

    @Test
    fun `Loslassen ueber der Leinwand fuellt sofort`() {
        drop.start(500f, 20f, 0)
        drop.move(300f, 200f, 50)
        assertTrue(drop.dragging)
        assertTrue(drop.end(onCanvas = true))
        assertEquals(listOf("preview(300.0,200.0,${ColorDrop.DEFAULT_THRESHOLD})", "commit"), calls)
        assertFalse(drop.dragging)
    }

    @Test
    fun `Loslassen ausserhalb oder auf gesperrter Ebene fuellt nicht`() {
        drop.start(500f, 20f, 0)
        assertFalse(drop.end(onCanvas = false))
        fillable = false
        drop.start(500f, 20f, 0)
        drop.move(300f, 200f, 10)
        assertFalse(drop.end(onCanvas = true))
        assertEquals(listOf("preview(300.0,200.0,${ColorDrop.DEFAULT_THRESHOLD})"), calls)
    }

    @Test
    fun `Halten startet die Vorschau, seitliches Ziehen aendert den Schwellwert`() {
        drop.start(500f, 20f, 0)
        drop.move(300f, 200f, 100)
        drop.poll(300, onCanvas = true)
        assertFalse(drop.adjusting, "noch nicht lange genug")
        drop.move(302f, 201f, 350)  // innerhalb der Toleranz: ruht weiter
        drop.poll(520, onCanvas = true)
        assertTrue(drop.adjusting)
        drop.move(352f, 230f, 600)  // 50 px nach rechts = +0,5, Vorschau bleibt am Startpunkt
        assertEquals(0.75f, drop.threshold, 1e-4f)
        drop.move(100f, 230f, 700)
        assertEquals(0f, drop.threshold)
        assertTrue(drop.end(onCanvas = true))
        assertEquals(
            listOf("preview(300.0,200.0,0.25)", "preview(300.0,200.0,0.75)", "preview(300.0,200.0,0.0)", "commit"),
            calls,
        )
        drop.start(0f, 0f, 1000)
        assertEquals(0f, drop.threshold, "Schwellwert bleibt gemerkt")
    }

    @Test
    fun `Abbrechen verwirft eine laufende Vorschau`() {
        drop.start(500f, 20f, 0)
        drop.move(300f, 200f, 0)
        drop.poll(500, onCanvas = true)
        drop.cancel()
        assertEquals(listOf("preview(300.0,200.0,0.25)", "cancel"), calls)
        assertFalse(drop.end(onCanvas = true))
        drop.start(500f, 20f, 0)
        drop.poll(1000, onCanvas = false)
        assertFalse(drop.adjusting, "über der Leiste keine Vorschau")
    }

    @Test
    fun `Gemerkter Schwellwert wird uebernommen`() {
        drop.restore(0.6f)
        assertEquals(0.6f, drop.threshold)
        drop.restore(3f)
        assertEquals(1f, drop.threshold)
    }
}

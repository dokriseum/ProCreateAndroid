package app.atelier.core.input

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI

class GestureRecognizerTest {

    private val events = mutableListOf<String>()
    private var scale = 1f
    private var rotation = 0f
    private var panX = 0f
    private var panY = 0f

    private val listener = object : GestureListener {
        override fun onTransform(focusX: Float, focusY: Float, panX: Float, panY: Float, scale: Float, rotation: Float) {
            this@GestureRecognizerTest.scale *= scale
            this@GestureRecognizerTest.rotation += rotation
            this@GestureRecognizerTest.panX += panX
            this@GestureRecognizerTest.panY += panY
            if (events.lastOrNull() != "transform") events += "transform"
        }
        override fun onTransformEnd(fit: Boolean) { events += if (fit) "fit" else "end" }
        override fun onTap(fingers: Int) { events += "tap$fingers" }
        override fun onHoldStart(fingers: Int) { events += "hold$fingers" }
        override fun onHoldEnd() { events += "holdEnd" }
        override fun onSwipeDown(fingers: Int) { events += "swipe$fingers" }
        override fun onScrub(fingers: Int) { events += "scrub$fingers" }
    }

    private val abandoned = mutableListOf<Int>()
    private val g = GestureRecognizer(touchSlop = 10f, listener = listener, onStrokeAbandoned = { abandoned += it })

    @Test
    fun `Ein Finger malt und erzeugt keine Geste`() {
        g.pointerDown(0, 100f, 100f, 0)
        assertFalse(g.isGesturePointer(0))
        g.pointerMove(0, 300f, 100f, 50)
        g.pointerUp(0, 100)
        assertTrue(events.isEmpty())
        assertTrue(abandoned.isEmpty())
    }

    @Test
    fun `Zweiter Finger kurz danach verwirft den Strich, Tipp mit zwei Fingern`() {
        g.pointerDown(0, 100f, 100f, 0)
        g.pointerDown(1, 200f, 100f, 80)
        assertEquals(listOf(0), abandoned)
        assertTrue(g.isGesturePointer(0) && g.isGesturePointer(1))
        g.pointerUp(0, 150)
        g.pointerUp(1, 170)
        assertEquals(listOf("tap2"), events)
    }

    @Test
    fun `Spaeter zweiter Finger stoert den laufenden Strich nicht`() {
        g.pointerDown(0, 100f, 100f, 0)
        g.pointerDown(1, 200f, 100f, 500)
        assertTrue(abandoned.isEmpty())
        assertFalse(g.isGesturePointer(1))
        g.pointerUp(1, 600)
        g.pointerUp(0, 700)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `Drei und vier Finger tippen`() {
        g.pointerDown(0, 100f, 100f, 0)
        g.pointerDown(1, 150f, 100f, 20)
        g.pointerDown(2, 200f, 100f, 40)
        g.pointerUp(1, 100); g.pointerUp(0, 110); g.pointerUp(2, 120)
        for (id in 0..3) g.pointerDown(id, 100f + id * 50, 300f, 1000L + id * 10)
        for (id in 0..3) g.pointerUp(id, 1100L + id)
        assertEquals(listOf("tap3", "tap4"), events)
    }

    @Test
    fun `Zu langes Liegen ist kein Tipp, sondern Halten bis zum Abheben`() {
        g.pointerDown(0, 100f, 100f, 0)
        g.pointerDown(1, 200f, 100f, 10)
        assertTrue(g.awaitingHold)
        g.poll(200)
        assertTrue(events.isEmpty())
        g.poll(g.holdDeadline)
        assertEquals(listOf("hold2"), events)
        g.pointerUp(0, 900)
        g.pointerUp(1, 910)
        assertEquals(listOf("hold2", "holdEnd"), events)
    }

    @Test
    fun `Bewegung macht aus zwei Fingern Zoom, Drehung und Verschieben`() {
        g.pointerDown(0, 100f, 100f, 0)
        g.pointerDown(1, 200f, 100f, 10)
        // auseinander: Abstand 100 → 200, Mitte bleibt
        g.pointerMove(0, 50f, 100f, 100)
        g.pointerMove(1, 250f, 100f, 110)
        assertEquals(2f, scale, 1e-4f)
        // 90° im Uhrzeigersinn um die Mitte (150, 100)
        g.pointerMove(0, 150f, 0f, 200)
        g.pointerMove(1, 150f, 200f, 210)
        assertEquals((PI / 2).toFloat(), rotation, 1e-3f)
        // beide 30 px nach unten
        g.pointerMove(0, 150f, 30f, 300)
        g.pointerMove(1, 150f, 230f, 310)
        assertEquals(30f, panY, 1e-3f)
        g.pointerUp(1, 900)
        g.pointerUp(0, 910)
        assertEquals(listOf("transform", "end"), events)
    }

    @Test
    fun `Schnelles Zusammenziehen passt ein`() {
        g.pointerDown(0, 0f, 0f, 0)
        g.pointerDown(1, 400f, 0f, 5)
        g.pointerMove(0, 100f, 0f, 60)
        g.pointerMove(1, 250f, 0f, 120)
        g.pointerUp(0, 200)
        g.pointerUp(1, 210)
        assertEquals("fit", events.last())
    }

    @Test
    fun `Langsames Zusammenziehen passt nicht ein`() {
        g.pointerDown(0, 0f, 0f, 0)
        g.pointerDown(1, 400f, 0f, 5)
        g.pointerMove(0, 100f, 0f, 400)
        g.pointerMove(1, 250f, 0f, 800)
        g.pointerUp(0, 900)
        assertEquals("end", events.last())
    }

    @Test
    fun `Drei bewegte Finger sind keine Geste`() {
        g.pointerDown(0, 0f, 0f, 0)
        g.pointerDown(1, 100f, 0f, 5)
        g.pointerDown(2, 200f, 0f, 10)
        g.pointerMove(0, 0f, 100f, 50)
        g.pointerUp(0, 80); g.pointerUp(1, 90); g.pointerUp(2, 100)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `Abbruch beendet laufende Geste ohne Tipp`() {
        g.pointerDown(0, 0f, 0f, 0)
        g.pointerDown(1, 100f, 0f, 5)
        g.pointerMove(1, 200f, 0f, 50)
        g.cancel()
        assertEquals(listOf("transform", "end"), events)
        g.pointerDown(3, 0f, 0f, 1000)  // danach wieder normal
        assertFalse(g.isGesturePointer(3))
    }

    private fun threeDown() {
        g.pointerDown(0, 100f, 100f, 0)
        g.pointerDown(1, 200f, 100f, 20)
        g.pointerDown(2, 300f, 100f, 40)
    }

    private fun moveAll(dx: Float, dy: Float, t: Long) {
        g.pointerMove(0, 100f + dx, 100f + dy, t)
        g.pointerMove(1, 200f + dx, 100f + dy, t)
        g.pointerMove(2, 300f + dx, 100f + dy, t)
    }

    @Test
    fun `Drei Finger nach unten oeffnen das Kopieren-Menue einmal`() {
        threeDown()
        for (step in 1..10) moveAll(step * 2f, step * 10f, 50L + step * 10)  // 100 px nach unten, 20 px seitlich
        g.pointerUp(0, 200)
        g.pointerUp(1, 200)
        g.pointerUp(2, 200)
        assertEquals(listOf("swipe3"), events)
    }

    @Test
    fun `Drei Finger schraeg oder kurz loesen nichts aus`() {
        threeDown()
        moveAll(60f, 70f, 100)  // zu schräg
        moveAll(30f, 40f, 120)  // zu kurz
        g.pointerUp(0, 200)
        g.pointerUp(1, 200)
        g.pointerUp(2, 200)
        assertTrue(events.isEmpty(), events.toString())
    }

    @Test
    fun `Hin und her reiben leert die Ebene`() {
        threeDown()
        moveAll(40f, 0f, 100)
        moveAll(-10f, 0f, 150)  // erste Umkehr
        assertTrue(events.isEmpty())
        moveAll(40f, 2f, 200)   // zweite Umkehr
        assertEquals(listOf("scrub3"), events)
        moveAll(-20f, 0f, 250)
        assertEquals(listOf("scrub3"), events, "nur einmal je Berührung")
    }

    @Test
    fun `Kleines Zittern ist kein Scrub`() {
        threeDown()
        moveAll(25f, 0f, 100)
        moveAll(15f, 0f, 150)  // nur 10 px zurück
        moveAll(30f, 0f, 200)
        assertTrue(events.isEmpty())
    }
}

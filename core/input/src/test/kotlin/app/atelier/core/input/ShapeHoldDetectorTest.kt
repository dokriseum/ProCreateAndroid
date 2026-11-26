package app.atelier.core.input

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShapeHoldDetectorTest {

    private fun detector() = ShapeHoldDetector(stillRadiusPx = 4f, minTravelPx = 20f)

    @Test
    fun ruhigerStiftNachBewegungLoestNachDerHaltezeitAus() {
        val d = detector()
        d.down(1, ToolType.Stylus, 0f, 0f, 0)
        d.move(1, 50f, 0f, 100)
        assertTrue(d.armed)
        assertEquals(500L, d.deadline)
        // Zittern innerhalb des Radius setzt die Frist nicht zurück.
        assertFalse(d.move(1, 52f, 1f, 300))
        assertTrue(d.move(1, 51f, 0f, 500))
        assertTrue(d.fired)
        // Nur einmal je Strich.
        assertFalse(d.move(1, 51f, 0f, 900))
        assertFalse(d.poll(1000))
    }

    @Test
    fun bewegungSetztDieFristZurueck() {
        val d = detector()
        d.down(1, ToolType.Finger, 0f, 0f, 0)
        d.move(1, 50f, 0f, 100)
        d.move(1, 60f, 0f, 450)
        assertFalse(d.poll(520))
        assertTrue(d.poll(850))
    }

    @Test
    fun ohneGenugWegOderAusgeschaltetPassiertNichts() {
        val d = detector()
        d.down(1, ToolType.Finger, 0f, 0f, 0)
        d.move(1, 3f, 0f, 10)
        assertFalse(d.armed)
        assertFalse(d.poll(5000))

        d.delayMs = 0
        d.down(2, ToolType.Stylus, 0f, 0f, 0)
        d.move(2, 80f, 0f, 10)
        assertFalse(d.armed)
        assertFalse(d.poll(5000))
    }

    @Test
    fun andereZeigerUndResetZaehlenNicht() {
        val d = detector()
        d.down(1, ToolType.Stylus, 0f, 0f, 0)
        assertFalse(d.move(7, 80f, 0f, 1000))
        d.move(1, 80f, 0f, 10)
        d.reset()
        assertEquals(-1, d.pointerId)
        assertFalse(d.poll(5000))
    }
}

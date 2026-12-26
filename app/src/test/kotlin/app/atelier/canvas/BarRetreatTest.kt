package app.atelier.canvas

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Automatisches Vollbild (Spec 13 §8.1). */
class BarRetreatTest {
    private val top = Rect(0f, 0f, 2000f, 100f)
    private val side = Rect(0f, 300f, 120f, 1200f)
    private val retreat = BarRetreat().apply {
        place(RetreatBar.Top, top)
        place(RetreatBar.Side, side)
    }

    private fun square(l: Float, t: Float, r: Float, b: Float) = listOf(Offset(l, t), Offset(r, t), Offset(r, b), Offset(l, b))

    @Test
    fun `Nur Leisten ueber der Leinwand treten zurueck`() {
        retreat.strokeRunning(square(400f, 50f, 1600f, 1250f))
        assertEquals(setOf(RetreatBar.Top), retreat.hidden)
        retreat.showAll()
        retreat.strokeRunning(square(400f, 100f, 1600f, 1300f))  // berührt die Leiste nur
        assertTrue(retreat.hidden.isEmpty())
    }

    @Test
    fun `Fuellt die Leinwand alles, gehen alle bis auf die gehaltene`() {
        retreat.hold(RetreatBar.Side, true)
        retreat.strokeRunning(null)
        assertEquals(setOf(RetreatBar.Top), retreat.hidden)
        retreat.hold(RetreatBar.Side, false)
        retreat.strokeRunning(null)
        assertEquals(setOf(RetreatBar.Top, RetreatBar.Side), retreat.hidden)
    }

    @Test
    fun `Gedrehte Leinwand neben der Ecke einer Leiste verdeckt nichts`() {
        // Raute: ihr Rahmen überschneidet die obere Leiste nicht, wohl aber den der Seitenleiste.
        val diamond = listOf(Offset(700f, 100f), Offset(1300f, 700f), Offset(700f, 1300f), Offset(100f, 700f))
        assertTrue(BarRetreat.overlaps(diamond, side))
        assertFalse(BarRetreat.overlaps(diamond, Rect(100f, 100f, 300f, 300f)))
        assertTrue(BarRetreat.overlaps(diamond, Rect(600f, 600f, 700f, 700f)))
    }

    @Test
    fun `Punkt auf einer ausgeblendeten Leiste`() {
        assertFalse(retreat.hiddenAt(Offset(50f, 50f)))
        retreat.strokeRunning(null)
        assertTrue(retreat.hiddenAt(Offset(50f, 50f)))
        assertFalse(retreat.hiddenAt(Offset(900f, 900f)))
        retreat.remove(RetreatBar.Top)
        assertFalse(retreat.hiddenAt(Offset(50f, 50f)))
    }
}

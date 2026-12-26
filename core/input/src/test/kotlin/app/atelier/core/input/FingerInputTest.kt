package app.atelier.core.input

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Druck für Finger, Größe und Deckkraft beim Schweben, Seitentasten (Spec 13 §2.1). */
class FingerInputTest {
    private val ms = 1_000_000L

    /** Strich nach rechts mit [speed] px/s über [count] Samples zu 8 ms; Druck je Sample. */
    private fun stroke(f: FingerPressure, speed: Float, count: Int = 40): List<Float> = (0 until count).map { i ->
        f.shape(0, if (i == 0) InputPhase.Down else InputPhase.Move, speed * i * 0.008f, 0f, i * 8 * ms)
    }

    @Test
    fun `langsam ist kraeftig, schnell leicht, der Anfang laeuft ein`() {
        val f = FingerPressure().apply { influence = 0.7f }
        val slow = stroke(f, 50f)
        assertEquals(FingerPressure.RAMP_START, slow.first(), 1e-5f)
        assertEquals(1f, slow.last(), 1e-5f)
        assertTrue(slow.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(0.3f, stroke(f, 4000f).last(), 0.02f)
        f.influence = 0f
        assertEquals(1f, stroke(f, 4000f).last(), 1e-5f)
        // Doppelte Pixeldichte bei doppelter Pixelgeschwindigkeit ist dieselbe Bewegung.
        f.influence = 0.7f
        val single = stroke(f, 800f).last()
        f.density = 2f
        assertEquals(single, stroke(f, 1600f).last(), 1e-4f)
    }

    @Test
    fun `Auslauf nur nach schnellem Ende, in Bewegungsrichtung und bis Druck 0`() {
        val f = FingerPressure()
        fun tail(speed: Float): List<Pair<Float, Float>> {
            stroke(f, speed)
            f.shape(0, InputPhase.Up, speed * 39 * 0.008f, 0f, 320 * ms)
            return buildList { f.tail(0) { x, _, p, _ -> add(x to p) } }
        }
        assertTrue(tail(50f).isEmpty())
        val fast = tail(1000f)
        assertEquals(FingerPressure.TAIL_POINTS, fast.size)
        assertEquals(0f, fast.last().second)
        assertTrue(fast.zipWithNext().all { (a, b) -> b.first > a.first && b.second < a.second })
        val length = tail(100_000f).last().first - 100_000f * 39 * 0.008f
        assertTrue(length <= FingerPressure.MAX_TAIL_DP + 0.1f, "begrenzt, war $length")
        assertTrue(buildList { f.tail(0) { x, _, _, _ -> add(x) } }.isEmpty(), "nur einmal je Strich")
    }

    @Test
    fun `Spreizen aendert die Groesse, gemeinsames Ziehen die Deckkraft`() {
        val h = HoverAdjust(10f)
        var scale = 1f
        var up = 0f
        fun step() = h.step({ scale *= it }, { up += it })
        assertTrue(h.down(0, 100f, 100f, 0))
        assertFalse(h.active)
        assertTrue(h.down(1, 200f, 100f, 100))
        assertFalse(h.down(2, 300f, 100f, 110), "höchstens zwei")
        h.move(1, 205f, 100f); step()
        assertEquals(1f, scale, "unter der Schwelle")
        h.move(1, 220f, 100f); step()
        h.move(1, 340f, 100f); step()
        assertEquals(2f, scale, 1e-4f)
        h.move(0, 100f, 0f); h.move(1, 340f, 0f); step()
        assertEquals(0f, up, "bleibt bei der Größe bis zum Abheben")

        h.reset()
        h.down(0, 100f, 300f, 1000); h.down(1, 200f, 300f, 1050)
        h.move(0, 100f, 280f); h.move(1, 200f, 280f); step()
        h.move(0, 100f, 230f); h.move(1, 200f, 230f); step()
        assertEquals(50f, up, 1e-4f)
    }

    @Test
    fun `spaet dazugelegte Finger verstellen nichts`() {
        val h = HoverAdjust(10f)
        h.down(0, 0f, 0f, 0)
        assertFalse(h.down(1, 100f, 0f, 1000))
        assertFalse(h.active)
        h.up(0)
        assertTrue(h.down(1, 100f, 0f, 1100))
    }

    @Test
    fun `Seitentasten melden jedes Druecken einmal`() {
        val pressed = mutableListOf<Int>()
        val b = StylusButtons { pressed += it }
        b.update(InputFlags.STYLUS_PRIMARY, 0)
        b.press(InputFlags.STYLUS_PRIMARY, 10)  // dieselbe Taste zusätzlich als Tastendruck
        b.update(InputFlags.STYLUS_PRIMARY, 200)  // bleibt gedrückt
        b.update(InputFlags.STYLUS_PRIMARY or InputFlags.STYLUS_SECONDARY, 210)
        b.update(0, 300)
        b.update(InputFlags.STYLUS_PRIMARY, 400)
        assertEquals(listOf(InputFlags.STYLUS_PRIMARY, InputFlags.STYLUS_SECONDARY, InputFlags.STYLUS_PRIMARY), pressed)
    }
}

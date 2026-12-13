package app.atelier.color

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Umfärben (R03 §1.9): Fadenkreuz schieben, Flut, Tippen übernimmt, Fertig beendet. */
class RecolorTest {

    private val calls = mutableListOf<String>()
    private var possible = true
    private val recolor = Recolor(
        object : Recolor.Actions {
            override fun preview(x: Float, y: Float, flood: Float): Boolean {
                calls += "preview($x,$y,$flood)"
                return possible
            }
            override fun commit() {
                calls += "commit"
            }
            override fun cancel() {
                calls += "cancel"
            }
        },
        slopPx = 5f,
    )

    @Test
    fun `Fadenkreuz folgt dem Finger relativ und zeigt eine Vorschau`() {
        recolor.begin(100f, 100f, flood = 0.3f)
        assertTrue(recolor.active)
        assertFalse(recolor.previewing)
        recolor.down(500f, 500f)
        recolor.move(503f, 502f)  // innerhalb des Spielraums
        assertTrue(calls.isEmpty())
        recolor.move(520f, 490f)
        assertEquals(120f, recolor.x)
        assertEquals(90f, recolor.y)
        assertEquals("preview(120.0,90.0,0.3)", calls.last())
        assertTrue(recolor.previewing)
        recolor.up()  // nach einem Zug: nichts übernehmen
        assertFalse("commit" in calls)
    }

    @Test
    fun `Tippen uebernimmt und beginnt einen neuen Durchgang`() {
        recolor.begin(0f, 0f)
        recolor.down(10f, 10f)
        recolor.up()
        assertTrue(calls.isEmpty(), "ohne Vorschau gibt es nichts zu übernehmen")
        recolor.down(10f, 10f)
        recolor.move(40f, 10f)
        recolor.up()
        recolor.down(200f, 200f)
        recolor.up()
        assertEquals("commit", calls.last())
        assertFalse(recolor.previewing)
        assertTrue(recolor.active, "neuer Durchgang")
    }

    @Test
    fun `Flut und Farbe rechnen eine stehende Vorschau neu`() {
        recolor.begin(0f, 0f, flood = 0.2f)
        recolor.changeFlood(0.5f)
        assertTrue(calls.isEmpty(), "ohne Vorschau nichts neu rechnen")
        recolor.down(0f, 0f)
        recolor.move(10f, 0f)
        recolor.changeFlood(1.4f)
        assertEquals("preview(10.0,0.0,1.0)", calls.last())
        recolor.colorChanged()
        assertEquals(3, calls.count { it.startsWith("preview") })
        recolor.previewDropped()
        recolor.colorChanged()
        assertEquals(3, calls.count { it.startsWith("preview") }, "nach Rückgängig steht keine Vorschau mehr")
    }

    @Test
    fun `Fertig uebernimmt, Abbrechen verwirft, nicht umfaerbbar zeigt nichts`() {
        recolor.begin(0f, 0f)
        recolor.down(0f, 0f)
        recolor.move(10f, 10f)
        recolor.finish()
        assertEquals("commit", calls.last())
        assertFalse(recolor.active)

        recolor.begin(0f, 0f)
        recolor.down(0f, 0f)
        recolor.move(10f, 10f)
        recolor.cancel()
        assertEquals("cancel", calls.last())

        possible = false
        recolor.begin(0f, 0f)
        recolor.down(0f, 0f)
        recolor.move(10f, 10f)
        assertFalse(recolor.previewing)
        val before = calls.size
        recolor.finish()
        assertEquals(before, calls.size, "nichts zu übernehmen")
    }
}

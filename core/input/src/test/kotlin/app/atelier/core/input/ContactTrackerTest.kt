package app.atelier.core.input

import app.atelier.core.input.ContactTracker.Decision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Beginn und Ende von Kontakten (Spec 13 §2.1). */
class ContactTrackerTest {
    private val tracker = ContactTracker()

    private fun pen(phase: InputPhase, pressure: Float, flags: Int = 0) =
        tracker.onSample(0, ToolType.Stylus, phase, pressure, flags)

    /** Verhalten eines Stifts über einen Kontakt: Druck je Sample, dazu ob das Gerät eine Druckachse nennt. */
    private fun contact(axis: Boolean, vararg pressures: Float): List<Decision> {
        tracker.useDevice(axis.hashCode()) { axis }
        return pressures.mapIndexed { i, p ->
            pen(if (i == 0) InputPhase.Down else if (i == pressures.lastIndex) InputPhase.Up else InputPhase.Move, p)
        }
    }

    // Nachgestellte Profile, keine Aufzeichnungen echter Geräte.

    @Test
    fun `Stift mit sofortigem Druck malt ab dem Aufsetzen`() {
        assertEquals(List(4) { Decision.Pass }, contact(true, 0.1f, 0.4f, 0.5f, 0.2f))
    }

    @Test
    fun `Stift mit Druck 0 ueber dem Glas beginnt erst mit Druck`() {
        assertEquals(
            listOf(Decision.Drop, Decision.Drop, Decision.Begin, Decision.Pass, Decision.Pass),
            contact(true, 0f, 0f, 0.05f, 0.4f, 0f),
        )
    }

    @Test
    fun `Stift ohne Druckachse malt mit vollem Druck`() {
        assertEquals(List(3) { Decision.FullPressure }, contact(false, 0f, 0f, 0f))
        // Feste 1 bleibt, wie sie ist, und verlangt danach Druck.
        assertEquals(List(3) { Decision.Pass }, contact(false, 1f, 1f, 1f))
        assertTrue(tracker.measuresPressure)
        assertEquals(Decision.Drop, pen(InputPhase.Down, 0f))
    }

    @Test
    fun `Druckachse ohne jeden Wert gilt nach einem Kontakt als fehlend`() {
        assertEquals(List(3) { Decision.Drop }, contact(true, 0f, 0f, 0f))
        assertEquals(List(3) { Decision.FullPressure }, contact(true, 0f, 0f, 0f))
    }

    @Test
    fun `Vorhersagen vor dem Beginn fallen weg und verraten keinen Druck`() {
        tracker.useDevice(1) { true }
        assertEquals(Decision.Drop, pen(InputPhase.Down, 0f, flags = InputFlags.TOOL_ERASE))
        assertEquals(Decision.Drop, pen(InputPhase.Move, 0.5f, flags = InputFlags.PREDICTED))
        assertEquals(Decision.Drop, pen(InputPhase.Move, 0f))
        assertEquals(Decision.Begin, pen(InputPhase.Move, 0.2f))
        assertEquals(InputFlags.TOOL_ERASE, tracker.downFlags(0), "die Belegung vom Aufsetzen gilt")
        assertEquals(Decision.Pass, pen(InputPhase.Move, 0.5f, flags = InputFlags.PREDICTED))
    }

    @Test
    fun `offene Striche schliessen je Geraet, wartende ohne Meldung`() {
        val ended = mutableListOf<Int>()
        fun close(device: Int = ContactTracker.NO_DEVICE, stylusOnly: Boolean = false) =
            tracker.closeAll(device, stylusOnly) { id, _, _, _, _, _, _, _ -> ended += id }
        tracker.useDevice(1) { true }
        tracker.eventDevice = 1
        pen(InputPhase.Down, 0.5f)
        tracker.eventDevice = 2
        tracker.onSample(3, ToolType.Finger, InputPhase.Down, 1f, 0)
        assertEquals(0, close(device = 2, stylusOnly = true))
        assertEquals(1, close(device = 2))
        assertTrue(tracker.isOpen(0), "der Finger beendet den Stiftstrich nicht")
        assertEquals(1, close())
        assertEquals(listOf(3, 0), ended)
        pen(InputPhase.Down, 0f)
        assertEquals(0, close())
        assertFalse(tracker.isOpen(0))
    }
}

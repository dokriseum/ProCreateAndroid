package app.atelier.diagnostics

import app.atelier.core.document.HistoryLabel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StepCounterTest {
    @Test
    fun `gleiche Schritte ergeben eine Zeile`() {
        val lines = mutableListOf<String>()
        val counter = StepCounter { lines += it }
        repeat(12) { counter.add(HistoryLabel.Stroke, null) }
        counter.add(HistoryLabel.Stroke, true)
        counter.add(HistoryLabel.Flatten, null)
        counter.flush()
        counter.flush()
        assertEquals(listOf("Schritt Stroke ×12", "Rückgängig Stroke", "Schritt Flatten"), lines)
    }
}

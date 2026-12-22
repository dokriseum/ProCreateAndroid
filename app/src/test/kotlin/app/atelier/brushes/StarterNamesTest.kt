package app.atelier.brushes

import app.atelier.core.brushes.StarterBrushes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StarterNamesTest {
    @Test
    fun `jeder Startpinsel und jedes Set hat einen uebersetzten Namen`() {
        assertEquals(StarterBrushes.defaultNames.keys, STARTER_NAMES.keys)
    }
}

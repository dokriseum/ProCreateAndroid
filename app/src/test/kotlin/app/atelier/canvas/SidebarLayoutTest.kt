package app.atelier.canvas

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SidebarLayoutTest {
    @Test
    fun `Regler geben nach, wenn die Hoehe nicht reicht`() {
        assertEquals(SidebarLayout.SLIDER_LENGTH, SidebarLayout.sliderLength(700.dp))
        val short = SidebarLayout.sliderLength(480.dp)
        assertTrue(short < SidebarLayout.SLIDER_LENGTH)
        assertTrue(SidebarLayout.height(short) <= 480.dp)
    }
}

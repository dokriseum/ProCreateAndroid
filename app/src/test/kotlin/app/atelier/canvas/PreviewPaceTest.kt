package app.atelier.canvas

import android.os.PowerManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PreviewPaceTest {

    @Test
    fun `kuehles Geraet zeigt jedes Bild`() {
        assertEquals(0, PreviewPace.previewRate(PowerManager.THERMAL_STATUS_NONE, powerSave = false))
        assertEquals(0, PreviewPace.previewRate(PowerManager.THERMAL_STATUS_LIGHT, powerSave = false))
    }

    @Test
    fun `Waerme und Energiesparen bremsen die Vorschau`() {
        assertEquals(60, PreviewPace.previewRate(PowerManager.THERMAL_STATUS_MODERATE, powerSave = false))
        assertEquals(30, PreviewPace.previewRate(PowerManager.THERMAL_STATUS_SEVERE, powerSave = false))
        assertEquals(30, PreviewPace.previewRate(PowerManager.THERMAL_STATUS_SHUTDOWN, powerSave = false))
        assertEquals(30, PreviewPace.previewRate(PowerManager.THERMAL_STATUS_NONE, powerSave = true))
        assertEquals(30, PreviewPace.previewRate(PowerManager.THERMAL_STATUS_MODERATE, powerSave = true))
    }
}

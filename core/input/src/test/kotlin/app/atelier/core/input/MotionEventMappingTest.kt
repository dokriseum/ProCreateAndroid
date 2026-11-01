package app.atelier.core.input

import android.view.MotionEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MotionEventMappingTest {

    @Test
    fun `Android-Werkzeuge werden abgebildet`() {
        assertEquals(ToolType.Finger, MotionEventSampler.toolTypeOf(MotionEvent.TOOL_TYPE_FINGER))
        assertEquals(ToolType.Stylus, MotionEventSampler.toolTypeOf(MotionEvent.TOOL_TYPE_STYLUS))
        assertEquals(ToolType.Eraser, MotionEventSampler.toolTypeOf(MotionEvent.TOOL_TYPE_ERASER))
        assertEquals(ToolType.Mouse, MotionEventSampler.toolTypeOf(MotionEvent.TOOL_TYPE_MOUSE))
        assertEquals(ToolType.Unknown, MotionEventSampler.toolTypeOf(MotionEvent.TOOL_TYPE_UNKNOWN))
        assertEquals(ToolType.Unknown, MotionEventSampler.toolTypeOf(99))
    }

    @Test
    fun `Seitentasten werden zu Flags`() {
        assertEquals(0, MotionEventSampler.buttonFlags(0))
        assertEquals(InputFlags.STYLUS_PRIMARY, MotionEventSampler.buttonFlags(MotionEvent.BUTTON_STYLUS_PRIMARY))
        assertEquals(
            InputFlags.STYLUS_PRIMARY or InputFlags.STYLUS_SECONDARY,
            MotionEventSampler.buttonFlags(MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY),
        )
        assertEquals(0, MotionEventSampler.buttonFlags(MotionEvent.BUTTON_PRIMARY))
    }
}

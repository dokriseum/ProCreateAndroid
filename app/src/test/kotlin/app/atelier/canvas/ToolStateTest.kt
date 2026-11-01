package app.atelier.canvas

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ToolStateTest {

    @Test
    fun `Groesse und Deckkraft gelten je Werkzeug`() {
        val state = ToolState().withSize(0.6f).withOpacity(0.3f).select(Tool.Erase).withSize(0.1f)
        assertEquals(0.1f, state.current.size)
        assertEquals(1f, state.current.opacity)
        val paint = state.select(Tool.Paint).current
        assertEquals(0.6f, paint.size)
        assertEquals(0.3f, paint.opacity)
    }

    @Test
    fun `Werte werden auf 0 bis 1 begrenzt`() {
        val state = ToolState().withSize(1.4f).withOpacity(-0.2f)
        assertEquals(1f, state.current.size)
        assertEquals(0f, state.current.opacity)
    }

    @Test
    fun `Durchmesser waechst quadratisch von 1 bis 500 px`() {
        assertEquals(ToolState.MIN_DIAMETER, ToolState.brushDiameter(0f))
        assertEquals(ToolState.MAX_DIAMETER, ToolState.brushDiameter(1f))
        assertEquals(125.75f, ToolState.brushDiameter(0.5f), 0.01f)  // untere Hälfte: feine kleine Größen
    }

    @Test
    fun `Marken umschalten, hoechstens vier`() {
        var state = ToolState()
        for (v in listOf(0.1f, 0.3f, 0.5f, 0.7f, 0.9f)) state = state.toggleSizeMark(v)
        assertEquals(listOf(0.1f, 0.3f, 0.5f, 0.7f), state.current.sizeMarks)  // die fünfte wird ignoriert
        state = state.toggleSizeMark(0.31f)  // nahe einer Marke: entfernt sie
        assertEquals(listOf(0.1f, 0.5f, 0.7f), state.current.sizeMarks)
        state = state.toggleOpacityMark(0.5f)
        assertEquals(listOf(0.5f), state.current.opacityMarks)
        assertTrue(state.select(Tool.Erase).current.sizeMarks.isEmpty())
    }

    @Test
    fun `Slider oben ist 1, unten 0`() {
        assertEquals(1f, SliderMath.valueAt(0f, 200f))
        assertEquals(0f, SliderMath.valueAt(200f, 200f))
        assertEquals(0.75f, SliderMath.valueAt(50f, 200f))
        assertEquals(50f, SliderMath.positionOf(0.75f, 200f))
        assertEquals(0f, SliderMath.valueAt(-10f, 0f))
    }

    @Test
    fun `Seitliches Wegziehen verfeinert bis auf ein Zehntel`() {
        assertEquals(1f, SliderMath.fineFactor(0f))
        assertEquals(1f, SliderMath.fineFactor(-SliderMath.FINE_START_PX))
        assertEquals(SliderMath.FINE_MIN_FACTOR, SliderMath.fineFactor(SliderMath.FINE_FULL_PX * 2), 1e-6f)
        val mid = SliderMath.fineFactor((SliderMath.FINE_START_PX + SliderMath.FINE_FULL_PX) / 2)
        assertEquals(0.55f, mid, 1e-4f)
        // 20 px nach oben auf 200 px: nahe +0,1, weit weg nur +0,01.
        assertEquals(0.6f, SliderMath.drag(0.5f, -20f, 200f, 0f), 1e-5f)
        assertEquals(0.51f, SliderMath.drag(0.5f, -20f, 200f, 1000f), 1e-5f)
        assertEquals(1f, SliderMath.drag(0.95f, -100f, 200f, 0f))
    }

    @Test
    fun `Marken rasten in der Naehe ein`() {
        val marks = listOf(0.25f, 0.8f)
        assertEquals(0.25f, SliderMath.snap(0.26f, marks))
        assertEquals(0.3f, SliderMath.snap(0.3f, marks))
        assertEquals(0.5f, SliderMath.snap(0.5f, emptyList()))
    }
}

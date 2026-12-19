package app.atelier.canvas

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.E
import kotlin.math.PI

class SingleTouchViewTest {
    private val base = CanvasViewport(scale = 1f, originX = 100f, originY = 50f)

    @Test
    fun `Verschieben folgt dem Finger`() {
        val v = SingleTouchView.drag(base, SingleTouchMode.Pan, 500f, 400f, Offset(10f, 10f), Offset(40f, -20f))
        assertEquals(130f, v.originX, 1e-3f)
        assertEquals(20f, v.originY, 1e-3f)
        assertEquals(1f, v.scale, 1e-6f)
    }

    @Test
    fun `Zoomen nach oben vergroessert um die Mitte`() {
        val v = SingleTouchView.drag(base, SingleTouchMode.Zoom, 500f, 400f, Offset(0f, 300f), Offset(0f, 300f - SingleTouchView.ZOOM_PX))
        assertEquals(E.toFloat(), v.scale, 1e-3f)
        // Der Leinwandpunkt unter der Mitte bleibt dort.
        val cx = (500f - base.originX) / base.scale
        val cy = (400f - base.originY) / base.scale
        assertEquals(500f, v.screenX(cx, cy), 1e-2f)
        assertEquals(400f, v.screenY(cx, cy), 1e-2f)
    }

    @Test
    fun `Drehen folgt dem Winkel um die Mitte`() {
        val v = SingleTouchView.drag(base, SingleTouchMode.Rotate, 500f, 400f, Offset(600f, 400f), Offset(500f, 500f))
        assertEquals((PI / 2).toFloat(), v.rotation, 1e-4f)
        assertEquals(base, SingleTouchView.drag(base, SingleTouchMode.None, 500f, 400f, Offset.Zero, Offset(5f, 5f)))
    }
}

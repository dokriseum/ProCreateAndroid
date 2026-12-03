package app.atelier.reference

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlin.math.PI

class ReferenceMathTest {

    private fun assertNear(expected: Offset, actual: Offset?) {
        requireNotNull(actual)
        assertEquals(expected.x, actual.x, 1e-3f)
        assertEquals(expected.y, actual.y, 1e-3f)
    }

    @Test
    fun eingepasstesBild() {
        // 200×100 in 400×400: Maßstab 2, oben und unten Rand.
        val box = Size(400f, 400f)
        val image = Size(200f, 100f)
        assertNear(Offset(100f, 50f), ReferenceMath.imagePoint(Offset(200f, 200f), box, image))
        assertNear(Offset(0f, 0f), ReferenceMath.imagePoint(Offset(0f, 100f), box, image))
        assertNull(ReferenceMath.imagePoint(Offset(200f, 50f), box, image), "im Rand")
    }

    @Test
    fun gezoomtVerschobenUndGedreht() {
        val box = Size(400f, 400f)
        val image = Size(200f, 200f)
        val zoomed = ReferenceView(zoom = 2f)
        assertNear(Offset(125f, 100f), ReferenceMath.imagePoint(Offset(300f, 200f), box, image, zoomed))  // Einpassen 2 × Zoom 2
        val panned = ReferenceView(pan = Offset(100f, 0f))
        assertNear(Offset(100f, 100f), ReferenceMath.imagePoint(Offset(300f, 200f), box, image, panned))
        // 90° gedreht: rechts der Mitte liegt jetzt, was oben war.
        val turned = ReferenceView(rotation = (PI / 2).toFloat())
        assertNear(Offset(100f, 50f), ReferenceMath.imagePoint(Offset(300f, 200f), box, image, turned))
    }

    @Test
    fun zoomInGrenzen() {
        val v = ReferenceView().transformed(Offset(5f, 5f), 100f, 0.1f)
        assertEquals(ReferenceView.MAX_ZOOM, v.zoom)
        assertEquals(Offset(5f, 5f), v.pan)
    }

    @Test
    fun fensterBleibtImBereichUndDocktAn() {
        val w = ReferenceWindowState(x = 100f, y = 100f, width = 300f, height = 200f)
        val moved = w.moved(-90f, 5000f, 1000f, 800f)
        assertEquals(10f, moved.x)
        assertEquals(600f, moved.y)
        assertEquals(ReferenceWindowState.DOCK_MARGIN, moved.docked(1000f).x)
        val right = w.moved(580f, 0f, 1000f, 800f).docked(1000f)
        assertEquals(1000f - 300f - ReferenceWindowState.DOCK_MARGIN, right.x)
        assertEquals(500f, w.moved(400f, 0f, 1200f, 800f).docked(1200f).x, "Mitte: kein Andocken")
        val small = w.resized(-1000f, -1000f, 1000f, 800f)
        assertEquals(ReferenceWindowState.MIN_WIDTH, small.width)
        assertEquals(ReferenceWindowState.MIN_HEIGHT, small.height)
        // Eingeklappt zählt nur die Titelleiste.
        assertEquals(800f - ReferenceWindowState.TITLE_HEIGHT, w.copy(minimized = true).moved(0f, 5000f, 1000f, 800f).y)
    }
}

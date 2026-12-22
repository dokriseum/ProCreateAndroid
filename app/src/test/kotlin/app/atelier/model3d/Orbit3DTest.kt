package app.atelier.model3d

import androidx.compose.ui.geometry.Offset
import app.atelier.core.document.Camera3D
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI

class Orbit3DTest {

    @Test
    fun wischenUeberDieHalbeHoeheDrehtUmNeunzigGrad() {
        val c = Orbit3D.orbit(Camera3D(yaw = 0f, pitch = 0f), dx = -500f, dy = 0f, height = 1000f)
        assertEquals((PI / 2).toFloat(), c.yaw, 1e-4f)
        assertEquals(0f, c.pitch, 1e-6f)
    }

    @Test
    fun neigungBleibtBegrenztUndDrehungUmlaufend() {
        val steep = Orbit3D.orbit(Camera3D(pitch = 0f), dx = 0f, dy = 5000f, height = 1000f)
        assertEquals(Camera3D.MAX_PITCH, steep.pitch, 1e-6f)
        val round = Orbit3D.orbit(Camera3D(yaw = 3f), dx = -1000f, dy = 0f, height = 1000f)
        assertTrue(round.yaw in -PI.toFloat()..PI.toFloat(), "yaw ${round.yaw}")
    }

    @Test
    fun zoomBegrenztUndEinpassenSetztZurueck() {
        val zoomed = Orbit3D.transform(Camera3D(), 0f, 0f, scale = 1000f, height = 1000f)
        assertEquals(Camera3D.MAX_ZOOM, zoomed.zoom, 1e-6f)
        val moved = Orbit3D.transform(Camera3D(), panX = 100f, panY = 100f, scale = 1f, height = 1000f)
        assertTrue(moved.panX < 0f && moved.panY > 0f, "$moved")
        val fit = Orbit3D.fit(moved.copy(yaw = 1f))
        assertEquals(1f, fit.zoom)
        assertEquals(0f, fit.panX)
        assertEquals(1f, fit.yaw)
    }

    @Test
    fun kugelansichtLiefertRichtungen() {
        val (az0, el0) = sphereDirection(Offset(100f, 100f), 200)
        assertEquals(0f, az0, 1e-3f)
        assertEquals(0f, el0, 1e-3f)
        val (azR, _) = sphereDirection(Offset(200f, 100f), 200)
        assertEquals(90f, azR, 1e-3f)
        val (_, elTop) = sphereDirection(Offset(100f, 0f), 200)
        assertEquals(90f, elTop, 1e-3f)
        // Außerhalb der Kugel: auf den Rand gezogen.
        val (azFar, elFar) = sphereDirection(Offset(-500f, 100f), 200)
        assertEquals(-90f, azFar, 1e-3f)
        assertEquals(0f, elFar, 1e-3f)
    }
}

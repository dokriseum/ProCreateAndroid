package app.atelier.engine

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Prüft die echte JNI-Brücke mit libatelier_engine.so auf Gerät/Emulator. */
@RunWith(AndroidJUnit4::class)
class EngineFacadeDeviceTest {

    @Test
    fun versionKommtAusDemNativeKern() {
        assertEquals(3, EngineFacade.engineVersion().split('.').size)
    }

    @Test
    fun lebenszyklusMitEchterOberflaeche() {
        val texture = SurfaceTexture(false).apply { setDefaultBufferSize(640, 480) }
        val surface = Surface(texture)
        val engine = EngineFacade()
        try {
            assertTrue(engine.attachSurface(surface))
            assertTrue(engine.resize(1280, 800))
            assertFalse(engine.resize(0, 800))
            engine.detachSurface()
            assertFalse(engine.resize(1280, 800))
        } finally {
            engine.close()
            surface.release()
            texture.release()
        }
        assertTrue(engine.isClosed)
    }
}

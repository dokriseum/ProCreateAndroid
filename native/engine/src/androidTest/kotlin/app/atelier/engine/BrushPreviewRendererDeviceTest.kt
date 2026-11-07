package app.atelier.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Strichvorschau über die echte JNI-Brücke (Spec 03 §1). */
@RunWith(AndroidJUnit4::class)
class BrushPreviewRendererDeviceTest {

    private fun inked(rgba: ByteArray) = (3 until rgba.size step 4).count { rgba[it].toInt() and 0xFF > 8 }

    @Test
    fun rechnetEineDeterministischeVorschauMitBild() {
        val created = BrushPreviewRenderer.create()
        assertNotNull("GPU-Kontext ohne Fenster", created)
        val renderer = created!!
        try {
            val first = renderer.render(BrushStyle(), 20f, 0xFFFFFFFF.toInt(), 200, 50)!!
            assertEquals(200 * 50 * 4, first.size)
            assertTrue(inked(first) > 300)
            assertEquals("Ecke bleibt durchsichtig", 0, first[3].toInt())
            assertArrayEquals(first, renderer.render(BrushStyle(), 20f, 0xFFFFFFFF.toInt(), 200, 50))

            val dots = BrushImage(8, 8, ByteArray(64) { if (it % 9 == 0) -1 else 0 })
            renderer.defineImage(3, dots)
            val shaped = renderer.render(BrushStyle(shape = 3, spacing = 0.5f), 20f, 0xFFFFFFFF.toInt(), 200, 50)!!
            assertTrue(inked(shaped) in 1 until inked(first))
        } finally {
            renderer.close()
        }
        assertTrue(renderer.isClosed)
    }
}

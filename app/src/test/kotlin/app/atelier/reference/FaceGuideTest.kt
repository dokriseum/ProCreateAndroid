package app.atelier.reference

import androidx.compose.ui.geometry.Offset
import com.google.ar.core.ArCoreApk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Gesichtsmalerei (R01 §10): Hilfslinien, gemerkte Texturkoordinaten, ARCore-Verfügbarkeit. */
class FaceGuideTest {

    @TempDir
    lateinit var dir: File

    /** Texturkoordinaten, in denen Punkt i bei (i / 468, 1 − i / 468) liegt. */
    private val uv = FloatArray(FaceGuide.VERTICES * 2) { k ->
        val i = k / 2
        if (k % 2 == 0) i / FaceGuide.VERTICES.toFloat() else 1f - i / FaceGuide.VERTICES.toFloat()
    }

    @Test
    fun `Linien liegen an den Texturkoordinaten, Umrisse sind geschlossen`() {
        val lines = FaceGuide.polylines(uv, 2048, 1024)
        assertEquals(FaceGuide.LOOPS.size + FaceGuide.LINES.size, lines.size)
        FaceGuide.LOOPS.forEachIndexed { n, loop ->
            val line = lines[n]
            assertEquals(loop.size + 1, line.size)
            assertEquals(line.first(), line.last())
            val i = loop[0]
            assertEquals(Offset(i / 468f * 2048, (1 - i / 468f) * 1024).x, line[0].x, 1e-2f)
            assertEquals(Offset(i / 468f * 2048, (1 - i / 468f) * 1024).y, line[0].y, 1e-2f)
        }
        val nose = lines[FaceGuide.LOOPS.size + 2]
        assertEquals(FaceGuide.LINES[2].size, nose.size)
        assertTrue(nose.first() != nose.last())
    }

    @Test
    fun `Punktnummern gehoeren zum Gesichtsnetz und wiederholen sich nicht`() {
        for (shape in FaceGuide.LOOPS + FaceGuide.LINES) {
            assertTrue(shape.all { it in 0 until FaceGuide.VERTICES })
            assertEquals(shape.size, shape.toSet().size)
        }
        // Beide Augen gleich groß, spiegelbildlich (16 Punkte), Lippen außen 20 Punkte.
        assertEquals(16, FaceGuide.LOOPS[1].size)
        assertEquals(16, FaceGuide.LOOPS[2].size)
        assertEquals(20, FaceGuide.LOOPS[3].size)
    }

    @Test
    fun `falsche Eingaben ergeben keine Linien`() {
        assertTrue(FaceGuide.polylines(FloatArray(10), 100, 100).isEmpty())
        assertTrue(FaceGuide.polylines(uv, 0, 100).isEmpty())
    }

    @Test
    fun `Texturkoordinaten werden gemerkt und wieder gelesen`() {
        val store = FaceUvStore(File(dir, "sub/face_uv.bin"))
        assertNull(store.load())
        assertTrue(store.save(uv))
        assertTrue(uv.contentEquals(store.load()))
        // Falsche Länge wird nicht gespeichert, beschädigte Dateien nicht gelesen.
        assertTrue(!store.save(FloatArray(12)))
        File(dir, "sub/face_uv.bin").writeBytes(ByteArray(7))
        assertNull(store.load())
        assertTrue(store.save(uv))
        assertTrue(uv.contentEquals(store.load()))
    }

    @Test
    fun `ARCore-Verfuegbarkeit`() {
        assertEquals(FaceSupport.Ready, FaceSupport.of(ArCoreApk.Availability.SUPPORTED_INSTALLED))
        assertEquals(FaceSupport.NeedsInstall, FaceSupport.of(ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED))
        assertEquals(FaceSupport.NeedsInstall, FaceSupport.of(ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD))
        assertEquals(FaceSupport.Checking, FaceSupport.of(ArCoreApk.Availability.UNKNOWN_CHECKING))
        assertEquals(FaceSupport.Unsupported, FaceSupport.of(ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE))
        assertEquals(FaceSupport.Unsupported, FaceSupport.of(ArCoreApk.Availability.UNKNOWN_ERROR))
        assertEquals(FaceSupport.Unsupported, FaceSupport.of(ArCoreApk.Availability.UNKNOWN_TIMED_OUT))
    }
}

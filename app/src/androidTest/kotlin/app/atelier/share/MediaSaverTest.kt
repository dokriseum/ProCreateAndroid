package app.atelier.share

import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.io.WorkStep
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.coroutines.cancellation.CancellationException

/** „In Galerie sichern" (Spec 13 §1.5): ohne Berechtigung, bei Abbruch ohne Reste. */
@RunWith(AndroidJUnit4::class)
class MediaSaverTest {
    private val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
    private val prefix = "atelier-test-${System.nanoTime()}"
    private val saved = ArrayList<Uri>()

    @After
    fun cleanUp() {
        saved.forEach { resolver.delete(it, null, null) }
    }

    private val png = ByteArrayOutputStream().also {
        Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    /** Name und Ordner der Einträge dieses Tests, auch der noch unsichtbaren. */
    private fun entries(): List<Pair<String, String>> {
        val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
        val all = MediaStore.setIncludePending(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        return resolver.query(all, columns, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("%$prefix%"), null)!!.use { c ->
            generateSequence { if (c.moveToNext()) c.getString(0) to c.getString(1) else null }.toList()
        }
    }

    @Test
    fun legtBilderAbUndMachtSieSichtbar() {
        saved += MediaSaver.save(resolver, listOf("$prefix-a.png" to png, "$prefix-b.png" to png), "image/png")
        assertEquals(2, saved.size)
        assertArrayEquals(png, resolver.openInputStream(saved[0])!!.use { it.readBytes() })
        assertEquals(listOf("Pictures/Atelier/", "Pictures/Atelier/"), entries().map { it.second })
        resolver.query(saved[0], arrayOf(MediaStore.MediaColumns.IS_PENDING), null, null, null)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
    }

    @Test
    fun abbrechenHinterlaesstKeineEintraege() {
        val stop = WorkStep { if (it >= 0.5f) throw CancellationException("Test") }
        assertThrows(CancellationException::class.java) {
            MediaSaver.save(resolver, listOf("$prefix-a.png" to png, "$prefix-b.png" to png), "image/png", stop)
        }
        assertEquals(emptyList<Any>(), entries())
    }

    @Test
    fun nurBilderUndVideosDieGalerienKennen() {
        assertTrue(listOf("image/png", "image/jpeg", "image/gif", "video/mp4").all(MediaSaver::supports))
        assertFalse(listOf("application/pdf", "image/vnd.adobe.photoshop", "application/zip").any(MediaSaver::supports))
    }
}

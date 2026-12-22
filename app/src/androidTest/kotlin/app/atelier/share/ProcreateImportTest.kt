package app.atelier.share

import android.graphics.Bitmap
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.io.formats.ImageFileKind
import app.atelier.core.io.formats.Plist
import app.atelier.core.io.formats.PlistUid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** `.procreate` aus der Galerie (Spec 09 §2): erkennen, Größe, Ebenen samt Vorschaubild-Abgleich. */
@RunWith(AndroidJUnit4::class)
class ProcreateImportTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun archive(w: Int, h: Int): ByteArray {
        val o = mutableListOf<Any?>("\$null")
        fun add(v: Any?): PlistUid { o.add(v); return PlistUid(o.size - 1) }
        val layerClass = add(mapOf("\$classname" to "SilicaLayer", "\$classes" to listOf("SilicaLayer")))
        val arrayClass = add(mapOf("\$classname" to "NSArray", "\$classes" to listOf("NSArray")))
        val docClass = add(mapOf("\$classname" to "SilicaDocument", "\$classes" to listOf("SilicaDocument")))
        val layer = add(mapOf("UUID" to add("L1"), "name" to add("Skizze"), "opacity" to 1.0, "\$class" to layerClass))
        val layers = add(mapOf("NS.objects" to listOf(layer), "\$class" to arrayClass))
        val doc = add(mapOf("size" to add("{$w, $h}"), "tileSize" to 32L, "layers" to layers, "backgroundHidden" to true,
            "\$class" to docClass))
        return Plist.writeBinary(mapOf("\$top" to mapOf("root" to doc), "\$objects" to o))
    }

    @Test
    fun procreateWirdErkanntUndGelesen() {
        val w = 40
        val h = 20
        // Linke Hälfte rot, rechte durchsichtig; Kacheln unkomprimiert (32 + 8 Spalten, eine Zeile).
        fun px(x: Int) = if (x < 20) byteArrayOf(255.toByte(), 0, 0, 255.toByte()) else ByteArray(4)
        fun tileData(col: Int): ByteArray {
            val tw = if (col == 0) 32 else 8
            return ByteArray(tw * h * 4).also { d -> for (y in 0 until h) for (x in 0 until tw) px(col * 32 + x).copyInto(d, (y * tw + x) * 4) }
        }
        val thumb = createBitmap(w, h).apply {
            val rgba = ByteArray(w * h * 4).also { d -> for (y in 0 until h) for (x in 0 until w) px(x).copyInto(d, (y * w + x) * 4) }
            copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
        }
        val png = ByteArrayOutputStream().also { thumb.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val file = File(context.cacheDir, "test.procreate")
        ZipOutputStream(file.outputStream()).use { z ->
            fun put(n: String, d: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() }
            put("Document.archive", archive(w, h))
            put("L1/0~0.chunk", tileData(0))
            put("L1/1~0.chunk", tileData(1))
            put("QuickLook/Thumbnail.png", png)
        }
        val uri = Uri.fromFile(file)
        assertEquals(ImageFileKind.Procreate, DocumentFiles.kind(context.contentResolver, uri))
        assertEquals(w to h, DocumentFiles.size(context.contentResolver, uri))
        val image = DocumentFiles.readLayered(context.contentResolver, uri, 4096, 10, backgroundName = "BG") { "Seite $it" }
        assertEquals(w, image.width)
        assertEquals(listOf("Skizze"), image.layers.map { it.name })
        val p = image.layers[0].pixels!!
        assertEquals(255, p[0].toInt() and 0xFF)
        assertEquals(0, p[(5 * w + 30) * 4 + 3].toInt())
        assertTrue((5 * w + 10).let { p[it * 4 + 3].toInt() and 0xFF } == 255)
    }

    @Test
    fun anderesZipIstKeinEbenenformat() {
        val file = File(context.cacheDir, "andere.zip")
        ZipOutputStream(file.outputStream()).use { z -> z.putNextEntry(ZipEntry("readme.txt")); z.write(ByteArray(3)); z.closeEntry() }
        assertEquals(ImageFileKind.Other, DocumentFiles.kind(context.contentResolver, Uri.fromFile(file)))
    }
}

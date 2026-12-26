package app.atelier.animation

import kotlin.coroutines.cancellation.CancellationException
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.addPage
import app.atelier.core.document.setAnimationAssist
import app.atelier.core.document.setAnimationSettings
import app.atelier.core.document.setHold
import app.atelier.engine.CanvasImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

/** Animationsexport mit den echten Encodern des Geräts (Spec 08 §6): Bildfolge, Haltedauer, Schleife. */
@RunWith(AndroidJUnit4::class)
class AnimationExportTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Drei Frames, der mittlere zwei Frames gehalten; 10 fps → 0,5 s. */
    private val doc = Document.create(DocumentId.random(), 64, 48, "1").setAnimationAssist(true).addPage("2").addPage("3")
        .setHold(LayerId(2), 2)
        .let { it.setAnimationSettings(it.animation.copy(fps = 10)) }

    /** Jeder Frame einfarbig, damit man ihn im Ergebnis wiedererkennt. */
    private val colors = mapOf(1L to 0xFFFF0000.toInt(), 2L to 0xFF00FF00.toInt(), 3L to 0xFF0000FF.toInt())

    private val render: suspend (LayerId) -> CanvasImage? = { id ->
        val c = colors.getValue(id.value)
        val rgba = ByteArray(doc.width * doc.height * 4)
        for (i in 0 until doc.width * doc.height) {
            rgba[i * 4] = (c shr 16).toByte(); rgba[i * 4 + 1] = (c shr 8).toByte(); rgba[i * 4 + 2] = c.toByte(); rgba[i * 4 + 3] = -1
        }
        CanvasImage(doc.width, doc.height, rgba)
    }

    private fun export(format: AnimationFormat, loop: Boolean = true): File {
        val file = File(context.cacheDir, "test-animation.${format.extension}")
        val options = AnimationExportOptions(format = format, fps = 10, webReady = false, loop = loop)
        assertTrue(runBlocking { AnimationExporter(doc, options).export(file, render = render) })
        return file
    }

    @Test
    fun gifEnthaeltJedenFrameEinmalMitHaltedauerAlsVerzoegerung() {
        val bytes = export(AnimationFormat.Gif).readBytes()
        assertEquals("GIF89a", String(bytes, 0, 6))
        assertEquals(64, (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8))
        val delays = mutableListOf<Int>()
        for (i in 0 until bytes.size - 5) {
            if (bytes[i] == 0x21.toByte() && bytes[i + 1] == 0xF9.toByte() && bytes[i + 2] == 4.toByte()) {
                delays += (bytes[i + 4].toInt() and 0xFF) or ((bytes[i + 5].toInt() and 0xFF) shl 8)
            }
        }
        assertEquals("gehaltener Frame dreimal so lang", listOf(10, 30, 10), delays)
        assertTrue("Schleife", String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(0xFFFF0000.toInt(), decoded.getPixel(10, 10))
    }

    @Test
    fun abbrechenHinterlaesstKeineDatei() {
        for (format in AnimationFormat.entries) {
            val file = File(context.cacheDir, "test-abbruch.${format.extension}")
            val options = AnimationExportOptions(format = format, fps = 10, webReady = false)
            var stopped = false
            try {
                runBlocking {
                    AnimationExporter(doc, options).export(file, { if (it > 0f) throw CancellationException("Test") }, render)
                }
            } catch (e: CancellationException) {
                stopped = true
            }
            assertTrue("$format: Abbruch kommt an", stopped)
            assertTrue("$format: keine halbe Datei", !file.exists())
        }
    }

    @Test
    fun einmalAbspielenOhneSchleife() {
        val bytes = export(AnimationFormat.Gif, loop = false).readBytes()
        assertTrue(!String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))
    }

    @Test
    fun apngMitBruchVerzoegerung() {
        val bytes = export(AnimationFormat.Apng).readBytes()
        assertArrayEquals(byteArrayOf(-119, 80, 78, 71), bytes.copyOfRange(0, 4))
        val text = String(bytes, Charsets.ISO_8859_1)
        assertEquals("drei Bilder", 3, Regex("fcTL").findAll(text).count())
        assertTrue(text.contains("acTL"))
        assertEquals(0xFFFF0000.toInt(), android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size).getPixel(5, 5))
    }

    @Test
    fun mp4WiederholtGehalteneFrames() {
        val file = export(AnimationFormat.Mp4)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val format = extractor.getTrackFormat(0)
            assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, format.getString(MediaFormat.KEY_MIME))
            extractor.selectTrack(0)
            var samples = 0
            var last = 0L
            while (extractor.sampleTime >= 0) {
                samples++
                last = extractor.sampleTime
                extractor.advance()
            }
            assertEquals("5 Bilder bei konstanter Bildrate (1 + 3 + 1)", 5, samples)
            assertEquals(400_000L, last)
        } finally {
            extractor.release()
        }
    }

    @Test
    fun pngJeFrameAlsZip() {
        val file = export(AnimationFormat.PngFrames)
        ZipFile(file).use { zip ->
            assertEquals(listOf("Frame 001.png", "Frame 002.png", "Frame 003.png"), zip.entries().toList().map { it.name })
        }
    }
}

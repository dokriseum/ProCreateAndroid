package app.atelier.text

import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Textsatz mit dem Android-Textstapel (Spec 08 §4). */
@RunWith(AndroidJUnit4::class)
class TextRendererTest {

    private val typeface = Typeface.DEFAULT

    private fun alpha(pixels: ByteArray, width: Int, x: Int, y: Int) = pixels[(y * width + x) * 4 + 3].toInt() and 0xFF

    @Test
    fun textLandetImRahmenInDerFarbe() {
        val content = TextContent(text = "HHHH", sizePt = 72f, color = 0xFFFF0000.toInt(), x = 20f, y = 30f)
        val box = TextRenderer.box(content, typeface, 72)
        assertEquals(20f, box.left)
        assertTrue(box.width() > 100f && box.height() > 60f)
        val pixels = TextRenderer.render(content, typeface, 72, 400, 200)
        var inked = 0
        var outside = 0
        for (y in 0 until 200) for (x in 0 until 400) {
            if (alpha(pixels, 400, x, y) > 128) {
                if (box.contains(x.toFloat(), y.toFloat())) inked++ else outside++
            }
        }
        assertTrue("Text gezeichnet", inked > 500)
        assertEquals("nichts außerhalb des Rahmens", 0, outside)
        // Rot, premultiplied, RGBA.
        val i = (0 until 400 * 200).first { pixels[it * 4 + 3].toInt() and 0xFF == 255 }
        assertEquals(255, pixels[i * 4].toInt() and 0xFF)
        assertEquals(0, pixels[i * 4 + 1].toInt() and 0xFF)
    }

    @Test
    fun umbruchbreiteBrichtZeilenUmUndGroesseFolgtDerDpi() {
        val wide = TextContent(text = "eins zwei drei vier fünf", sizePt = 24f)
        val narrow = wide.copy(wrapWidth = 80f)
        val one = TextRenderer.layout(wide, typeface, 72)
        val many = TextRenderer.layout(narrow, typeface, 72)
        assertEquals(1, one.lineCount)
        assertTrue(many.lineCount >= 3)
        assertEquals(80, many.width)
        assertEquals(2f * TextRenderer.pixelSize(wide, 72), TextRenderer.pixelSize(wide, 144), 1e-3f)
    }

    @Test
    fun rechtsNachLinksUndCjkWerdenGesetzt() {
        val arabic = TextRenderer.layout(TextContent(text = "مرحبا بالعالم", align = TextAlign.Left), typeface, 72)
        assertTrue(arabic.width > 0)
        assertEquals(Layout_DIR_RTL, arabic.getParagraphDirection(0))
        val cjk = TextRenderer.render(TextContent(text = "漢字かな", sizePt = 48f), typeface, 72, 300, 100)
        assertTrue(cjk.indices.step(4).count { cjk[it + 3].toInt() != 0 } > 100)
    }

    @Test
    fun importierteSchriftWirdErkanntUndGeladen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "fonts-test").apply { deleteRecursively() }
        val lib = FontLibrary(dir)
        // Systemschrift als „Import": die erste TTF aus /system/fonts.
        val source = File("/system/fonts").listFiles()!!.first { it.name.endsWith(".ttf") }
        val font = lib.import(source.readBytes(), "Meine Schrift.ttf")
        assertNotNull(font)
        assertTrue(lib.fonts().any { it.id == font!!.id && it.label == "Meine Schrift" })
        assertNotNull(lib.typeface(font!!.id, bold = true, italic = false))
        assertEquals(null, lib.import(ByteArray(64), "kaputt.ttf"))
        dir.deleteRecursively()
    }

    private companion object {
        const val Layout_DIR_RTL = android.text.Layout.DIR_RIGHT_TO_LEFT
    }
}

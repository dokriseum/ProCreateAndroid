package app.atelier.text

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.document.TextAlign
import app.atelier.core.io.formats.ImportedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

/** Textebenen aus PSD (Spec 13 §1.5): als Text, wenn die Schrift da ist, an derselben Stelle. */
@RunWith(AndroidJUnit4::class)
class ImportedTextLayersTest {
    private val fonts = FontLibrary(File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "keine-schriften"))

    private fun text(font: String, simple: Boolean = true) = ImportedText(
        text = "Hallo", fontName = font, sizePx = 60f, color = 0xFF112233.toInt(), align = TextAlign.Left, bold = false, italic = false,
        underline = false, uppercase = false, tracking = 0f, leading = 1.2f, left = 100f, top = 50f, wrapWidth = 0f, simple = simple,
    )

    @Test
    fun vorhandeneSchriftWirdTextAnDerselbenStelle() {
        val layers = ImportedTextLayers(fonts, 132)
        val content = layers.content(text("Roboto-Bold"))!!
        assertEquals("sans-serif", content.font)
        assertTrue(content.bold)
        assertEquals(60f, content.sizePt * 132 / 72, 0.01f)
        assertEquals(0, layers.rasterized)
        val layout = TextRenderer.layout(content, fonts.typeface(content.font, content.bold, content.italic), 132)
        val ink = android.graphics.Rect().also { layout.paint.getTextBounds("Hallo", 0, 5, it) }
        assertTrue(abs(content.x + layout.getLineLeft(0) + ink.left - 100f) < 1f)
        assertTrue(abs(content.y + layout.getLineBaseline(0) + ink.top - 50f) < 1f)
    }

    @Test
    fun fehlendeSchriftUndGemischterTextBleibenBilder() {
        val layers = ImportedTextLayers(fonts, 132)
        assertNull(layers.content(text("Unbekannt-Regular")))
        assertNull(layers.content(text("Roboto-Regular", simple = false)))
        assertEquals(setOf("Unbekannt-Regular"), layers.missing)
        assertEquals(2, layers.rasterized)
    }

    @Test
    fun namenDerSystemschriften() {
        val file = File("/system/fonts").listFiles()!!.first { it.name.startsWith("Roboto") && it.name.endsWith(".ttf") }
        val name = postScriptName(ByteBuffer.wrap(file.readBytes()))
        assertNotNull(name)
        assertTrue(name!!, name.startsWith("Roboto"))
        assertNull(postScriptName(ByteBuffer.wrap(file.readBytes().copyOf(40))))
        assertEquals(FontMatch("sans-serif", bold = true, italic = true), systemFont("Roboto-BoldItalic"))
        assertNull(systemFont("Helvetica"))
    }
}

package app.atelier.text

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import app.atelier.core.document.TextDirection
import app.atelier.core.document.TextStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Textsatz mit dem Android-Textstapel (Spec 08 §4). */
@RunWith(AndroidJUnit4::class)
class TextRendererTest {

    private val typeface: (TextStyle) -> Typeface = { Typeface.create(Typeface.DEFAULT, it.weight, it.italic) }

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
        assertNotNull(lib.typeface(font!!.id, weight = 700))
        assertTrue(lib.has(font.id) && lib.has("sans-serif") && !lib.has("file:fehlt.ttf"))
        assertEquals(null, lib.import(ByteArray(64), "kaputt.ttf"))
        dir.deleteRecursively()
    }

    private class Picture(val pixels: IntArray, val width: Int, val height: Int) {
        /** Kleinstes Rechteck um alles Deckende, wahlweise nur in einer Farbe. */
        fun ink(color: Int? = null): Rect {
            val out = Rect(width, height, 0, 0)
            pixels.forEachIndexed { i, p ->
                if (p ushr 24 > 128 && (color == null || p == color)) out.union(i % width, i / width, i % width + 1, i / width + 1)
            }
            return out
        }
    }

    private fun draw(set: TextSetting, width: Int = 700, height: Int = 500): Picture {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        set.draw(Canvas(bitmap).apply { translate(MARGIN, MARGIN) })
        return Picture(IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }, width, height)
    }

    private fun draw(content: TextContent) = draw(TextRenderer.set(content, typeface, 72))

    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    /** Alte Textebenen: nichts als der Satz, den StaticLayout vorher mit einem einzigen Stil gemacht hat. */
    @Test
    fun einheitlicherTextBleibtWieBisher() {
        val content = TextContent(text = "Alte Ebene\nbleibt gleich", sizePt = 40f, weight = 700, italic = true, tracking = 0.05f, lineSpacing = 1.3f)
        val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, 700, true)
            textSize = 40f
            color = content.color
            letterSpacing = 0.05f
        }
        val width = content.text.split('\n').maxOf { kotlin.math.ceil(android.text.Layout.getDesiredWidth(it, paint)).toInt() } + 1
        val before = android.text.StaticLayout.Builder.obtain(content.text, 0, content.text.length, paint, width)
            .setLineSpacing(0f, 1.3f).setIncludePad(true).build()
        val set = TextRenderer.set(content, typeface, 72)
        assertEquals(before.width to before.height, set.width to set.height)
        val old = draw(object : TextSetting {
            override val width = before.width
            override val height = before.height
            override fun draw(canvas: Canvas) = before.draw(canvas)
        })
        assertTrue(old.pixels.contentEquals(draw(set).pixels))
    }

    @Test
    fun bereicheMitEigenerFarbeUndGroesse() {
        val content = TextContent(text = "HHHH", sizePt = 40f, color = blue).restyled(2, 4) { it.copy(color = red, sizePt = 80f) }
        val picture = draw(content)
        val small = picture.ink(blue)
        val large = picture.ink(red)
        assertTrue(small.right < large.left)
        assertEquals(2f, large.height().toFloat() / small.height(), 0.1f)
        assertTrue("gemeinsame Grundlinie", abs(small.bottom - large.bottom) <= 1)
        val raised = draw(content.restyled(2, 4) { it.copy(baseline = 10f) })
        assertEquals("nur der Bereich, um 10 px nach oben", large.top - 10, raised.ink(red).top)
        assertEquals(small, raised.ink(blue))
    }

    @Test
    fun schnitteWerdenKraeftiger() {
        val inked = listOf(100, 400, 900).map { w -> draw(TextContent(text = "HHHH", sizePt = 72f, weight = w)).pixels.count { it ushr 24 > 128 } }
        assertTrue("$inked", inked[0] < inked[1] && inked[1] < inked[2])
    }

    /** Der eigene Setzer muss ohne Kerning dasselbe ergeben wie Android, sonst spränge Text beim ersten Kerning. */
    @Test
    fun eigenerSatzTrifftStaticLayout() {
        val long = "Der schnelle braune Fuchs, AVATAR und Wolken: fi ffl.\n\nZweiter Absatz mit Umbruch darin"
        val mixed = TextContent(text = long, sizePt = 24f).restyled(4, 12) { it.copy(sizePt = 36f, color = red) }.restyled(20, 30) { it.copy(weight = 700) }
        val cases = listOf(
            TextContent(text = "AVATAR Wolken fi", sizePt = 40f),
            TextContent(text = long, sizePt = 24f, wrapWidth = 260f, lineSpacing = 1.4f),
            TextContent(text = long, sizePt = 24f, wrapWidth = 260f, align = TextAlign.Center, underline = true),
            TextContent(text = long, sizePt = 24f, wrapWidth = 260f, align = TextAlign.Right),
            TextContent(text = long, sizePt = 24f, wrapWidth = 260f, align = TextAlign.Justify),
            mixed, mixed.copy(wrapWidth = 300f),
            TextContent(text = "Zeile\n", sizePt = 24f),
            TextContent(text = "مرحبا بالعالم", sizePt = 40f),
            TextContent(text = "abc مرحبا 123 def", sizePt = 40f, direction = TextDirection.RightToLeft, align = TextAlign.Right, wrapWidth = 500f),
            TextContent(text = "漢字とかなの文章です。次の行へ", sizePt = 40f, wrapWidth = 220f),
            TextContent(text = "Donaudampfschifffahrt", sizePt = 40f, wrapWidth = 120f),
        )
        for (content in cases) {
            val own = TextSetter(content, typeface, 72)
            val android = TextRenderer.set(content, typeface, 72)
            assertEquals("Rahmen von $content", android.width to android.height, own.width to own.height)
            val a = draw(android)
            val b = draw(own)
            // Einzelne Kantenpixel dürfen abweichen (Lage auf Bruchteile eines Pixels), Glyphen nicht.
            val off = a.pixels.indices.count { abs((a.pixels[it] ushr 24) - (b.pixels[it] ushr 24)) > 96 }
            val inked = a.pixels.count { it ushr 24 > 128 }
            assertTrue("$off von $inked Pixeln anders: $content", inked > 200 && off <= inked / 100)
        }
    }

    @Test
    fun kerningVerschiebtNurWasFolgt() {
        val plain = TextContent(text = "AVH", sizePt = 72f, color = blue).restyled(1, 3) { it.copy(color = red) }
        val before = draw(plain)
        val after = draw(plain.restyled(0, 1) { it.copy(kerning = 0.25f) })
        assertEquals(before.ink(blue), after.ink(blue))
        assertEquals((before.ink(red).left + 18).toFloat(), after.ink(red).left.toFloat(), 1f)
        assertEquals((before.ink(red).right + 18).toFloat(), after.ink(red).right.toFloat(), 1f)
        // Rechts nach links liegt das nächste Zeichen links.
        val arabic = TextContent(text = "مرحبا", sizePt = 72f)
        assertEquals(18, TextRenderer.set(arabic.restyled(1, 2) { it.copy(kerning = 0.25f) }, typeface, 72).width - TextRenderer.set(arabic, typeface, 72).width)
    }

    @Test
    fun vertikalerTextLaeuftInSpaltenVonRechtsNachLinks() {
        val one = TextContent(text = "漢字", sizePt = 60f, vertical = true).restyled(1, 2) { it.copy(color = red) }.restyled(0, 1) { it.copy(color = blue) }
        val column = draw(one)
        val first = column.ink(blue)
        val second = column.ink(red)
        assertTrue("untereinander", second.top > first.bottom - 5)
        assertEquals("in einer Flucht", first.centerX().toFloat(), second.centerX().toFloat(), 6f)
        val set = TextRenderer.set(one, typeface, 72)
        assertEquals(121, set.height)
        assertTrue(set.width < 100)

        val two = draw(one.edited("漢\n字", 2))
        assertTrue("zweite Spalte links", two.ink(red).right < two.ink(blue).left)
        assertTrue(abs(two.ink(red).top - two.ink(blue).top) < 12)
        // Umbruch nach der Spaltenlänge.
        val wrapped = TextRenderer.set(TextContent(text = "漢字漢字漢字", sizePt = 60f, vertical = true, wrapWidth = 130f), typeface, 72)
        assertEquals(130, wrapped.height)
        assertEquals(3f, wrapped.width.toFloat() / set.width, 0.05f)
    }

    @Test
    fun lateinLiegtImVertikalenTextGedreht() {
        val flat = draw(TextContent(text = "HHHH", sizePt = 60f)).ink()
        val turned = draw(TextContent(text = "HHHH", sizePt = 60f, vertical = true)).ink()
        assertEquals(flat.width().toFloat(), turned.height().toFloat(), 2f)
        assertEquals(flat.height().toFloat(), turned.width().toFloat(), 2f)
        // Die Längung „ー" steht senkrecht.
        val mark = draw(TextContent(text = "ー", sizePt = 60f, vertical = true)).ink()
        assertTrue("$mark", mark.height() > 2 * mark.width())
    }

    @Test
    fun leererTextHatEinenRahmen() {
        for (vertical in listOf(false, true)) {
            val set = TextRenderer.set(TextContent(text = "", kerning = 0.1f, vertical = vertical), typeface, 72)
            assertTrue(set.width > 0 && set.height > 0)
            draw(set)
        }
    }

    private companion object {
        const val MARGIN = 20f
        const val Layout_DIR_RTL = android.text.Layout.DIR_RIGHT_TO_LEFT
    }
}

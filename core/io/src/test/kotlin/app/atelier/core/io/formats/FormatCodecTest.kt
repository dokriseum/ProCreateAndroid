package app.atelier.core.io.formats

import app.atelier.core.document.BlendMode
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** PSD und TIFF (Spec 09 §2–3). */
class FormatCodecTest {

    private val w = 37
    private val h = 23

    /** Premultiplied Testbild: Verlauf mit gleichmäßigem Alpha [a]. */
    private fun pixels(seed: Int, a: Int = 255): ByteArray {
        val straight = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val o = (y * w + x) * 4
            straight[o] = (x * 7 + seed).toByte()
            straight[o + 1] = (y * 11 + seed).toByte()
            straight[o + 2] = ((x + y) * 3).toByte()
            straight[o + 3] = a.toByte()
        }
        return Alpha.premultiply(straight)
    }

    @Test
    fun `PackBits hin und zurueck`() {
        val rnd = Random(4)
        for (len in listOf(1, 2, 3, 127, 128, 129, 300, 1000)) {
            val src = ByteArray(len) { if (rnd.nextInt(3) == 0) rnd.nextInt().toByte() else 7 }
            val out = ByteArrayOutputStream()
            PackBits.encode(src, 0, len, out)
            val packed = out.toByteArray()
            val back = ByteArray(len)
            assertEquals(packed.size, PackBits.decode(packed, 0, packed.size, back, 0, len))
            assertArrayEquals(src, back)
        }
    }

    @Test
    fun `PSD Ebenen, Gruppen, Masken und Fuellmethoden ueberstehen Schreiben und Lesen`() {
        val mask = ByteArray(w * h) { if (it % w < w / 2) 255.toByte() else 0 }
        val image = LayeredImage(
            w, h,
            listOf(
                ImageLayer("Grund", pixels(1)),
                ImageLayer("Schatten", pixels(2, 128), parent = 3, blendMode = BlendMode.Multiply, opacity = 0.5f, clipping = true),
                ImageLayer("Größe ✓", pixels(3), parent = 3, visible = false, mask = mask, maskVisible = false),
                ImageLayer("Gruppe", null, group = true, passThrough = true),
                ImageLayer("Leer", null, group = true, blendMode = BlendMode.Screen, opacity = 0.8f),
                ImageLayer("Oben", pixels(4, 0), blendMode = BlendMode.Shade),
            ),
            composite = pixels(9),
        )
        val bytes = PsdCodec.write(image)
        assertEquals(ImageFileKind.Psd, ImageFileKind.of(bytes.copyOf(8)))
        assertEquals(w to h, PsdCodec.size(bytes))
        val back = PsdCodec.read(bytes)
        assertEquals(w, back.width)
        assertEquals(image.layers.size, back.layers.size)
        for ((a, b) in image.layers.zip(back.layers)) {
            assertEquals(a.name, b.name)
            assertEquals(a.group, b.group)
            assertEquals(a.parent, b.parent, a.name)
            assertEquals(a.visible, b.visible)
            assertEquals(a.opacity, b.opacity, 0.003f)
            assertEquals(a.clipping, b.clipping)
            assertEquals(a.passThrough, b.passThrough)
            if (a.blendMode == BlendMode.Shade) assertEquals(BlendMode.Darken, b.blendMode) else if (!a.passThrough) assertEquals(a.blendMode, b.blendMode)
            if (!a.group) assertArrayEquals(Alpha.straighten(a.pixels!!), Alpha.straighten(b.pixels!!), a.name)
            if (a.mask != null) assertArrayEquals(a.mask, b.mask) else assertNull(b.mask)
            assertEquals(a.maskVisible, b.maskVisible)
        }
        // Fertiges Bild (deckend) liegt bei
        assertArrayEquals(image.composite, back.composite)
    }

    @Test
    fun `PSD ohne Ebenen liefert das fertige Bild als Ebene, PSB wird abgelehnt`() {
        val image = LayeredImage(w, h, listOf(ImageLayer("x", pixels(5))), composite = pixels(5))
        val bytes = PsdCodec.write(image)
        // Ebenenabschnitt herausschneiden: Länge auf 0 setzen
        val head = 26 + 4 + 4
        val layerLen = ByteReader(bytes, head).len32()
        val stripped = bytes.copyOfRange(0, head) + byteArrayOf(0, 0, 0, 0) + bytes.copyOfRange(head + 4 + layerLen, bytes.size)
        val back = PsdCodec.read(stripped)
        assertEquals(1, back.layers.size)
        assertArrayEquals(pixels(5), back.layers[0].pixels)
        val psb = bytes.copyOf().also { it[5] = 2 }
        assertThrows(UnsupportedImageException::class.java) { PsdCodec.read(psb) }
    }

    @Test
    fun `TIFF 8 und 16 Bit hin und zurueck, mehrere Streifen`() {
        val tall = 150
        val src = Alpha.premultiply(ByteArray(w * tall * 4) { (it * 13).toByte() }.also { for (i in 3 until it.size step 4) it[i] = (i % 256).toByte() })
        for (sixteen in listOf(false, true)) {
            val bytes = TiffCodec.write(w, tall, src, sixteen, 300)
            assertEquals(ImageFileKind.Tiff, ImageFileKind.of(bytes))
            assertEquals(w to tall, TiffCodec.size(bytes))
            val pages = TiffCodec.read(bytes)
            assertEquals(1, pages.size)
            assertArrayEquals(Alpha.straighten(src), Alpha.straighten(pages[0].pixels), "16 Bit = $sixteen")
        }
    }

    @Test
    fun `TIFF mit LZW, PackBits und ohne Kompression, Graustufen und mehrere Seiten`() {
        val gray = ByteArray(w * h) { (it % 200).toByte() }
        val rgb = ByteArray(w * h * 3) { (it * 5).toByte() }
        val bytes = buildTiff(
            listOf(
                Page(w, h, 1, 1, lzwEncode(gray)),          // Graustufen, LZW
                Page(w, h, 3, 2, packBits(rgb)),            // RGB, PackBits
                Page(w, h, 3, 2, rgb, compression = 1),     // RGB, roh
            ),
        )
        val pages = TiffCodec.read(bytes)
        assertEquals(3, pages.size)
        for (i in 0 until w * h) {
            assertEquals(gray[i], pages[0].pixels[i * 4])
            assertEquals(255.toByte(), pages[0].pixels[i * 4 + 3])
            for (c in 0..2) {
                assertEquals(rgb[i * 3 + c], pages[1].pixels[i * 4 + c])
                assertEquals(rgb[i * 3 + c], pages[2].pixels[i * 4 + c])
            }
        }
    }

    @Test
    fun `Dateiart und Dateinamen fuer Ebenen`() {
        assertEquals(ImageFileKind.Pdf, ImageFileKind.of("%PDF-1.7".toByteArray()))
        assertEquals(ImageFileKind.Other, ImageFileKind.of(byteArrayOf(1, 2)))
        assertEquals(listOf("Bild-1.png", "Bild-2.png"), layerFileNames("Bild", 2, "png"))
        assertEquals("a_b-1.png", layerFileNames("a/b", 1, "png")[0])
        val image = LayeredImage(w, h, listOf(ImageLayer("a", pixels(1), parent = 1), ImageLayer("g", null, group = true)))
        assertEquals(0, image.subtreeStart(1))
        assertTrue(image.isInside(0, 1))
        assertFalse(image.isInside(1, 0))
    }

    // --- kleine TIFF-Erzeugung für den Lesetest (Big-Endian, je Seite ein Streifen) ---

    internal class Page(val w: Int, val h: Int, val samples: Int, val photometric: Int, val data: ByteArray, val compression: Int = -1)

    internal fun buildTiff(pages: List<Page>): ByteArray {
        val out = ByteWriter(littleEndian = false)
        out.ascii("MM"); out.u16(42); out.u32(8)
        var pos = 8
        pages.forEachIndexed { index, p ->
            val compression = if (p.compression > 0) p.compression else if (p.samples == 1) 5 else 32773
            val entries = 8
            val ifdSize = 2 + entries * 12 + 4
            val bitsAt = pos + ifdSize
            val dataAt = bitsAt + 8
            val next = if (index == pages.lastIndex) 0 else dataAt + p.data.size + (p.data.size and 1)
            out.u16(entries)
            fun e(tag: Int, type: Int, count: Int, v: Int) {
                out.u16(tag); out.u16(type); out.u32(count)
                if (type == 3 && count == 1) { out.u16(v); out.u16(0) } else out.u32(v)
            }
            e(256, 3, 1, p.w); e(257, 3, 1, p.h)
            if (p.samples == 1) e(258, 3, 1, 8) else e(258, 3, p.samples, bitsAt)
            e(259, 3, 1, compression); e(262, 3, 1, p.photometric)
            e(273, 4, 1, dataAt); e(277, 3, 1, p.samples); e(279, 4, 1, p.data.size)
            out.u32(next)
            repeat(4) { out.u16(8) }
            out.bytes(p.data)
            if (p.data.size and 1 == 1) out.u8(0)
            pos = next
        }
        return out.toByteArray()
    }

    internal fun packBits(src: ByteArray): ByteArray = ByteArrayOutputStream().also { PackBits.encode(src, 0, src.size, it) }.toByteArray()

    /** LZW nach TIFF 6.0, nur für den Test. */
    internal fun lzwEncode(src: ByteArray): ByteArray {
        val bits = ArrayList<Boolean>()
        var width = 9
        fun put(code: Int) { for (k in width - 1 downTo 0) bits += (code shr k) and 1 == 1 }
        var table = HashMap<String, Int>()
        fun reset() { table = HashMap(); for (i in 0 until 256) table[i.toChar().toString()] = i }
        reset()
        var next = 258
        put(256)
        var w = ""
        for (b in src) {
            val c = (b.toInt() and 0xFF).toChar()
            val wc = w + c
            if (table.containsKey(wc)) { w = wc; continue }
            put(table.getValue(w))
            table[wc] = next++
            if (next == 512 || next == 1024 || next == 2048) width++
            if (next >= 4094) { put(256); reset(); next = 258; width = 9 }
            w = c.toString()
        }
        if (w.isNotEmpty()) put(table.getValue(w))
        put(257)
        val out = ByteArray((bits.size + 7) / 8)
        bits.forEachIndexed { i, bit -> if (bit) out[i / 8] = (out[i / 8].toInt() or (0x80 shr (i % 8))).toByte() }
        return out
    }
}

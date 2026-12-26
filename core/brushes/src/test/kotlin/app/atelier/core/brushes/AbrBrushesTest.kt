package app.atelier.core.brushes

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException

class AbrBrushesTest {

    internal fun tip(w: Int, h: Int) = ByteArray(w * h) { ((it % w) * 255 / (w - 1)).toByte() }

    /** Grenzen, Tiefe 8, Kompression und Bild (PackBits als Literal-Läufe je Zeile). */
    private fun DataOutputStream.sampled(w: Int, h: Int, px: ByteArray, rle: Boolean) {
        writeInt(0); writeInt(0); writeInt(h); writeInt(w)
        writeShort(8)
        writeByte(if (rle) 1 else 0)
        if (!rle) { write(px); return }
        val rows = (0 until h).map { y ->
            val row = px.copyOfRange(y * w, (y + 1) * w)
            ByteArrayOutputStream().also { o ->
                var i = 0
                while (i < w) {
                    val n = minOf(128, w - i)
                    o.write(n - 1); o.write(row, i, n); i += n
                }
            }.toByteArray()
        }
        rows.forEach { writeShort(it.size) }
        rows.forEach { write(it) }
    }

    private fun bytes(block: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    internal fun version2(px: ByteArray): ByteArray {
        return bytes {
            writeShort(2); writeShort(3)
            // berechnete Spitze wird übergangen
            writeShort(1); writeInt(4); writeInt(0)
            for (rle in listOf(false, true)) {
                val body = bytes {
                    writeInt(0); writeShort(25)
                    val name = if (rle) "Kohle" else "Fleck"
                    writeInt(name.length + 1); writeChars(name); writeShort(0)
                    writeByte(1); repeat(4) { writeShort(0) }
                    sampled(10, 6, px, rle)
                }
                writeShort(2); writeInt(body.size); write(body)
            }
        }
    }

    @Test
    fun version2MitNamenUndAbstand() {
        val px = tip(10, 6)
        val abr = version2(px)
        assertTrue(AbrBrushes.looksLike(abr))
        val c = BrushArchive.read(abr, "Meine Spitzen")
        assertEquals("Meine Spitzen", c.setName)
        assertEquals(listOf("Fleck", "Kohle"), c.brushes.map { it.brush.name })
        c.brushes.forEach { e ->
            val img = e.images.getValue(BrushArchive.Slot.Shape)
            assertEquals(10, img.width)
            assertEquals(6, img.height)
            assertTrue(px.contentEquals(img.gray))
            assertEquals(0.25f, e.brush.style.spacing, 1e-6f)
        }
    }

    internal fun version6(px: ByteArray): ByteArray {
        fun item(key: String) = bytes {
            writeByte(key.length); writeBytes(key)
            write(ByteArray(47 - 1 - key.length))
            sampled(4, 3, px, rle = false)
        }
        val items = listOf("u-1".padEnd(36, '0'), "u-2".padEnd(36, '0')).map(::item)
        val samp = bytes { items.forEach { writeInt(it.size); write(it); repeat((4 - it.size % 4) % 4) { writeByte(0) } } }
        fun text(s: String) = bytes { writeInt(s.length + 1); writeChars(s); writeShort(0) }
        val desc = bytes {
            write(ByteArray(10))
            for ((n, k, sp) in listOf(Triple("Erste", "u-1", 50.0), Triple("Zweite", "u-2", 10.0))) {
                writeBytes("Nm  TEXT"); write(text(n))
                writeBytes("Nm  TEXT"); write(text("Spitzenname"))
                writeBytes("SpcnUntF#Prc"); writeLong(sp.toRawBits())
                writeBytes("sampledDataTEXT"); write(text(k.padEnd(36, '0')))
            }
        }
        return bytes {
            writeShort(6); writeShort(1)
            for ((key, data) in listOf("samp" to samp, "patt" to ByteArray(3), "desc" to desc)) {
                writeBytes("8BIM"); writeBytes(key); writeInt(data.size); write(data)
                repeat((4 - data.size % 4) % 4) { writeByte(0) }
            }
        }
    }

    @Test
    fun version6MitDeskriptorNamen() {
        val px = tip(4, 3)
        val abr = version6(px)
        assertTrue(AbrBrushes.looksLike(abr))
        val c = AbrBrushes.read(abr, null)
        assertEquals("", c.setName)
        assertEquals(listOf("Erste", "Zweite"), c.brushes.map { it.brush.name })
        assertEquals(listOf(0.5f, 0.1f), c.brushes.map { it.brush.style.spacing })
        assertTrue(px.contentEquals(c.brushes[0].images.getValue(BrushArchive.Slot.Shape).gray))
    }

    @Test
    fun einzelneSpitzeOhneNameUndFehler() {
        val one = bytes {
            writeShort(1); writeShort(1)
            val body = bytes { writeInt(0); writeShort(0); writeByte(1); repeat(4) { writeShort(0) }; sampled(3, 3, tip(3, 3), false) }
            writeShort(2); writeInt(body.size); write(body)
        }
        val c = AbrBrushes.read(one)
        assertNull(c.setName)
        assertEquals("Spitze 1", c.brushes.single().brush.name)
        assertFalse(AbrBrushes.looksLike(byteArrayOf(0, 6, 0, 1, 'X'.code.toByte(), 0, 0, 0)))
        assertFalse(AbrBrushes.looksLike("PK\u0003\u0004xxxx".toByteArray()))
        assertThrows<IOException> { AbrBrushes.read(one.copyOf(one.size - 4)) }
        assertThrows<IOException> { AbrBrushes.read(bytes { writeShort(2); writeShort(1); writeShort(1); writeInt(4); writeInt(0) }) }
    }
}

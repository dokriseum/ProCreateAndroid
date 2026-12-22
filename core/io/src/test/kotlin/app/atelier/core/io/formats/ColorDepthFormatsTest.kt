package app.atelier.core.io.formats

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/** Druckmodell, CMYK-TIFF und 16-Bit-Dateien (Spec 01 §2, 05 §4, 09 §2). */
class ColorDepthFormatsTest {

    private fun assertNear(expected: Float, actual: Float, tolerance: Float = 1e-3f, label: String = "") =
        assertTrue(kotlin.math.abs(expected - actual) <= tolerance, "$label: erwartet $expected, war $actual")

    @Test
    fun `Druckmodell rechnet dieselben Werte wie der Kern`() {
        // Dieselben Zahlen prüft native GpuDeepColor.DruckmodellBekannteWerte (color_proof.h).
        val m = CmykModel.Coated
        val white = m.separate(1f, 1f, 1f)
        for (c in 0 until 4) assertNear(0f, white[c], 1e-6f, "Weiß $c")
        val black = m.separate(0f, 0f, 0f)
        for (c in 0 until 3) assertNear(2f / 3f, black[c], 1e-5f, "Tiefschwarz $c")
        assertEquals(1f, black[3])
        val grey = m.separate(0.5f, 0.5f, 0.5f)
        assertNear(0.0095f, grey[0], label = "Grau C")
        assertEquals(0f, grey[1])
        assertNear(0.6370f, grey[3], label = "Grau K")
        val greyProof = m.proof(0.5f, 0.5f, 0.5f)
        assertNear(0.5000f, greyProof[0]); assertNear(0.4956f, greyProof[1]); assertNear(0.4981f, greyProof[2])
        val orange = m.separate(0.9f, 0.6f, 0.2f)
        assertNear(0.3947f, orange[1]); assertNear(0.8280f, orange[2]); assertNear(0.1377f, orange[3])
        val orangeProof = m.proof(0.9f, 0.6f, 0.2f)
        assertNear(0.8598f, orangeProof[0]); assertNear(0.5911f, orangeProof[1]); assertNear(0.1835f, orangeProof[2])
        val blue = m.proof(0f, 0f, 1f)
        assertNear(0.180f, blue[0]); assertNear(0.573f, blue[2])
        // Ungestrichen: höchstens 260 % Farbauftrag, stumpfere Volltöne.
        val deep = CmykModel.Uncoated.separate(0f, 0f, 0f)
        assertNear(2.6f, deep.sum(), 1e-4f, "Gesamtauftrag")
        assertTrue(CmykModel.Uncoated.proof(1f, 0f, 0f)[0] < CmykModel.Coated.proof(1f, 0f, 0f)[0])
    }

    @Test
    fun `CMYK-TIFF liegt auf weissem Papier und liest sich zurueck`() {
        // 3 × 1: Rot, halb transparentes Schwarz (premultiplied 0,0,0,128), ganz transparent.
        val px = byteArrayOf(-1, 0, 0, -1, 0, 0, 0, -128, 0, 0, 0, 0)
        val bytes = TiffCodec.writeCmyk(3, 1, px, null, CmykModel.Coated, sixteenBit = false, dpi = 300)
        val raster = rawImage(bytes)
        assertEquals(4, raster.samples)
        val red = IntArray(4) { raster.getSample(0, 0, it) }
        val expected = CmykModel.Coated.separate(1f, 0f, 0f).map { Math.round(it * 255f) }
        assertEquals(expected, red.toList())
        assertEquals(listOf(0, 0, 0, 0), IntArray(4) { raster.getSample(2, 0, it) }.toList()) { "transparent = Papier" }
        assertTrue(raster.getSample(1, 0, 3) in 1..254) { "halb Schwarz auf Weiß = Grau" }

        val pages = TiffCodec.read(bytes)
        assertEquals(1, pages.size)
        val back = pages[0].pixels
        assertTrue((back[0].toInt() and 0xFF) > 200 && (back[1].toInt() and 0xFF) < 60) { "Rot bleibt rot" }
        assertEquals(listOf(255, 255, 255, 255), (8 until 12).map { back[it].toInt() and 0xFF })

        val sixteen = TiffCodec.writeCmyk(3, 1, px, null, CmykModel.Coated, sixteenBit = true, dpi = 300)
        val raster16 = rawImage(sixteen)
        assertEquals(16, raster16.bits)
        assertEquals(Math.round(CmykModel.Coated.separate(1f, 0f, 0f)[1] * 65535f), raster16.getSample(0, 0, 1))
    }

    /** 2 × 1 RGBA16F: 0,50048828125 (zwischen zwei 8-Bit-Stufen), 0,25, 0,5, 1 | halb deckendes Weiß. */
    private val half = byteArrayOf(
        0x01, 0x38, 0x00, 0x34, 0x00, 0x38, 0x00, 0x3C,
        0x00, 0x38, 0x00, 0x38, 0x00, 0x38, 0x00, 0x38,
    )

    @Test
    fun `16-Bit-TIFF und -PNG behalten die volle Tiefe`() {
        for ((name, bytes) in listOf(
            "TIFF" to TiffCodec.writeHalf(2, 1, half, 300),
            "PNG" to Png16Encoder.encodeHalf(2, 1, half, 300),
        )) {
            val raster = rawImage(bytes)
            assertEquals(16, raster.bits, name)
            assertEquals(32800, raster.getSample(0, 0, 0), name)  // 8 Bit ergäbe 128 · 257 = 32896
            assertEquals(Math.round(0.25f * 65535f), raster.getSample(0, 0, 1), name)
            assertEquals(65535, raster.getSample(0, 0, 3), name)
            // Gerades Alpha: premultiplied 0,5 bei Alpha 0,5 → Weiß.
            assertEquals(65535, raster.getSample(1, 0, 0), name)
            assertEquals(32768, raster.getSample(1, 0, 3), name)
        }
    }

    @Test
    fun `16-Bit-PNG aus 8-Bit-Pixeln erweitert die Werte`() {
        val png = Png16Encoder.encode(1, 1, byteArrayOf(10, 20, 30, -1), 132)
        val raster = rawImage(png)
        assertEquals(listOf(10 * 257, 20 * 257, 30 * 257, 65535), IntArray(4) { raster.getSample(0, 0, it) }.toList())
    }

    /** Rohwerte einer geschriebenen Datei, unabhängig von den Lesern der App. */
    private class Raw(val width: Int, val samples: Int, val bits: Int, val data: IntArray) {
        fun getSample(x: Int, y: Int, s: Int) = data[(y * width + x) * samples + s]
    }

    private fun inflate(bytes: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        val inflater = Inflater()
        inflater.setInput(bytes)
        var n = 0
        while (n < size && !inflater.finished()) n += inflater.inflate(out, n, size - n)
        inflater.end()
        return out
    }

    private fun rawImage(bytes: ByteArray): Raw = if (bytes[0] == 'I'.code.toByte()) rawTiff(bytes) else rawPng(bytes)

    private fun rawTiff(bytes: ByteArray): Raw {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val ifd = b.getInt(4)
        val tags = HashMap<Int, Int>()
        val counts = HashMap<Int, Int>()
        for (i in 0 until b.getShort(ifd).toInt()) {
            val e = ifd + 2 + i * 12
            val tag = b.getShort(e).toInt() and 0xFFFF
            val type = b.getShort(e + 2).toInt()
            counts[tag] = b.getInt(e + 4)
            tags[tag] = if (type == 3 && counts[tag] == 1) b.getShort(e + 8).toInt() and 0xFFFF else b.getInt(e + 8)
        }
        val width = tags[256]!!; val height = tags[257]!!; val samples = tags[277]!!
        val bits = b.getShort(tags[258]!!).toInt()
        assertEquals(1, counts[273], "ein Streifen")
        val raw = inflate(bytes.copyOfRange(tags[273]!!, tags[273]!! + tags[279]!!), width * height * samples * bits / 8)
        val rb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val data = IntArray(width * height * samples) { if (bits == 16) rb.getShort(it * 2).toInt() and 0xFFFF else raw[it].toInt() and 0xFF }
        return Raw(width, samples, bits, data)
    }

    private fun rawPng(bytes: ByteArray): Raw {
        val chunks = pngChunks(bytes).toMap()
        val ihdr = ByteBuffer.wrap(chunks.getValue("IHDR"))
        val width = ihdr.getInt(0); val height = ihdr.getInt(4)
        val bits = ihdr.get(8).toInt()
        assertEquals(6, ihdr.get(9).toInt())
        val bpp = 4 * bits / 8
        val stride = width * bpp
        val raw = inflate(chunks.getValue("IDAT"), height * (stride + 1))
        val data = IntArray(width * height * 4)
        for (y in 0 until height) {
            val row = ByteArray(stride)
            val base = y * (stride + 1)
            assertEquals(1, raw[base].toInt(), "Sub-Filter")
            for (x in 0 until stride) row[x] = (raw[base + 1 + x] + if (x >= bpp) row[x - bpp] else 0).toByte()
            for (i in 0 until width * 4) {
                data[y * width * 4 + i] = ((row[i * 2].toInt() and 0xFF) shl 8) or (row[i * 2 + 1].toInt() and 0xFF)
            }
        }
        return Raw(width, 4, bits, data)
    }
}

package app.atelier.core.io.formats

import app.atelier.core.io.palette.Palette
import app.atelier.core.io.palette.PaletteCodecs
import app.atelier.core.io.palette.PaletteColor
import app.atelier.core.io.palette.PaletteFormat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.util.Base64

/** Kein Leser stürzt an abgeschnittenen oder veränderten Dateien ab (Spec 13 §1.5). */
class DamagedFilesTest {
    private val io = { e: Throwable -> e is IOException }
    private val model = { e: Throwable -> e is ModelImportException }
    private fun px(w: Int, h: Int, seed: Int) = ByteArray(w * h * 4) { i -> if (i % 4 == 3) -1 else ((i / 4 % w) * seed + i / 9).toByte() }

    private val layered = LayeredImage(
        24, 16,
        listOf(
            ImageLayer("Grund", pixels = px(24, 16, 3)),
            ImageLayer("Oben", pixels = px(24, 16, 7), opacity = 0.5f, mask = ByteArray(24 * 16) { it.toByte() }),
        ),
        composite = px(24, 16, 5),
    )

    @Test
    fun psd() = Fuzz.check("PSD", listOf(PsdCodec.write(layered), PsdBuilder.cmyk(), PsdBuilder.text()), 2400, io) { PsdCodec.read(it) }

    @Test
    fun tiff() = Fuzz.check(
        "TIFF",
        listOf(TiffCodec.write(24, 16, px(24, 16, 3), sixteenBit = false, dpi = 132), TiffCodec.write(24, 16, px(24, 16, 3), sixteenBit = true, dpi = 132), handmadeTiff()), 2400, io,
    ) { TiffCodec.read(it) }

    private fun handmadeTiff(): ByteArray = FormatCodecTest().run {
        val gray = ByteArray(200) { (it % 90).toByte() }
        val rgb = ByteArray(600) { (it * 5).toByte() }
        buildTiff(
            listOf(
                FormatCodecTest.Page(20, 10, 1, 1, lzwEncode(gray)), FormatCodecTest.Page(20, 10, 3, 2, packBits(rgb)),
                FormatCodecTest.Page(20, 10, 3, 2, rgb, compression = 1),
            ),
        )
    }

    @Test
    fun procreate() {
        val seed = zipOf(ProcreateDocumentTest().build(group = true, withMask = true).entries)
        Fuzz.check("Procreate", listOf(seed), 1200, io) { ProcreateDocument.read(ZipEntries.read(it), decodePng = null, backgroundName = "H") }
        // Auch mit heilem ZIP: einzelne Teile beschädigt.
        val parts = ProcreateDocumentTest().build(group = true, withMask = true).entries
        for ((name, data) in parts.entries.take(3)) {
            Fuzz.check("Procreate $name", listOf(data), 500, io) {
                ProcreateDocument.read(parts + (name to it), decodePng = null, backgroundName = "H")
            }
        }
    }

    @Test
    fun plist() {
        val map = mapOf("a" to 1L, "b" to listOf("x", 2.5, true, byteArrayOf(1, 2, 3)), "c" to mapOf("d" to "ä".repeat(20)))
        val xml = "<?xml version=\"1.0\"?><plist version=\"1.0\"><dict><key>n</key><array><string>A &amp; B</string><integer>3</integer><true/></array></dict></plist>"
        Fuzz.check("Plist", listOf(Plist.writeBinary(map), xml.toByteArray()), 4000, io) { Plist.parse(it) }
    }

    @Test
    fun entpacker() {
        val data = ByteArray(4000) { (it / 7 % 50).toByte() }
        Fuzz.check("LZO", listOf(TestLzo.compress(data)), 4000, io) { Lzo1x.decompress(it, 8000) }
        val lz4 = byteArrayOf(0x04, 0x22, 0x4D, 0x18, 0x60, 0x40, 0x00, 9, 0, 0, 0, 0x4F, 1, 2, 3, 4, 4, 0, 10, 0, 0, 0, 0, 0)
        Fuzz.check("LZ4", listOf(lz4), 4000, io) { Lz4.decompressFrame(it, 1000) }
    }

    @Test
    fun paletten() {
        val palette = Palette.create("Test", listOf(PaletteColor.of(0xFFFF0000.toInt(), "Rot"), PaletteColor.of(-1, "Weiß"))).withSlot(4, PaletteColor.of(0xFF102030.toInt(), "Nacht"))
        for (format in PaletteFormat.entries) {
            Fuzz.check("Palette $format", listOf(PaletteCodecs.encode(palette, format)), 1500, io) { PaletteCodecs.decode(it, "x") }
        }
    }

    @Test
    fun modelle() {
        val obj = """
            mtllib q.mtl
            v -1 -1 0
            v 1 -1 0
            v 1 1 0
            v -1 1 0
            vt 0 0
            vt 1 1
            vn 0 0 1
            usemtl Holz
            f 1/1/1 2/2/1 3/2/1 4/1/1
            f -4 -2 -1
        """.trimIndent().toByteArray()
        val mtl = "newmtl Holz\nKd 0.5 0.25 0\nNs 98\nPr 0.8\n".toByteArray()
        Fuzz.check("OBJ", listOf(obj), 3000, model) { ObjParser.parse(it.decodeToString()) { mtl } }
        Fuzz.check("MTL", listOf(mtl), 1000, model) { m -> ObjParser.parse(obj.decodeToString()) { m } }

        val bin = java.nio.ByteBuffer.allocate(42).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            for (f in floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)) putFloat(f)
            putShort(0); putShort(1); putShort(2)
        }.array()
        val gltf = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"children":[1]},{"mesh":0,"scale":[2,2,2]}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1}]}],
            "buffers":[{"byteLength":42,"uri":"data:application/octet-stream;base64,${Base64.getEncoder().encodeToString(bin)}"}],
            "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":6}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}]}"""
        Fuzz.check("glTF", listOf(gltf.toByteArray()), 4000, model) { GltfParser.parseGltf(it.decodeToString()) }
        val mesh = ModelPacker.pack(GltfParser.parseGltf(gltf)).mesh
        Fuzz.check("GLB", listOf(GlbWriter.write(mesh, byteArrayOf(1, 2, 3, 4))), 4000, model) { GltfParser.parseGlb(it) }
    }

    @Test
    fun `riesige Masse werden vor dem Reservieren abgelehnt`() {
        val psd = PsdBuilder.build(4, 2, 3, emptyList(), List(3) { ByteArray(8) })
        for (i in 14..21) psd[i] = 0  // Höhe und Breite
        psd[16] = 0x75; psd[17] = 0x30; psd[20] = 0x75; psd[21] = 0x30  // 30000 × 30000
        assertThrows<IOException> { PsdCodec.read(psd) }
    }
}

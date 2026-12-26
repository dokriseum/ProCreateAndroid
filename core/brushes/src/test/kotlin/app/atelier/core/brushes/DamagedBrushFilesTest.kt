package app.atelier.core.brushes

import app.atelier.core.io.formats.Fuzz
import app.atelier.engine.BrushImage
import org.junit.jupiter.api.Test
import java.io.IOException

/** Kein Pinselleser stürzt an abgeschnittenen oder veränderten Dateien ab (Spec 13 §1.5). */
class DamagedBrushFilesTest {
    private val io = { e: Throwable -> e is IOException }
    private val image = BrushImage(16, 12, ByteArray(16 * 12) { (it * 7).toByte() })

    @Test
    fun png() = Fuzz.check("PNG", listOf(GrayPng.encode(image)), 4000, io) { GrayPng.decode(it) }

    @Test
    fun abr() = AbrBrushesTest().run {
        Fuzz.check("ABR", listOf(version2(tip(10, 6)), version6(tip(4, 3))), 4000, io) { BrushArchive.read(it) }
    }

    @Test
    fun eigenesFormat() {
        val lib = StarterBrushes.library()
        val own = lib.brush("start-zeichenkohle")!!.copy(shape = "custom")
        val brush = BrushArchive.writeBrush(own, { image }, byteArrayOf(1, 2))
        val set = BrushArchive.writeSet(lib.sets.first().name, listOf(own, own.copy(id = "zwei")), { image }) { null }
        Fuzz.check("atbrush", listOf(brush, set), 2500, io) { BrushArchive.read(it) }
    }

    @Test
    fun fremdesFormat() = ProcreateBrushesTest().run {
        val plist = "<plist version=\"1.0\"><dict><key>name</key><string>S</string><key>brushes</key><array><string>B</string></array></dict></plist>"
        val brush = archive(mapOf("name" to "Kohle", "plotSpacing" to 0.25, "shapeCount" to 3L))
        val files = mapOf("brushset.plist" to plist.toByteArray(), "A/Brush.archive" to brush, "A/Shape.png" to GrayPng.encode(image), "B/Brush.archive" to brush)
        Fuzz.check("brushset", listOf(zip(files)), 2500, io) { BrushArchive.read(it) }
        Fuzz.check("Brush.archive", listOf(brush), 2500, io) { BrushArchive.read(zip(mapOf("Brush.archive" to it))) }
        Fuzz.check("brushset.plist", listOf(plist.toByteArray()), 500, io) { BrushArchive.read(zip(files + ("brushset.plist" to it))) }
    }
}

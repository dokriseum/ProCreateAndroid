package app.atelier.core.brushes

import app.atelier.engine.BrushImage
import app.atelier.engine.BrushStyle
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Eigene Pinseldateien `.atbrush` / `.atbrushset` (Spec 09 §4). */
class BrushArchiveTest {

    @TempDir
    lateinit var dir: File

    private val library = StarterBrushes.library()
    private fun builtIn(name: String) = BrushTextures.generate(name)

    private val custom = BrushImage(4, 3, ByteArray(12) { (it * 20).toByte() })

    private fun entries(bytes: ByteArray): List<String> = ZipInputStream(bytes.inputStream()).use { zip ->
        generateSequence { zip.nextEntry }.map { it.name }.toList()
    }

    @Test
    fun `PNG geht verlustfrei hin und zurueck und Farbe wird zu Grau`() {
        val image = BrushTextures.generate("kreide")!!
        val back = GrayPng.decode(GrayPng.encode(image))
        assertEquals(image.width, back.width)
        assertArrayEquals(image.gray, back.gray)
        assertThrows<IOException> { GrayPng.decode(byteArrayOf(1, 2, 3)) }
    }

    @Test
    fun `Pinsel mit eingebauten Bildern geht verlustfrei hin und zurueck`() {
        val brush = library.brush("start-zeichenkohle")!!.withResetPoint(5L)
        val bytes = BrushArchive.writeBrush(brush, ::builtIn, preview = byteArrayOf(9, 9))
        assertEquals(listOf("brush.json", "shape.png", "grain.png", "preview.png"), entries(bytes))
        val contents = BrushArchive.read(bytes)
        assertNull(contents.setName)
        val entry = contents.brushes.single()
        val stored = mutableListOf<BrushImage>()
        val back = BrushArchive.resolve(entry, ::builtIn) { img, _ -> stored += img; "nie" }
        assertTrue(stored.isEmpty(), "gleiche Bilder nutzen die eingebauten")
        assertEquals(brush.copy(resetPoint = null), back)
    }

    @Test
    fun `fremde Bilder werden eigene, Dual Brush behaelt beide Teile`() {
        val store = BrushImageStore(File(dir, "bilder"))
        val (lib, id) = library.combine("start-zeichenkohle", "start-weiche-kohle")!!
        val dual = lib.brush(id)!!.copy(shape = "form-0000000000000000")
        val images = mapOf("form-0000000000000000" to custom)
        val bytes = BrushArchive.writeBrush(dual, { images[it] ?: builtIn(it) })
        val entry = BrushArchive.read(bytes).brushes.single()
        val back = BrushArchive.resolve(entry, ::builtIn, store::save)
        val name = back.shape!!
        assertTrue(BrushTextures.isCustom(name) && BrushTextures.isShape(name), name)
        assertArrayEquals(custom.gray, store.load(name)!!.gray)
        assertEquals(listOf(name), store.names())
        assertEquals(dual.dual, back.dual, "zweiter Teil mit eingebauter Körnung")
        assertEquals(name, BrushArchive.resolve(entry, ::builtIn, store::save).shape, "gleiches Bild, gleicher Name")
    }

    @Test
    fun `Sets behalten Name und Reihenfolge`() {
        val set = library.sets[1]
        val brushes = set.brushIds.map { library.brush(it)!! }
        val bytes = BrushArchive.writeSet(set.name, brushes, ::builtIn)
        val contents = BrushArchive.read(bytes)
        assertEquals(set.name, contents.setName)
        assertEquals(brushes.map { it.name }, contents.brushes.map { it.brush.name })
        val (imported, setId) = library.importBrushes(contents.setName, contents.brushes.map { BrushArchive.resolve(it, ::builtIn) { _, _ -> "x" } })!!
        val newSet = imported.set(setId)!!
        assertEquals(set.name, newSet.name)
        assertEquals(brushes.size, newSet.brushIds.size)
        assertTrue(newSet.brushIds.none { it in library.brushes }, "neue Ids")
        assertEquals(brushes[0].style, imported.brush(newSet.brushIds[0])!!.style)
    }

    @Test
    fun `einzelne Pinsel landen im Set Importiert`() {
        val brush = library.brush("start-fineliner")!!
        val (once, setId) = library.importBrushes(null, listOf(brush))!!
        assertEquals(BrushLibrary.IMPORTED_SET, once.set(setId)!!.name)
        val (twice, again) = once.importBrushes(null, listOf(brush.copy(name = "  ")))!!
        assertEquals(setId, again, "dasselbe Set")
        assertEquals(2, twice.set(setId)!!.brushIds.size)
        assertEquals(BrushLibrary.DEFAULT_BRUSH_NAME, twice.brush(twice.set(setId)!!.brushIds[1])!!.name)
        assertNull(library.importBrushes(null, emptyList()))
    }

    @Test
    fun `kaputte und fremde Dateien werden abgelehnt`() {
        assertThrows<IOException> { BrushArchive.read(byteArrayOf(1, 2, 3)) }
        fun zip(vararg files: Pair<String, String>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
            return out.toByteArray()
        }
        assertThrows<IOException> { BrushArchive.read(zip("readme.txt" to "hallo")) }
        assertThrows<IOException> { BrushArchive.read(zip("brush.json" to "{kein json")) }
        assertThrows<IOException> { BrushArchive.read(zip("brush.json" to "{\"format\":\"anders\",\"version\":1,\"brush\":{\"id\":\"a\",\"name\":\"b\"}}")) }
        assertThrows<IOException> { BrushArchive.read(zip("set.json" to "{\"format\":\"atelier-brush-set\",\"name\":\"S\",\"brushes\":[\"fehlt.atbrush\"]}")) }
        // Neuere Version eines bekannten Formats: nicht raten.
        assertThrows<IOException> { BrushArchive.read(zip("brush.json" to "{\"format\":\"atelier-brush\",\"version\":99,\"brush\":{\"id\":\"a\",\"name\":\"b\"}}")) }
        // Minimaldatei ohne Bilder: liest sich mit Standardwerten.
        val minimal = BrushArchive.read(zip("brush.json" to "{\"format\":\"atelier-brush\",\"version\":1,\"brush\":{\"id\":\"a\",\"name\":\"Neu\",\"shape\":\"kreide\",\"grain\":\"form-0123456789abcdef\"}}"))
        val resolved = BrushArchive.resolve(minimal.brushes.single(), ::builtIn) { _, _ -> "nie" }
        assertEquals("kreide", resolved.shape, "eingebauter Name ohne PNG bleibt")
        assertNull(resolved.grain, "eigenes Bild ohne PNG fällt weg")
        assertEquals(BrushStyle(), resolved.style)
    }

    @Test
    fun `Dateinamen sind sicher`() {
        assertEquals("Skizze 1_2", BrushArchive.fileStem("Skizze 1/2"))
        assertEquals("Pinsel", BrushArchive.fileStem("  "))
    }
}

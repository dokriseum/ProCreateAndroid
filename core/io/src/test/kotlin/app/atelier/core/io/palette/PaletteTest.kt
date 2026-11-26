package app.atelier.core.io.palette

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.system.measureTimeMillis

/** Paletten (Spec 05 §1.5): Modell, Speicher, Dateiformate, Farbextraktion. */
class PaletteTest {

    @TempDir
    lateinit var dir: File

    private val red = PaletteColor.of(0xFFFF0000.toInt(), "Rot")
    private val teal = PaletteColor.of(0xFF208080.toInt())
    private val sample = Palette.create("Test", listOf(red, teal)).withSlot(4, PaletteColor.of(0xFF102030.toInt(), "Nacht"))

    @Test
    fun `Felder in ganzen Zeilen, mindestens 30 und immer eins frei`() {
        val p = Palette.create("P")
        assertEquals(30, p.slots.size)
        assertEquals(0, p.firstEmpty)
        val full = (0 until 30).fold(p) { acc, i -> acc.withSlot(i, PaletteColor.of(i)) }
        assertEquals(40, full.slots.size)
        assertEquals(30, full.firstEmpty)
        // Leeren hinten kürzt die Liste wieder.
        assertEquals(29, full.withSlot(29, null).colors.size)
        assertEquals(5, sample.colors.size)
        assertNull(sample.colors[2])
    }

    @Test
    fun `Bibliothek - Standard, Duplizieren, Loeschen`() {
        val a = Palette.create("A")
        val b = Palette.create("B")
        var lib = PaletteLibrary().add(a).add(b)
        assertEquals(listOf("B", "A"), lib.palettes.map { it.name })
        assertEquals(a.id, lib.default!!.id)
        lib = lib.setDefault(b.id).duplicate(b.id, "B Kopie")
        assertEquals(listOf("B", "B Kopie", "A"), lib.palettes.map { it.name })
        lib = lib.remove(b.id)
        assertEquals("B Kopie", lib.default!!.name)
    }

    @Test
    fun `Speicher - Start, Rundweg, Unlesbares beiseite`() {
        val file = File(dir, "palettes.json")
        val store = PaletteStore(file, "Start")
        val start = store.load()
        assertEquals("Start", start.default!!.name)
        assertEquals(30, start.default!!.filled.size)
        val lib = start.add(sample)
        store.save(lib)
        assertEquals(lib, store.load())
        file.writeText("{kaputt")
        assertEquals("Start", store.load().default!!.name)
        assertTrue(File(dir, "palettes.json.unlesbar").exists())
    }

    @Test
    fun `Rundweg aller Formate`() {
        for (format in PaletteFormat.entries) {
            val bytes = PaletteCodecs.encode(sample, format)
            assertEquals(format, PaletteCodecs.detect(bytes), "$format erkannt")
            val back = PaletteCodecs.decode(bytes, "Datei")
            assertEquals(sample.filled.map { it.argb }, back.filled.map { it.argb }, "$format Farben")
            assertEquals("Rot", back.filled[0].name, "$format Name")
            if (format != PaletteFormat.Aco) assertEquals("Test", back.name, "$format Palettenname")
        }
        // Nur das eigene Format behält leere Felder.
        assertEquals(sample.colors, PaletteCodecs.decode(PaletteCodecs.encode(sample, PaletteFormat.Atelier), "x").colors)
    }

    @Test
    fun `GPL von Hand und fremde Farbmodelle`() {
        val gpl = "GIMP Palette\nName: Erde\nColumns: 4\n# Kommentar\n 10  20  30\tDunkel\n255 255 255\n"
        val p = PaletteCodecs.decode(gpl.toByteArray(), "x")
        assertEquals("Erde", p.name)
        assertEquals(listOf(0xFF0A141E.toInt(), 0xFFFFFFFF.toInt()), p.filled.map { it.argb })
        assertEquals("Dunkel", p.filled[0].name)
        assertNull(p.filled[1].name)
        // CMYK ohne Profil, Lab und Grau.
        assertEquals(0xFF00FFFF.toInt(), PaletteColorSpace.fromCmyk(1f, 0f, 0f, 0f))
        assertEquals(0xFFFFFFFF.toInt(), PaletteColorSpace.fromLab(100f, 0f, 0f))
        val lab = PaletteColorSpace.toLab(0xFF3366CC.toInt())
        assertEquals(0xFF3366CC.toInt(), PaletteColorSpace.fromLab(lab[0], lab[1], lab[2]))
    }

    @Test
    fun `Unbekanntes und Kaputtes wird abgelehnt`() {
        assertThrows(IOException::class.java) { PaletteCodecs.decode("hallo".toByteArray(), "x") }
        val ase = PaletteCodecs.encode(sample, PaletteFormat.Ase)
        assertThrows(IOException::class.java) { PaletteCodecs.decode(ase.copyOf(ase.size - 9), "x") }
        assertThrows(IOException::class.java) { PaletteCodecs.decode("GIMP Palette\nName: leer\n".toByteArray(), "x") }
    }

    @Test
    fun `Extraktion findet die Hauptfarben und ist schnell genug`() {
        // 2048 × 1536 Pixel: halb Rot, ein Viertel Blau, ein Viertel Grün mit leichtem Rauschen.
        val w = 2048
        val h = 1536
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val n = (i * 2654435761L ushr 28).toInt() and 7
            when {
                x < w / 2 -> PaletteColorSpace.rgb((240 + n) / 255f, n / 255f, n / 255f)
                y < h / 2 -> PaletteColorSpace.rgb(n / 255f, n / 255f, (240 + n) / 255f)
                else -> PaletteColorSpace.rgb(n / 255f, (200 + n) / 255f, n / 255f)
            }
        }
        var colors: List<Int> = emptyList()
        val ms = measureTimeMillis { colors = PaletteExtractor.extract(pixels) }
        assertTrue(ms < 1000, "$ms ms")
        assertTrue(colors.size in 3..30)
        fun close(a: Int, b: Int) = (0..2).all { abs(((a shr (it * 8)) and 0xFF) - ((b shr (it * 8)) and 0xFF)) < 24 }
        assertTrue(close(colors[0], 0xFFF40404.toInt()), "Rot zuerst: %08X".format(colors[0]))
        assertTrue(colors.any { close(it, 0xFF0404F4.toInt()) })
        assertTrue(colors.any { close(it, 0xFF04CC04.toInt()) })
        // Gleiches Bild, gleiche Palette; durchsichtige Pixel zählen nicht.
        assertEquals(colors, PaletteExtractor.extract(pixels))
        assertEquals(emptyList<Int>(), PaletteExtractor.extract(IntArray(100)))
        assertEquals(1, PaletteExtractor.extract(IntArray(100) { 0xFF123456.toInt() }).size)
    }
}

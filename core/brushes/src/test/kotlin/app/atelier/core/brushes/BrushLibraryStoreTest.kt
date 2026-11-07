package app.atelier.core.brushes

import app.atelier.engine.BrushStyle
import app.atelier.engine.BrushTool
import app.atelier.engine.RenderMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class BrushLibraryStoreTest {

    @TempDir
    lateinit var dir: File

    private val file get() = File(dir, "pinsel/bibliothek.json")

    @Test
    fun `ohne Datei gibt es die Startbibliothek`() {
        assertEquals(StarterBrushes.library(), BrushLibraryStore(file).load())
        assertFalse(file.exists(), "Laden schreibt nichts")
    }

    @Test
    fun `Speichern und Laden ergeben dieselbe Bibliothek`() {
        val library = StarterBrushes.library()
            .select(BrushTool.Paint, "start-gras")
            .pin("start-aquarell")
            .remember("start-gras", BrushTool.Smudge, ToolValues(0.4f, 0.2f, listOf(0.4f), listOf(0.2f, 0.5f)))
            .duplicate("start-spachtel")
            .addSet("Eigene")
        val store = BrushLibraryStore(file)
        store.save(library)
        assertEquals(library, store.load())
        assertFalse(File(file.parentFile, file.name + ".neu").exists())
    }

    @Test
    fun `Standardwerte werden weggelassen, Format und Version nie`() {
        val text = BrushLibraryStore.encode(StarterBrushes.library())
        assertTrue("\"format\": \"atelier-brush-library\"" in text)
        assertTrue("\"version\": 2" in text)
        val fineliner = text.substringAfter("\"start-fineliner\": {").substringBefore("\"size\"")
        assertFalse("grainScale" in fineliner, fineliner)
        assertTrue("\"hardness\": 1.0" in fineliner)
    }

    @Test
    fun `unbekannte Felder werden uebergangen`() {
        val text = BrushLibraryStore.encode(StarterBrushes.library()).replaceFirst("{", "{\n  \"zukunft\": [1, 2],")
        assertEquals(StarterBrushes.library(), BrushLibraryStore.decode(text))
    }

    @Test
    fun `unlesbare oder neuere Dateien bleiben liegen`() {
        file.parentFile.mkdirs()
        for (content in listOf(
            "kein json",
            BrushLibraryStore.encode(StarterBrushes.library()).replace("\"version\": 2", "\"version\": 99"),
            BrushLibraryStore.encode(StarterBrushes.library()).replace("\"count\": 3", "\"count\": 99"),
        )) {
            file.writeText(content)
            assertEquals(StarterBrushes.library(), BrushLibraryStore(file).load())
            val aside = File(file.parentFile, file.name + ".unlesbar")
            assertEquals(content, aside.readText())
            assertFalse(file.exists())
        }
    }

    @Test
    fun `Dateien der Version 1 werden umgeschrieben`() {
        val v1 = """
            {
              "format": "atelier-brush-library",
              "version": 1,
              "sets": [{"id": "s", "name": "S", "brushIds": ["a", "b"]}],
              "brushes": {
                "a": {"id": "a", "name": "A", "style": {"minDiameterRatio": 1.0, "hardness": 1.0}},
                "b": {"id": "b", "name": "B"}
              }
            }
        """.trimIndent()
        val library = BrushLibraryStore.decode(v1)
        assertEquals(2, library.version)
        assertEquals(0f, library.brush("a")!!.style.dynamics.size.pressure)
        assertEquals(1f, library.brush("a")!!.style.hardness)
        assertEquals(0.85f, library.brush("b")!!.style.dynamics.size.pressure, 1e-6f)
    }

    @Test
    fun `Pinselparameter ueberstehen den Weg durch die Datei`() {
        val brush = Brush(
            "b", "Test", BrushStyle(renderMode = RenderMode.HeavyGlaze, scatter = 0.25f, count = 4), "fleck", "rauh",
        )
        val library = BrushLibrary(sets = listOf(BrushSet("s", "S", listOf("b"))), brushes = mapOf("b" to brush))
        assertEquals(library, BrushLibraryStore.decode(BrushLibraryStore.encode(library)))
    }
}

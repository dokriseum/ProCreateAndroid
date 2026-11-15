package app.atelier.core.brushes

import app.atelier.engine.BrushTool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StarterBrushesTest {

    private val library = StarterBrushes.library()

    @Test
    fun `hundertfuenfzig Pinsel in achtzehn Sets`() {
        assertEquals(150, library.brushes.size)
        assertEquals(18, library.sets.size)
        library.sets.forEach { assertTrue(it.brushIds.size in 8..9, "${it.name}: ${it.brushIds.size}") }
        assertEquals(150, library.sets.flatMap { it.brushIds }.toSet().size)
        assertTrue(library.brushes.keys.all { it.matches(Regex("start-[a-z0-9-]+")) }, "Ids ohne Sonderzeichen")
        assertEquals(StarterBrushes.LEVEL, library.starterLevel)
    }

    @Test
    fun `die ersten dreissig bleiben unveraendert an ihrem Platz`() {
        val first = listOf("start-set-skizze", "start-set-tusche", "start-set-malen", "start-set-airbrush",
            "start-set-struktur", "start-set-kohle-kreide")
        assertEquals(first, library.sets.take(6).map { it.id })
        library.sets.take(6).forEach { assertEquals(8, it.brushIds.size, it.name) }
        assertEquals("start-hb-bleistift", library.sets[0].brushIds[0])
    }

    @Test
    fun `aeltere Bibliotheken bekommen die neuen Startpinsel ohne geloeschte zurueck`() {
        // Stand 1: die ersten 30, einer gelöscht, ein eigener Pinsel dazu.
        val levelOne = library.copy(
            sets = library.sets.take(6).map { s -> s.copy(brushIds = s.brushIds.take(5)) },
            brushes = library.brushes.filterKeys { id -> library.sets.take(6).any { id in it.brushIds.take(5) } },
            starterLevel = 1,
        )
        val trimmed = levelOne.delete("start-fineliner").addBrush(levelOne.sets[0].id, "Mein Pinsel", 1L)!!.first
        val upgraded = StarterBrushes.upgrade(trimmed)
        assertEquals(StarterBrushes.LEVEL, upgraded.starterLevel)
        assertEquals(null, upgraded.brush("start-fineliner"), "gelöscht bleibt gelöscht")
        assertEquals(18, upgraded.sets.size)
        assertEquals(150 - 1 + 1, upgraded.brushes.size)
        val sketch = upgraded.set("start-set-skizze")!!.brushIds
        assertEquals("start-graphitstift", sketch[6], "neue hinter den eigenen")
        assertTrue(upgraded === StarterBrushes.upgrade(upgraded) || upgraded == StarterBrushes.upgrade(upgraded))
        // Ohne starterLevel in der Datei gilt Stand 1.
        val text = BrushLibraryStore.encode(levelOne).replace(Regex("\\s*\"starterLevel\": 1,?"), "")
        assertEquals(1, BrushLibraryStore.decode(text).starterLevel)
    }

    @Test
    fun `Namen sind zulaessig und eindeutig`() {
        val names = library.brushes.values.map { it.name }
        assertEquals(names.size, names.toSet().size)
        names.forEach { assertEquals(it, BrushNames.clean(it), it) }
        library.sets.forEach { assertEquals(it.name, BrushNames.clean(it.name)) }
    }

    @Test
    fun `alle Bilder existieren und Formen bzw Koernungen stehen am richtigen Platz`() {
        for (brush in library.brushes.values) {
            brush.shape?.let {
                assertTrue(BrushTextures.isShape(it), "${brush.name}: $it ist keine Form")
                assertTrue(BrushImageIds.idOf(it) > 0)
            }
            brush.grain?.let {
                assertTrue(it in BrushTextures.names && !BrushTextures.isShape(it), "${brush.name}: $it ist keine Körnung")
            }
            assertEquals(0, brush.style.shape, "Bild-Ids stehen nicht in der Datei")
            assertTrue(brush.size in 0f..1f && brush.opacity in 0f..1f)
        }
    }

    @Test
    fun `jedes Werkzeug hat einen vorhandenen Startpinsel`() {
        for (tool in BrushTool.entries) assertNotNull(library.brushes[library.selected[tool]], tool.name)
        assertEquals(StarterBrushes.DEFAULT_ERASE, library.selectedBrush(BrushTool.Erase).id)
    }

    @Test
    fun `Engine-Parameter tragen die Bild-Ids`() {
        val chalk = library.brush("start-zeichenkohle")!!
        val style = chalk.engineStyle()
        assertEquals(BrushImageIds.idOf("kreide"), style.shape)
        assertEquals(BrushImageIds.idOf("kohle"), style.grain)
        assertEquals(0, library.brush("start-fineliner")!!.engineStyle().shape)
    }

    @Test
    fun `Bleistifte schattieren mit Neigung, Airbrushes folgen dem Druck mit dem Fluss`() {
        val pencil = library.brush("start-hb-bleistift")!!.style.dynamics
        assertTrue(pencil.size.tilt < 0f && pencil.flow.tilt > 0f)
        val air = library.brush("start-weiche-airbrush")!!.style.dynamics
        assertEquals(0f, air.size.pressure)
        assertEquals(1f, air.flow.pressure)
        assertTrue(air.flow.factor(0.5f) < 0.5f, "weicher Einsatz")
        val text = BrushLibraryStore.encode(library)
        assertEquals(library, BrushLibraryStore.decode(text))
    }
}

package app.atelier.core.brushes

import app.atelier.engine.BrushTool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StarterBrushesTest {

    private val library = StarterBrushes.library()

    @Test
    fun `dreissig Pinsel in sechs Sets zu je fuenf`() {
        assertEquals(30, library.brushes.size)
        assertEquals(6, library.sets.size)
        library.sets.forEach { assertEquals(5, it.brushIds.size, it.name) }
        assertEquals(30, library.sets.flatMap { it.brushIds }.toSet().size)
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

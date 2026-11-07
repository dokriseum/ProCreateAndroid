package app.atelier.brushes

import app.atelier.canvas.Tool
import app.atelier.canvas.ToolState
import app.atelier.core.brushes.StarterBrushes
import app.atelier.core.brushes.ToolValues
import app.atelier.engine.BrushTool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class BrushSyncTest {

    private val library = StarterBrushes.library()

    @Test
    fun `Seitenleiste zeigt die Werte des gewaehlten Pinsels je Werkzeug`() {
        val tools = ToolState().syncedWith(library)
        val pen = library.selectedBrush(BrushTool.Paint)
        assertEquals(pen.size, tools.values.getValue(Tool.Paint).size)
        assertEquals(pen.opacity, tools.values.getValue(Tool.Paint).opacity)
        assertEquals(1f, tools.values.getValue(Tool.Erase).opacity)
        assertEquals(library.selectedBrush(BrushTool.Erase).size, tools.values.getValue(Tool.Erase).size)
    }

    @Test
    fun `Pinselwechsel bringt dessen Werte, die alten bleiben beim alten Pinsel`() {
        var tools = ToolState().syncedWith(library).withSize(0.9f).toggleSizeMark(0.9f)
        var lib = library.rememberAll(tools)
        val first = lib.selectedBrush(BrushTool.Paint).id
        lib = lib.select(BrushTool.Paint, "start-gras")
        tools = tools.syncedWith(lib)
        assertEquals(lib.brush("start-gras")!!.size, tools.current.size)
        lib = lib.select(BrushTool.Paint, first)
        tools = tools.syncedWith(lib)
        assertEquals(ToolValues(0.9f, tools.current.opacity, listOf(0.9f)), tools.current)
    }

    @Test
    fun `unveraenderte Werte aendern die Bibliothek nicht`() {
        val tools = ToolState().syncedWith(library)
        val remembered = library.rememberAll(tools)
        assertSame(remembered, remembered.rememberAll(tools))
    }

    @Test
    fun `Halten uebernimmt den Malpinsel fuer Wischen und Radieren`() {
        val lib = library.select(BrushTool.Paint, "start-kalligrafie").adoptPaintBrush(Tool.Erase)
        assertEquals("start-kalligrafie", lib.selected[BrushTool.Erase])
        assertEquals(library.selected[BrushTool.Smudge], lib.selected[BrushTool.Smudge])
        assertSame(lib, lib.adoptPaintBrush(Tool.Paint))
    }
}

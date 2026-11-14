package app.atelier.core.brushes

import app.atelier.engine.BrushStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Dual Brush (Spec 03 §3.14, R02 §5): Kombinieren, Teile, Trennen. */
class DualBrushTest {

    private val start = StarterBrushes.library()
    private val set = start.sets.first()
    private val a = set.brushIds[0]
    private val b = set.brushIds[1]

    @Test
    fun `Kombinieren legt einen neuen Pinsel unter den ersten`() {
        val (lib, id) = start.combine(a, b, ids = { "dual" })!!
        val dual = lib.brush(id)!!
        assertEquals(start.brush(a)!!.name, dual.name, "heißt wie der erste")
        assertEquals(start.brush(a)!!.style, dual.style)
        assertEquals(start.brush(b)!!.style, dual.dual!!.style)
        assertEquals(start.brush(b)!!.shape, dual.dual!!.shape)
        assertEquals(listOf(a, id, b), lib.set(set.id)!!.brushIds.take(3))
        assertTrue(lib.brush(a) != null && lib.brush(b) != null, "die Teile bleiben")
        assertEquals(0, dual.engineDual()!!.combineMode)
        assertEquals(BrushImageIds.idOf(start.brush(b)!!.shape), dual.engineDual()!!.style.shape)
        assertNull(start.brush(a)!!.engineDual())
    }

    @Test
    fun `nur Einzelpinsel aus demselben Set`() {
        val other = start.sets[1].brushIds[0]
        assertFalse(start.canCombine(a, other))
        assertFalse(start.canCombine(a, a))
        val (lib, id) = start.combine(a, b)!!
        assertFalse(lib.canCombine(id, b), "kein Dual Brush als Teil")
        assertNull(lib.combine(id, b))
    }

    @Test
    fun `Trennen ergibt zwei Einzelpinsel`() {
        val (lib, id) = start.combine(a, b, ids = { "dual" })!!
        val withMode = lib.update(lib.brush(id)!!.let { it.copy(dual = it.dual!!.copy(combineMode = 1)) })
        val (split, second) = withMode.split(id, ids = { "teil" })!!
        assertFalse(split.brush(id)!!.isDual)
        val part = split.brush(second)!!
        assertEquals(start.brush(b)!!.style, part.style)
        assertFalse(part.isDual)
        assertEquals(listOf(a, id, second), split.set(set.id)!!.brushIds.take(3))
        assertNull(start.split(a), "Einzelpinsel lässt sich nicht trennen")
    }

    @Test
    fun `zweiter Teil laesst sich bearbeiten und speichern`() {
        val (lib, id) = start.combine(a, b)!!
        val dual = lib.brush(id)!!
        val view = dual.secondaryView()!!
        assertEquals(id, view.id)
        val edited = dual.withSecondary(view.copy(style = BrushStyle(count = 4), grain = null))
        assertEquals(4, edited.dual!!.style.count)
        assertNull(edited.dual!!.grain)
        val saved = BrushLibraryStore.decode(BrushLibraryStore.encode(lib.update(edited)))
        assertEquals(edited, saved.brush(id))
    }
}

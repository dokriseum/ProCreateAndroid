package app.atelier.core.brushes

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Bibliothek mit 3000 Pinseln (Spec 13 §1.5): laden, sichern, importieren und suchen ohne quadratischen Aufwand. */
class LargeLibraryTest {
    @TempDir
    lateinit var dir: File

    private fun ms(block: () -> Unit): Long = System.nanoTime().let { block(); (System.nanoTime() - it) / 1_000_000 }

    @Test
    fun dreitausendPinsel() {
        val start = StarterBrushes.library()
        val source = start.brushes.values.toList()
        val many = (0 until 3000).map { source[it % source.size].copy(id = "neu-$it", name = "Pinsel $it", shape = "form-%016x".format(it)) }
        lateinit var big: BrushLibrary
        val times = LinkedHashMap<String, Long>()
        times["import"] = ms { big = start.importBrushes("Groß", many, importedName = "Importiert")!!.first }
        val store = BrushLibraryStore(File(dir, "b.json"))
        times["save"] = ms { store.save(big) }
        repeat(3) { store.load() }  // warm wie im laufenden Prozess
        times["load"] = ms { assertEquals(big, store.load()) }
        println("3000 Pinsel: $times ms, ${File(dir, "b.json").length() / 1024} KB")
        assertTrue(times.values.all { it < 1000 }, "$times")
    }
}

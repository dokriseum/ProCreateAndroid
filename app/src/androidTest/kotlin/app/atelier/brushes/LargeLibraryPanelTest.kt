package app.atelier.brushes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.brushes.BrushLibrary
import app.atelier.core.brushes.BrushLibraryStore
import app.atelier.core.brushes.StarterBrushes
import app.atelier.engine.BrushTool
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Bibliothek mit 3000 Pinseln (Spec 13 §1.5): offen in unter 1 s, Vorschauen nur für sichtbare Zeilen. */
@RunWith(AndroidJUnit4::class)
class LargeLibraryPanelTest {
    @get:Rule
    val compose = createComposeRule()

    private val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "grosse-bibliothek.json")

    @After
    fun cleanUp() {
        file.delete()
    }

    @Test
    fun dreitausendPinselOeffnenInUnterEinerSekunde() {
        val start = StarterBrushes.library()
        val source = start.brushes.values.toList()
        val many = (0 until 3000).map { source[it % source.size].copy(name = "Pinsel $it", shape = "form-%016x".format(it)) }
        val (big, setId) = start.importBrushes("Groß", many)!!
        val ids = big.set(setId)!!.brushIds
        val store = BrushLibraryStore(file)
        store.save(big.select(BrushTool.Paint, ids[1500]))

        var shown by mutableStateOf<BrushLibrary?>(null)
        val previews = HashSet<String>()
        compose.setContent {
            shown?.let { library ->
                BrushLibraryPanel(
                    library = library, tool = BrushTool.Paint, preview = { previews += it.id; null },
                    onSelect = {}, onChange = {}, onOpenStudio = {}, onNewBrush = {}, onShareBrush = {}, onShareSet = {}, onImport = {},
                )
            }
        }
        compose.waitForIdle()
        val t0 = System.nanoTime()
        val loaded = store.load()
        val t1 = System.nanoTime()
        compose.runOnIdle { shown = loaded }
        compose.waitForIdle()
        val t2 = System.nanoTime()
        compose.onNodeWithTag("brush-rows").assertExists()
        val total = (t2 - t0) / 1_000_000
        android.util.Log.i("LargeLibrary", "laden ${(t1 - t0) / 1_000_000} ms, zeigen ${(t2 - t1) / 1_000_000} ms, Vorschauen ${previews.size}")
        assertEquals(3000, loaded.set(setId)!!.brushIds.size)
        assertTrue("$total ms", total < 1000)
        assertTrue("${previews.size} Vorschauen", previews.size in 1..60)

        compose.onNodeWithTag("brush-rows").performScrollToNode(hasTestTag("brush-row-${ids.last()}"))
        compose.runOnIdle { assertTrue(ids.last() in previews) }
    }
}

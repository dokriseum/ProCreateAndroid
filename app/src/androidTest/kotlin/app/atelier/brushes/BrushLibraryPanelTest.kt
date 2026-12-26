package app.atelier.brushes

import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.brushes.BrushLibrary
import app.atelier.core.brushes.BrushShelf
import app.atelier.core.brushes.StarterBrushes
import app.atelier.engine.BrushTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Bedienung der Pinselbibliothek (Spec 03 §1, R02 §2) auf Gerät/Emulator. */
@RunWith(AndroidJUnit4::class)
class BrushLibraryPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private var library by mutableStateOf(StarterBrushes.library())
    private var tool by mutableStateOf(BrushTool.Paint)
    private var studio: String? = null
    private var newIn: String? = null
    private val shared = mutableListOf<String>()
    private var imports = 0

    @Before
    fun setUp() {
        compose.setContent {
            BrushLibraryPanel(
                library = library,
                tool = tool,
                preview = { null },
                onSelect = { library = library.select(tool, it) },
                onChange = { library = it },
                onOpenStudio = { studio = it },
                onNewBrush = { newIn = it },
                onShareBrush = { shared += "brush:$it" },
                onShareSet = { shared += "set:$it" },
                onImport = { imports++ },
            )
        }
    }

    private fun row(id: String) = compose.onNodeWithTag("brush-row-$id")

    /** Zeilen entstehen erst beim Scrollen. */
    private fun scrolledTo(tag: String): SemanticsNodeInteraction {
        compose.onNodeWithTag("brush-rows").performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }

    @Test
    fun zweitesTippenOeffnetDasPinselstudio() {
        val active = library.selectedBrush(BrushTool.Paint).id
        compose.onNodeWithTag("brush-set-start-set-airbrush").performClick()
        row("start-spruehdose").performClick()
        assertNull("erstes Tippen wählt nur", studio)
        row("start-spruehdose").performClick()
        assertEquals("start-spruehdose", studio)
        assertTrue(active != "start-spruehdose")
        scrolledTo("brush-add").performClick()
        assertEquals("start-set-airbrush", newIn)
    }

    @Test
    fun oeffnetDasSetDesAktivenPinselsUndWaehlt() {
        val active = library.selectedBrush(BrushTool.Paint).id
        compose.onNodeWithTag("brush-set-${library.findSet(active)!!.id}").assertIsSelected()
        row(active).assertIsSelected()
        compose.onNodeWithTag("brush-set-start-set-airbrush").performClick()
        row("start-spruehdose").performClick()
        assertEquals("start-spruehdose", library.selected[BrushTool.Paint])
        row("start-spruehdose").assertIsSelected()
        // Radieren hat seinen eigenen Pinsel.
        tool = BrushTool.Erase
        compose.waitForIdle()
        row(StarterBrushes.DEFAULT_ERASE).assertIsSelected()
    }

    @Test
    fun zuletztVerwendetMitFindenAnheftenUndEntfernen() {
        library = library.select(BrushTool.Paint, "start-gras").select(BrushTool.Paint, "start-fineliner")
        compose.onNodeWithTag("brush-set-$RECENT_SET").performClick()
        row("start-gras").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("brush-action-pin-start-gras").performClick()
        assertTrue(library.isPinned("start-gras"))
        assertEquals("start-gras", library.recentEntries.first())

        row("start-fineliner").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("brush-action-remove-start-fineliner").performClick()
        assertFalse("start-fineliner" in library.recentEntries)

        row("start-gras").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("brush-action-find-start-gras").performClick()
        compose.onNodeWithTag("brush-set-start-set-struktur").assertIsSelected()
    }

    @Test
    fun duplizierenUmbenennenVerschiebenLoeschen() {
        compose.onNodeWithTag("brush-set-start-set-malen").performClick()
        row("start-gouache").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("brush-action-duplicate-start-gouache").performClick()
        val copy = library.brushes.values.single { it.name == "Gouache 2" }
        assertEquals(
            library.set("start-set-malen")!!.brushIds.indexOf("start-gouache") + 1,
            library.set("start-set-malen")!!.brushIds.indexOf(copy.id),
        )

        row(copy.id).performTouchInput { longClick() }
        compose.onNodeWithTag("brush-menu-rename").performClick()
        compose.onNodeWithTag("brush-name-field").performTextReplacement(".versteckt")
        compose.onNodeWithTag("brush-name-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("brush-name-field").performTextReplacement("Meine Gouache")
        compose.onNodeWithTag("brush-name-confirm").performClick()
        assertEquals("Meine Gouache", library.brush(copy.id)!!.name)

        row(copy.id).performTouchInput { longClick() }
        compose.onNodeWithTag("brush-menu-move").performClick()
        compose.onNodeWithTag("brush-move-target-start-set-tusche").performClick()
        assertEquals(library.set("start-set-tusche")!!.brushIds.last(), copy.id)

        compose.onNodeWithTag("brush-set-start-set-tusche").performClick()
        scrolledTo("brush-row-${copy.id}").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("brush-action-delete-${copy.id}").performClick()
        compose.onNodeWithTag("brush-delete-confirm").performClick()
        assertNull(library.brush(copy.id))
    }

    @Test
    fun neuesSetAnlegenUmbenennenUndLoeschen() {
        compose.onNodeWithTag("brush-set-add").performClick()
        compose.onNodeWithTag("brush-name-field").performTextReplacement("Eigene")
        compose.onNodeWithTag("brush-name-confirm").performClick()
        val created = library.sets.first()
        assertEquals("Eigene", created.name)
        compose.onNodeWithTag("brush-set-${created.id}").assertIsSelected()
        compose.onNodeWithText("Eigene").assertExists()

        compose.onNodeWithTag("brush-set-${created.id}").performTouchInput { longClick() }
        compose.onNodeWithTag("brush-set-menu-rename").performClick()
        compose.onNodeWithTag("brush-name-field").performTextReplacement("Lieblinge")
        compose.onNodeWithTag("brush-name-confirm").performClick()
        assertEquals("Lieblinge", library.set(created.id)!!.name)

        compose.onNodeWithTag("brush-set-${created.id}").performTouchInput { longClick() }
        compose.onNodeWithTag("brush-set-menu-delete").performClick()
        compose.onNodeWithTag("brush-delete-confirm").performClick()
        assertNull(library.set(created.id))
        assertEquals(StarterBrushes.brushes.size, library.brushes.size)
        assertTrue(compose.onAllNodesWithTag("brush-set-${created.id}").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun geloeschterAktiverPinselWirdErsetzt() {
        val active = library.selectedBrush(BrushTool.Paint).id
        row(active).performTouchInput { longClick() }
        compose.onNodeWithTag("brush-menu-delete").performClick()
        compose.onNodeWithTag("brush-delete-confirm").performClick()
        val replacement: BrushLibrary = library
        assertNull(replacement.brush(active))
        assertTrue(replacement.selected[BrushTool.Paint] in replacement.brushes)
    }

    @Test
    fun kombinierenUndTrennen() {
        val set = library.sets.first()
        val first = set.brushIds[0]
        val second = set.brushIds[1]
        compose.onNodeWithTag("brush-set-${set.id}").performClick()
        row(first).performTouchInput { longClick() }
        compose.onNodeWithTag("brush-menu-combine").performClick()
        compose.onNodeWithTag("brush-combine-target-$second").performClick()
        val ids = library.set(set.id)!!.brushIds
        val dualId = ids[1]
        assertTrue(library.brush(dualId)!!.isDual)
        assertEquals(library.brush(first)!!.name, library.brush(dualId)!!.name)
        row(dualId).performTouchInput { longClick() }
        compose.onNodeWithTag("brush-menu-split").performClick()
        assertFalse(library.brush(dualId)!!.isDual)
        assertEquals(ids.size + 1, library.set(set.id)!!.brushIds.size)
    }


    @Test
    fun teilenUndImportieren() {
        val set = library.sets.first()
        compose.onNodeWithTag("brush-set-${set.id}").performClick()
        row(set.brushIds[0]).performTouchInput { longClick() }
        compose.onNodeWithTag("brush-menu-share").performClick()
        compose.onNodeWithTag("brush-set-${set.id}").performTouchInput { longClick() }
        compose.onNodeWithTag("brush-set-menu-share").performClick()
        assertEquals(listOf("brush:${set.brushIds[0]}", "set:${set.id}"), shared)
        compose.onNodeWithTag("brush-import").performClick()
        assertEquals(1, imports)
    }

    @Test
    fun bibliothekAnlegenWechselnUndLoeschen() {
        compose.onNodeWithTag("brush-shelf-title").assertTextContains("Atelier", substring = true)
        compose.onNodeWithTag("brush-shelf-title").performClick()
        compose.onNodeWithTag("brush-shelf-${BrushShelf.MAIN}").assertIsSelected()
        compose.onNodeWithTag("brush-shelf-add").performClick()
        compose.onNodeWithTag("brush-name-field").performTextReplacement("Studio")
        compose.onNodeWithTag("brush-name-confirm").performClick()

        // Neue Bibliothek ist geöffnet und hat ein leeres Set.
        val studioId = library.currentShelf
        assertEquals("Studio", library.shelf(studioId)!!.name)
        compose.onNodeWithTag("brush-shelf-title").assertTextContains("Studio", substring = true)
        compose.onNodeWithTag("brush-set-${library.setsOf().single().id}").assertIsSelected()
        compose.onNodeWithTag("brush-set-start-set-airbrush").assertDoesNotExist()

        // Zurück zur Hauptbibliothek, dann die neue löschen.
        compose.onNodeWithTag("brush-shelf-title").performClick()
        compose.onNodeWithTag("brush-shelf-${BrushShelf.MAIN}").performClick()
        compose.onNodeWithTag("brush-set-start-set-airbrush").assertExists()
        compose.onNodeWithTag("brush-shelf-title").performClick()
        compose.onNodeWithTag("brush-shelf-$studioId").performTouchInput { longClick() }
        compose.onNodeWithTag("brush-shelf-menu-delete").performClick()
        compose.onNodeWithTag("brush-delete-confirm").performClick()
        assertEquals(listOf(BrushShelf.MAIN), library.shelves.map { it.id })
    }

    @Test
    fun kopierenInAndereBibliothekUndSetSymbol() {
        library = library.addShelf("Studio", "Mappe")!!.first.openShelf(BrushShelf.MAIN)
        val mappe = library.sets.first { it.name == "Mappe" }.id
        val brush = library.selectedBrush(BrushTool.Paint).id
        row(brush).performTouchInput { longClick() }
        compose.onNodeWithTag("brush-menu-copy").performClick()
        compose.onNodeWithTag("brush-copy-target-$mappe").assertTextContains("Studio · Mappe").performScrollTo().performClick()
        assertEquals(1, library.set(mappe)!!.brushIds.size)
        assertTrue(library.findSet(brush)!!.library == BrushShelf.MAIN)

        val set = library.findSet(brush)!!.id
        compose.onNodeWithTag("brush-set-$set").performTouchInput { longClick() }
        compose.onNodeWithTag("brush-set-menu-icon").performClick()
        compose.onNodeWithTag("brush-icon-field").performTextReplacement("✏️")
        compose.onNodeWithTag("brush-icon-confirm").performClick()
        assertEquals("✏️", library.set(set)!!.icon)
        compose.onNodeWithTag("brush-set-$set").assertTextContains("✏️", substring = true)
    }

    @Test
    fun sucheGruppiertUndSpringtZumSet() {
        library = library.addShelf("Studio", "Mappe")!!.first
        val mappe = library.setsOf().single().id
        library = library.copyTo("start-hb-bleistift", mappe)!!.first.openShelf(BrushShelf.MAIN)

        compose.onNodeWithTag("brush-search").performClick()
        compose.onNodeWithTag("brush-search-field").performTextReplacement("bleistift")
        compose.onNodeWithText("In this library").assertExists()
        compose.onNodeWithText("Studio").assertExists()
        compose.onAllNodesWithTag("brush-row-start-hb-bleistift").assertCountEquals(1)

        // Treffer aus der anderen Bibliothek per Halten in diese kopieren.
        val copyInStudio = library.set(mappe)!!.brushIds.single()
        val before = library.brushes.size
        row(copyInStudio).performTouchInput { longClick() }
        compose.onNodeWithTag("brush-search-copy").performClick()
        assertEquals(before + 1, library.brushes.size)

        // Set-Treffer öffnet das Set, auch in einer anderen Bibliothek.
        compose.onNodeWithTag("brush-search-field").performTextReplacement("mappe")
        compose.onNodeWithTag("brush-search-set-$mappe").performClick()
        assertEquals(library.set(mappe)!!.library, library.currentShelf)
        compose.onNodeWithTag("brush-set-$mappe").assertIsSelected()

        compose.onNodeWithTag("brush-search").performClick()
        compose.onNodeWithTag("brush-search-field").performTextReplacement("gibt es nicht")
        compose.onNodeWithText("No brushes or sets found.").assertExists()
        compose.onNodeWithTag("brush-search-cancel").performClick()
        compose.onNodeWithTag("brush-rows").assertExists()
    }

    @Test
    fun herunterziehenOeffnetDieSuche() {
        compose.onNodeWithTag("brush-sets").performTouchInput { swipeDown(startY = top + 10f, endY = bottom - 10f) }
        compose.onNodeWithTag("brush-search-field").assertExists()
    }

}

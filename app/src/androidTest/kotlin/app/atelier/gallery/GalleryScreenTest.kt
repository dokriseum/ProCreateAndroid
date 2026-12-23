package app.atelier.gallery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.onAllNodesWithTag
import app.atelier.share.HoverFrame
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.ColorProfile
import app.atelier.core.document.DocumentId
import app.atelier.core.io.CanvasInfo
import app.atelier.core.io.PreviousState
import app.atelier.core.io.gallery.GalleryLayout
import app.atelier.core.io.gallery.GallerySort
import app.atelier.core.io.gallery.GalleryStack
import app.atelier.share.ExportOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.performScrollTo
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Galerie (Spec 01) auf Gerät/Emulator, mit aufgezeichneten Aktionen statt Dateien. */
@RunWith(AndroidJUnit4::class)
class GalleryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val a = DocumentId.random()
    private val b = DocumentId.random()
    private var canvases by mutableStateOf(
        listOf(CanvasInfo(a, "Skizze", 2, 2048, 2048), CanvasInfo(b, "", 1, 2480, 3508, dpi = 300)),
    )
    private var layout by mutableStateOf(GalleryLayout())
    private val calls = mutableListOf<String>()

    @Before
    fun setUp() {
        compose.setContent {
            GalleryScreen(
                canvases = canvases,
                thumbnail = { null },
                templates = CanvasTemplates.all(2560, 1600),
                actions = object : GalleryActions {
                    override fun open(id: DocumentId) { calls += "open:${name(id)}" }
                    override fun create(width: Int, height: Int, dpi: Int) { calls += "create:${width}x${height}@$dpi" }
                    override fun create(width: Int, height: Int, dpi: Int, profile: ColorProfile, deepColor: Boolean) {
                        calls += "create:${width}x${height}@$dpi:${profile.code}:${if (deepColor) 16 else 8}"
                    }
                    override fun rename(id: DocumentId, name: String) { calls += "rename:${name(id)}=$name" }
                    override fun duplicate(id: DocumentId) { calls += "duplicate:${name(id)}" }
                    override fun delete(id: DocumentId) { calls += "delete:${name(id)}" }
                    override fun stack(keys: List<String>, target: String?) { calls += "stack:${keys.joinToString(",") { key(it) }}" }
                    override fun unstack(ids: List<String>) { calls += "unstack:${ids.joinToString(",") { key(it) }}" }
                    override suspend fun previousState(id: DocumentId) = PreviousState(1, 100, 100, null)
                    override fun restorePrevious(id: DocumentId) { calls += "restore:${name(id)}" }
                    override fun checkGallery() { calls += "check" }
                    override fun sort(sort: GallerySort) { calls += "sort:${sort.name}" }
                    override fun share(keys: List<String>, options: ExportOptions) {
                        calls += "share:${keys.joinToString(",") { key(it) }}:${options.format.name}"
                    }
                },
                layout = layout,
                hoverMedia = { info ->
                    calls += "hover:${name(info.id)}"
                    if (info.id == a) HoverMedia.Frames(listOf(HoverFrame(frame, 80), HoverFrame(frame, 80))) else null
                },
            )
        }
    }

    private val frame = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)

    /** Hover-Vorschau (Spec 01 Ergänzungen): Schweben mit Stift oder Maus spielt ab, Wegbewegen beendet. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun hoverVorschauSpieltUndEndet() {
        compose.onNodeWithTag("gallery-open-${a.value}").performMouseInput { moveTo(center) }
        compose.waitUntil(3000) { compose.onAllNodesWithTag("gallery-hover-${a.value}").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(calls.contains("hover:a"))
        compose.onNodeWithTag("gallery-open-${a.value}").performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(-200f, -200f)) }
        compose.waitUntil(3000) { compose.onAllNodesWithTag("gallery-hover-${a.value}").fetchSemanticsNodes().isEmpty() }
        // Ohne Medien bleibt das Vorschaubild.
        compose.onNodeWithTag("gallery-open-${b.value}").performMouseInput { moveTo(center) }
        compose.waitUntil(3000) { calls.contains("hover:b") }
        compose.onNodeWithTag("gallery-hover-${b.value}").assertDoesNotExist()
    }

    private fun name(id: DocumentId) = if (id == a) "a" else "b"
    private fun key(k: String) = when (k) { a.value -> "a"; b.value -> "b"; else -> k }

    @Test
    fun zeigtNameUndMasseUndOeffnet() {
        compose.onNodeWithText("Skizze").assertExists()
        compose.onNodeWithText("2048 × 2048 px").assertExists()
        compose.onNodeWithTag("gallery-name-${b.value}").assertTextContains("Untitled", substring = true, ignoreCase = true)
        compose.onNodeWithTag("gallery-open-${a.value}").performClick()
        assertEquals(listOf("open:a"), calls)
    }

    @Test
    fun umbenennenDuplizierenLoeschenMitRueckfrage() {
        compose.onNodeWithTag("gallery-name-${a.value}").performClick()
        compose.onNodeWithTag("gallery-name-field").performTextReplacement("  ")
        compose.onNodeWithTag("gallery-name-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("gallery-name-field").performTextReplacement("Landschaft")
        compose.onNodeWithTag("gallery-name-confirm").performClick()

        compose.onNodeWithTag("gallery-open-${b.value}").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("gallery-duplicate-${b.value}").performClick()
        compose.onNodeWithTag("gallery-open-${b.value}").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("gallery-delete-${b.value}").performClick()
        compose.onNodeWithTag("gallery-delete-confirm").performClick()
        assertEquals(listOf("rename:a=Landschaft", "duplicate:b", "delete:b"), calls)
    }

    @Test
    fun frueherenStandWiederherstellenMitRueckfrageUndGaleriePruefen() {
        canvases = listOf(canvases[0].copy(hasPrevious = true), canvases[1])
        compose.onNodeWithTag("gallery-open-${b.value}").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("gallery-restore-${b.value}").assertDoesNotExist()
        compose.onNodeWithTag("gallery-open-${a.value}").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("gallery-restore-${a.value}").performClick()
        compose.onNodeWithTag("gallery-restore-confirm").performClick()
        compose.onNodeWithTag("gallery-sort").performClick()
        compose.onNodeWithTag("gallery-check-all").performClick()
        assertEquals(listOf("restore:a", "check"), calls)
    }

    @Test
    fun vorlagenUndEigeneGroesse() {
        compose.onNodeWithTag("gallery-new").performClick()
        compose.onNodeWithTag("gallery-template-A4").performClick()
        compose.onNodeWithTag("gallery-new").performClick()
        compose.onNodeWithTag("gallery-custom").performClick()
        compose.onNodeWithTag("gallery-width").performTextReplacement("5000")
        compose.onNodeWithTag("gallery-custom-create").assertIsNotEnabled()
        compose.onNodeWithTag("gallery-width").performTextReplacement("100")
        compose.onNodeWithTag("gallery-height").performTextReplacement("50")
        compose.onNodeWithTag("gallery-dpi").performTextReplacement("300")
        compose.onNodeWithTag("gallery-unit-Mm").performClick()
        compose.onNodeWithTag("gallery-custom-pixels").assertTextContains("100 × 50 px")
        compose.onNodeWithTag("gallery-width").performTextReplacement("25.4")
        compose.onNodeWithTag("gallery-custom-pixels").assertTextContains("300 × 50 px")
        compose.onNodeWithTag("gallery-custom-create").assertIsEnabled().performClick()
        assertEquals(listOf("create:2480x3508@300", "create:300x50@300"), calls)
    }

    @Test
    fun farbprofilUndFarbtiefe() {
        compose.onNodeWithTag("gallery-new").performClick()
        compose.onNodeWithTag("gallery-custom").performClick()
        compose.onNodeWithTag("gallery-width").performTextReplacement("800")
        compose.onNodeWithTag("gallery-height").performTextReplacement("600")
        compose.onNodeWithTag("gallery-profile-cmyk-coated").performScrollTo().performClick()
        compose.onNodeWithTag("gallery-bits-16").performScrollTo().performClick()
        compose.onNodeWithTag("gallery-custom-create").performClick()
        assertEquals(1, calls.size)
        assertTrue(calls[0], calls[0].endsWith(":cmyk-coated:16"))
    }

    @Test
    fun auswahlTeilenUndStapeln() {
        compose.onNodeWithTag("gallery-select").performClick()
        compose.onNodeWithTag("gallery-sel-share").assertIsNotEnabled()
        compose.onNodeWithTag("gallery-open-${a.value}").performClick()
        compose.onNodeWithTag("gallery-open-${b.value}").performClick()
        compose.onNodeWithTag("gallery-selected-count").assertTextContains("2", substring = true)
        compose.onNodeWithTag("gallery-sel-share").performClick()
        compose.onNodeWithText("Share 2 canvases as").assertExists()
        compose.onNodeWithTag("gallery-share-format-Psd").performClick()
        compose.onNodeWithTag("gallery-share-confirm").performClick()
        // Nach dem Teilen endet die Auswahl.
        compose.onNodeWithTag("gallery-select").performClick()
        compose.onNodeWithTag("gallery-open-${a.value}").performClick()
        compose.onNodeWithTag("gallery-open-${b.value}").performClick()
        compose.onNodeWithTag("gallery-sel-stack").performClick()
        assertEquals(listOf("share:a,b:Psd", "stack:a,b"), calls)
    }

    @Test
    fun stapelOeffnenHerausnehmenUndZurueck() {
        layout = GalleryLayout(order = listOf(a.value, "stack-1"), stacks = listOf(GalleryStack("stack-1", "Mappe", listOf(b.value))))
        compose.onNodeWithText("Mappe").assertExists()
        compose.onNodeWithText("1 canvas").assertExists()
        compose.onNodeWithTag("gallery-open-stack-1").performClick()
        compose.onNodeWithTag("gallery-back").assertExists()
        compose.onNodeWithText("Skizze").assertDoesNotExist()
        compose.onNodeWithTag("gallery-select").performClick()
        compose.onNodeWithTag("gallery-open-${b.value}").performClick()
        compose.onNodeWithTag("gallery-sel-unstack").performClick()
        compose.onNodeWithTag("gallery-back").performClick()
        compose.onNodeWithText("Skizze").assertExists()
        assertEquals(listOf("unstack:b"), calls)
    }

    @Test
    fun sortierungWaehlen() {
        compose.onNodeWithTag("gallery-sort").performClick()
        compose.onNodeWithTag("gallery-sort-Name").performClick()
        assertEquals(listOf("sort:Name"), calls)
    }

    @Test
    fun leereGalerieZeigtHinweis() {
        canvases = emptyList()
        compose.onNodeWithText("No canvases yet", substring = true).assertExists()
    }
}

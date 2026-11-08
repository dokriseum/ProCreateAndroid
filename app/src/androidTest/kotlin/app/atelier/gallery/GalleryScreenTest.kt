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
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.DocumentId
import app.atelier.core.io.CanvasInfo
import org.junit.Assert.assertEquals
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
                    override fun rename(id: DocumentId, name: String) { calls += "rename:${name(id)}=$name" }
                    override fun duplicate(id: DocumentId) { calls += "duplicate:${name(id)}" }
                    override fun delete(id: DocumentId) { calls += "delete:${name(id)}" }
                },
            )
        }
    }

    private fun name(id: DocumentId) = if (id == a) "a" else "b"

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
    fun leereGalerieZeigtHinweis() {
        canvases = emptyList()
        compose.onNodeWithText("No canvases yet", substring = true).assertExists()
    }
}

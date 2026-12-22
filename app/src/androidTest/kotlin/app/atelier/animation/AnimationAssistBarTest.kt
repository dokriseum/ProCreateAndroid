package app.atelier.animation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.core.document.AnimationSettings
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.LayerId
import app.atelier.core.document.PlaybackMode
import app.atelier.core.document.addPage
import app.atelier.core.document.foregroundFrame
import app.atelier.core.document.movePage
import app.atelier.core.document.pages
import app.atelier.core.document.selectPage
import app.atelier.core.document.setAnimationAssist
import app.atelier.core.document.setAnimationSettings
import app.atelier.core.document.setBackgroundPage
import app.atelier.core.document.setForegroundFrame
import app.atelier.core.document.setHold
import app.atelier.core.document.duplicateFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Zeitleiste und Einstellungen des Animationsassistenten (Spec 08 §6). */
@RunWith(AndroidJUnit4::class)
class AnimationAssistBarTest {

    @get:Rule
    val compose = createComposeRule()

    private var doc by mutableStateOf(
        Document.create(DocumentId.random(), 800, 600, "Frame 1").setAnimationAssist(true).addPage("Frame 2").addPage("Frame 3"),
    )
    private var playing by mutableStateOf<LayerId?>(null)
    private var settingsToggled = 0

    private val actions = object : AnimationActions {
        override fun select(id: LayerId) { doc = doc.selectPage(id) }
        override fun add() { doc = doc.addPage("Frame ${doc.nextLayerNumber}") }
        override fun duplicate(id: LayerId) { doc = doc.duplicateFrame(id).document }
        override fun delete(id: LayerId) { doc = doc.deleteLayer(id) }
        override fun move(id: LayerId, step: Int) { repeat(kotlin.math.abs(step)) { doc = doc.movePage(id, step) } }
        override fun setBackground(id: LayerId, on: Boolean) { doc = doc.setBackgroundPage(id, on) }
        override fun setForeground(id: LayerId, on: Boolean) { doc = doc.setForegroundFrame(id, on) }
        override fun setHold(id: LayerId, frames: Int) { doc = doc.setHold(id, frames) }
        override fun togglePlayback() { playing = if (playing == null) LayerId(1) else null }
        override fun toggleSettings() { settingsToggled++ }
    }

    private fun show() = compose.setContent {
        AnimationAssistBar(document = doc, thumbnails = { null }, actions = actions, canDelete = { doc.canDelete(it) }, playing = playing)
    }

    @Test
    fun tippenWaehltPlusLegtFrameAnUndWiedergabeZeigtDenFrame() {
        show()
        compose.onNodeWithTag("frame-3").assertIsSelected()
        compose.onNodeWithTag("frame-1").performClick()
        compose.onNodeWithTag("frame-1").assertIsSelected()
        compose.onNodeWithTag("animation-add").performClick()
        compose.waitForIdle()
        assertEquals(listOf(1L, 4L, 2L, 3L), doc.pages.map { it.id.value })
        compose.onNodeWithTag("animation-play").performClick()
        compose.onNodeWithText("Pause").assertExists()
        compose.onNodeWithTag("frame-1").assertIsSelected()
        compose.onNodeWithTag("frame-2").performClick()  // Tippen während der Wiedergabe hält an und wählt
        compose.waitForIdle()
        assertEquals(null, playing)
        compose.onNodeWithTag("frame-2").assertIsSelected()
        compose.onNodeWithTag("animation-settings").performClick()
        assertEquals(1, settingsToggled)
    }

    @Test
    fun frameOptionenHaltedauerVordergrundUndVerschieben() {
        show()
        compose.onNodeWithTag("frame-3").performClick()  // aktueller Frame erneut: Optionen
        compose.onNodeWithTag("frame-right").assertIsNotEnabled()
        compose.onNodeWithTag("frame-background").assertIsNotEnabled()  // nur ganz links
        compose.onNodeWithTag("frame-foreground").performClick()
        compose.waitForIdle()
        assertEquals(LayerId(3), doc.foregroundFrame?.id)
        compose.onNodeWithText("Foreground").assertExists()
        compose.onNodeWithTag("frame-2").performClick()
        compose.onNodeWithTag("frame-2").performClick()
        compose.onNodeWithTag("frame-right").assertIsNotEnabled()  // nicht rechts neben den Vordergrund
        compose.onNodeWithTag("frame-hold-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        compose.waitForIdle()
        assertEquals(4, doc.layer(LayerId(2))!!.hold)
        compose.onNodeWithTag("frame-left").performClick()
        compose.waitForIdle()
        assertEquals(listOf(2L, 1L, 3L), doc.pages.map { it.id.value })
        compose.onNodeWithTag("frame-hold", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("+4", useUnmergedTree = true).assertExists()
    }

    @Test
    fun einstellungenAendernSofort() {
        var settings by mutableStateOf(AnimationSettings())
        compose.setContent { AnimationSettingsPanel(settings = settings, onChange = { settings = it }) }
        compose.onNodeWithTag("animation-playback-PingPong").performClick()
        compose.onNodeWithTag("animation-fps").performSemanticsAction(SemanticsActions.SetProgress) { it(24f) }
        compose.onNodeWithTag("animation-onion-frames").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithTag("animation-blend-primary").performClick()
        compose.onNodeWithTag("animation-previous-2").performClick()
        compose.waitForIdle()
        assertEquals(PlaybackMode.PingPong, settings.playback)
        assertEquals(24, settings.fps)
        assertEquals(0, settings.onionFrames)
        assertTrue(settings.blendPrimary)
        assertEquals(0xFF1E88E5.toInt(), settings.previousColor)
        doc = doc.setAnimationSettings(settings)
        assertEquals(24, doc.animation.fps)
    }
}

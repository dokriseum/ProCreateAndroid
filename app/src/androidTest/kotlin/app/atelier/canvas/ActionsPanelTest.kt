package app.atelier.canvas

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.atelier.share.ExportOptions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Aktionen-Menü (Spec 02 §4): Einfügen und Teilen. */
@RunWith(AndroidJUnit4::class)
class ActionsPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = object : CanvasActions {
        override fun insertFile() { calls += "file" }
        override fun insertPhoto() { calls += "photo" }
        override fun share(options: ExportOptions) { calls += "share:${options.format}:${options.quality}" + if (options.paper) "" else ":plain" }
        override fun saveAs(options: ExportOptions) { calls += "save:${options.format}:${options.quality}" }
        override fun openLightStudio() { calls += "light" }
        override fun openPaper() { calls += "paper" }
        override fun setView3D(on: Boolean) { calls += "view:$on" }
        override fun setFingerPainting3D(on: Boolean) { calls += "finger:$on" }
        override fun resetView3D() { calls += "reset" }
        override fun share3D(kind: app.atelier.model3d.Share3D, save: Boolean) { calls += "3d:${kind.name}:$save" }
    }

    @Test
    fun einfuegenUndTeilenMitFormatUndQualitaet() {
        compose.setContent { ActionsPanel(actions, busy = false) }
        compose.onNodeWithTag("actions-insert-file").performClick()
        compose.onNodeWithTag("actions-insert-photo").performClick()
        compose.onNodeWithTag("actions-tab-Share").performClick()
        compose.onNodeWithTag("actions-quality").assertDoesNotExist()
        compose.onNodeWithTag("actions-share").performClick()
        compose.onNodeWithTag("actions-format-Jpeg").performClick()
        compose.onNodeWithTag("actions-quality").performSemanticsAction(SemanticsActions.SetProgress) { it(70f) }
        compose.onNodeWithTag("actions-save").performClick()
        assertEquals(listOf("file", "photo", "share:Png:90", "save:Jpeg:70"), calls)
    }

    @Test
    fun papierOeffnenUndImExportWeglassen() {
        compose.setContent { ActionsPanel(actions, busy = false, paperVisible = true) }
        compose.onNodeWithTag("actions-tab-Canvas").performClick()
        compose.onNodeWithTag("actions-paper").performScrollTo().performClick()
        compose.onNodeWithTag("actions-tab-Share").performClick()
        compose.onNodeWithTag("actions-share").performScrollTo().performClick()
        compose.onNodeWithTag("actions-with-paper").performScrollTo().performClick()
        compose.onNodeWithTag("actions-share").performScrollTo().performClick()
        compose.onNodeWithTag("actions-format-Psd").performScrollTo().performClick()
        compose.onNodeWithTag("actions-with-paper").assertDoesNotExist()
        assertEquals(listOf("paper", "share:Png:90", "share:Png:90:plain"), calls)
    }

    @Test
    fun waehrendDesErstellensGesperrt() {
        compose.setContent { ActionsPanel(actions, busy = true) }
        compose.onNodeWithTag("actions-tab-Share").performClick()
        compose.onNodeWithTag("actions-share").assertIsNotEnabled()
        compose.onNodeWithTag("actions-save").assertIsNotEnabled()
    }

    @Test
    fun dreiDTabNurBeiDreiDLeinwand() {
        compose.setContent { ActionsPanel(actions, busy = false) }
        compose.onNodeWithTag("actions-tab-ThreeD").assertDoesNotExist()
    }

    @Test
    fun dreiDTabUndDreiDTeilen() {
        compose.setContent { ActionsPanel(actions, busy = false, model3D = Model3DActionsState(view3D = true, fingerPainting = false)) }
        compose.onNodeWithTag("actions-tab-ThreeD").performClick()
        compose.onNodeWithTag("actions-3d-view").performClick()
        compose.onNodeWithTag("actions-3d-finger").performClick()
        compose.onNodeWithTag("actions-3d-reset").performClick()
        compose.onNodeWithTag("actions-3d-light-studio").performClick()
        compose.onNodeWithTag("actions-tab-Share").performClick()
        compose.onNodeWithTag("actions-3d-Glb-share").performScrollTo().performClick()
        compose.onNodeWithTag("actions-3d-TurntableGif-save").performScrollTo().performClick()
        assertEquals(listOf("view:false", "finger:true", "reset", "light", "3d:Glb:false", "3d:TurntableGif:true"), calls)
    }
}

package app.atelier.canvas

import app.atelier.share.MediaSaver
import app.atelier.spokenAs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.ColorProfile
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.core.io.timelapse.TimelapseQuality
import app.atelier.share.ExportFormat
import app.atelier.share.ExportOptions
import app.atelier.share.LayerExport
import app.atelier.share.PdfQuality
import kotlin.math.roundToInt

/** Was das Aktionen-Menü auslöst (Spec 02 §4); das Lesen und Schreiben der Dateien übernimmt der Aufrufer. */
interface CanvasActions {
    fun insertFile()
    fun insertPhoto()

    /** Hinzufügen › Privates Foto einfügen (Spec 04 Ergänzungen): als private Ebene. */
    fun insertPrivatePhoto() {}

    /** Hinzufügen › Text hinzufügen (Spec 08 §4). */
    fun addText() {}
    fun share(options: ExportOptions)
    fun saveAs(options: ExportOptions)

    /** Teilen › Ebenen teilen (Spec 09 §3): PNG-Dateien bzw. PDF mit einer Seite je Ebene; [save] = Speichern unter. */
    fun shareLayers(kind: LayerExport, save: Boolean) {}

    /** Leinwand › Zuschneiden & Größe ändern (Spec 06 §4). */
    fun cropCanvas() {}

    /** Leinwand › Zeichenhilfe an/aus (Spec 08 §1). */
    fun setDrawingGuide(on: Boolean) {}

    /** Leinwand › Zeichenhilfe bearbeiten. */
    fun editDrawingGuide() {}

    /** Leinwand › Papier (Spec 13 §3.2). */
    fun openPaper() {}

    /** Leinwand › Ansicht (Spec 13 §2.2). */
    fun openViewAids() {}

    /** Leinwand › Referenz (Spec 08 §5). */
    fun setReference(on: Boolean) {}

    /** Leinwand › Seitenassistent (Spec 08 §11). */
    fun setPageAssist(on: Boolean) {}

    /** Leinwand › Animationsassistent (Spec 08 §6). */
    fun setAnimationAssist(on: Boolean) {}

    /** Leinwand › Druckvorschau einer CMYK-Leinwand (Spec 05 §4). */
    fun setSoftProof(on: Boolean) {}

    /** Teilen › Animation: GIF, APNG, Video oder PNG je Frame (Spec 08 §6). */
    fun exportAnimation() {}

    /** Hinzufügen › Ausschneiden, Kopieren, Leinwand kopieren, Einfügen (Spec 02 §4, §6). */
    fun cut() {}

    fun copy() {}

    fun copyCanvas() {}

    fun paste() {}

    /** Leinwand › Vollbild (Spec 02 §1.4). */
    fun fullscreen() {}

    /** Einstellungen › Gestensteuerung (Spec 02 §3.1). */
    fun gestureControls() {}

    /** Einstellungen › Druck und Glättung (Spec 02 §4.2). */
    fun pressureSettings() {}

    /** Einstellungen › Oberfläche (Spec 13 §8.1). */
    fun interfaceSettings() {}

    /** Füllen: Grenze, Lückenschluss, Symmetrie (Spec 13 §4.1). */
    fun fillOptions() {}

    /** Einstellungen ändern (Spec 02 §4): helle Oberfläche, Seitenleiste rechts, Pinselcursor usw. */
    fun updatePrefs(prefs: InterfaceSettings) {}

    /** Video › Zeitraffer-Wiedergabe (Spec 08 §7). */
    fun playTimelapse() {}

    /** Video › Zeitraffer exportieren: volle Länge oder auf 30 Sekunden gekürzt. */
    fun exportTimelapse(short: Boolean) {}

    /** Video › Zeitraffer in die Galerie des Geräts sichern. */
    fun timelapseToGallery(short: Boolean) {}

    fun setTimelapseRecording(on: Boolean) {}

    fun setTimelapseQuality(quality: TimelapseQuality) {}

    /** 3D › Lichtstudio (Spec 08 §8). */
    fun openLightStudio() {}

    /** 3D › 3D-Ansicht an oder aus (aus: die flache Textur). */
    fun setView3D(on: Boolean) {}

    /** 3D › Mit dem Finger malen statt das Modell zu drehen. */
    fun setFingerPainting3D(on: Boolean) {}

    /** 3D › Ansicht zurücksetzen. */
    fun resetView3D() {}

    /** Teilen › 3D: Modell, Bild der Ansicht, Rundumansicht oder Textur; mit [save] über „Speichern unter". */
    fun share3D(kind: app.atelier.model3d.Share3D, save: Boolean) {}

    /** Teilen › 3D: Bilder und Videos in die Galerie des Geräts (Spec 13 §1.5). */
    fun share3DToGallery(kind: app.atelier.model3d.Share3D) {}

    /** Teilen › In Galerie sichern: PNG und JPEG (Spec 13 §1.5). */
    fun saveToGallery(options: ExportOptions) {}

    /** Hilfe › Erweiterte Einstellungen (R01 §8.3). */
    fun advancedSettings() {}

    /** Hilfe › Tastaturkürzel (R01 §5). */
    fun keyboardShortcuts() {}

    /** Hilfe › Galerie prüfen (Spec 13 §1.2). */
    fun checkGallery() {}

    /** Hilfe › Protokoll ansehen und teilen (Spec 13 §1.2). */
    fun showLog() {}
}

/** Stand des Zeitraffers für den Tab „Video". */
data class TimelapseState(val frames: Int, val recording: Boolean, val quality: TimelapseQuality)

/** Farbprofil und Farbtiefe der Leinwand für den Tab „Leinwand" (Spec 01 §2, 05 §4). */
data class CanvasColorState(
    val profile: ColorProfile = ColorProfile.Srgb,
    /** Ebenen tatsächlich in 16 Bit (die GPU kann es). */
    val deepColor: Boolean = false,
    /** 16 Bit gewünscht, aber die GPU kann es nicht: die Leinwand läuft in 8 Bit. */
    val deepUnavailable: Boolean = false,
    val softProof: Boolean = true,
)

/** Stand einer 3D-Leinwand für den Tab „3D". */
data class Model3DActionsState(val view3D: Boolean, val fingerPainting: Boolean)

private enum class ActionsTab { Add, Canvas, ThreeD, Share, Video, Prefs, Help }

/**
 * Aktionen-Menü (Schraubenschlüssel, Spec 02 §4): bisher die Tabs „Hinzufügen" (Datei/Foto einfügen) und „Teilen"
 * (PNG, JPEG mit Qualität; Teilen oder Speichern unter). Weitere Tabs folgen mit ihren Paketen. [busy] sperrt das
 * Teilen, solange ein Bild erstellt wird.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActionsPanel(
    actions: CanvasActions,
    busy: Boolean,
    modifier: Modifier = Modifier,
    guideEnabled: Boolean = false,
    timelapse: TimelapseState? = null,
    referenceOpen: Boolean = false,
    prefs: InterfaceSettings = InterfaceSettings(),
    pageAssist: Boolean = false,
    animationAssist: Boolean = false,
    model3D: Model3DActionsState? = null,
    color: CanvasColorState = CanvasColorState(),
    /** Unter dem Bild ist Papier zu sehen: der Export fragt, ob es mitkommt. */
    paperVisible: Boolean = false,
) {
    var tab by rememberSaveable { mutableStateOf(ActionsTab.Add) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.Png) }
    var quality by rememberSaveable { mutableIntStateOf(DEFAULT_JPEG_QUALITY) }
    var sixteenBit by rememberSaveable { mutableStateOf(false) }
    var pdfQuality by rememberSaveable { mutableStateOf(PdfQuality.Best) }
    var withPaper by rememberSaveable { mutableStateOf(true) }
    val options = ExportOptions(format, quality, sixteenBit, pdfQuality, paper = withPaper)
    Surface(
        modifier = modifier.width(480.dp).testTag("actions-panel"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val tabs = ActionsTab.entries.filter { it != ActionsTab.ThreeD || model3D != null }
            if (tab !in tabs) tab = ActionsTab.Add
            ScrollableTabRow(selectedTabIndex = tabs.indexOf(tab), edgePadding = 0.dp) {
                tabs.forEach { t ->
                    Tab(
                        selected = tab == t,
                        onClick = { tab = t },
                        modifier = Modifier.testTag("actions-tab-${t.name}"),
                        text = {
                            Text(
                                stringResource(
                                    when (t) {
                                        ActionsTab.Add -> R.string.actions_tab_add
                                        ActionsTab.Canvas -> R.string.actions_tab_canvas
                                        ActionsTab.ThreeD -> R.string.actions_tab_3d
                                        ActionsTab.Share -> R.string.actions_tab_share
                                        ActionsTab.Video -> R.string.actions_tab_video
                                        ActionsTab.Prefs -> R.string.actions_tab_prefs
                                        ActionsTab.Help -> R.string.actions_tab_help
                                    },
                                ),
                            )
                        },
                    )
                }
            }
            when (tab) {
                ActionsTab.Add -> {
                    ActionRow(stringResource(R.string.actions_insert_file), "actions-insert-file", actions::insertFile)
                    ActionRow(stringResource(R.string.actions_insert_photo), "actions-insert-photo", actions::insertPhoto)
                    ActionRow(
                        stringResource(R.string.actions_insert_private_photo), "actions-insert-private-photo",
                        actions::insertPrivatePhoto,
                    )
                    ActionRow(stringResource(R.string.actions_add_text), "actions-add-text", actions::addText)
                    ActionRow(stringResource(R.string.actions_cut), "actions-cut", actions::cut)
                    ActionRow(stringResource(R.string.actions_copy), "actions-copy", actions::copy)
                    ActionRow(stringResource(R.string.actions_copy_canvas), "actions-copy-canvas", actions::copyCanvas)
                    ActionRow(stringResource(R.string.actions_paste), "actions-paste", actions::paste)
                }
                ActionsTab.Canvas -> {
                    ActionRow(stringResource(R.string.actions_crop), "actions-crop", actions::cropCanvas)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.actions_drawing_guide),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Switch(
                            checked = guideEnabled,
                            onCheckedChange = actions::setDrawingGuide,
                            modifier = Modifier.spokenAs(stringResource(R.string.actions_drawing_guide)).testTag("actions-drawing-guide"),
                        )
                    }
                    ActionRow(stringResource(R.string.actions_edit_drawing_guide), "actions-edit-drawing-guide", actions::editDrawingGuide)
                    ActionRow(stringResource(R.string.actions_view), "actions-view", actions::openViewAids)
                    if (model3D == null) ActionRow(stringResource(R.string.actions_paper), "actions-paper", actions::openPaper)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.actions_reference),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Switch(checked = referenceOpen, onCheckedChange = actions::setReference, modifier = Modifier.spokenAs(stringResource(R.string.actions_reference)).testTag("actions-reference"))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.actions_page_assist),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Switch(checked = pageAssist, onCheckedChange = actions::setPageAssist, modifier = Modifier.spokenAs(stringResource(R.string.actions_page_assist)).testTag("actions-page-assist"))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.actions_animation_assist),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Switch(
                            checked = animationAssist,
                            onCheckedChange = actions::setAnimationAssist,
                            modifier = Modifier.spokenAs(stringResource(R.string.actions_animation_assist)).testTag("actions-animation-assist"),
                        )
                    }
                    ActionRow(stringResource(R.string.actions_fullscreen), "actions-fullscreen", actions::fullscreen)
                    if (color.profile.cmyk) {
                        PrefSwitch(stringResource(R.string.actions_soft_proof), "actions-soft-proof", color.softProof, actions::setSoftProof)
                    }
                    Text(
                        stringResource(
                            R.string.actions_color_info,
                            stringResource(app.atelier.gallery.profileLabel(color.profile)),
                            stringResource(if (color.deepColor) R.string.actions_tiff_16 else R.string.actions_tiff_8),
                        ) + if (color.deepUnavailable) "\n" + stringResource(R.string.actions_deep_unavailable) else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp).testTag("actions-color-info"),
                    )
                }
                ActionsTab.Prefs -> {
                    PrefSwitch(stringResource(R.string.prefs_light), "prefs-light", prefs.lightInterface) {
                        actions.updatePrefs(prefs.copy(lightInterface = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_right_handed), "prefs-right-handed", prefs.rightHandedInterface) {
                        actions.updatePrefs(prefs.copy(rightHandedInterface = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_brush_cursor), "prefs-brush-cursor", prefs.brushCursor) {
                        actions.updatePrefs(prefs.copy(brushCursor = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_dynamic_scaling), "prefs-dynamic-scaling", prefs.dynamicBrushScaling) {
                        actions.updatePrefs(prefs.copy(dynamicBrushScaling = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_lasso_fill), "prefs-lasso-fill", prefs.lassoFill) {
                        actions.updatePrefs(prefs.copy(lassoFill = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_lasso_outline), "prefs-lasso-outline", prefs.lassoOutline) {
                        actions.updatePrefs(prefs.copy(lassoOutline = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_project_canvas), "prefs-project-canvas", prefs.projectCanvas) {
                        actions.updatePrefs(prefs.copy(projectCanvas = it))
                    }
                    ActionRow(stringResource(R.string.actions_fill), "actions-fill", actions::fillOptions)
                    ActionRow(stringResource(R.string.actions_interface), "actions-interface", actions::interfaceSettings)
                    ActionRow(stringResource(R.string.actions_pressure), "actions-pressure", actions::pressureSettings)
                    ActionRow(stringResource(R.string.actions_gestures), "actions-gestures", actions::gestureControls)
                    Text(
                        stringResource(R.string.prefs_rapid_undo, prefs.rapidUndoDelayMs / 1000f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = prefs.rapidUndoDelayMs.toFloat(),
                        onValueChange = { actions.updatePrefs(prefs.withRapidUndoDelay((it / 50f).roundToInt() * 50)) },
                        valueRange = InterfaceSettings.MIN_RAPID_UNDO_MS.toFloat()..InterfaceSettings.MAX_RAPID_UNDO_MS.toFloat(),
                        modifier = Modifier.testTag("prefs-rapid-undo"),
                    )
                    Text(
                        stringResource(R.string.prefs_selection_mask, (prefs.selectionMaskVisibility * 100).roundToInt()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = prefs.selectionMaskVisibility,
                        onValueChange = { actions.updatePrefs(prefs.copy(selectionMaskVisibility = it)) },
                        modifier = Modifier.testTag("prefs-selection-mask"),
                    )
                    // Barrierefreiheit (R01 §3).
                    Text(
                        stringResource(R.string.prefs_accessibility),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    PrefSwitch(stringResource(R.string.prefs_companion), "prefs-companion", prefs.singleTouchCompanion) {
                        actions.updatePrefs(prefs.copy(singleTouchCompanion = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_tap_assist), "prefs-tap-assist", prefs.tapAssist) {
                        actions.updatePrefs(prefs.copy(tapAssist = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_color_description), "prefs-color-description", prefs.colorDescription) {
                        actions.updatePrefs(prefs.copy(colorDescription = it))
                    }
                    PrefSwitch(stringResource(R.string.prefs_feedback_tones), "prefs-feedback-tones", prefs.feedbackTones) {
                        actions.updatePrefs(prefs.copy(feedbackTones = it))
                    }
                }
                ActionsTab.ThreeD -> if (model3D != null) {
                    ActionRow(stringResource(R.string.actions_3d_light_studio), "actions-3d-light-studio", actions::openLightStudio)
                    PrefSwitch(stringResource(R.string.actions_3d_view), "actions-3d-view", model3D.view3D, actions::setView3D)
                    PrefSwitch(
                        stringResource(R.string.actions_3d_finger), "actions-3d-finger", model3D.fingerPainting,
                        actions::setFingerPainting3D,
                    )
                    ActionRow(stringResource(R.string.actions_3d_reset), "actions-3d-reset", actions::resetView3D)
                    Text(
                        stringResource(R.string.actions_3d_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ActionsTab.Help -> {
                    ActionRow(stringResource(R.string.help_advanced), "help-advanced", actions::advancedSettings)
                    ActionRow(stringResource(R.string.help_shortcuts), "help-shortcuts", actions::keyboardShortcuts)
                    ActionRow(stringResource(R.string.help_check_gallery), "help-check-gallery", actions::checkGallery)
                    ActionRow(stringResource(R.string.help_log), "help-log", actions::showLog)
                }
                ActionsTab.Video -> {
                    val frames = timelapse?.frames ?: 0
                    Text(
                        stringResource(R.string.timelapse_summary, frames, app.atelier.timelapse.clock(frames * 1000 / 30)),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("timelapse-summary"),
                    )
                    ActionRow(stringResource(R.string.timelapse_replay), "timelapse-replay", actions::playTimelapse)
                    ActionRow(stringResource(R.string.timelapse_export_full), "timelapse-export-full") { actions.exportTimelapse(short = false) }
                    ActionRow(stringResource(R.string.timelapse_export_short), "timelapse-export-short") { actions.exportTimelapse(short = true) }
                    ActionRow(stringResource(R.string.timelapse_gallery_full), "timelapse-gallery-full") { actions.timelapseToGallery(short = false) }
                    ActionRow(stringResource(R.string.timelapse_gallery_short), "timelapse-gallery-short") { actions.timelapseToGallery(short = true) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.timelapse_record),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Switch(
                            checked = (timelapse?.recording ?: true) && !prefs.timelapseDisabled,
                            onCheckedChange = actions::setTimelapseRecording,
                            enabled = !prefs.timelapseDisabled,
                            modifier = Modifier.spokenAs(stringResource(R.string.timelapse_record)).testTag("timelapse-recording"),
                        )
                    }
                    if (prefs.timelapseDisabled) {
                        Text(
                            stringResource(R.string.timelapse_disabled),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // Die Auflösung lässt sich nur vor dem ersten Bild wählen: die Stücke müssen zusammenpassen.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimelapseQuality.entries.forEach { q ->
                            FilterChip(
                                selected = timelapse?.quality == q,
                                enabled = frames == 0,
                                onClick = { actions.setTimelapseQuality(q) },
                                label = { Text(stringResource(qualityLabel(q))) },
                                modifier = Modifier.testTag("timelapse-quality-${q.name}"),
                            )
                        }
                    }
                }
                ActionsTab.Share -> {
                    Text(stringResource(R.string.actions_format), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExportFormat.entries.forEach { f ->
                            FilterChip(
                                selected = format == f,
                                onClick = { format = f },
                                label = { Text(f.name.uppercase()) },
                                modifier = Modifier.testTag("actions-format-${f.name}"),
                            )
                        }
                    }
                    when (format) {
                        ExportFormat.Jpeg, ExportFormat.WebP -> {
                            Text(
                                if (format == ExportFormat.WebP && quality >= 100) stringResource(R.string.actions_quality_lossless)
                                else stringResource(R.string.actions_quality, quality),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Slider(
                                value = quality.toFloat(),
                                onValueChange = { quality = it.roundToInt() },
                                valueRange = 0f..100f,
                                modifier = Modifier.testTag("actions-quality"),
                            )
                        }
                        ExportFormat.Tiff, ExportFormat.Png -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(false, true).forEach { bits ->
                                    FilterChip(
                                        selected = sixteenBit == bits,
                                        onClick = { sixteenBit = bits },
                                        label = { Text(stringResource(if (bits) R.string.actions_tiff_16 else R.string.actions_tiff_8)) },
                                        modifier = Modifier.testTag("actions-tiff-${if (bits) 16 else 8}"),
                                    )
                                }
                            }
                            if (format == ExportFormat.Tiff && color.profile.cmyk) {
                                Text(
                                    stringResource(R.string.actions_tiff_cmyk),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("actions-tiff-cmyk"),
                                )
                            }
                        }
                        ExportFormat.Pdf -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PdfQuality.entries.forEach { q ->
                                FilterChip(
                                    selected = pdfQuality == q,
                                    onClick = { pdfQuality = q },
                                    label = { Text(stringResource(pdfQualityLabel(q))) },
                                    modifier = Modifier.testTag("actions-pdf-${q.name}"),
                                )
                            }
                        }
                        ExportFormat.Psd -> Text(
                            stringResource(R.string.actions_psd_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ExportFormat.Png -> Unit
                    }
                    if (paperVisible && format != ExportFormat.Psd) {
                        PrefSwitch(stringResource(R.string.actions_with_paper), "actions-with-paper", withPaper) { withPaper = it }
                    }
                    if (busy) {
                        Text(stringResource(R.string.actions_busy), style = MaterialTheme.typography.bodyMedium)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { actions.share(options) },
                            enabled = !busy,
                            modifier = Modifier.testTag("actions-share"),
                        ) { Text(stringResource(R.string.actions_share)) }
                        OutlinedButton(
                            onClick = { actions.saveAs(options) },
                            enabled = !busy,
                            modifier = Modifier.testTag("actions-save"),
                        ) { Text(stringResource(R.string.actions_save_as)) }
                        if (MediaSaver.supports(format.mimeType)) {
                            OutlinedButton(
                                onClick = { actions.saveToGallery(options) },
                                enabled = !busy,
                                modifier = Modifier.testTag("actions-gallery"),
                            ) { Text(stringResource(R.string.actions_save_gallery)) }
                        }
                    }
                    Text(
                        stringResource(R.string.actions_share_layers),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    LayerExport.entries.forEach { kind ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(if (kind == LayerExport.PngFiles) R.string.actions_layers_png else R.string.actions_layers_pdf),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            )
                            TextButton(
                                onClick = { actions.shareLayers(kind, save = false) },
                                enabled = !busy,
                                modifier = Modifier.testTag("actions-layers-${kind.name}-share"),
                            ) { Text(stringResource(R.string.actions_share)) }
                            TextButton(
                                onClick = { actions.shareLayers(kind, save = true) },
                                enabled = !busy,
                                modifier = Modifier.testTag("actions-layers-${kind.name}-save"),
                            ) { Text(stringResource(R.string.actions_save_short)) }
                        }
                    }
                    ActionRow(stringResource(R.string.actions_animation_export), "actions-animation-export", actions::exportAnimation)
                    if (model3D != null) {
                        Text(
                            stringResource(R.string.actions_3d_share),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        app.atelier.model3d.Share3D.entries.forEach { kind ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(share3DLabel(kind)),
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                                )
                                TextButton(
                                    onClick = { actions.share3D(kind, save = false) },
                                    enabled = !busy,
                                    modifier = Modifier.testTag("actions-3d-${kind.name}-share"),
                                ) { Text(stringResource(R.string.actions_share)) }
                                TextButton(
                                    onClick = { actions.share3D(kind, save = true) },
                                    enabled = !busy,
                                    modifier = Modifier.testTag("actions-3d-${kind.name}-save"),
                                ) { Text(stringResource(R.string.actions_save_short)) }
                                if (MediaSaver.supports(kind.mimeType)) {
                                    TextButton(
                                        onClick = { actions.share3DToGallery(kind) },
                                        enabled = !busy,
                                        modifier = Modifier.testTag("actions-3d-${kind.name}-gallery"),
                                    ) { Text(stringResource(R.string.actions_gallery_short)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrefSwitch(text: String, tag: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.spokenAs(text).testTag(tag))
    }
}

@Composable
private fun ActionRow(text: String, tag: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp)
            .testTag(tag),
    )
}

private fun share3DLabel(kind: app.atelier.model3d.Share3D): Int = when (kind) {
    app.atelier.model3d.Share3D.Glb -> R.string.actions_3d_share_Glb
    app.atelier.model3d.Share3D.Obj -> R.string.actions_3d_share_Obj
    app.atelier.model3d.Share3D.Image -> R.string.actions_3d_share_Image
    app.atelier.model3d.Share3D.TurntableGif -> R.string.actions_3d_share_TurntableGif
    app.atelier.model3d.Share3D.TurntableVideo -> R.string.actions_3d_share_TurntableVideo
    app.atelier.model3d.Share3D.Texture -> R.string.actions_3d_share_Texture
}

private fun pdfQualityLabel(q: PdfQuality): Int = when (q) {
    PdfQuality.Good -> R.string.actions_pdf_good
    PdfQuality.Better -> R.string.actions_pdf_better
    PdfQuality.Best -> R.string.actions_pdf_best
}

private fun qualityLabel(q: TimelapseQuality): Int = when (q) {
    TimelapseQuality.P1080 -> R.string.timelapse_quality_1080
    TimelapseQuality.K2 -> R.string.timelapse_quality_2k
    TimelapseQuality.K4 -> R.string.timelapse_quality_4k
}

/** Voreinstellung der JPEG-Qualität. */
const val DEFAULT_JPEG_QUALITY = 90

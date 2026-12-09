package app.atelier.canvas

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
import androidx.compose.material3.Button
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
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.core.io.timelapse.TimelapseQuality
import app.atelier.share.ExportFormat
import kotlin.math.roundToInt

/** Was das Aktionen-Menü auslöst (Spec 02 §4); das Lesen und Schreiben der Dateien übernimmt der Aufrufer. */
interface CanvasActions {
    fun insertFile()
    fun insertPhoto()

    /** Hinzufügen › Text hinzufügen (Spec 08 §4). */
    fun addText() {}
    fun share(format: ExportFormat, quality: Int)
    fun saveAs(format: ExportFormat, quality: Int)

    /** Leinwand › Zuschneiden & Größe ändern (Spec 06 §4). */
    fun cropCanvas() {}

    /** Leinwand › Zeichenhilfe an/aus (Spec 08 §1). */
    fun setDrawingGuide(on: Boolean) {}

    /** Leinwand › Zeichenhilfe bearbeiten. */
    fun editDrawingGuide() {}

    /** Leinwand › Referenz (Spec 08 §5). */
    fun setReference(on: Boolean) {}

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

    /** Einstellungen ändern (Spec 02 §4): helle Oberfläche, Seitenleiste rechts, Pinselcursor usw. */
    fun updatePrefs(prefs: InterfaceSettings) {}

    /** Video › Zeitraffer-Wiedergabe (Spec 08 §7). */
    fun playTimelapse() {}

    /** Video › Zeitraffer exportieren: volle Länge oder auf 30 Sekunden gekürzt. */
    fun exportTimelapse(short: Boolean) {}

    fun setTimelapseRecording(on: Boolean) {}

    fun setTimelapseQuality(quality: TimelapseQuality) {}
}

/** Stand des Zeitraffers für den Tab „Video". */
data class TimelapseState(val frames: Int, val recording: Boolean, val quality: TimelapseQuality)

private enum class ActionsTab { Add, Canvas, Share, Video, Prefs }

/**
 * Aktionen-Menü (Schraubenschlüssel, Spec 02 §4): bisher die Tabs „Hinzufügen" (Datei/Foto einfügen) und „Teilen"
 * (PNG, JPEG mit Qualität; Teilen oder Speichern unter). Weitere Tabs folgen mit ihren Paketen. [busy] sperrt das
 * Teilen, solange ein Bild erstellt wird.
 */
@Composable
fun ActionsPanel(
    actions: CanvasActions,
    busy: Boolean,
    modifier: Modifier = Modifier,
    guideEnabled: Boolean = false,
    timelapse: TimelapseState? = null,
    referenceOpen: Boolean = false,
    prefs: InterfaceSettings = InterfaceSettings(),
) {
    var tab by rememberSaveable { mutableStateOf(ActionsTab.Add) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.Png) }
    var quality by rememberSaveable { mutableIntStateOf(DEFAULT_JPEG_QUALITY) }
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
            ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 0.dp) {
                ActionsTab.entries.forEach { t ->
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
                                        ActionsTab.Share -> R.string.actions_tab_share
                                        ActionsTab.Video -> R.string.actions_tab_video
                                        ActionsTab.Prefs -> R.string.actions_tab_prefs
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
                            modifier = Modifier.testTag("actions-drawing-guide"),
                        )
                    }
                    ActionRow(stringResource(R.string.actions_edit_drawing_guide), "actions-edit-drawing-guide", actions::editDrawingGuide)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.actions_reference),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Switch(checked = referenceOpen, onCheckedChange = actions::setReference, modifier = Modifier.testTag("actions-reference"))
                    }
                    ActionRow(stringResource(R.string.actions_fullscreen), "actions-fullscreen", actions::fullscreen)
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.timelapse_record),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Switch(
                            checked = timelapse?.recording ?: true,
                            onCheckedChange = actions::setTimelapseRecording,
                            modifier = Modifier.testTag("timelapse-recording"),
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExportFormat.entries.forEach { f ->
                            FilterChip(
                                selected = format == f,
                                onClick = { format = f },
                                label = { Text(f.name.uppercase()) },
                                modifier = Modifier.testTag("actions-format-${f.name}"),
                            )
                        }
                    }
                    if (format == ExportFormat.Jpeg) {
                        Text(stringResource(R.string.actions_quality, quality), style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = quality.toFloat(),
                            onValueChange = { quality = it.roundToInt() },
                            valueRange = 0f..100f,
                            modifier = Modifier.testTag("actions-quality"),
                        )
                    }
                    if (busy) {
                        Text(stringResource(R.string.actions_busy), style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { actions.share(format, quality) },
                            enabled = !busy,
                            modifier = Modifier.testTag("actions-share"),
                        ) { Text(stringResource(R.string.actions_share)) }
                        OutlinedButton(
                            onClick = { actions.saveAs(format, quality) },
                            enabled = !busy,
                            modifier = Modifier.testTag("actions-save"),
                        ) { Text(stringResource(R.string.actions_save_as)) }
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
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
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

private fun qualityLabel(q: TimelapseQuality): Int = when (q) {
    TimelapseQuality.P1080 -> R.string.timelapse_quality_1080
    TimelapseQuality.K2 -> R.string.timelapse_quality_2k
    TimelapseQuality.K4 -> R.string.timelapse_quality_4k
}

/** Voreinstellung der JPEG-Qualität. */
const val DEFAULT_JPEG_QUALITY = 90

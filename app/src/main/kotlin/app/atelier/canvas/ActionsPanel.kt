package app.atelier.canvas

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
}

private enum class ActionsTab { Add, Canvas, Share }

/**
 * Aktionen-Menü (Schraubenschlüssel, Spec 02 §4): bisher die Tabs „Hinzufügen" (Datei/Foto einfügen) und „Teilen"
 * (PNG, JPEG mit Qualität; Teilen oder Speichern unter). Weitere Tabs folgen mit ihren Paketen. [busy] sperrt das
 * Teilen, solange ein Bild erstellt wird.
 */
@Composable
fun ActionsPanel(actions: CanvasActions, busy: Boolean, modifier: Modifier = Modifier, guideEnabled: Boolean = false) {
    var tab by rememberSaveable { mutableStateOf(ActionsTab.Add) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.Png) }
    var quality by rememberSaveable { mutableIntStateOf(DEFAULT_JPEG_QUALITY) }
    Surface(
        modifier = modifier.width(320.dp).testTag("actions-panel"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TabRow(selectedTabIndex = tab.ordinal) {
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

/** Voreinstellung der JPEG-Qualität. */
const val DEFAULT_JPEG_QUALITY = 90

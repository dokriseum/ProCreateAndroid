package app.atelier.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.Document
import app.atelier.core.document.LayerId
import kotlin.math.roundToInt

/**
 * Schlichtes Ebenen-Panel zum Ausprobieren des Dokumentmodells (M1-LY-01): Ebene hinzufügen, aktivieren,
 * ein-/ausblenden, Deckkraft der aktiven Ebene, Hintergrund ein-/ausblenden. Wird durch das vollständige
 * Panel mit Gesten aus Spec 04 §1 ersetzt (M1-LY-03).
 */
@Composable
fun LayerPanel(
    document: Document,
    onAddLayer: () -> Unit,
    onSelect: (LayerId) -> Unit,
    onVisibleChange: (LayerId, Boolean) -> Unit,
    onOpacityChange: (LayerId, Float) -> Unit,
    onBackgroundVisibleChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.width(280.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.layers_title), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 8.dp))
                TextButton(onClick = onAddLayer) { Text(stringResource(R.string.layers_add)) }
            }
            // Oberste Ebene zuerst, wie im Referenzprodukt.
            for (layer in document.layers.asReversed()) {
                val active = layer.id == document.activeLayerId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
                            RoundedCornerShape(8.dp),
                        )
                        .clickable(role = Role.Button) { onSelect(layer.id) }
                        .padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(layer.name, modifier = Modifier.weight(1f))
                    Text("${(layer.opacity * 100).roundToInt()} %", style = MaterialTheme.typography.bodySmall)
                    Checkbox(checked = layer.visible, onCheckedChange = { onVisibleChange(layer.id, it) })
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.layers_background), modifier = Modifier.weight(1f))
                Checkbox(checked = document.background.visible, onCheckedChange = onBackgroundVisibleChange)
            }
            val active = document.activeLayer
            Text(
                stringResource(R.string.layers_opacity, active.name, (active.opacity * 100).roundToInt()),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp),
            )
            Slider(
                value = active.opacity,
                onValueChange = { onOpacityChange(active.id, it) },
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

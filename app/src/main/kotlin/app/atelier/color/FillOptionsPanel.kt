package app.atelier.color

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.brushstudio.Hint
import app.atelier.brushstudio.ParamSlider
import app.atelier.brushstudio.SectionTitle
import app.atelier.core.document.FillBoundary
import app.atelier.core.document.FillOptions
import app.atelier.core.io.settings.InterfaceSettings
import kotlin.math.roundToInt

private fun label(boundary: FillBoundary) = when (boundary) {
    FillBoundary.Layer -> R.string.fill_boundary_layer
    FillBoundary.Reference -> R.string.fill_boundary_reference
    FillBoundary.Visible -> R.string.fill_boundary_visible
}

/**
 * Füllen (Spec 13 §4.1): was die Fläche begrenzt, Lückenschluss und Symmetrie. Gilt ab der nächsten Füllung, für
 * ColorDrop, SwatchDrop und „Füllung fortsetzen".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FillOptionsPanel(
    settings: InterfaceSettings,
    /** Gibt es eine Referenz-Ebene? Ohne begrenzt die aktive Ebene. */
    hasReference: Boolean,
    onChange: (InterfaceSettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.width(480.dp).testTag("fill-options"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.fill_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose, modifier = Modifier.testTag("fill-close")) { Text(stringResource(R.string.fill_close)) }
            }
            SectionTitle(stringResource(R.string.fill_boundary))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (boundary in FillBoundary.entries) {
                    FilterChip(
                        selected = settings.fillBoundary == boundary,
                        onClick = { onChange(settings.copy(fillBoundary = boundary)) },
                        label = { Text(stringResource(label(boundary))) },
                        modifier = Modifier.testTag("fill-boundary-${boundary.name}"),
                    )
                }
            }
            if (settings.fillBoundary == FillBoundary.Reference && !hasReference) Hint(stringResource(R.string.fill_no_reference))
            val off = stringResource(R.string.fill_gap_off)
            ParamSlider(
                stringResource(R.string.fill_gap),
                settings.fillGapPx.toFloat(),
                { onChange(settings.copy(fillGapPx = it.roundToInt())) },
                "fill-gap",
                range = 0f..FillOptions.MAX_GAP_PX.toFloat(),
                format = { if (it.roundToInt() == 0) off else "${it.roundToInt()} px" },
            )
            Hint(stringResource(R.string.fill_gap_hint))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val mirror = stringResource(R.string.fill_mirror)
                Text(mirror, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.fillMirror,
                    onCheckedChange = { onChange(settings.copy(fillMirror = it)) },
                    modifier = Modifier.semantics { contentDescription = mirror }.testTag("fill-mirror"),
                )
            }
            Hint(stringResource(R.string.fill_mirror_hint))
        }
    }
}

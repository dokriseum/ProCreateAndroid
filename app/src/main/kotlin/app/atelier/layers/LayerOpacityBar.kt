package app.atelier.layers

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.Layer
import kotlin.math.roundToInt

/** Deckkraft der aktiven Ebene über das QuickMenu (R01 §7), ohne das Ebenen-Panel zu öffnen. */
@Composable
fun LayerOpacityBar(layer: Layer, onOpacity: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.layers_opacity, layer.name, (layer.opacity * 100).roundToInt())
    Surface(
        modifier = modifier.testTag("layer-opacity-bar"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 4.dp,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp),
            )
            Slider(
                value = layer.opacity,
                onValueChange = onOpacity,
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .width(220.dp)
                    .semantics { contentDescription = label }
                    .testTag("layer-opacity-slider"),
            )
            TextButton(onClick = onDone, modifier = Modifier.testTag("layer-opacity-done")) {
                Text(stringResource(R.string.quickshape_done))
            }
        }
    }
}

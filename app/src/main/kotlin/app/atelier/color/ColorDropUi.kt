package app.atelier.color

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Slider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import kotlin.math.roundToInt

/** Schwellwert-Anzeige oben, solange beim ColorDrop seitlich gezogen wird (Spec 05 §3). */
@Composable
fun ThresholdBar(threshold: Float, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.width(320.dp).testTag("colordrop-threshold"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.colordrop_threshold, (threshold * 100).roundToInt()),
                style = MaterialTheme.typography.labelLarge,
            )
            LinearProgressIndicator(progress = { threshold }, modifier = Modifier.width(296.dp))
        }
    }
}

/** Leiste beim Umfärben (R03 §1.9): Flut-Slider und „Fertig". */
@Composable
fun RecolorBar(flood: Float, onFlood: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.width(420.dp).testTag("recolor-bar"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 4.dp,
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.recolor_flood, (flood * 100).roundToInt()),
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(value = flood, onValueChange = onFlood, modifier = Modifier.testTag("recolor-flood"))
            }
            TextButton(onClick = onDone, modifier = Modifier.testTag("recolor-done")) {
                Text(stringResource(R.string.recolor_done))
            }
        }
    }
}

/** Fadenkreuz beim Umfärben: Ring in der aktuellen Farbe mit Kreuz; Mitte = die umzufärbende Stelle. */
@Composable
fun RecolorReticle(argb: Int, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(RETICLE_SIZE).testTag("recolor-reticle")) {
        val r = size.minDimension / 2f
        val c = center
        drawCircle(Color.Black.copy(alpha = 0.6f), radius = r - 1.dp.toPx(), center = c, style = Stroke(5.dp.toPx()))
        drawCircle(Color(argb), radius = r - 1.dp.toPx(), center = c, style = Stroke(3.dp.toPx()))
        val gap = 4.dp.toPx()
        val arm = r * 0.6f
        for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
            val from = Offset(c.x + dx * gap, c.y + dy * gap)
            val to = Offset(c.x + dx * arm, c.y + dy * arm)
            drawLine(Color.Black.copy(alpha = 0.6f), from, to, strokeWidth = 3.dp.toPx())
            drawLine(Color.White, from, to, strokeWidth = 1.5f.dp.toPx())
        }
    }
}

/** Durchmesser des Fadenkreuzes beim Umfärben. */
val RETICLE_SIZE = 56.dp

/** „Füllung fortsetzen" nach einem ColorDrop; ist der Modus aktiv, füllt jeder Tipp auf die Leinwand. */
@Composable
fun ContinueFillBanner(
    active: Boolean,
    onContinue: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
    onOptions: () -> Unit = {},
) {
    Surface(
        modifier = modifier.testTag("colordrop-continue"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 4.dp,
    ) {
        Row(modifier = Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (active) {
                Text(stringResource(R.string.colordrop_continuing), modifier = Modifier.padding(horizontal = 12.dp))
                TextButton(onClick = onEnd, modifier = Modifier.testTag("colordrop-end")) {
                    Text(stringResource(R.string.colordrop_end))
                }
            } else {
                TextButton(onClick = onContinue, modifier = Modifier.testTag("colordrop-continue-button")) {
                    Text(stringResource(R.string.colordrop_continue))
                }
            }
            TextButton(onClick = onOptions, modifier = Modifier.testTag("colordrop-options")) {
                Text(stringResource(R.string.fill_options_button))
            }
        }
    }
}

/** Eine große Fläche rechnet noch (Spec 13 §4.1): abbrechen lässt sie samt Rückgängig-Schritt verschwinden. */
@Composable
fun FillBusyBanner(onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.testTag("fill-busy"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 4.dp,
    ) {
        Row(modifier = Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.fill_busy), modifier = Modifier.padding(horizontal = 12.dp))
            TextButton(onClick = onCancel, modifier = Modifier.testTag("fill-cancel")) {
                Text(stringResource(R.string.fill_cancel))
            }
        }
    }
}

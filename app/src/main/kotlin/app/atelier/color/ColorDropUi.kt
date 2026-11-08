package app.atelier.color

import androidx.compose.foundation.layout.Arrangement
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

/** „Füllung fortsetzen" nach einem ColorDrop; ist der Modus aktiv, füllt jeder Tipp auf die Leinwand. */
@Composable
fun ContinueFillBanner(active: Boolean, onContinue: () -> Unit, onEnd: () -> Unit, modifier: Modifier = Modifier) {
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
        }
    }
}

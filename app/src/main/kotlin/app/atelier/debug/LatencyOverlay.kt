package app.atelier.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.engine.LatencyStats
import app.atelier.engine.LatencySummary
import app.atelier.engine.RenderBackend
import kotlinx.coroutines.delay

/** Aktualisierungsintervall des Overlays; schneller wäre nicht lesbar. */
private const val REFRESH_MS = 250L

/**
 * Diagnose-Overlay mit der Latenz Eingabe → Bild (M0-QA-01). Fragt [stats] auf dem Main-Thread ab,
 * solange es sichtbar ist; null bedeutet, dass keine Werte verfügbar sind (z. B. Engine geschlossen).
 * Eingefärbt nach den Budgets aus Spec 10 §2; die Anzeige-Latenz hat Vorrang vor der Übergabe-Latenz.
 */
@Composable
fun LatencyOverlay(engineVersion: String, stats: () -> LatencyStats?, modifier: Modifier = Modifier) {
    var current by remember { mutableStateOf<LatencyStats?>(null) }
    LaunchedEffect(stats) {
        while (true) {
            current = stats()
            delay(REFRESH_MS)
        }
    }

    val shown = current
    val reference = shown?.toPresent?.takeIf { it.count > 0 } ?: shown?.toSwap?.takeIf { it.count > 0 }
    val accent = reference?.let { ratingColor(LatencyBudget.rate(it.meanMs)) } ?: Color.White

    Column(
        modifier = modifier
            .background(Color(0xCC000000), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
        Text(stringResource(R.string.latency_title, engineVersion), style = style, color = Color.White)
        if (shown == null) {
            Text(stringResource(R.string.latency_unavailable), style = style, color = Color.White)
            return@Column
        }
        Text(summaryLine(R.string.latency_to_swap, shown.toSwap), style = style, color = accent)
        Text(
            shown.toPresent?.let { summaryLine(R.string.latency_to_present, it) }
                ?: stringResource(R.string.latency_to_present_unsupported),
            style = style,
            color = if (shown.toPresent != null) accent else Color.LightGray,
        )
        Text(
            stringResource(if (shown.frontBuffer) R.string.latency_front_buffer_on else R.string.latency_front_buffer_off),
            style = style,
            color = Color.LightGray,
        )
        if (shown.backend != RenderBackend.None) {
            Text(stringResource(R.string.latency_backend, shown.backend.name), style = style, color = Color.LightGray)
        }
        if (shown.droppedSamples > 0) {
            Text(stringResource(R.string.latency_dropped, shown.droppedSamples), style = style, color = Color(0xFFFF8A80))
        }
    }
}

@Composable
private fun summaryLine(label: Int, summary: LatencySummary): String =
    if (summary.count == 0) {
        stringResource(R.string.latency_no_measurement, stringResource(label))
    } else {
        stringResource(R.string.latency_summary, stringResource(label), summary.lastMs, summary.meanMs, summary.maxMs)
    }

private fun ratingColor(rating: LatencyRating): Color = when (rating) {
    LatencyRating.WithinHighEnd -> Color(0xFF81C784)
    LatencyRating.WithinMidRange -> Color(0xFFFFD54F)
    LatencyRating.OverBudget -> Color(0xFFFF8A80)
}

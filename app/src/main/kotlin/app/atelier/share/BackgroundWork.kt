package app.atelier.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.io.WorkStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * Lange Import- und Exportaufträge (Spec 13 §1.5): immer nur einer zur Zeit, mit Fortschritt und Abbrechen. Der
 * Auftrag bekommt einen [WorkStep]; ist abgebrochen, wirft dessen nächster Aufruf, und der Auftrag räumt in `finally`
 * auf. [current] bleibt stehen, bis das geschehen ist. Alles auf dem Main-Thread benutzen (den [WorkStep] überall).
 */
class BackgroundWork(private val scope: CoroutineScope) {
    class Item(val title: String) {
        var fraction by mutableFloatStateOf(0f)
            internal set
        var canceling by mutableStateOf(false)
            internal set
        internal var job: Job? = null
    }

    var current by mutableStateOf<Item?>(null)
        private set

    val busy: Boolean get() = current != null

    /** Startet den Auftrag; false, wenn schon einer läuft. */
    fun start(title: String, block: suspend (WorkStep) -> Unit): Boolean {
        if (busy) return false
        val item = Item(title)
        current = item
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val me = coroutineContext
            block(WorkStep { fraction ->
                me.ensureActive()
                item.fraction = fraction.coerceIn(0f, 1f)
            })
        }
        item.job = job
        // Auch wenn der Auftrag vor seinem ersten Schritt endet.
        job.invokeOnCompletion { scope.launch { if (current === item) current = null } }
        job.start()
        return true
    }

    fun cancel() {
        val item = current ?: return
        item.canceling = true
        item.job?.cancel()
    }
}

/** [block] ohne Absturz: Fehler werden zu null, ein Abbruch läuft weiter. */
inline fun <T> orNull(block: () -> T?): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
} catch (e: OutOfMemoryError) {
    null
}

/** Karte mit Fortschritt und „Abbrechen"; erst nach einer halben Sekunde, kurze Aufträge zeigen nichts. */
@Composable
fun WorkCard(work: BackgroundWork, modifier: Modifier = Modifier) {
    val item = work.current ?: return
    var shown by remember(item) { mutableStateOf(false) }
    LaunchedEffect(item) {
        delay(SHOW_AFTER_MS)
        shown = true
    }
    if (!shown) return
    Surface(
        modifier = modifier.widthIn(min = 280.dp, max = 400.dp).testTag("work-card"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 8.dp))
            LinearProgressIndicator(
                progress = { item.fraction },
                modifier = Modifier.fillMaxWidth().padding(end = 8.dp).testTag("work-progress"),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (item.canceling) stringResource(R.string.work_canceling)
                    else stringResource(R.string.work_percent, (item.fraction * 100).toInt()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = work::cancel, enabled = !item.canceling, modifier = Modifier.testTag("work-cancel")) {
                    Text(stringResource(R.string.work_cancel))
                }
            }
        }
    }
}

private const val SHOW_AFTER_MS = 500L

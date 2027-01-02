package app.atelier.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.Document
import app.atelier.core.document.isViewHidden
import app.atelier.core.document.LayerId
import kotlin.math.roundToInt

/**
 * Ebenenauswahl per Berührung (Spec 04 Ergänzungen, Gestensteuerung): welche Ebenen unter dem Finger Deckung haben.
 * Gelesen wird aus den Ebenen-Vorschaubildern; das genügt, um die Ebene unter dem Finger zu finden, und kostet keinen
 * Zugriff auf den Kern.
 */
object LayerHitTest {
    /** Ab dieser Deckung (0..255) zählt eine Ebene als getroffen. */
    const val ALPHA_THRESHOLD = 16

    /**
     * Sichtbare Rasterebenen mit Deckung an der relativen Stelle ([u], [v] in 0..1 der Leinwand), oberste zuerst.
     * [alpha] liefert die Deckung 0..255 einer Ebene dort (null = unbekannt, zählt nicht). Ausgeblendete, durch Solo
     * verborgene und Ebenen in ausgeblendeten Gruppen zählen nicht.
     */
    fun layersAt(document: Document, u: Float, v: Float, alpha: (LayerId, Float, Float) -> Int?): List<LayerId> {
        if (u !in 0f..1f || v !in 0f..1f) return emptyList()
        return document.layers.asReversed()
            .filter { it.hasPixels && document.isShown(it.id) && !document.isViewHidden(it.id) && it.opacity > 0f }
            .filter { (alpha(it.id, u, v) ?: 0) >= ALPHA_THRESHOLD }
            .map { it.id }
    }
}

/** Laufende Ebenenauswahl: Stelle auf dem Bildschirm, getroffene Ebenen (oberste zuerst); [choosing] = Liste zum Antippen. */
data class LayerPickState(val at: Offset, val candidates: List<LayerId>, val choosing: Boolean = false)

/**
 * Anzeige der Ebenenauswahl neben dem Finger: beim Bewegen die getroffenen Ebenen (die oberste hervorgehoben), nach dem
 * Loslassen bei Überlappung als Liste zum Wählen.
 */
@Composable
fun LayerPickOverlay(state: LayerPickState, document: Document, onChoose: (LayerId) -> Unit) {
    val density = LocalDensity.current
    val offset = with(density) { IntOffset((state.at.x + 24.dp.toPx()).roundToInt(), (state.at.y - 24.dp.toPx()).roundToInt()) }
    Surface(
        modifier = Modifier.offset { offset }.width(220.dp).testTag("layer-pick"),
        shape = RoundedCornerShape(10.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        Column(modifier = Modifier.padding(6.dp)) {
            if (state.choosing) {
                Text(
                    stringResource(R.string.layer_select_choose),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (state.candidates.isEmpty()) {
                Text(stringResource(R.string.layer_select_none), modifier = Modifier.padding(8.dp))
            }
            state.candidates.forEachIndexed { index, id ->
                val name = document.layer(id)?.name ?: return@forEachIndexed
                val highlighted = index == 0 && !state.choosing
                Text(
                    name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (highlighted) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .then(if (state.choosing) Modifier.clickable { onChoose(id) } else Modifier)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .width(196.dp)
                        .testTag("layer-pick-$id"),
                )
            }
        }
    }
}

package app.atelier.layers

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.LayerTag
import app.atelier.core.ui.DropdownMenu

/** Farbmarkierungen (Spec 13 §5.1): Töne, die sich auch auf hellem und dunklem Panel voneinander abheben. */
internal val LayerTag.color: Color
    get() = when (this) {
        LayerTag.Red -> Color(0xFFE5484D)
        LayerTag.Orange -> Color(0xFFF2841C)
        LayerTag.Yellow -> Color(0xFFE8C21A)
        LayerTag.Green -> Color(0xFF3FA650)
        LayerTag.Turquoise -> Color(0xFF17B3B3)
        LayerTag.Blue -> Color(0xFF3B82F6)
        LayerTag.Violet -> Color(0xFF9A5CF0)
        LayerTag.Grey -> Color(0xFF8C9199)
    }

@StringRes
internal fun tagName(tag: LayerTag): Int = when (tag) {
    LayerTag.Red -> R.string.layer_tag_red
    LayerTag.Orange -> R.string.layer_tag_orange
    LayerTag.Yellow -> R.string.layer_tag_yellow
    LayerTag.Green -> R.string.layer_tag_green
    LayerTag.Turquoise -> R.string.layer_tag_turquoise
    LayerTag.Blue -> R.string.layer_tag_blue
    LayerTag.Violet -> R.string.layer_tag_violet
    LayerTag.Grey -> R.string.layer_tag_grey
}

/** Punkt neben dem Namen; TalkBack liest „Farbmarkierung Blau". */
@Composable
internal fun TagDot(tag: LayerTag, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.layers_tag_of, stringResource(tagName(tag)))
    Box(modifier.size(10.dp).background(tag.color, CircleShape).semantics { contentDescription = label })
}

/** Auswahl der Farbmarkierung: „Keine" und acht Farben. [current] = null, wenn keine oder verschiedene gesetzt sind. */
@Composable
internal fun TagMenu(expanded: Boolean, current: LayerTag?, onDismiss: () -> Unit, onPick: (LayerTag?) -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = Modifier.testTag("layer-tag-menu")) {
        Text(
            stringResource(R.string.layers_tag),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Column(Modifier.padding(horizontal = 8.dp)) {
            (listOf<LayerTag?>(null) + LayerTag.entries).chunked(SWATCHES_PER_ROW).forEach { line ->
                Row {
                    line.forEach { tag ->
                        val label = stringResource(if (tag == null) R.string.layer_tag_none else tagName(tag))
                        val outline = MaterialTheme.colorScheme.onSurface
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .selectable(selected = tag == current, role = Role.RadioButton) {
                                    onDismiss()
                                    onPick(tag)
                                }
                                .semantics { contentDescription = label }
                                .testTag("layer-tag-${tag?.name ?: "none"}"),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(28.dp)
                                    .background(tag?.color ?: Color.Transparent, CircleShape)
                                    .border(
                                        if (tag == current) 3.dp else 1.dp,
                                        outline.copy(alpha = if (tag == current) 1f else 0.3f),
                                        CircleShape,
                                    ),
                            ) {
                                if (tag == null) Text("×", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val SWATCHES_PER_ROW = 5

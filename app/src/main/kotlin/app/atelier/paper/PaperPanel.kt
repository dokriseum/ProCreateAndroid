package app.atelier.paper

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.brushstudio.Hint
import app.atelier.brushstudio.ImageChoice
import app.atelier.brushstudio.ParamSlider
import app.atelier.brushstudio.SectionTitle
import app.atelier.brushstudio.StudioScales
import app.atelier.core.brushes.BrushTextures
import app.atelier.core.document.Background
import app.atelier.core.document.Paper
import kotlin.math.log2
import kotlin.math.pow

/** Papierfarben zum Antippen; jede andere über „Aktuelle Farbe". */
private val PAPER_COLORS = listOf(
    Background.WHITE to R.string.paper_color_white,
    0xFFF6EFE0.toInt() to R.string.paper_color_cream,
    0xFFD8D8D6.toInt() to R.string.paper_color_gray,
    0xFFC4A177.toInt() to R.string.paper_color_kraft,
    0xFF23252B.toInt() to R.string.paper_color_black,
)

/** Größe ↔ Reglerstellung 0..1, gleichmäßig in Verdopplungen. */
private val SCALE_STEPS = log2(Paper.MAX_SCALE / Paper.MIN_SCALE)
private fun scaleSlider(scale: Float) = log2(scale / Paper.MIN_SCALE) / SCALE_STEPS
private fun scaleOf(slider: Float) = (Paper.MIN_SCALE * 2f.pow(slider * SCALE_STEPS)).coerceIn(Paper.MIN_SCALE, Paper.MAX_SCALE)

/**
 * Papier der Leinwand (Spec 13 §3.2): Textur, eigenes Foto, Größe, Stärke, Zahnung, Sichtbarkeit und Farbe. Änderungen
 * gelten sofort für die nächsten Striche.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaperPanel(
    paper: Paper?,
    background: Background,
    currentArgb: Int,
    thumbnail: (String) -> ImageBitmap?,
    onPaper: (Paper?) -> Unit,
    onColor: (Int) -> Unit,
    onPhoto: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Eigene Körnungen: Fotos und Bilder aus importierten Pinseln. */
    custom: List<String> = emptyList(),
) {
    Surface(
        modifier = modifier.width(560.dp).testTag("paper-panel"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
    ) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.paper_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose, modifier = Modifier.testTag("paper-close")) { Text(stringResource(R.string.paper_close)) }
            }
            ImageChoice(
                stringResource(R.string.paper_texture),
                BrushTextures.grainNames,
                paper?.texture,
                { name -> onPaper(name?.let { paper?.copy(texture = it) ?: Paper(it) }) },
                thumbnail,
                stringResource(R.string.paper_none),
                "paper",
                custom = custom.filter(BrushTextures::isGrain),
            )
            OutlinedButton(onClick = onPhoto, modifier = Modifier.testTag("paper-photo")) { Text(stringResource(R.string.paper_photo)) }
            val on = paper != null
            val p = paper ?: Paper(BrushTextures.grainNames.first())
            ParamSlider(
                stringResource(R.string.paper_scale), scaleSlider(p.scale), { onPaper(p.copy(scale = scaleOf(it))) }, "paper-scale",
                enabled = on, format = { StudioScales.factor(scaleOf(it)) },
            )
            ParamSlider(stringResource(R.string.paper_strength), p.strength, { onPaper(p.copy(strength = it)) }, "paper-strength", enabled = on)
            ParamSlider(stringResource(R.string.paper_tooth), p.tooth, { onPaper(p.copy(tooth = it)) }, "paper-tooth", enabled = on)
            ParamSlider(stringResource(R.string.paper_visibility), p.visibility, { onPaper(p.copy(visibility = it)) }, "paper-visibility", enabled = on)
            SectionTitle(stringResource(R.string.paper_color))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PAPER_COLORS.forEachIndexed { i, (argb, label) ->
                    val name = stringResource(label)
                    val chosen = background.color == argb
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(argb))
                            .border(
                                if (chosen) 3.dp else 1.dp,
                                if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                CircleShape,
                            )
                            .clickable { onColor(argb) }
                            .semantics {
                                contentDescription = name
                                selected = chosen
                            }
                            .testTag("paper-color-$i"),
                    )
                }
                OutlinedButton(onClick = { onColor(currentArgb or (0xFF shl 24)) }, modifier = Modifier.testTag("paper-color-current")) {
                    Text(stringResource(R.string.paper_color_current))
                }
            }
            if (!background.visible) Hint(stringResource(R.string.paper_background_hidden))
            Hint(stringResource(R.string.paper_hint))
        }
    }
}

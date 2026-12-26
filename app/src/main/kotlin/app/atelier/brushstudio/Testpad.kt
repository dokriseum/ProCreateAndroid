package app.atelier.brushstudio

import app.atelier.brushes.defineImages
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.atelier.R
import app.atelier.canvas.ToolState
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.engineDual
import app.atelier.core.brushes.engineStyle
import app.atelier.engine.BrushImage
import app.atelier.engine.BrushTool
import app.atelier.engine.EngineFacade
import app.atelier.engine.EngineInputListener
import app.atelier.engine.EngineSurfaceCallback

/** Feste Vorschaufarben neben der aktuellen Farbe; eine mehr, falls die aktuelle darunter ist. */
private val PAD_COLORS = listOf(
    0xFF14141A, 0xFFFFFFFF, 0xFFD32F2F, 0xFFF9A825, 0xFF388E3C, 0xFF1976D2, 0xFF7B1FA2, 0xFF6D4C41,
).map { it.toInt() }
private const val PAD_COLOR_COUNT = 8

/** Leinwand des Testpads in Pixeln; die Ansicht passt sie ein. */
private const val PAD_WIDTH = 1400
private const val PAD_HEIGHT = 1000

/**
 * Zeichenfläche des Pinselstudios (Spec 03 §3): eigene Engine mit kleiner Leinwand, malt mit dem Pinsel im
 * bearbeiteten Stand. Größe und Deckkraft gelten nur hier; „Leeren" beginnt mit einer frischen Fläche.
 * [images] sind die eingebauten Form- und Körnungsbilder nach Id (null, solange sie noch errechnet werden), eigene
 * kommen bei Bedarf aus [loadImage].
 */
@Composable
internal fun Testpad(
    brush: Brush,
    colorArgb: Int,
    images: Map<Int, BrushImage>?,
    modifier: Modifier = Modifier,
    secondaryArgb: Int = 0xFFFFFFFF.toInt(),
    loadImage: suspend (String) -> BrushImage? = { null },
) {
    var generation by remember { mutableIntStateOf(0) }
    var size by remember(brush.id) { mutableFloatStateOf(brush.size) }
    var opacity by remember(brush.id) { mutableFloatStateOf(brush.opacity) }
    // Acht Vorschaufarben (R02): die aktuelle Farbe und feste, ohne Doppelte.
    val colors = remember(colorArgb) { (listOf(colorArgb) + PAD_COLORS).distinct().take(PAD_COLOR_COUNT) }
    var color by remember(colorArgb) { mutableIntStateOf(colorArgb) }
    val description = stringResource(R.string.studio_testpad)

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .testTag("studio-testpad")
                .semantics { contentDescription = description },
        ) {
            // Neue Engine bei jedem Leeren: keine Ebenen-Befehle nötig, kein Verlauf.
            key(generation) {
                val engine = remember { EngineFacade(PAD_WIDTH, PAD_HEIGHT) }
                val defined = remember { HashSet<String>() }
                DisposableEffect(engine) { onDispose { engine.close() } }
                LaunchedEffect(engine, images) {
                    images?.forEach { (id, image) -> if (!engine.isClosed) engine.defineBrushImage(id, image) }
                }
                LaunchedEffect(engine, brush, size, opacity, color, secondaryArgb, images) {
                    if (engine.isClosed || images == null) return@LaunchedEffect
                    defineImages(engine, brush, defined, loadImage)
                    if (engine.isClosed) return@LaunchedEffect
                    engine.setBrush(
                        ToolState.brushDiameter(brush.limits.size(size)),
                        brush.limits.opacity(opacity),
                        color,
                        style = brush.engineStyle(),
                        tool = BrushTool.Paint,
                        secondaryArgb = secondaryArgb,
                        dual = brush.engineDual(),
                    )
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        SurfaceView(context).apply {
                            // Über der Leinwand-Oberfläche, die hinter dem Studio weiterläuft.
                            setZOrderMediaOverlay(true)
                            holder.addCallback(EngineSurfaceCallback(engine))
                            val input = EngineInputListener(engine)
                            setOnTouchListener(input)
                            setOnHoverListener(input)
                        }
                    },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.studio_pad_colors), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(170.dp))
            colors.forEachIndexed { i, argb ->
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(if (argb == color) 3.dp else 1.dp, MaterialTheme.colorScheme.primary.takeIf { argb == color } ?: MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable { color = argb }
                        .testTag("studio-pad-color-$i"),
                )
            }
        }
        ParamSlider(stringResource(R.string.studio_pad_size), size, { size = it }, "pad-size")
        ParamSlider(stringResource(R.string.studio_pad_opacity), opacity, { opacity = it }, "pad-opacity")
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.studio_pad_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            TextButton(onClick = { generation++ }, modifier = Modifier.testTag("studio-pad-clear")) {
                Text(stringResource(R.string.studio_pad_clear))
            }
        }
    }
}

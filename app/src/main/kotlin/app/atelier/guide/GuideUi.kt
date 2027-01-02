package app.atelier.guide

import app.atelier.spokenAs
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.GuidePoint
import app.atelier.core.document.GuideType
import app.atelier.core.document.SymmetryMode
import app.atelier.transform.CanvasMapping
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Abstand des Dreh-Knotens vom Ursprung auf dem Bildschirm. */
val GUIDE_ROTATE_HANDLE = 90.dp

/** Fangbereich der Knoten. */
val GUIDE_GRAB = 28.dp

private val NODE_RADIUS = 10.dp

/** Linienfarbe der Hilfe (Farbton, fest gesättigt) mit ihrer Deckkraft. */
fun guideColor(guide: DrawingGuide): Color = Color.hsv(guide.hue.coerceIn(0f, 360f), 0.85f, 0.95f, guide.opacity.coerceIn(0f, 1f))

/**
 * Linien der Zeichenhilfe über der Leinwand (Spec 08 §1), auf den Leinwandrand beschnitten. Im Editor kommen die
 * Knoten dazu: blau = Ursprung (verschieben), grün = drehen, Fluchtpunkte.
 */
@Composable
fun GuideOverlay(guide: DrawingGuide, width: Int, height: Int, mapping: CanvasMapping, editing: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize().testTag("guide-overlay")) {
        val corners = listOf(Offset(0f, 0f), Offset(width.toFloat(), 0f), Offset(width.toFloat(), height.toFloat()), Offset(0f, height.toFloat()))
            .map(mapping::toScreen)
        val clip = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            for (c in corners.drop(1)) lineTo(c.x, c.y)
            close()
        }
        val strokeWidth = (0.5f + guide.thickness * 3f) * density
        val color = guideColor(guide)
        if (guide.thickness > 0f && guide.opacity > 0f) {
            clipPath(clip) {
                for ((a, b) in guideLines(guide, width, height)) {
                    drawLine(color, mapping.toScreen(Offset(a.x, a.y)), mapping.toScreen(Offset(b.x, b.y)), strokeWidth)
                }
            }
        }
        if (editing) {
            val handles = guideHandles(guide, width, height, GUIDE_ROTATE_HANDLE.toPx() / mapping.scale)
            for (h in handles) node(mapping.toScreen(Offset(h.point.x, h.point.y)), h.kind)
        }
    }
}

private fun DrawScope.node(center: Offset, kind: GuideHandle.Kind) {
    val r = NODE_RADIUS.toPx()
    val fill = when (kind) {
        GuideHandle.Kind.Origin -> Color(0xFF2F80ED)
        GuideHandle.Kind.Rotate -> Color(0xFF27AE60)
        GuideHandle.Kind.Vanishing -> Color(0xFF2F80ED)
    }
    drawCircle(Color.Black.copy(alpha = 0.45f), radius = r + 2f, center = center)
    drawCircle(fill, radius = r, center = center)
    drawCircle(Color.White, radius = r, center = center, style = Stroke(width = 3f))
}

/** Knoten im Editor in Leinwandpixeln; [rotateDistance] = Abstand des Dreh-Knotens. */
data class GuideHandle(val kind: Kind, val point: GuidePoint, val index: Int = 0) {
    enum class Kind { Origin, Rotate, Vanishing }
}

fun guideHandles(guide: DrawingGuide, width: Int, height: Int, rotateDistance: Float): List<GuideHandle> =
    if (guide.type == GuideType.Perspective) {
        guide.vanishing.mapIndexed { i, p -> GuideHandle(GuideHandle.Kind.Vanishing, p, i) }
    } else {
        val o = guide.originOr(width, height)
        listOf(
            GuideHandle(GuideHandle.Kind.Origin, o),
            GuideHandle(GuideHandle.Kind.Rotate, GuidePoint(o.x + cos(guide.rotation) * rotateDistance, o.y + sin(guide.rotation) * rotateDistance)),
        )
    }

/** Strecken der Hilfe in Leinwandpixeln (lang genug für die ganze Leinwand, beschnitten wird beim Zeichnen). */
fun guideLines(guide: DrawingGuide, width: Int, height: Int): List<Pair<GuidePoint, GuidePoint>> {
    val diag = hypot(width.toFloat(), height.toFloat())
    val o = guide.originOr(width, height)
    val lines = mutableListOf<Pair<GuidePoint, GuidePoint>>()
    fun through(p: GuidePoint, angle: Float, half: Float = diag * 2f) {
        val dx = cos(angle) * half
        val dy = sin(angle) * half
        lines += GuidePoint(p.x - dx, p.y - dy) to GuidePoint(p.x + dx, p.y + dy)
    }

    /** Parallele Geraden mit Richtung angle im Abstand spacing durch den Ursprung, so viele wie die Leinwand braucht. */
    fun family(angle: Float, spacing: Float) {
        val nx = -sin(angle)
        val ny = cos(angle)
        val offsets = listOf(0f to 0f, width.toFloat() to 0f, 0f to height.toFloat(), width.toFloat() to height.toFloat())
            .map { (x, y) -> (x - o.x) * nx + (y - o.y) * ny }
        val first = floor(offsets.min() / spacing).toInt()
        val last = ceil(offsets.max() / spacing).toInt()
        if (last - first > MAX_LINES) return
        for (k in first..last) through(GuidePoint(o.x + nx * k * spacing, o.y + ny * k * spacing), angle)
    }
    val r = guide.rotation
    when (guide.type) {
        GuideType.Grid -> {
            family(r, guide.gridSize)
            family(r + HALF_PI, guide.gridSize)
        }
        GuideType.Isometric -> {
            val spacing = guide.gridSize * sqrt(3f) / 2f
            family(r + (PI / 6).toFloat(), spacing)
            family(r + (5 * PI / 6).toFloat(), spacing)
            family(r + HALF_PI, spacing)
        }
        GuideType.Perspective -> {
            for (vp in guide.vanishing) {
                for (k in 0 until PERSPECTIVE_RAYS) {
                    val a = (2 * PI * k / PERSPECTIVE_RAYS).toFloat()
                    lines += vp to GuidePoint(vp.x + cos(a) * diag * 3f, vp.y + sin(a) * diag * 3f)
                }
            }
            when {
                guide.vanishing.size >= 2 -> {
                    val a = guide.vanishing[0]
                    val b = guide.vanishing[1]
                    through(a, kotlin.math.atan2(b.y - a.y, b.x - a.x), diag * 4f)
                }
                guide.vanishing.size == 1 -> through(guide.vanishing[0], r, diag * 4f)
            }
        }
        GuideType.Symmetry -> when (guide.symmetry) {
            SymmetryMode.Vertical -> through(o, r + HALF_PI)
            SymmetryMode.Horizontal -> through(o, r)
            SymmetryMode.Quadrant -> {
                through(o, r)
                through(o, r + HALF_PI)
            }
            SymmetryMode.Radial -> {
                val n = guide.sectors
                val sector = (2 * PI / n).toFloat()
                if (n % 2 == 0) {
                    for (k in 0 until n / 2) through(o, r + sector * k)
                } else {
                    // Ungerade Zahl: keine Grenze setzt sich jenseits des Ursprungs fort, also Strahlen statt Geraden.
                    for (k in 0 until n) {
                        val a = r + sector * k
                        lines += o to GuidePoint(o.x + cos(a) * diag * 2f, o.y + sin(a) * diag * 2f)
                    }
                }
            }
        }
    }
    return lines
}

private const val HALF_PI = (PI / 2).toFloat()
private const val MAX_LINES = 400
private const val PERSPECTIVE_RAYS = 36

/**
 * Berührungen im Editor (Leinwandpixel über [CanvasMapping]): Ursprung ziehen verschiebt die Hilfe, den grünen Knoten
 * ziehen dreht sie, Knoten antippen setzt den Ursprung zurück bzw. löscht einen Fluchtpunkt; in der Perspektive setzt
 * ein Tippen daneben einen neuen Fluchtpunkt (höchstens drei).
 */
class GuideEditTouch(private val grabPx: Float, private val rotatePx: Float, private val slopPx: Float) {
    private var handle: GuideHandle? = null
    private var start = Offset.Zero
    private var moved = false

    fun down(p: Offset, guide: DrawingGuide, width: Int, height: Int, mapping: CanvasMapping) {
        start = p
        moved = false
        handle = guideHandles(guide, width, height, rotatePx / mapping.scale)
            .map { it to (mapping.toScreen(Offset(it.point.x, it.point.y)) - p).getDistance() }
            .filter { it.second <= grabPx }
            .minByOrNull { it.second }?.first
    }

    /** Neue Hilfe beim Ziehen, null = unverändert. */
    fun move(p: Offset, guide: DrawingGuide, width: Int, height: Int, mapping: CanvasMapping): DrawingGuide? {
        if (!moved && (p - start).getDistance() < slopPx) return null
        moved = true
        val h = handle ?: return null
        val c = mapping.toCanvas(p)
        return when (h.kind) {
            GuideHandle.Kind.Origin -> guide.copy(origin = GuidePoint(c.x, c.y))
            GuideHandle.Kind.Rotate -> {
                val o = guide.originOr(width, height)
                if (abs(c.x - o.x) + abs(c.y - o.y) < 1e-3f) null else guide.copy(rotation = kotlin.math.atan2(c.y - o.y, c.x - o.x))
            }
            GuideHandle.Kind.Vanishing -> guide.moveVanishing(h.index, GuidePoint(c.x, c.y))
        }
    }

    /** Ende der Berührung: Tippen auf Knoten bzw. daneben. */
    fun up(p: Offset, guide: DrawingGuide, mapping: CanvasMapping): DrawingGuide? {
        val h = handle
        handle = null
        if (moved) return null
        return when {
            h?.kind == GuideHandle.Kind.Vanishing -> guide.removeVanishing(h.index)
            h != null -> guide.resetOrigin()
            guide.type == GuideType.Perspective -> {
                val c = mapping.toCanvas(p)
                guide.addVanishing(GuidePoint(c.x, c.y))
            }
            else -> null
        }
    }
}

/** Editor „Zeichenhilfe bearbeiten" (Spec 08 §1): Typ, Farbe, Deckkraft, Dicke, Rastergröße, Symmetrie, Assistenz. */
@Composable
fun GuideEditorPanel(
    guide: DrawingGuide,
    assisted: Boolean,
    onChange: (DrawingGuide) -> Unit,
    onAssisted: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.width(760.dp).testTag("guide-editor"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
    ) {
        // Flach gehalten, damit die Knoten in der Bildmitte frei bleiben: zwei Regler je Zeile.
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("guide-cancel")) { Text(stringResource(R.string.guide_cancel)) }
                Spacer(Modifier.weight(1f))
                GuideType.entries.forEach { t ->
                    FilterChip(
                        selected = guide.type == t,
                        onClick = {
                            if (guide.type != t) {
                                onChange(guide.copy(type = t))
                                // Symmetrie zeichnet erst mit Assistenz gespiegelt: dort standardmäßig an.
                                if (t == GuideType.Symmetry && !assisted) onAssisted(true)
                            }
                        },
                        label = { Text(stringResource(typeLabel(t)), maxLines = 1, softWrap = false) },
                        modifier = Modifier.testTag("guide-type-${t.name}"),
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDone, modifier = Modifier.testTag("guide-done")) { Text(stringResource(R.string.guide_done)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LabeledSlider(R.string.guide_hue, guide.hue / 360f, "guide-hue", Modifier.weight(1f)) { onChange(guide.copy(hue = it * 360f)) }
                LabeledSlider(R.string.guide_opacity, guide.opacity, "guide-opacity", Modifier.weight(1f)) { onChange(guide.copy(opacity = it)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                LabeledSlider(R.string.guide_thickness, guide.thickness, "guide-thickness", Modifier.weight(1f)) {
                    onChange(guide.copy(thickness = it))
                }
                Box(Modifier.weight(1f)) {
                    when (guide.type) {
                        GuideType.Grid, GuideType.Isometric -> {
                            val range = DrawingGuide.MAX_GRID - DrawingGuide.MIN_GRID
                            LabeledSlider(
                                R.string.guide_grid_size,
                                sqrt((guide.gridSize - DrawingGuide.MIN_GRID) / range),
                                "guide-grid-size",
                                valueText = "${guide.gridSize.toInt()} px",
                            ) { onChange(guide.copy(gridSize = DrawingGuide.MIN_GRID + it * it * range)) }
                        }
                        GuideType.Perspective -> Text(
                            stringResource(R.string.guide_perspective_hint, guide.vanishing.size),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("guide-perspective-hint"),
                        )
                        GuideType.Symmetry -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SymmetryMode.entries.forEach { m ->
                                FilterChip(
                                    selected = guide.symmetry == m,
                                    onClick = { onChange(guide.copy(symmetry = m)) },
                                    label = { Text(stringResource(symmetryLabel(m)), maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("guide-symmetry-${m.name}"),
                                )
                            }
                        }
                    }
                }
            }
            if (guide.type == GuideType.Symmetry && guide.symmetry == SymmetryMode.Radial) {
                SectorSlider(guide, onChange)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                // Assistenz links: rechts unten liegt auf Testgeräten die Latenz-Anzeige.
                Box(Modifier.weight(1f)) {
                    SwitchRow(R.string.guide_assisted, assisted, "guide-assisted", onAssisted)
                }
                Box(Modifier.weight(1f)) {
                    if (guide.type == GuideType.Symmetry) {
                        SwitchRow(R.string.guide_rotational, guide.rotational, "guide-rotational") { onChange(guide.withRotational(it)) }
                    }
                }
            }
        }
    }
}

/** Zahl der Segmente (Radial); gespiegelt rastet der Regler nur auf geraden Zahlen ein. */
@Composable
private fun SectorSlider(guide: DrawingGuide, onChange: (DrawingGuide) -> Unit) {
    val range = DrawingGuide.MIN_SECTORS..DrawingGuide.MAX_SECTORS
    val stride = if (guide.rotational) 1 else 2
    val label = stringResource(R.string.guide_sectors)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(96.dp))
        Slider(
            value = guide.sectors.toFloat(),
            onValueChange = {
                val next = guide.withSectors(it.roundToInt())
                if (next != guide) onChange(next)
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first) / stride - 1,
            modifier = Modifier
                .weight(1f)
                .semantics {
                    contentDescription = label
                    stateDescription = guide.sectors.toString()
                }
                .testTag("guide-sectors"),
        )
        Text(
            guide.sectors.toString(),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 8.dp).width(64.dp).testTag("guide-sectors-value"),
        )
    }
}

@Composable
private fun LabeledSlider(
    label: Int,
    value: Float,
    tag: String,
    modifier: Modifier = Modifier,
    valueText: String? = null,
    onChange: (Float) -> Unit,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(96.dp))
        Slider(value = value.coerceIn(0f, 1f), onValueChange = onChange, modifier = Modifier.weight(1f).testTag(tag))
        if (valueText != null) Text(valueText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp).width(64.dp))
    }
}

@Composable
private fun SwitchRow(label: Int, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.spokenAs(stringResource(label)).testTag(tag))
    }
}

fun typeLabel(type: GuideType): Int = when (type) {
    GuideType.Grid -> R.string.guide_type_grid
    GuideType.Isometric -> R.string.guide_type_isometric
    GuideType.Perspective -> R.string.guide_type_perspective
    GuideType.Symmetry -> R.string.guide_type_symmetry
}

fun symmetryLabel(mode: SymmetryMode): Int = when (mode) {
    SymmetryMode.Vertical -> R.string.guide_symmetry_vertical
    SymmetryMode.Horizontal -> R.string.guide_symmetry_horizontal
    SymmetryMode.Quadrant -> R.string.guide_symmetry_quadrant
    SymmetryMode.Radial -> R.string.guide_symmetry_radial
}

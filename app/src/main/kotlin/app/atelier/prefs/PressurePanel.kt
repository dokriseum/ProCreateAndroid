package app.atelier.prefs

import app.atelier.spokenAs
import android.os.Build
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.input.AxisRateMeter
import app.atelier.core.input.PressureCurve
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.core.io.settings.StylusOffset
import kotlin.math.roundToInt

/** Seitenlänge des Kurveneditors. */
private val CURVE_SIZE = 280.dp

/** Fangradius eines Griffs. */
private val HANDLE_RADIUS = 22.dp

/**
 * Druck und Glättung (Spec 02 §4.2): links Stabilisierung, Bewegungsfilterung mit Ausdruck, Spitzen-Anbindung,
 * Kalibrieren und „Alles zurücksetzen"; rechts die Druckkurve mit bis zu sechs Griffen und darunter das
 * Test-Feld, das mit der aktuellen Kurve malt und Druck- und Neigungs-Rate anzeigt.
 */
@Composable
fun PressurePanel(
    settings: InterfaceSettings,
    onChange: (InterfaceSettings) -> Unit,
    onCalibrate: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Kennung des zuletzt benutzten Stifts; null = noch keiner. */
    stylus: String? = null,
) {
    val curve = PressureCurve.of(settings.pressureCurve)
    var livePressure by remember { mutableFloatStateOf(Float.NaN) }
    Surface(
        modifier = modifier.width(720.dp).testTag("pressure-panel"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
        tonalElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row {
                Text(
                    stringResource(R.string.pressure_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClose, modifier = Modifier.testTag("pressure-close")) {
                    Text(stringResource(R.string.pressure_done))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PercentSlider(R.string.pressure_stabilization, "pressure-stabilization", settings.stabilization) {
                        onChange(settings.copy(stabilization = it))
                    }
                    PercentSlider(R.string.pressure_motion_filter, "pressure-motion-filter", settings.motionFilter) {
                        onChange(settings.copy(motionFilter = it))
                    }
                    PercentSlider(R.string.pressure_expression, "pressure-expression", settings.motionExpression) {
                        onChange(settings.copy(motionExpression = it))
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.pressure_tip_binding),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = settings.tipBinding,
                            onCheckedChange = { onChange(settings.copy(tipBinding = it)) },
                            modifier = Modifier.spokenAs(stringResource(R.string.pressure_tip_binding)).testTag("pressure-tip-binding"),
                        )
                    }
                    Text(
                        stringResource(R.string.pressure_tip_binding_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.pressure_finger),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = settings.fingerPressure,
                            onCheckedChange = { onChange(settings.copy(fingerPressure = it)) },
                            modifier = Modifier.spokenAs(stringResource(R.string.pressure_finger)).testTag("pressure-finger"),
                        )
                    }
                    if (settings.fingerPressure) {
                        PercentSlider(R.string.pressure_finger_influence, "pressure-finger-influence", settings.fingerPressureInfluence) {
                            onChange(settings.copy(fingerPressureInfluence = it))
                        }
                    } else {
                        Hint(R.string.pressure_finger_hint)
                    }
                    Text(stringResource(R.string.pressure_offset), style = MaterialTheme.typography.bodyLarge)
                    if (stylus == null) {
                        Hint(R.string.pressure_offset_none)
                    } else {
                        val offset = settings.stylusOffsets[stylus] ?: StylusOffset()
                        OffsetSlider(R.string.pressure_offset_x, "pressure-offset-x", offset.x) {
                            onChange(settings.withStylusOffset(stylus, offset.copy(x = it)))
                        }
                        OffsetSlider(R.string.pressure_offset_y, "pressure-offset-y", offset.y) {
                            onChange(settings.withStylusOffset(stylus, offset.copy(y = it)))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                        OutlinedButton(onClick = onCalibrate, modifier = Modifier.testTag("pressure-calibrate")) {
                            Text(stringResource(R.string.pressure_calibrate))
                        }
                        OutlinedButton(
                            onClick = { onChange(settings.pressureReset()) },
                            modifier = Modifier.testTag("pressure-reset"),
                        ) { Text(stringResource(R.string.pressure_reset_all)) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pressure_curve), style = MaterialTheme.typography.labelLarge)
                    PressureCurveEditor(
                        curve = curve,
                        onChange = { onChange(settings.copy(pressureCurve = it.points())) },
                        livePressure = livePressure,
                    )
                    PressureTestField(
                        curve = curve,
                        onPressure = { livePressure = it },
                        modifier = Modifier.width(CURVE_SIZE).height(150.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Hint(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Versatz in Zehntelmillimetern; nahe der Mitte liegt genau 0. */
@Composable
private fun OffsetSlider(label: Int, tag: String, value: Float, onChange: (Float) -> Unit) {
    Text(stringResource(label, value), style = MaterialTheme.typography.bodyMedium)
    Slider(
        value = value,
        onValueChange = { onChange((it * 10).roundToInt() / 10f) },
        valueRange = -StylusOffset.MAX_MM..StylusOffset.MAX_MM,
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun PercentSlider(label: Int, tag: String, value: Float, onChange: (Float) -> Unit) {
    Text(stringResource(label, (value * 100).roundToInt()), style = MaterialTheme.typography.bodyMedium)
    Slider(value = value, onValueChange = onChange, modifier = Modifier.testTag(tag))
}

/**
 * Kurveneditor: x = gemessener Druck, y = ausgegebener Druck (oben 1). Ziehen bewegt einen Griff, Tippen auf freie
 * Fläche setzt einen neuen (bis [PressureCurve.MAX_HANDLES]), Tippen auf einen Griff öffnet Löschen/Zurücksetzen.
 * [livePressure] markiert den Druck, mit dem gerade im Test-Feld gemalt wird.
 */
@Composable
fun PressureCurveEditor(
    curve: PressureCurve,
    onChange: (PressureCurve) -> Unit,
    livePressure: Float = Float.NaN,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(curve)
    val change by rememberUpdatedState(onChange)
    var menuHandle by remember { mutableIntStateOf(-1) }
    val density = LocalDensity.current
    val radiusPx = with(density) { HANDLE_RADIUS.toPx() }
    val sizePx = with(density) { CURVE_SIZE.toPx() }
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val handleFill = MaterialTheme.colorScheme.surface
    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .size(CURVE_SIZE)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                .testTag("pressure-curve")
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        fun cx(px: Float) = (px / w).coerceIn(0f, 1f)
                        fun cy(py: Float) = (1f - py / h).coerceIn(0f, 1f)
                        val handle = current.handleNear(cx(down.position.x), cy(down.position.y), radiusPx / w)
                        var moved = false
                        var travelled = Offset.Zero
                        while (true) {
                            val event = awaitPointerEvent()
                            val c = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            travelled += c.positionChange()
                            if (handle >= 0 && (moved || travelled.getDistance() > viewConfiguration.touchSlop)) {
                                moved = true
                                change(current.moved(handle, cx(c.position.x), cy(c.position.y)))
                                c.consume()
                            }
                        }
                        if (!moved) {
                            if (handle >= 0) {
                                menuHandle = handle
                            } else {
                                current.withHandleAt(cx(down.position.x))?.let(change)
                            }
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            for (i in 1..3) {
                drawLine(grid, Offset(w * i / 4f, 0f), Offset(w * i / 4f, h))
                drawLine(grid, Offset(0f, h * i / 4f), Offset(w, h * i / 4f))
            }
            drawLine(grid, Offset(0f, h), Offset(w, 0f))
            val path = Path()
            val steps = 64
            for (s in 0..steps) {
                val x = s / steps.toFloat()
                val px = x * w
                val py = (1f - curve.map(x)) * h
                if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, line, style = Stroke(width = 3.dp.toPx()))
            if (!livePressure.isNaN()) {
                val px = livePressure.coerceIn(0f, 1f) * w
                drawLine(line.copy(alpha = 0.5f), Offset(px, 0f), Offset(px, h), strokeWidth = 2.dp.toPx())
                drawCircle(line, 5.dp.toPx(), Offset(px, (1f - curve.map(livePressure)) * h))
            }
            for (i in 0 until curve.size) {
                val c = Offset(curve.x(i) * w, (1f - curve.y(i)) * h)
                drawCircle(handleFill, 8.dp.toPx(), c)
                drawCircle(line, 8.dp.toPx(), c, style = Stroke(width = 2.dp.toPx()))
            }
        }
        val shown = menuHandle.takeIf { it in 0 until curve.size }
        DropdownMenu(
            expanded = shown != null,
            onDismissRequest = { menuHandle = -1 },
            offset = if (shown != null) {
                with(density) { DpOffset((curve.x(shown) * sizePx).toDp(), -((curve.y(shown)) * sizePx).toDp()) }
            } else {
                DpOffset.Zero
            },
        ) {
            if (shown != null && shown > 0 && shown < curve.size - 1) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.pressure_handle_delete)) },
                    onClick = {
                        change(current.withoutHandle(shown))
                        menuHandle = -1
                    },
                    modifier = Modifier.testTag("pressure-handle-delete"),
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.pressure_curve_reset)) },
                onClick = {
                    change(PressureCurve.Identity)
                    menuHandle = -1
                },
                modifier = Modifier.testTag("pressure-curve-reset"),
            )
        }
    }
}

/** Ein Punkt der Probestriche: Lage in px und Druck nach der Kurve. */
private class TestDot(val x: Float, val y: Float, val pressure: Float)

/**
 * Test-Feld: malt mit der Kurve (Punktgröße = ausgegebener Druck) und zeigt die Raten, mit denen das Gerät
 * Druck und Neigung meldet. [onPressure] erhält den gemessenen Druck (NaN nach dem Absetzen).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PressureTestField(
    curve: PressureCurve,
    onPressure: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dots = remember { mutableStateListOf<TestDot>() }
    val pressureRate = remember { AxisRateMeter() }
    val tiltRate = remember { AxisRateMeter() }
    var rates by remember { mutableStateOf(0 to 0) }
    val currentCurve by rememberUpdatedState(curve)
    val report by rememberUpdatedState(onPressure)
    val ink = MaterialTheme.colorScheme.onSurface
    Column(modifier = Modifier.width(CURVE_SIZE)) {
        Box(
            modifier = modifier
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                .testTag("pressure-test")
                .pointerInteropFilter { event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            if (dots.size > MAX_TEST_DOTS) dots.clear()
                            pressureRate.reset()
                            tiltRate.reset()
                            collect(event, dots, currentCurve, pressureRate, tiltRate)
                            report(event.pressure)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            collect(event, dots, currentCurve, pressureRate, tiltRate)
                            val now = eventNanos(event)
                            rates = pressureRate.hz(now) to tiltRate.hz(now)
                            report(event.pressure)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> report(Float.NaN)
                    }
                    true
                },
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                for (d in dots) drawCircle(ink, (1f + d.pressure * 7f).dp.toPx(), Offset(d.x, d.y))
            }
            if (dots.isEmpty()) {
                Text(
                    stringResource(R.string.pressure_test_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
        Text(
            stringResource(R.string.pressure_rates, rates.first, rates.second),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp).testTag("pressure-rates"),
        )
    }
}

private const val MAX_TEST_DOTS = 4000

private fun collect(
    event: MotionEvent,
    dots: MutableList<TestDot>,
    curve: PressureCurve,
    pressureRate: AxisRateMeter,
    tiltRate: AxisRateMeter,
) {
    for (h in 0 until event.historySize) {
        val t = historicalNanos(event, h)
        val p = event.getHistoricalPressure(0, h)
        pressureRate.add(t, p)
        tiltRate.add(t, event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, 0, h))
        dots += TestDot(event.getHistoricalX(0, h), event.getHistoricalY(0, h), curve.map(p))
    }
    val t = eventNanos(event)
    pressureRate.add(t, event.pressure)
    tiltRate.add(t, event.getAxisValue(MotionEvent.AXIS_TILT))
    dots += TestDot(event.x, event.y, curve.map(event.pressure))
}

internal fun eventNanos(event: MotionEvent): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) event.eventTimeNanos
    else event.eventTime * 1_000_000L

private fun historicalNanos(event: MotionEvent, pos: Int): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) event.getHistoricalEventTimeNanos(pos)
    else event.getHistoricalEventTime(pos) * 1_000_000L


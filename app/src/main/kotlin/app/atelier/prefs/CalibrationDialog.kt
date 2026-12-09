package app.atelier.prefs

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.atelier.R
import app.atelier.core.input.PressureCurve
import kotlin.math.roundToInt

/** Schritte des Kalibrierungsassistenten (Architektur §11 „Stift-Unterschiede"). */
private enum class CalibrationStep { Light, Firm, Tilt, Done }

/** So viele Samples braucht ein Schritt, bevor es weitergeht. */
private const val MIN_SAMPLES = 40

/**
 * Kalibrierungsassistent: erst mit leichtem, dann mit kräftigem Druck zeichnen, danach den Stift neigen. Aus den
 * Medianen der beiden Druckschritte entsteht eine Druckkurve ([PressureCurve.calibrated]), der Neigungsschritt
 * zeigt, welchen Bereich der Stift meldet. [onFinish] erhält die Kurve, [onSkip] lässt alles, wie es ist; beides
 * gilt als erledigt, der Assistent erscheint danach nicht mehr von selbst.
 */
@Composable
fun CalibrationDialog(
    onFinish: (PressureCurve) -> Unit,
    onSkip: () -> Unit,
) {
    var step by remember { mutableStateOf(CalibrationStep.Light) }
    val light = remember { mutableStateListOf<Float>() }
    val firm = remember { mutableStateListOf<Float>() }
    var tiltMin by remember { mutableStateOf(Float.NaN) }
    var tiltMax by remember { mutableStateOf(Float.NaN) }
    var tiltSamples by remember { mutableStateOf(0) }
    val lightValue = app.atelier.core.input.percentile(light, 0.5f)
    val firmValue = app.atelier.core.input.percentile(firm, 0.5f)
    val result = PressureCurve.calibrated(lightValue, firmValue)

    Dialog(onDismissRequest = onSkip, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.width(560.dp).testTag("calibration"),
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.calibration_title), style = MaterialTheme.typography.titleLarge)
                LinearProgressIndicator(
                    progress = { (step.ordinal + 1) / CalibrationStep.entries.size.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(
                        when (step) {
                            CalibrationStep.Light -> R.string.calibration_light
                            CalibrationStep.Firm -> R.string.calibration_firm
                            CalibrationStep.Tilt -> R.string.calibration_tilt
                            CalibrationStep.Done -> R.string.calibration_done
                        },
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("calibration-step-${step.name}"),
                )
                when (step) {
                    CalibrationStep.Light -> SampleField(light) { _, p, _ -> light += p }
                    CalibrationStep.Firm -> SampleField(firm) { _, p, _ -> firm += p }
                    CalibrationStep.Tilt -> {
                        SampleField(null) { _, _, tilt ->
                            val degrees = Math.toDegrees(tilt.toDouble()).toFloat()
                            tiltMin = if (tiltMin.isNaN()) degrees else minOf(tiltMin, degrees)
                            tiltMax = if (tiltMax.isNaN()) degrees else maxOf(tiltMax, degrees)
                            tiltSamples++
                        }
                        Text(tiltText(tiltMin, tiltMax), style = MaterialTheme.typography.bodyMedium)
                    }
                    CalibrationStep.Done -> {
                        PressureCurveEditor(curve = result, onChange = {})
                        Text(
                            if (result.isIdentity) {
                                stringResource(R.string.calibration_result_unchanged)
                            } else {
                                stringResource(
                                    R.string.calibration_result,
                                    (lightValue * 100).roundToInt(),
                                    (firmValue * 100).roundToInt(),
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("calibration-result"),
                        )
                        Text(tiltText(tiltMin, tiltMax), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    TextButton(onClick = onSkip, modifier = Modifier.testTag("calibration-skip")) {
                        Text(stringResource(R.string.calibration_skip))
                    }
                    Spacer(Modifier.weight(1f))
                    val ready = when (step) {
                        CalibrationStep.Light -> light.size >= MIN_SAMPLES
                        CalibrationStep.Firm -> firm.size >= MIN_SAMPLES
                        CalibrationStep.Tilt -> true
                        CalibrationStep.Done -> true
                    }
                    Button(
                        onClick = {
                            if (step == CalibrationStep.Done) onFinish(result)
                            else step = CalibrationStep.entries[step.ordinal + 1]
                        },
                        enabled = ready,
                        modifier = Modifier.testTag("calibration-next"),
                    ) {
                        Text(
                            stringResource(
                                if (step == CalibrationStep.Done) R.string.calibration_apply else R.string.calibration_next,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun tiltText(min: Float, max: Float): String =
    if (min.isNaN() || max - min < 1f) {
        stringResource(R.string.calibration_tilt_none)
    } else {
        stringResource(R.string.calibration_tilt_range, min.roundToInt(), max.roundToInt())
    }

/** Zeichenfeld eines Schritts: meldet je Sample Lage, gemessenen Druck und Neigung (Radiant) und malt die Spur. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SampleField(samples: List<Float>?, onSample: (Offset, Float, Float) -> Unit) {
    val trail = remember { mutableStateListOf<Offset>() }
    val ink = MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .testTag("calibration-field")
            .pointerInteropFilter { event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
                    for (h in 0 until event.historySize) {
                        val o = Offset(event.getHistoricalX(0, h), event.getHistoricalY(0, h))
                        trail += o
                        onSample(o, event.getHistoricalPressure(0, h), event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, 0, h))
                    }
                    val o = Offset(event.x, event.y)
                    trail += o
                    onSample(o, event.pressure, event.getAxisValue(MotionEvent.AXIS_TILT))
                    if (trail.size > 3000) trail.removeRange(0, 1000)
                }
                true
            },
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            for (o in trail) drawCircle(ink, 2.dp.toPx(), o)
        }
        if (samples != null) {
            Text(
                "${samples.size.coerceAtMost(MIN_SAMPLES)} / $MIN_SAMPLES",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

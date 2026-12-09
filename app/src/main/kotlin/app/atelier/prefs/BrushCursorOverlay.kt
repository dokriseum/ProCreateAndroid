package app.atelier.prefs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Pinselcursor (Spec 02 §4): Umriss des Pinsels unter Stift bzw. Finger, doppelt (dunkel und hell), damit er auf
 * jedem Untergrund sichtbar bleibt. [at] wird erst beim Zeichnen gelesen: Bewegungen zeichnen nur neu, ohne
 * Neuaufbau. Unter 4 px Durchmesser bleibt ein kleiner Ring stehen.
 */
@Composable
fun BrushCursorOverlay(at: () -> Offset?, diameterPx: Float) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val p = at() ?: return@Canvas
        val r = (diameterPx / 2f).coerceAtLeast(2.dp.toPx())
        drawCircle(Color.Black.copy(alpha = 0.55f), r + 1.dp.toPx(), p, style = Stroke(1.dp.toPx()))
        drawCircle(Color.White.copy(alpha = 0.85f), r, p, style = Stroke(1.dp.toPx()))
    }
}

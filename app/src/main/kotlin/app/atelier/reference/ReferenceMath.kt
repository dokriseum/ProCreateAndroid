package app.atelier.reference

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Modus des Referenzfensters (Spec 08 §5). */
enum class ReferenceMode { Canvas, Image, Face }

/** Ansicht eines Bilds im Fenster: eingepasst, dann gezoomt, verschoben und um die Mitte gedreht. */
data class ReferenceView(val zoom: Float = 1f, val pan: Offset = Offset.Zero, val rotation: Float = 0f) {
    /** Pinch/Drehen/Verschieben im Fenster, Zoom in Grenzen. */
    fun transformed(pan: Offset, zoom: Float, rotation: Float) = ReferenceView(
        zoom = (this.zoom * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM),
        pan = this.pan + pan,
        rotation = this.rotation + rotation,
    )

    companion object {
        const val MIN_ZOOM = 0.25f
        const val MAX_ZOOM = 20f
    }
}

/** Fenster: Lage und Größe in dp, eingeklappt oder nicht. */
data class ReferenceWindowState(
    val x: Float = 96f,
    val y: Float = 120f,
    val width: Float = 320f,
    val height: Float = 240f,
    val minimized: Boolean = false,
    val mode: ReferenceMode = ReferenceMode.Canvas,
    /** Gesichtsmalerei im Vollbild (R01 §10); gilt nur im Modus Gesicht. */
    val fullscreen: Boolean = false,
) {
    /** Verschieben, im Elternbereich gehalten; nahe am linken oder rechten Rand dockt es an (Abstand [DOCK_MARGIN]). */
    fun moved(dx: Float, dy: Float, parentWidth: Float, parentHeight: Float): ReferenceWindowState {
        val maxX = (parentWidth - width).coerceAtLeast(0f)
        val maxY = (parentHeight - visibleHeight).coerceAtLeast(0f)
        return copy(x = (x + dx).coerceIn(0f, maxX), y = (y + dy).coerceIn(0f, maxY))
    }

    /** Nach dem Loslassen: an den nächsten Seitenrand andocken, wenn er nahe ist. */
    fun docked(parentWidth: Float): ReferenceWindowState = when {
        x < DOCK_DISTANCE -> copy(x = DOCK_MARGIN)
        parentWidth - (x + width) < DOCK_DISTANCE -> copy(x = (parentWidth - width - DOCK_MARGIN).coerceAtLeast(0f))
        else -> this
    }

    fun resized(dw: Float, dh: Float, parentWidth: Float, parentHeight: Float) = copy(
        width = (width + dw).coerceIn(MIN_WIDTH, (parentWidth - x).coerceAtLeast(MIN_WIDTH)),
        height = (height + dh).coerceIn(MIN_HEIGHT, (parentHeight - y).coerceAtLeast(MIN_HEIGHT)),
    )

    val visibleHeight: Float get() = if (minimized) TITLE_HEIGHT else height

    companion object {
        const val MIN_WIDTH = 200f
        const val MIN_HEIGHT = 150f
        const val TITLE_HEIGHT = 44f
        const val DOCK_DISTANCE = 40f
        const val DOCK_MARGIN = 8f
    }
}

object ReferenceMath {
    /**
     * Bildpunkt unter einem Punkt im Inhaltsbereich: das Bild ist in [box] eingepasst (zentriert), dann um die Mitte
     * mit [view] gedreht, gezoomt und verschoben. null außerhalb des Bilds.
     */
    fun imagePoint(touch: Offset, box: Size, image: Size, view: ReferenceView = ReferenceView()): Offset? {
        if (image.width <= 0f || image.height <= 0f || box.width <= 0f || box.height <= 0f) return null
        val fit = min(box.width / image.width, box.height / image.height)
        val center = Offset(box.width / 2f, box.height / 2f) + view.pan
        // Rückwärts: verschieben, drehen, skalieren.
        val d = touch - center
        val c = cos(-view.rotation)
        val s = sin(-view.rotation)
        val r = Offset(d.x * c - d.y * s, d.x * s + d.y * c) / (fit * view.zoom)
        val p = r + Offset(image.width / 2f, image.height / 2f)
        return if (p.x in 0f..image.width && p.y in 0f..image.height) p else null
    }
}

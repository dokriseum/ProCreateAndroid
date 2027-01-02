package app.atelier.layers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import app.atelier.core.document.BlendMode
import app.atelier.core.document.Document
import app.atelier.core.document.Layer
import app.atelier.core.document.LayerId
import kotlin.math.roundToInt
import android.graphics.BlendMode as SkiaMode

/**
 * Bild vom Inhalt einer Gruppe (Spec 13 §5.1), zusammengesetzt aus den Vorschaubildern ihrer Ebenen: Sichtbarkeit,
 * Deckkraft, Masken, Clipping und verschachtelte Gruppen wie im Kern. Füllmethoden, die das System nicht kennt, nimmt
 * es durch die nächstverwandte; für das kleine Bild im Panel reicht das. Gerechnet wird ohne den Kern, damit ausgelagerte
 * Ebenen dafür nicht zurück auf die GPU müssen.
 */
internal object GroupPreview {
    /** null, solange keine Ebene der Gruppe ein Vorschaubild hat. */
    fun compose(document: Document, group: LayerId, thumbnail: (LayerId) -> Bitmap?): Bitmap? {
        val size = document.layers.firstNotNullOfOrNull { l -> thumbnail(l.id)?.takeIf { document.isInside(l.id, group) } } ?: return null
        val out = createBitmap(size.width, size.height)
        drawChildren(Canvas(out), document, group, thumbnail)
        return out
    }

    private fun drawChildren(canvas: Canvas, document: Document, group: LayerId, thumbnail: (LayerId) -> Bitmap?) {
        // Basis der Clipping-Kette: die nächste nicht beschnittene Rasterebene darunter.
        var base: Layer? = null
        for (layer in document.children(group)) {
            if (layer.isGroup) {
                base = null
                if (!layer.visible) continue
                if (layer.passThrough && layer.opacity >= 1f) {
                    drawChildren(canvas, document, layer.id, thumbnail)
                } else {
                    val count = canvas.saveLayer(null, paint(layer.opacity, if (layer.passThrough) BlendMode.Normal else layer.blendMode))
                    drawChildren(canvas, document, layer.id, thumbnail)
                    canvas.restoreToCount(count)
                }
                continue
            }
            if (layer.isFilter) {
                // Filterebenen rechnet nur der Kern; das kleine Bild zeigt den Inhalt ohne sie.
                if (!layer.clipping || base == null) base = null
                continue
            }
            val clip = base.takeIf { layer.clipping }
            if (!layer.clipping) base = layer
            if (!layer.visible || clip?.visible == false) continue
            val pixels = masked(layer, thumbnail) ?: continue
            val shown = if (clip == null) pixels else cut(pixels, masked(clip, thumbnail) ?: continue)
            canvas.drawBitmap(shown, 0f, 0f, paint(layer.opacity, layer.blendMode))
        }
    }

    /** Pixel der Ebene, beschnitten durch ihre Maske. */
    private fun masked(layer: Layer, thumbnail: (LayerId) -> Bitmap?): Bitmap? {
        val pixels = thumbnail(layer.id) ?: return null
        val mask = layer.mask?.takeIf { it.visible }?.let { thumbnail(it.id) } ?: return pixels
        val values = IntArray(mask.width * mask.height)
        mask.getPixels(values, 0, mask.width, 0, 0, mask.width, mask.height)
        for (i in values.indices) {
            // Maskenwert wie im Kern: unbemalt und weiß zeigen, schwarz verbirgt.
            val p = values[i]
            val a = p ushr 24
            val lum = (30 * (p shr 16 and 0xFF) + 59 * (p shr 8 and 0xFF) + 11 * (p and 0xFF) + 50) / 100
            values[i] = (255 - a + a * lum / 255) shl 24
        }
        return cut(pixels, Bitmap.createBitmap(values, mask.width, mask.height, Bitmap.Config.ARGB_8888))
    }

    /** [pixels], soweit [shape] deckt. */
    private fun cut(pixels: Bitmap, shape: Bitmap): Bitmap {
        val out = createBitmap(pixels.width, pixels.height)
        val canvas = Canvas(out)
        canvas.drawBitmap(pixels, 0f, 0f, null)
        canvas.drawBitmap(shape, 0f, 0f, Paint().apply { blendMode = SkiaMode.DST_IN })
        return out
    }

    private fun paint(opacity: Float, mode: BlendMode) = Paint().apply {
        alpha = (opacity * 255).roundToInt()
        blendMode = skia(mode)
    }

    private fun skia(mode: BlendMode): SkiaMode = when (mode) {
        BlendMode.Normal -> SkiaMode.SRC_OVER
        BlendMode.Multiply, BlendMode.LinearBurn -> SkiaMode.MULTIPLY
        BlendMode.Darken, BlendMode.Shade, BlendMode.DarkerColor -> SkiaMode.DARKEN
        BlendMode.ColorBurn -> SkiaMode.COLOR_BURN
        BlendMode.Lighten, BlendMode.LighterColor -> SkiaMode.LIGHTEN
        BlendMode.Screen -> SkiaMode.SCREEN
        BlendMode.ColorDodge, BlendMode.Divide -> SkiaMode.COLOR_DODGE
        BlendMode.LinearDodge -> SkiaMode.PLUS
        BlendMode.Overlay -> SkiaMode.OVERLAY
        BlendMode.SoftLight -> SkiaMode.SOFT_LIGHT
        BlendMode.HardLight, BlendMode.VividLight, BlendMode.LinearLight, BlendMode.PinLight, BlendMode.HardMix -> SkiaMode.HARD_LIGHT
        BlendMode.Difference, BlendMode.Subtract -> SkiaMode.DIFFERENCE
        BlendMode.Exclusion -> SkiaMode.EXCLUSION
        BlendMode.Hue -> SkiaMode.HUE
        BlendMode.Saturation -> SkiaMode.SATURATION
        BlendMode.Color -> SkiaMode.COLOR
        BlendMode.Luminosity -> SkiaMode.LUMINOSITY
    }
}

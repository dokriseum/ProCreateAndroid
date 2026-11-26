package app.atelier.core.io.palette

import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/** Umrechnungen zwischen sRGB, CIE-Lab (D65), CMYK und Grau für Paletten-Dateien und die Farbextraktion. */
object PaletteColorSpace {

    /** sRGB (ARGB) → Lab: L 0..100, a und b etwa −128..127. */
    fun toLab(argb: Int): FloatArray {
        val r = linear(((argb shr 16) and 0xFF) / 255f)
        val g = linear(((argb shr 8) and 0xFF) / 255f)
        val b = linear((argb and 0xFF) / 255f)
        val x = (0.4124564f * r + 0.3575761f * g + 0.1804375f * b) / 0.95047f
        val y = 0.2126729f * r + 0.7151522f * g + 0.0721750f * b
        val z = (0.0193339f * r + 0.1191920f * g + 0.9503041f * b) / 1.08883f
        val fx = f(x)
        val fy = f(y)
        val fz = f(z)
        return floatArrayOf(116f * fy - 16f, 500f * (fx - fy), 200f * (fy - fz))
    }

    /** Lab → deckendes sRGB (außerhalb des Farbraums beschnitten). */
    fun fromLab(l: Float, a: Float, b: Float): Int {
        val fy = (l + 16f) / 116f
        val fx = fy + a / 500f
        val fz = fy - b / 200f
        val x = finv(fx) * 0.95047f
        val y = finv(fy)
        val z = finv(fz) * 1.08883f
        val r = 3.2404542f * x - 1.5371385f * y - 0.4985314f * z
        val g = -0.9692660f * x + 1.8760108f * y + 0.0415560f * z
        val bl = 0.0556434f * x - 0.2040259f * y + 1.0572252f * z
        return rgb(gamma(r), gamma(g), gamma(bl))
    }

    /** CMYK (je 0..1) → sRGB, einfache Umrechnung ohne Profil. */
    fun fromCmyk(c: Float, m: Float, y: Float, k: Float): Int =
        rgb((1 - c) * (1 - k), (1 - m) * (1 - k), (1 - y) * (1 - k))

    /** Kanäle 0..1 → deckendes ARGB. */
    fun rgb(r: Float, g: Float, b: Float): Int {
        fun ch(v: Float) = (v.coerceIn(0f, 1f) * 255f).roundToInt()
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** HSB (Farbton in Grad, Sättigung und Helligkeit 0..1) → deckendes ARGB. */
    fun fromHsb(h: Float, s: Float, v: Float): Int {
        val hh = ((h % 360f) + 360f) % 360f / 60f
        val c = v * s
        val x = c * (1 - kotlin.math.abs(hh % 2 - 1))
        val (r, g, b) = when (hh.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = v - c
        return rgb(r + m, g + m, b + m)
    }

    private fun linear(c: Float) = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    private fun gamma(c: Float) = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.coerceAtLeast(0f).pow(1f / 2.4f) - 0.055f
    private fun f(t: Float) = if (t > 0.008856f) cbrt(t) else 7.787f * t + 16f / 116f
    private fun finv(t: Float) = if (t * t * t > 0.008856f) t * t * t else (t - 16f / 116f) / 7.787f
}

/**
 * Palette aus einem Bild (Spec 05 §1.5): k-means mit [k] Gruppen im Lab-Raum über eine Stichprobe von höchstens
 * [maxSamples] deckenden Pixeln, Startpunkte nach k-means++ (fester Seed, gleiches Bild = gleiche Palette). Ergebnis
 * nach Größe der Gruppe absteigend, ohne doppelte Farben.
 */
object PaletteExtractor {

    fun extract(pixels: IntArray, k: Int = Palette.MIN_SLOTS, maxSamples: Int = 12_000, iterations: Int = 12, seed: Int = 7): List<Int> {
        val opaque = pixels.count { it ushr 24 >= 128 }
        if (opaque == 0 || k <= 0) return emptyList()
        val step = maxOf(1, opaque / maxSamples)
        val samples = ArrayList<FloatArray>(minOf(opaque, maxSamples) + 1)
        var n = 0
        for (p in pixels) {
            if (p ushr 24 < 128) continue
            if (n++ % step == 0) samples += PaletteColorSpace.toLab(p)
        }
        val random = Random(seed)
        // k-means++: erster Punkt zufällig, weitere mit Wahrscheinlichkeit nach quadriertem Abstand.
        val centers = ArrayList<FloatArray>()
        centers += samples[random.nextInt(samples.size)].copyOf()
        val nearest = FloatArray(samples.size) { distance(samples[it], centers[0]) }
        while (centers.size < k) {
            val total = nearest.sum()
            if (total <= 1e-6f) break  // weniger verschiedene Farben als k
            var target = random.nextFloat() * total
            var chosen = samples.lastIndex
            for (i in samples.indices) {
                target -= nearest[i]
                if (target <= 0f) {
                    chosen = i
                    break
                }
            }
            val center = samples[chosen].copyOf()
            centers += center
            for (i in samples.indices) nearest[i] = minOf(nearest[i], distance(samples[i], center))
        }
        val assignment = IntArray(samples.size)
        val counts = IntArray(centers.size)
        repeat(iterations) {
            val sums = Array(centers.size) { FloatArray(3) }
            counts.fill(0)
            for (i in samples.indices) {
                var best = 0
                var bestD = Float.MAX_VALUE
                for (c in centers.indices) {
                    val d = distance(samples[i], centers[c])
                    if (d < bestD) {
                        bestD = d
                        best = c
                    }
                }
                assignment[i] = best
                counts[best]++
                for (j in 0..2) sums[best][j] += samples[i][j]
            }
            for (c in centers.indices) {
                if (counts[c] > 0) for (j in 0..2) centers[c][j] = sums[c][j] / counts[c]
            }
        }
        return centers.indices
            .filter { counts[it] > 0 }
            .sortedByDescending { counts[it] }
            .map { PaletteColorSpace.fromLab(centers[it][0], centers[it][1], centers[it][2]) }
            .distinct()
    }

    private fun distance(a: FloatArray, b: FloatArray): Float {
        val dl = a[0] - b[0]
        val da = a[1] - b[1]
        val db = a[2] - b[2]
        return dl * dl + da * da + db * db
    }
}

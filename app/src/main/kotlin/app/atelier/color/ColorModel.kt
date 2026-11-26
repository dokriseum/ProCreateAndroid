package app.atelier.color

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Farbe als Farbton (0 ≤ [h] < 360), Sättigung [s] und Helligkeit [b] (0..1), wie im Farbpanel (Spec 05 §1).
 * Der Farbton bleibt erhalten, auch wenn er bei Grau oder Schwarz nicht sichtbar ist – so springt der Ring nicht.
 */
data class Hsb(val h: Float, val s: Float, val b: Float) {
    init {
        require(h in 0f..360f && s in 0f..1f && b in 0f..1f) { "HSB außerhalb des Bereichs: $h, $s, $b" }
    }

    /** Deckende Farbe als ARGB. */
    val argb: Int get() = hsbToArgb(h, s, b)

    val red: Int get() = (argb shr 16) and 0xFF
    val green: Int get() = (argb shr 8) and 0xFF
    val blue: Int get() = argb and 0xFF

    /** „#RRGGBB". */
    val hex: String get() = "#%06X".format(argb and 0xFFFFFF)

    fun withHue(hue: Float) = copy(h = wrapHue(hue))
    fun withSaturation(saturation: Float) = copy(s = saturation.coerceIn(0f, 1f))
    fun withBrightness(brightness: Float) = copy(b = brightness.coerceIn(0f, 1f))

    /** Gleiche sichtbare Farbe (8 Bit je Kanal), auch wenn der verborgene Farbton abweicht. */
    fun sameColor(other: Hsb) = argb == other.argb

    companion object {
        val Black = Hsb(0f, 0f, 0f)
        val White = Hsb(0f, 0f, 1f)

        /** Aus ARGB (Alpha zählt nicht); [hueHint] gilt, wenn die Farbe keinen eigenen Farbton hat (Grau). */
        fun of(argb: Int, hueHint: Float = 0f): Hsb {
            val r = ((argb shr 16) and 0xFF) / 255f
            val g = ((argb shr 8) and 0xFF) / 255f
            val bl = (argb and 0xFF) / 255f
            val max = maxOf(r, g, bl)
            val min = minOf(r, g, bl)
            val delta = max - min
            val s = if (max <= 0f) 0f else delta / max
            val h = when {
                delta <= 0f -> wrapHue(hueHint)
                max == r -> 60f * (((g - bl) / delta) % 6f)
                max == g -> 60f * ((bl - r) / delta + 2f)
                else -> 60f * ((r - g) / delta + 4f)
            }
            return Hsb(wrapHue(h), s.coerceIn(0f, 1f), max.coerceIn(0f, 1f))
        }

        fun ofRgb(red: Int, green: Int, blue: Int, hueHint: Float = 0f) =
            of((0xFF shl 24) or (red.coerceIn(0, 255) shl 16) or (green.coerceIn(0, 255) shl 8) or blue.coerceIn(0, 255), hueHint)

        /** „#RGB", „#RRGGBB", mit oder ohne „#", Groß- und Kleinbuchstaben; null bei anderem Inhalt. */
        fun parseHex(text: String, hueHint: Float = 0f): Hsb? {
            val digits = text.trim().removePrefix("#")
            if (digits.any { it.digitToIntOrNull(16) == null }) return null
            val full = when (digits.length) {
                3 -> digits.map { "$it$it" }.joinToString("")
                6 -> digits
                else -> return null
            }
            return of((0xFF shl 24) or full.toInt(16), hueHint)
        }

        internal fun wrapHue(h: Float): Float {
            if (!h.isFinite()) return 0f
            val w = h % 360f
            return if (w < 0f) w + 360f else if (w >= 360f) 0f else w
        }
    }
}

/** HSB → deckendes ARGB, auf ganze 8-Bit-Werte gerundet. */
fun hsbToArgb(h: Float, s: Float, b: Float): Int {
    val c = b * s
    val hp = Hsb.wrapHue(h) / 60f
    val x = c * (1f - abs(hp % 2f - 1f))
    val (r1, g1, b1) = when (floor(hp).toInt()) {
        0 -> Triple(c, x, 0f)
        1 -> Triple(x, c, 0f)
        2 -> Triple(0f, c, x)
        3 -> Triple(0f, x, c)
        4 -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val m = b - c
    fun channel(v: Float) = ((v + m).coerceIn(0f, 1f) * 255f).roundToInt()
    return (0xFF shl 24) or (channel(r1) shl 16) or (channel(g1) shl 8) or channel(b1)
}

/**
 * Farbzustand der Leinwand (Spec 05 §1, R03 §1.1): Primär- und Sekundärfarbe, die vorige Primärfarbe (Halten auf
 * den Farbknopf tauscht zurück) und der Verlauf der zuletzt benutzten Farben (höchstens [HISTORY_SIZE], neueste
 * zuerst, pro Leinwand, beginnt leer). Unveränderlich.
 */
data class ColorState(
    val primary: Hsb = Hsb.of(DEFAULT_PRIMARY),
    val secondary: Hsb = Hsb.White,
    val previous: Hsb? = null,
    val history: List<Int> = emptyList(),
) {
    /** Neue Primärfarbe; die bisherige wird zur vorigen, sofern sich die sichtbare Farbe ändert. */
    fun pick(color: Hsb): ColorState = when {
        color == primary -> this
        color.sameColor(primary) -> copy(primary = color)  // nur der verborgene Farbton (Grau) ändert sich
        else -> copy(primary = color, previous = primary)
    }

    /**
     * Während eines Zugs auf Scheibe oder Slider: Primärfarbe ändern, ohne die vorige jedes Mal zu ersetzen. Die
     * vorige ist die vom Beginn des Zugs ([start]).
     */
    fun adjust(color: Hsb, start: Hsb): ColorState =
        copy(primary = color, previous = if (start.sameColor(color)) previous else start)

    /** Tipp auf die Sekundärfarbe: tauschen. */
    fun swapSecondary() = copy(primary = secondary, secondary = primary, previous = primary)

    /** Halten auf den Farbknopf: zurück zur vorigen Farbe. */
    fun swapPrevious(): ColorState {
        val back = previous ?: return this
        return copy(primary = back, previous = primary)
    }

    /** Mit einer Farbe wurde gemalt: an den Anfang des Verlaufs, Doppelte und Älteste fallen heraus. */
    fun used(argb: Int): ColorState {
        val opaque = argb or (0xFF shl 24)
        if (history.firstOrNull() == opaque) return this
        return copy(history = (listOf(opaque) + (history - opaque)).take(HISTORY_SIZE))
    }

    fun clearHistory() = copy(history = emptyList())

    companion object {
        const val HISTORY_SIZE = 10
        const val DEFAULT_PRIMARY = 0xFF14141A.toInt()
    }
}

/** Nächster „Hauptwert" beim Doppeltipp auf die Scheibe (Spec 05 §1.1): Sättigung und Helligkeit auf 0, ½ oder 1. */
fun snapSaturationBrightness(color: Hsb): Hsb {
    fun snap(v: Float) = listOf(0f, 0.5f, 1f).minBy { abs(it - v) }
    return color.copy(s = snap(color.s), b = snap(color.b))
}

/** Nächster Hauptwert auf dem Farbtonring: Vielfache von 30°. */
fun snapHue(color: Hsb): Hsb = color.withHue((color.h / 30f).roundToInt() * 30f)

/**
 * Quadrat ↔ Scheibe (elliptische Abbildung): Sättigung × Helligkeit liegen in der runden Innenscheibe, ohne dass
 * Ecken (z. B. volle Sättigung bei voller Helligkeit) unerreichbar werden. Koordinaten −1..1, y nach oben.
 */
object DiscMapping {
    /** Quadratpunkt (u, v) → Scheibenpunkt (x, y). */
    fun toDisc(u: Float, v: Float): Pair<Float, Float> {
        val x = u * kotlin.math.sqrt(1f - v * v / 2f)
        val y = v * kotlin.math.sqrt(1f - u * u / 2f)
        return x to y
    }

    /** Scheibenpunkt (x, y), außerhalb auf den Rand gezogen → Quadratpunkt (u, v). */
    fun toSquare(x: Float, y: Float): Pair<Float, Float> {
        val r = kotlin.math.hypot(x, y)
        val (dx, dy) = if (r > 1f) x / r to y / r else x to y
        val two = 2f * kotlin.math.sqrt(2f)
        fun root(v: Float) = kotlin.math.sqrt(maxOf(v, 0f))
        val u = 0.5f * root(2f + dx * dx - dy * dy + two * dx) - 0.5f * root(2f + dx * dx - dy * dy - two * dx)
        val v = 0.5f * root(2f - dx * dx + dy * dy + two * dy) - 0.5f * root(2f - dx * dx + dy * dy - two * dy)
        return u.coerceIn(-1f, 1f) to v.coerceIn(-1f, 1f)
    }

    /** Sättigung (links → rechts) und Helligkeit (unten → oben) am Scheibenpunkt. */
    fun saturationBrightness(x: Float, y: Float): Pair<Float, Float> {
        val (u, v) = toSquare(x, y)
        return ((u + 1f) / 2f).coerceIn(0f, 1f) to ((v + 1f) / 2f).coerceIn(0f, 1f)
    }

    /** Scheibenpunkt einer Farbe (für das Fadenkreuz). */
    fun position(s: Float, b: Float): Pair<Float, Float> = toDisc(s * 2f - 1f, b * 2f - 1f)
}

/** Harmonie-Modi (Spec 05 §1.3); Standard ist Komplementär. */
enum class HarmonyMode(private val offsets: List<Float>) {
    Complementary(listOf(180f)),
    SplitComplementary(listOf(150f, 210f)),
    Analogous(listOf(-30f, 30f)),
    Triadic(listOf(120f, 240f)),
    Tetradic(listOf(60f, 180f, 240f)),
    ;

    /** Die Harmoniefarben zu [color] (ohne sie selbst): gleiche Sättigung und Helligkeit, versetzter Farbton. */
    fun colors(color: Hsb): List<Hsb> = offsets.map { color.withHue(color.h + it) }
}

/**
 * Harmonie-Scheibe: Farbton als Winkel (wie der Ring der Scheibe, 0° rechts, im Uhrzeigersinn), Sättigung als Abstand
 * von der Mitte. Koordinaten −1..1, y nach unten.
 */
object HarmonyMapping {
    fun position(color: Hsb): Pair<Float, Float> {
        val a = Math.toRadians(color.h.toDouble())
        return (kotlin.math.cos(a) * color.s).toFloat() to (kotlin.math.sin(a) * color.s).toFloat()
    }

    /** Punkt → Farbton und Sättigung (außerhalb auf den Rand gezogen); Helligkeit bleibt. */
    fun color(x: Float, y: Float, base: Hsb): Hsb {
        val r = kotlin.math.hypot(x, y)
        val hue = if (r < 1e-4f) base.h else Math.toDegrees(kotlin.math.atan2(y, x).toDouble()).toFloat()
        return base.withHue(hue).withSaturation(r.coerceAtMost(1f))
    }
}

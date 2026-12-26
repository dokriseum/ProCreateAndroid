package app.atelier.core.io.formats

import kotlin.math.max
import kotlin.math.pow

/**
 * Druckmodell der CMYK-Leinwände (Spec 01 §2, 05 §4) für den CMYK-Export. Dieselben Formeln und Zahlen wie
 * native/engine/include/atelier/color_proof.h (Separation und Druck) und shaders/quad.glsl (Druckvorschau); Tests auf
 * beiden Seiten prüfen dieselben Werte. Kein ICC-Profil, sondern ein eigenes Modell: Yule-Nielsen-Raum
 * (linearer Reflexionsgrad^(1/n)), Neugebauer-Mischung der Volltöne, Schwarz als Filter.
 */
class CmykModel private constructor(
    /** Volltöne sRGB, Bit 0 = C, Bit 1 = M, Bit 2 = Y. */
    private val primaries: Array<FloatArray>,
    private val black: FloatArray,
    private val n: Float,
    /** Gesamtfarbauftrag (Summe der vier Farben, 1 = 100 %). */
    val maxInk: Float,
) {
    private val inv = 1f / n
    private val primariesYn = Array(8) { i -> FloatArray(3) { yn(primaries[i][it]) } }
    private val blackYn = FloatArray(3) { yn(black[it]) }
    private val blackMean = (blackYn[0] + blackYn[1] + blackYn[2]) / 3f
    private val solid = floatArrayOf(primariesYn[1][0], primariesYn[2][1], primariesYn[4][2])

    /** Wert im Yule-Nielsen-Raum; für 8-Bit-Quellen nachgeschlagen. */
    fun yn(srgb: Float): Float = toLinear(srgb).pow(inv)

    /** [yn] der 256 Stufen eines 8-Bit-Kanals. */
    val yn8: FloatArray by lazy { FloatArray(256) { yn(it / 255f) } }

    /** RGB (sRGB 0…1, nicht premultiplied) → C, M, Y, K (0…1) nach [out]. */
    fun separate(r: Float, g: Float, b: Float, out: FloatArray = FloatArray(4)): FloatArray =
        separateYn(yn(r.coerceIn(0f, 1f)), yn(g.coerceIn(0f, 1f)), yn(b.coerceIn(0f, 1f)), out)

    /** Wie [separate], mit RGB schon im Yule-Nielsen-Raum ([yn]). */
    fun separateYn(u0: Float, u1: Float, u2: Float, out: FloatArray = FloatArray(4)): FloatArray {
        val k = ((1f - max(u0, max(u1, u2))) / (1f - blackMean)).coerceIn(0f, 1f)
        val u = floatArrayOf(u0, u1, u2)
        for (ch in 0 until 3) {
            val rest = (u[ch] / (1f + k * (blackYn[ch] - 1f))).coerceIn(0f, 1f)
            out[ch] = ((1f - rest) / (1f - solid[ch])).coerceIn(0f, 1f)
        }
        val cmy = out[0] + out[1] + out[2]
        if (cmy + k > maxInk && cmy > 0f) {
            val scale = max(0f, maxInk - k) / cmy
            for (ch in 0 until 3) out[ch] *= scale
        }
        out[3] = k
        return out
    }

    /** C, M, Y, K → RGB (sRGB 0…1), wie es gedruckt aussähe. */
    fun print(c: Float, m: Float, y: Float, k: Float): FloatArray {
        val q = FloatArray(3)
        for (i in 0 until 8) {
            val w = (if (i and 1 != 0) c else 1f - c) * (if (i and 2 != 0) m else 1f - m) * (if (i and 4 != 0) y else 1f - y)
            for (ch in 0 until 3) q[ch] += w * primariesYn[i][ch]
        }
        return FloatArray(3) { ch -> toSrgb((q[ch] * (1f + k * (blackYn[ch] - 1f))).pow(n)) }
    }

    /** Volltöne nebeneinander und die Tonwertkurve als Tabelle, für [print8]. */
    private val tones: ByteArray by lazy {
        ByteArray(TONES + 1) { Math.round(toSrgb((it / TONES.toFloat()).pow(n)).coerceIn(0f, 1f) * 255f).toByte() }
    }

    /** Wie [print] für 8-Bit-Werte (0 = keine Farbe) als 0xRRGGBB, schnell genug für ganze Bilder. */
    fun print8(c: Int, m: Int, y: Int, k: Int): Int {
        val fc = c / 255f
        val fm = m / 255f
        val fy = y / 255f
        val fk = k / 255f
        var rgb = 0
        for (ch in 0 until 3) {
            fun row(at: Int): Float {
                val a = primariesYn[at][ch]
                val b = primariesYn[at + 2][ch]
                val p = a + (primariesYn[at + 1][ch] - a) * fc
                val q = b + (primariesYn[at + 3][ch] - b) * fc
                return p + (q - p) * fm
            }
            val paper = row(0)
            val v = (paper + (row(4) - paper) * fy) * (1f + fk * (blackYn[ch] - 1f))
            rgb = (rgb shl 8) or (tones[Math.round(v.coerceIn(0f, 1f) * TONES)].toInt() and 0xFF)
        }
        return rgb
    }

    /** Druckvorschau einer Farbe: [print] nach [separate]. */
    fun proof(r: Float, g: Float, b: Float): FloatArray {
        val cmyk = separate(r, g, b)
        return print(cmyk[0], cmyk[1], cmyk[2], cmyk[3])
    }

    companion object {
        private const val TONES = 8192

        /** Generisches CMYK, gestrichenes Papier (Druckmodell 1). */
        val Coated = CmykModel(
            arrayOf(
                floatArrayOf(1f, 1f, 1f),
                floatArrayOf(0f, 0.620f, 0.878f),
                floatArrayOf(0.886f, 0f, 0.478f),
                floatArrayOf(0.180f, 0.192f, 0.573f),
                floatArrayOf(1f, 0.929f, 0f),
                floatArrayOf(0f, 0.588f, 0.251f),
                floatArrayOf(0.886f, 0.137f, 0.102f),
                floatArrayOf(0.212f, 0.200f, 0.204f),
            ),
            floatArrayOf(0.137f, 0.122f, 0.125f),
            1.8f,
            3.0f,
        )

        /** Ungestrichenes Papier (Druckmodell 2). */
        val Uncoated = CmykModel(
            arrayOf(
                floatArrayOf(1f, 1f, 1f),
                floatArrayOf(0.188f, 0.592f, 0.796f),
                floatArrayOf(0.824f, 0.235f, 0.502f),
                floatArrayOf(0.306f, 0.282f, 0.549f),
                floatArrayOf(0.980f, 0.898f, 0.235f),
                floatArrayOf(0.220f, 0.569f, 0.345f),
                floatArrayOf(0.831f, 0.294f, 0.243f),
                floatArrayOf(0.333f, 0.306f, 0.306f),
            ),
            floatArrayOf(0.235f, 0.224f, 0.227f),
            2.4f,
            2.6f,
        )

        /** Modell zu einer Druckvorschau-Nummer (ColorProfile.proofModel); null für 0. */
        fun of(model: Int): CmykModel? = when (model) {
            1 -> Coated
            2 -> Uncoated
            else -> null
        }

        fun toLinear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

        fun toSrgb(v: Float): Float = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
    }
}

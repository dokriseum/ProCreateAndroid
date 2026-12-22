package app.atelier.core.io.formats

/** Halbfloat-Pixel (RGBA16F little endian) einer 16-Bit-Leinwand lesen, wie atelier/half.h. */
object HalfBytes {

    /** Halbfloat → float (exakt). */
    fun toFloat(half: Int): Float {
        val h = half and 0xFFFF
        val sign = if (h and 0x8000 != 0) -1f else 1f
        val exponent = (h shr 10) and 0x1F
        val mantissa = h and 0x3FF
        return when (exponent) {
            0 -> sign * mantissa * (1f / (1 shl 24))
            0x1F -> if (mantissa == 0) sign * Float.POSITIVE_INFINITY else Float.NaN
            else -> sign * (1f + mantissa / 1024f) * Math.scalb(1f, exponent - 15)
        }
    }

    /** Kanal i (Pixel · 4 + Kanal) aus [bytes]. */
    fun channel(bytes: ByteArray, i: Int): Float =
        toFloat((bytes[2 * i].toInt() and 0xFF) or ((bytes[2 * i + 1].toInt() and 0xFF) shl 8))
}

/** Gerades (nicht premultipliziertes) RGBA aus Halbfloat-Pixeln, für 16-Bit-Dateien. */
class Straight private constructor(private val half: ByteArray) {

    /** Kanal i als 0…65535, gerades Alpha. */
    fun unorm16(i: Int): Int {
        val pixel = i / 4
        val channel = i % 4
        val a = HalfBytes.channel(half, pixel * 4 + 3).coerceIn(0f, 1f)
        val v = if (channel == 3) {
            a
        } else if (a <= 0f) {
            0f
        } else {
            (HalfBytes.channel(half, i) / a).coerceIn(0f, 1f)
        }
        return Math.round(v * 65535f)
    }

    companion object {
        fun ofHalf(half: ByteArray) = Straight(half)
    }
}

package app.atelier.engine

/** Halbfloat (IEEE 754 binary16) der 16-Bit-Leinwand (Spec 01 §2), wie atelier/half.h. */
object HalfFloat {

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

    /** float → Halbfloat, auf die nächste darstellbare Zahl gerundet (über [Float.toHalf]-gleiche Rundung). */
    fun fromFloat(value: Float): Int {
        val bits = java.lang.Float.floatToRawIntBits(value)
        val sign = (bits ushr 16) and 0x8000
        val exponent = (bits ushr 23) and 0xFF
        var mantissa = bits and 0x7FFFFF
        if (exponent == 0xFF) return sign or 0x7C00 or (if (mantissa != 0) 0x200 else 0)
        val e = exponent - 127 + 15
        if (e >= 31) return sign or 0x7C00
        if (e <= 0) {
            if (e < -10) return sign
            mantissa = mantissa or 0x800000
            val shift = 14 - e
            var half = mantissa ushr shift
            val rest = mantissa and ((1 shl shift) - 1)
            val middle = 1 shl (shift - 1)
            if (rest > middle || (rest == middle && half and 1 != 0)) half++
            return sign or half
        }
        var half = (e shl 10) or (mantissa ushr 13)
        val rest = mantissa and 0x1FFF
        if (rest > 0x1000 || (rest == 0x1000 && half and 1 != 0)) half++
        return sign or half
    }

    /** Kanal i (Halbfloat little endian) aus [bytes]. */
    fun channel(bytes: ByteArray, i: Int): Float =
        toFloat((bytes[2 * i].toInt() and 0xFF) or ((bytes[2 * i + 1].toInt() and 0xFF) shl 8))

    /** RGBA16F → RGBA8 (auf 0…1 begrenzt, gerundet). */
    fun toRgba8(half: ByteArray): ByteArray {
        val out = ByteArray(half.size / 2)
        for (i in out.indices) {
            val v = channel(half, i)
            out[i] = (if (v > 0f) Math.round(minOf(v, 1f) * 255f) else 0).toByte()
        }
        return out
    }
}

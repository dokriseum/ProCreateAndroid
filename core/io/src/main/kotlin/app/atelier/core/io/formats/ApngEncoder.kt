package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Animiertes PNG (APNG, Spec 08 §6): [frameCount] Bilder in voller Größe, das erste zugleich das Standardbild (IDAT) für
 * Programme ohne APNG. Jedes Bild ersetzt das vorige ganz. Mit [transparent] RGBA, sonst RGB. Eingabe RGBA8 premultiplied
 * wie vom Kern, Zeile 0 oben. [loop]: endlos, sonst einmal.
 */
class ApngEncoder(
    val width: Int,
    val height: Int,
    private val frameCount: Int,
    private val loop: Boolean = true,
    private val transparent: Boolean = true,
) {
    private val out = ByteArrayOutputStream()
    private var frames = 0
    private var sequence = 0
    private val channels = if (transparent) 4 else 3

    init {
        require(width > 0 && height > 0) { "Größe muss positiv sein" }
        require(frameCount > 0) { "Mindestens ein Bild" }
        out.write(SIGNATURE)
        chunk("IHDR", ByteArrayOutputStream().apply {
            be32(width)
            be32(height)
            write(8)
            write(if (transparent) 6 else 2)
            write(0)
            write(0)
            write(0)
        }.toByteArray())
        chunk("acTL", ByteArrayOutputStream().apply {
            be32(frameCount)
            be32(if (loop) 0 else 1)
        }.toByteArray())
    }

    /** Ein Bild, das [delayNum] / [delayDen] Sekunden steht. */
    fun addFrame(rgba: ByteArray, delayNum: Int, delayDen: Int) {
        check(frames < frameCount) { "Mehr Bilder als angekündigt ($frameCount)" }
        require(rgba.size == width * height * 4) { "Bild hat nicht ${width}x$height Bildpunkte" }
        chunk("fcTL", ByteArrayOutputStream().apply {
            be32(sequence++)
            be32(width)
            be32(height)
            be32(0)
            be32(0)
            be16(delayNum.coerceIn(0, 0xFFFF))
            be16(delayDen.coerceIn(1, 0xFFFF))
            write(0)  // dispose: nichts (das nächste Bild ersetzt ohnehin alles)
            write(0)  // blend: Quelle ersetzt
        }.toByteArray())
        val data = deflate(filtered(rgba))
        if (frames == 0) {
            chunk("IDAT", data)
        } else {
            chunk("fdAT", ByteArrayOutputStream().apply {
                be32(sequence++)
                write(data)
            }.toByteArray())
        }
        frames++
    }

    /** Abschließen; liefert die Datei. */
    fun finish(): ByteArray {
        check(frames == frameCount) { "$frames von $frameCount Bildern geschrieben" }
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    /** Zeilen mit vorangestelltem Filter: je Zeile der mit der kleinsten Summe der Beträge (übliche Heuristik). */
    private fun filtered(rgba: ByteArray): ByteArray {
        val stride = width * channels
        val raw = ByteArray(stride * height)
        for (i in 0 until width * height) {
            val a = rgba[i * 4 + 3].toInt() and 0xFF
            val c = GifEncoder.straight(rgba, i, a)
            val o = i * channels
            raw[o] = (c shr 16).toByte()
            raw[o + 1] = (c shr 8).toByte()
            raw[o + 2] = c.toByte()
            if (transparent) raw[o + 3] = a.toByte()
        }
        val result = ByteArray((stride + 1) * height)
        val candidate = Array(5) { ByteArray(stride) }
        for (y in 0 until height) {
            val row = y * stride
            val prev = row - stride
            for (x in 0 until stride) {
                val cur = raw[row + x].toInt() and 0xFF
                val left = if (x >= channels) raw[row + x - channels].toInt() and 0xFF else 0
                val up = if (y > 0) raw[prev + x].toInt() and 0xFF else 0
                val upLeft = if (y > 0 && x >= channels) raw[prev + x - channels].toInt() and 0xFF else 0
                candidate[0][x] = cur.toByte()
                candidate[1][x] = (cur - left).toByte()
                candidate[2][x] = (cur - up).toByte()
                candidate[3][x] = (cur - (left + up) / 2).toByte()
                candidate[4][x] = (cur - paeth(left, up, upLeft)).toByte()
            }
            var best = 0
            var bestSum = Long.MAX_VALUE
            for (f in 0..4) {
                var sum = 0L
                for (b in candidate[f]) sum += kotlin.math.abs(b.toInt())
                if (sum < bestSum) {
                    bestSum = sum
                    best = f
                }
            }
            val at = y * (stride + 1)
            result[at] = best.toByte()
            candidate[best].copyInto(result, at + 1)
        }
        return result
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(6)
        try {
            deflater.setInput(data)
            deflater.finish()
            val buffer = ByteArrayOutputStream(data.size / 4 + 64)
            val chunk = ByteArray(64 * 1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(chunk)
                buffer.write(chunk, 0, n)
            }
            return buffer.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun chunk(type: String, data: ByteArray) {
        val name = type.toByteArray(Charsets.US_ASCII)
        out.be32(data.size)
        out.write(name)
        out.write(data)
        val crc = CRC32()
        crc.update(name)
        crc.update(data)
        out.be32(crc.value.toInt())
    }

    private fun ByteArrayOutputStream.be32(v: Int) {
        write((v ushr 24) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 8) and 0xFF)
        write(v and 0xFF)
    }

    private fun ByteArrayOutputStream.be16(v: Int) {
        write((v ushr 8) and 0xFF)
        write(v and 0xFF)
    }

    private companion object {
        val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}

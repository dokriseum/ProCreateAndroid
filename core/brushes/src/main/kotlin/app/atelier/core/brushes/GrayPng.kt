package app.atelier.core.brushes

import app.atelier.core.io.formats.TooLargeException
import app.atelier.core.io.formats.ReadGuard
import app.atelier.engine.BrushImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.abs

/**
 * PNG für Form- und Körnungsbilder (Spec 09 §4) ohne Android-Abhängigkeit: schreibt 8-Bit-Graustufen, liest 8-Bit
 * Graustufen, Grau mit Alpha, RGB und RGBA ohne Zeilensprung. Farbe wird zur Helligkeit, Alpha multipliziert sie
 * (durchsichtig = schwarz = keine Farbe bzw. keine Körnung).
 */
object GrayPng {
    /** Größte Kantenlänge beim Lesen; schützt vor riesigen Bildern in fremden Dateien. */
    const val MAX_SIDE = 4096

    private val SIGNATURE = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)

    fun encode(image: BrushImage): ByteArray {
        val raw = ByteArray((image.width + 1) * image.height)
        for (y in 0 until image.height) {
            raw[y * (image.width + 1)] = 0  // Filter „keiner"
            System.arraycopy(image.gray, y * image.width, raw, y * (image.width + 1) + 1, image.width)
        }
        val out = ByteArrayOutputStream()
        out.write(SIGNATURE)
        val header = ByteArrayOutputStream()
        DataOutputStream(header).apply {
            writeInt(image.width)
            writeInt(image.height)
            writeByte(8)  // Bittiefe
            writeByte(0)  // Graustufen
            writeByte(0)
            writeByte(0)
            writeByte(0)
        }
        chunk(out, "IHDR", header.toByteArray())
        chunk(out, "IDAT", deflate(raw))
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    /** @throws IOException bei unbekanntem oder beschädigtem Inhalt. */
    fun decode(bytes: ByteArray): BrushImage = ReadGuard.run("PNG") { decodeAll(bytes) }

    private fun decodeAll(bytes: ByteArray): BrushImage {
        if (bytes.size < SIGNATURE.size || !bytes.copyOfRange(0, SIGNATURE.size).contentEquals(SIGNATURE)) {
            throw IOException("Kein PNG")
        }
        var pos = SIGNATURE.size
        var width = 0
        var height = 0
        var colorType = -1
        val data = ByteArrayOutputStream()
        while (pos + 8 <= bytes.size) {
            val length = readInt(bytes, pos)
            val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
            val start = pos + 8
            if (length < 0 || length > bytes.size - start - 4) throw IOException("PNG abgeschnitten")
            when (type) {
                "IHDR" -> {
                    width = readInt(bytes, start)
                    height = readInt(bytes, start + 4)
                    val depth = bytes[start + 8].toInt() and 0xFF
                    colorType = bytes[start + 9].toInt() and 0xFF
                    val interlace = bytes[start + 12].toInt()
                    if (depth != 8 || interlace != 0 || colorType !in setOf(0, 2, 4, 6)) {
                        throw IOException("PNG-Variante nicht unterstützt (Tiefe $depth, Typ $colorType)")
                    }
                    if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE) throw TooLargeException("Bild zu groß: ${width}x$height")
                }
                "IDAT" -> data.write(bytes, start, length)
                "IEND" -> break
            }
            pos = start + length + 4
        }
        if (colorType < 0) throw IOException("PNG ohne Kopf")
        val channels = when (colorType) {
            0 -> 1
            4 -> 2
            2 -> 3
            else -> 4
        }
        val stride = width * channels
        val raw = inflate(data.toByteArray(), (stride + 1) * height)
        val pixels = ByteArray(stride * height)
        for (y in 0 until height) {
            val filter = raw[y * (stride + 1)].toInt() and 0xFF
            val row = y * (stride + 1) + 1
            for (x in 0 until stride) {
                val a = if (x >= channels) pixels[y * stride + x - channels].toInt() and 0xFF else 0
                val b = if (y > 0) pixels[(y - 1) * stride + x].toInt() and 0xFF else 0
                val c = if (x >= channels && y > 0) pixels[(y - 1) * stride + x - channels].toInt() and 0xFF else 0
                val value = raw[row + x].toInt() and 0xFF
                val predicted = when (filter) {
                    0 -> 0
                    1 -> a
                    2 -> b
                    3 -> (a + b) / 2
                    4 -> paeth(a, b, c)
                    else -> throw IOException("Unbekannter PNG-Filter $filter")
                }
                pixels[y * stride + x] = (value + predicted).toByte()
            }
        }
        val gray = ByteArray(width * height) { i ->
            val p = i * channels
            fun at(k: Int) = pixels[p + k].toInt() and 0xFF
            val (lum, alpha) = when (channels) {
                1 -> at(0) to 255
                2 -> at(0) to at(1)
                3 -> (299 * at(0) + 587 * at(1) + 114 * at(2)) / 1000 to 255
                else -> (299 * at(0) + 587 * at(1) + 114 * at(2)) / 1000 to at(3)
            }
            (lum * alpha / 255).toByte()
        }
        return BrushImage(width, height, gray)
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = abs(p - a)
        val pb = abs(p - b)
        val pc = abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    private fun readInt(bytes: ByteArray, at: Int) =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        DataOutputStream(out).writeInt(data.size)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }
        DataOutputStream(out).writeInt(crc.value.toInt())
    }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }

    private fun inflate(data: ByteArray, expected: Int): ByteArray {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArray(expected)
        var done = 0
        try {
            while (done < expected && !inflater.finished()) {
                val n = inflater.inflate(out, done, expected - done)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                done += n
            }
        } catch (e: java.util.zip.DataFormatException) {
            throw IOException("PNG-Daten beschädigt", e)
        } finally {
            inflater.end()
        }
        if (done < expected) throw IOException("PNG-Daten zu kurz")
        return out
    }
}

package app.atelier.core.io.palette

import app.atelier.core.io.formats.TooLargeException
import app.atelier.core.io.formats.ReadGuard
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Dateiformate für Paletten (Spec 05 §1.5). */
enum class PaletteFormat(val extension: String, val mimeType: String) {
    /** Eigenes Format: JSON in ZIP. */
    Atelier("atpalette", "application/zip"),

    /** Adobe Swatch Exchange. */
    Ase("ase", "application/octet-stream"),

    /** Photoshop-Farbfelder. */
    Aco("aco", "application/octet-stream"),

    /** GIMP-Palette (Text). */
    Gpl("gpl", "text/plain"),
}

/**
 * Lesen und Schreiben von Paletten-Dateien. Gelesen werden RGB-, CMYK-, Lab- und Graufarben (ASE, ACO zusätzlich
 * HSB); geschrieben wird immer RGB. Leere Felder gehen beim Export in fremde Formate verloren.
 */
object PaletteCodecs {

    /** Format nach dem Inhalt (nicht nach dem Namen); null, wenn unbekannt. */
    fun detect(bytes: ByteArray): PaletteFormat? = when {
        bytes.size >= 4 && bytes[0] == 'A'.code.toByte() && bytes[1] == 'S'.code.toByte() &&
            bytes[2] == 'E'.code.toByte() && bytes[3] == 'F'.code.toByte() -> PaletteFormat.Ase
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> PaletteFormat.Atelier
        String(bytes.copyOf(minOf(bytes.size, 32)), Charsets.UTF_8).trimStart('\uFEFF').startsWith("GIMP Palette") -> PaletteFormat.Gpl
        bytes.size >= 4 && bytes[0] == 0.toByte() && (bytes[1] == 1.toByte() || bytes[1] == 2.toByte()) -> PaletteFormat.Aco
        else -> null
    }

    /**
     * Liest eine Palette; [fallbackName] gilt, wenn die Datei keinen Namen trägt (meist der Dateiname).
     * @throws IOException bei unbekanntem oder beschädigtem Inhalt.
     */
    fun decode(bytes: ByteArray, fallbackName: String): Palette = ReadGuard.run("Palette") { decodeAny(bytes, fallbackName) }

    private fun decodeAny(bytes: ByteArray, fallbackName: String): Palette {
        val palette = when (detect(bytes)) {
            PaletteFormat.Ase -> decodeAse(bytes, fallbackName)
            PaletteFormat.Aco -> decodeAco(bytes, fallbackName)
            PaletteFormat.Gpl -> decodeGpl(bytes, fallbackName)
            PaletteFormat.Atelier -> decodeAtelier(bytes, fallbackName)
            null -> throw IOException("Unbekanntes Palettenformat")
        }
        if (palette.filled.isEmpty()) throw IOException("Palette ohne Farben")
        return palette
    }

    fun encode(palette: Palette, format: PaletteFormat): ByteArray = when (format) {
        PaletteFormat.Ase -> encodeAse(palette)
        PaletteFormat.Aco -> encodeAco(palette)
        PaletteFormat.Gpl -> encodeGpl(palette)
        PaletteFormat.Atelier -> encodeAtelier(palette)
    }

    // --- GIMP .gpl ---

    private fun encodeGpl(palette: Palette): ByteArray {
        val text = buildString {
            append("GIMP Palette\n")
            append("Name: ").append(palette.name.replace('\n', ' ')).append('\n')
            append("Columns: ").append(Palette.ROW).append("\n#\n")
            for (c in palette.filled) {
                append("%3d %3d %3d".format((c.argb shr 16) and 0xFF, (c.argb shr 8) and 0xFF, c.argb and 0xFF))
                append('\t').append(c.name ?: "#%06X".format(c.argb and 0xFFFFFF)).append('\n')
            }
        }
        return text.toByteArray(Charsets.UTF_8)
    }

    private fun decodeGpl(bytes: ByteArray, fallbackName: String): Palette {
        var name = fallbackName
        val colors = ArrayList<PaletteColor>()
        for (raw in String(bytes, Charsets.UTF_8).trimStart('\uFEFF').lines().drop(1)) {
            val line = raw.trim()
            when {
                line.isEmpty() || line.startsWith("#") -> Unit
                line.startsWith("Name:") -> name = line.removePrefix("Name:").trim().ifEmpty { fallbackName }
                line.startsWith("Columns:") -> Unit
                else -> {
                    val parts = line.split(Regex("\\s+"), limit = 4)
                    if (parts.size < 3) continue
                    val (r, g, b) = parts.take(3).map { it.toIntOrNull() ?: throw IOException("GPL-Zeile: $line") }
                    colors += PaletteColor.of(PaletteColorSpace.rgb(r / 255f, g / 255f, b / 255f), parts.getOrNull(3))
                }
            }
        }
        return Palette.create(name, colors)
    }

    // --- Adobe Swatch Exchange .ase ---

    private const val ASE_GROUP_START = 0xC001
    private const val ASE_GROUP_END = 0xC002
    private const val ASE_COLOR = 0x0001

    private fun encodeAse(palette: Palette): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        val colors = palette.filled
        data.writeBytes("ASEF")
        data.writeShort(1)
        data.writeShort(0)
        data.writeInt(colors.size + 2)
        writeAseBlock(data, ASE_GROUP_START) { writeAseName(it, palette.name) }
        for (c in colors) {
            writeAseBlock(data, ASE_COLOR) {
                writeAseName(it, c.name ?: "#%06X".format(c.argb and 0xFFFFFF))
                it.writeBytes("RGB ")
                it.writeFloat(((c.argb shr 16) and 0xFF) / 255f)
                it.writeFloat(((c.argb shr 8) and 0xFF) / 255f)
                it.writeFloat((c.argb and 0xFF) / 255f)
                it.writeShort(2)  // normal (nicht global, nicht Volltonfarbe)
            }
        }
        writeAseBlock(data, ASE_GROUP_END) {}
        return out.toByteArray()
    }

    private fun writeAseBlock(data: DataOutputStream, type: Int, body: (DataOutputStream) -> Unit) {
        val block = ByteArrayOutputStream()
        body(DataOutputStream(block))
        data.writeShort(type)
        data.writeInt(block.size())
        data.write(block.toByteArray())
    }

    private fun writeAseName(data: DataOutputStream, name: String) {
        data.writeShort(name.length + 1)
        for (ch in name) data.writeChar(ch.code)
        data.writeShort(0)
    }

    private fun decodeAse(bytes: ByteArray, fallbackName: String): Palette = guarded {
        val data = DataInputStream(ByteArrayInputStream(bytes))
        data.skipBytes(4)
        data.readUnsignedShort()
        data.readUnsignedShort()
        val blocks = data.readInt()
        var name: String? = null
        val colors = ArrayList<PaletteColor>()
        repeat(blocks) {
            val type = data.readUnsignedShort()
            val length = data.readInt()
            if (length < 0 || length > bytes.size) throw IOException("ASE-Block zu lang")
            val body = ByteArray(length)
            data.readFully(body)
            val block = DataInputStream(ByteArrayInputStream(body))
            when (type) {
                ASE_GROUP_START -> if (name == null && length > 0) name = readAseName(block)
                ASE_COLOR -> {
                    val colorName = readAseName(block)
                    val model = ByteArray(4).also { block.readFully(it) }.toString(Charsets.US_ASCII)
                    val argb = when (model) {
                        "RGB " -> PaletteColorSpace.rgb(block.readFloat(), block.readFloat(), block.readFloat())
                        "CMYK" -> PaletteColorSpace.fromCmyk(block.readFloat(), block.readFloat(), block.readFloat(), block.readFloat())
                        "LAB " -> PaletteColorSpace.fromLab(block.readFloat() * 100f, block.readFloat(), block.readFloat())
                        "Gray" -> block.readFloat().let { PaletteColorSpace.rgb(it, it, it) }
                        else -> throw IOException("ASE-Farbmodell $model")
                    }
                    colors += PaletteColor.of(argb, colorName)
                }
                ASE_GROUP_END -> Unit
            }
        }
        Palette.create(name?.takeIf { it.isNotBlank() } ?: fallbackName, colors)
    }

    private fun readAseName(data: DataInputStream): String {
        val length = data.readUnsignedShort()
        val chars = CharArray(length) { data.readChar() }
        return String(chars).trimEnd('\u0000')
    }

    // --- Photoshop .aco ---

    private fun encodeAco(palette: Palette): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        val colors = palette.filled
        for (version in 1..2) {
            data.writeShort(version)
            data.writeShort(colors.size)
            for (c in colors) {
                data.writeShort(0)  // RGB
                data.writeShort(((c.argb shr 16) and 0xFF) * 257)
                data.writeShort(((c.argb shr 8) and 0xFF) * 257)
                data.writeShort((c.argb and 0xFF) * 257)
                data.writeShort(0)
                if (version == 2) {
                    val name = c.name ?: "#%06X".format(c.argb and 0xFFFFFF)
                    data.writeInt(name.length + 1)
                    for (ch in name) data.writeChar(ch.code)
                    data.writeShort(0)
                }
            }
        }
        return out.toByteArray()
    }

    private fun decodeAco(bytes: ByteArray, fallbackName: String): Palette = guarded {
        val data = DataInputStream(ByteArrayInputStream(bytes))
        var result: List<PaletteColor> = emptyList()
        // Version 1 folgt bei neueren Dateien Version 2 mit Namen; die zweite ersetzt dann die erste.
        while (data.available() >= 4) {
            val version = data.readUnsignedShort()
            if (version != 1 && version != 2) break
            val count = data.readUnsignedShort()
            val colors = ArrayList<PaletteColor>(count)
            repeat(count) {
                val space = data.readUnsignedShort()
                val w = data.readUnsignedShort()
                val x = data.readUnsignedShort()
                val y = data.readUnsignedShort()
                val z = data.readUnsignedShort()
                val name = if (version == 2) {
                    val length = data.readInt()
                    if (length < 0 || length > 1024) throw IOException("ACO-Name zu lang")
                    String(CharArray(length) { data.readChar() }).trimEnd('\u0000')
                } else {
                    null
                }
                val argb = when (space) {
                    0 -> PaletteColorSpace.rgb(w / 65535f, x / 65535f, y / 65535f)
                    1 -> PaletteColorSpace.fromHsb(w / 65535f * 360f, x / 65535f, y / 65535f)
                    2 -> PaletteColorSpace.fromCmyk(1 - w / 65535f, 1 - x / 65535f, 1 - y / 65535f, 1 - z / 65535f)
                    7 -> PaletteColorSpace.fromLab(w / 100f, x.toShort() / 100f, y.toShort() / 100f)
                    8 -> (1f - w / 10000f).let { PaletteColorSpace.rgb(it, it, it) }
                    else -> null
                }
                if (argb != null) colors += PaletteColor.of(argb, name)
            }
            result = colors
        }
        Palette.create(fallbackName, result)
    }

    // --- Eigenes Format (JSON in ZIP) ---

    @Serializable
    private data class AtelierPaletteFile(val format: String, val version: Int, val name: String, val colors: List<AtelierSwatch?>)

    @Serializable
    private data class AtelierSwatch(val hex: String, val name: String? = null)

    private const val ATELIER_FORMAT = "atelier-palette"
    private const val ATELIER_ENTRY = "palette.json"
    private const val MAX_JSON_BYTES = 8 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private fun encodeAtelier(palette: Palette): ByteArray {
        val file = AtelierPaletteFile(
            ATELIER_FORMAT, 1, palette.name,
            palette.colors.map { c -> c?.let { AtelierSwatch("#%06X".format(it.argb and 0xFFFFFF), it.name) } },
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(ATELIER_ENTRY))
            zip.write(json.encodeToString(AtelierPaletteFile.serializer(), file).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun decodeAtelier(bytes: ByteArray, fallbackName: String): Palette = guarded {
        val text = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.firstOrNull { it.name == ATELIER_ENTRY } ?: throw IOException("$ATELIER_ENTRY fehlt")
            val data = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = zip.read(chunk)
                if (n < 0) break
                data.write(chunk, 0, n)
                if (data.size() > MAX_JSON_BYTES) throw TooLargeException("Palette zu groß")
            }
            data.toString("UTF-8")
        }
        val file = json.decodeFromString(AtelierPaletteFile.serializer(), text)
        if (file.format != ATELIER_FORMAT) throw IOException("Format ${file.format}")
        val colors = file.colors.map { s ->
            s?.let {
                val hex = it.hex.removePrefix("#").toLongOrNull(16) ?: throw IOException("Farbe ${it.hex}")
                PaletteColor.of(hex.toInt(), it.name)
            }
        }
        Palette.create(file.name.ifBlank { fallbackName }).copy(colors = colors)
    }

    /** Lesefehler (zu kurze Datei, kaputtes JSON) einheitlich als IOException. */
    private inline fun guarded(block: () -> Palette): Palette = try {
        block()
    } catch (e: EOFException) {
        throw IOException("Datei zu kurz", e)
    } catch (e: kotlinx.serialization.SerializationException) {
        throw IOException("Ungültiger Inhalt", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("Ungültiger Inhalt", e)
    }
}

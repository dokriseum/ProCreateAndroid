package app.atelier.core.io.palette

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Speichert die Paletten als JSON-Datei (Format [PaletteLibrary.FORMAT]). Fehlt die Datei, gibt es die
 * Startpaletten; ist sie unlesbar oder aus einer neueren Version, bleibt sie als `<name>.unlesbar` liegen.
 */
class PaletteStore(private val file: File, private val starterName: String = "Grundfarben") {

    fun load(): PaletteLibrary {
        if (!file.exists()) return starter(starterName)
        return try {
            val library = decode(file.readText())
            if (library.format != PaletteLibrary.FORMAT || library.version > PaletteLibrary.FORMAT_VERSION) {
                throw SerializationException("Format ${library.format} ${library.version}")
            }
            library
        } catch (e: SerializationException) {
            setAside()
            starter(starterName)
        } catch (e: IllegalArgumentException) {
            setAside()
            starter(starterName)
        } catch (e: IOException) {
            starter(starterName)
        }
    }

    /** Schreibt erst in eine Nachbardatei und ersetzt dann: ein Abbruch hinterlässt nie eine halbe Datei. */
    fun save(library: PaletteLibrary) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".neu")
        temp.writeText(encode(library))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("Paletten konnten nicht gespeichert werden: $file")
        }
    }

    private fun setAside() {
        val aside = File(file.parentFile, file.name + ".unlesbar")
        aside.delete()
        file.renameTo(aside)
    }

    companion object {
        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            prettyPrint = true
        }

        fun encode(library: PaletteLibrary): String = json.encodeToString(PaletteLibrary.serializer(), library)

        fun decode(text: String): PaletteLibrary = json.decodeFromString(PaletteLibrary.serializer(), text)

        /** Startpalette: eine Grauzeile und zwei Zeilen Farbtöne (kräftig und hell). */
        fun starter(name: String = "Grundfarben"): PaletteLibrary {
            val grays = (0 until Palette.ROW).map { i -> gray(255 - i * 255 / (Palette.ROW - 1)) }
            val hues = (0 until Palette.ROW).map { i -> hsv(i * 36f, 0.85f, 0.9f) }
            val light = (0 until Palette.ROW).map { i -> hsv(i * 36f, 0.35f, 1f) }
            val palette = Palette.create(name, (grays + hues + light).map { PaletteColor.of(it) })
            return PaletteLibrary().add(palette)
        }

        private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

        private fun hsv(h: Float, s: Float, v: Float): Int {
            val c = v * s
            val x = c * (1 - kotlin.math.abs((h / 60f) % 2 - 1))
            val (r, g, b) = when ((h / 60f).toInt()) {
                0 -> Triple(c, x, 0f)
                1 -> Triple(x, c, 0f)
                2 -> Triple(0f, c, x)
                3 -> Triple(0f, x, c)
                4 -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            val m = v - c
            fun ch(f: Float) = ((f + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
        }
    }
}

package app.atelier.core.brushes

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Speichert die Pinselbibliothek als JSON-Datei (Format `atelier-brush-library`, [BrushLibrary.FORMAT_VERSION]).
 * Werte, die dem Standard entsprechen, werden weggelassen; unbekannte Felder beim Lesen übergangen.
 *
 * Beim Laden gilt: fehlt die Datei, gibt es die Startbibliothek. Ist sie unlesbar oder aus einer neueren Version,
 * bleibt sie als `<name>.unlesbar` liegen und es gibt ebenfalls die Startbibliothek – nichts wird stillschweigend
 * überschrieben.
 */
class BrushLibraryStore(private val file: File) {

    fun load(): BrushLibrary {
        if (!file.exists()) return StarterBrushes.library()
        return try {
            val library = decode(file.readText())
            if (library.format != BrushLibrary.FORMAT || library.version > BrushLibrary.FORMAT_VERSION ||
                library.brushes.isEmpty()
            ) {
                throw SerializationException("Format ${library.format} ${library.version} oder leer")
            }
            library.repaired()
        } catch (e: SerializationException) {
            setAside()
            StarterBrushes.library()
        } catch (e: IllegalArgumentException) {
            setAside()
            StarterBrushes.library()
        } catch (e: IOException) {
            StarterBrushes.library()
        }
    }

    /** Schreibt erst in eine Nachbardatei und ersetzt dann: ein Abbruch hinterlässt nie eine halbe Datei. */
    fun save(library: BrushLibrary) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".neu")
        temp.writeText(encode(library))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("Pinselbibliothek konnte nicht gespeichert werden: $file")
        }
    }

    private fun setAside() {
        val aside = File(file.parentFile, file.name + ".unlesbar")
        aside.delete()
        file.renameTo(aside)
    }

    companion object {
        private val json = Json {
            encodeDefaults = false
            ignoreUnknownKeys = true
            prettyPrint = true
        }

        fun encode(library: BrushLibrary): String = json.encodeToString(BrushLibrary.serializer(), library)

        /** @throws SerializationException oder IllegalArgumentException bei unlesbarem Inhalt. */
        fun decode(text: String): BrushLibrary = json.decodeFromString(BrushLibrary.serializer(), text)
    }
}

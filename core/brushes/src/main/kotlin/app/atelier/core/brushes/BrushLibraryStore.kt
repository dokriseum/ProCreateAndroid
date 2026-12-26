package app.atelier.core.brushes

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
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
            StarterBrushes.upgrade(library.repaired()).repaired()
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

        /**
         * Liest auch Dateien älterer Versionen (siehe [migrate]).
         * @throws SerializationException oder IllegalArgumentException bei unlesbarem Inhalt.
         */
        fun decode(text: String): BrushLibrary {
            // Der Umweg über den Baum kostet bei Tausenden Pinseln Sekunden und ist nur für Version 1 nötig.
            val library = json.decodeFromString(BrushLibrary.serializer(), text)
            if (library.version >= 2) return library
            return json.decodeFromJsonElement(BrushLibrary.serializer(), migrate(json.parseToJsonElement(text)))
        }

        /**
         * Version 1 (M1-BR-06) beschrieb die Größenspanne als `style.minDiameterRatio`; ab Version 2 ist sie die
         * Druckkopplung der Größe (`style.dynamics.size.pressure` = 1 − minDiameterRatio).
         */
        private fun migrate(tree: JsonElement): JsonElement {
            val root = tree as? JsonObject ?: return tree
            val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: return tree
            if (version >= 2) return tree
            val brushes = root["brushes"] as? JsonObject ?: return tree
            val migrated = JsonObject(
                brushes.mapValues { (_, brush) ->
                    val b = brush as? JsonObject ?: return@mapValues brush
                    val style = b["style"] as? JsonObject ?: JsonObject(emptyMap())
                    val ratio = (style["minDiameterRatio"] as? JsonPrimitive)?.floatOrNull ?: LEGACY_MIN_RATIO
                    val dynamics = JsonObject(
                        mapOf("size" to JsonObject(mapOf("pressure" to JsonPrimitive(1f - ratio.coerceIn(0f, 1f))))),
                    )
                    JsonObject(b + ("style" to JsonObject(style - "minDiameterRatio" + ("dynamics" to dynamics))))
                },
            )
            return JsonObject(root + ("brushes" to migrated) + ("version" to JsonPrimitive(BrushLibrary.FORMAT_VERSION)))
        }

        /** Standard der Version 1, wenn das Feld fehlte. */
        private const val LEGACY_MIN_RATIO = 0.15f
    }
}

package app.atelier.core.io.settings

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Speichert die Gestensteuerung als JSON-Datei (Format [GestureSettings.FORMAT]). Fehlt die Datei, gelten die
 * Standardbelegungen; ist sie unlesbar oder aus einer neueren Version, bleibt sie als `<name>.unlesbar` liegen.
 */
class GestureStore(private val file: File) {

    fun load(): GestureSettings {
        if (!file.exists()) return GestureSettings()
        return try {
            val settings = decode(file.readText())
            if (settings.format != GestureSettings.FORMAT || settings.version > GestureSettings.FORMAT_VERSION) {
                throw SerializationException("Format ${settings.format} ${settings.version}")
            }
            settings
        } catch (e: SerializationException) {
            setAside()
            GestureSettings()
        } catch (e: IllegalArgumentException) {
            setAside()
            GestureSettings()
        } catch (e: IOException) {
            GestureSettings()
        }
    }

    /** Schreibt erst in eine Nachbardatei und ersetzt dann: ein Abbruch hinterlässt nie eine halbe Datei. */
    fun save(settings: GestureSettings) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".neu")
        temp.writeText(encode(settings))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("Gestensteuerung konnte nicht gespeichert werden: $file")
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
            coerceInputValues = true
        }

        fun encode(settings: GestureSettings): String = json.encodeToString(GestureSettings.serializer(), settings)

        fun decode(text: String): GestureSettings = json.decodeFromString(GestureSettings.serializer(), text)
    }
}

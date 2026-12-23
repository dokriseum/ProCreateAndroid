package app.atelier.core.io

import java.io.File
import java.io.IOException

/**
 * Lokales Protokoll als Textdatei (Spec 13 §1.2), höchstens [maxLines] Zeilen; älteste fallen weg. Fehler beim
 * Schreiben bleiben ohne Folgen: das Protokoll darf die App nie stören, auch nicht bei vollem Gerät.
 */
class EventLog(private val file: File, private val maxLines: Int = 400) {
    private var lines = -1

    @Synchronized
    fun add(line: String) {
        try {
            if (lines < 0) lines = readLines().size
            file.parentFile?.mkdirs()
            file.appendText(line.replace('\n', ' ') + "\n")
            lines++
            // Erst mit etwas Überhang kürzen, sonst wird bei jeder Zeile die ganze Datei neu geschrieben.
            if (lines > maxLines + maxLines / 4) {
                val kept = readLines().takeLast(maxLines)
                CanvasStore.writeAtomically(file, kept.joinToString("\n", postfix = "\n").toByteArray())
                lines = kept.size
            }
        } catch (e: IOException) {
            lines = -1
        }
    }

    @Synchronized
    fun read(): String = readLines().takeLast(maxLines).joinToString("\n")

    @Synchronized
    fun clear() {
        file.delete()
        lines = 0
    }

    private fun readLines(): List<String> = try {
        if (file.isFile) file.readLines() else emptyList()
    } catch (e: IOException) {
        emptyList()
    }

    companion object {
        /** Absturz ohne Meldungstexte: die können Dateinamen oder Titel enthalten. */
        fun describe(error: Throwable, frames: Int = 12): String =
            generateSequence(error) { it.cause }.take(4).joinToString(" | Ursache: ") { e ->
                e.javaClass.name + e.stackTrace.take(frames).joinToString("") { " < ${it.className}.${it.methodName}:${it.lineNumber}" }
            }
    }
}

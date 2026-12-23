package app.atelier.diagnostics

import android.content.Context
import android.os.Build
import app.atelier.BuildConfigInfo
import app.atelier.core.document.HistoryLabel
import app.atelier.core.io.EventLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Fasst gleiche Schritte hintereinander zusammen: „Stroke ×12" statt zwölf Zeilen. Nicht thread-sicher. */
class StepCounter(private val write: (String) -> Unit) {
    private var current: String? = null
    private var count = 0

    fun add(label: HistoryLabel, undone: Boolean?) {
        val text = when (undone) {
            null -> "Schritt ${label.name}"
            true -> "Rückgängig ${label.name}"
            false -> "Wiederholt ${label.name}"
        }
        if (text != current) flush()
        current = text
        count++
    }

    fun flush() {
        current?.let { write(if (count > 1) "$it ×$count" else it) }
        current = null
        count = 0
    }
}

/**
 * Lokales Protokoll (Spec 13 §1.2): App-Version, Gerät, GPU, Leinwandgröße, Pinselname, langsame Bilder, letzte Aktionen
 * und Abstürze. Keine Bilder, keine Titel, keine Dateinamen. Es liegt nur im App-Speicher; geteilt wird es allein über
 * Aktionen › Hilfe. Aufrufe auf dem Main-Thread, geschrieben wird im Hintergrund.
 */
object ActivityLog {
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "Protokoll").apply { priority = Thread.MIN_PRIORITY } }
    private var log: EventLog? = null
    private val steps = StepCounter(::write)

    /** Beim Start der App: Kopfzeile schreiben und Abstürze festhalten; danach übernimmt die bisherige Behandlung. */
    fun start(context: Context) {
        if (log != null) return
        val target = EventLog(File(context.filesDir, FILE))
        log = target
        write("Start: Atelier ${BuildConfigInfo.versionName(context)}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            target.add("${time()} Absturz: ${EventLog.describe(error)}")
            previous?.uncaughtException(thread, error)
        }
    }

    fun add(text: String) {
        steps.flush()
        write(text)
    }

    fun step(label: HistoryLabel, undone: Boolean?) = steps.add(label, undone)

    /** Angefangene Zählung festhalten (App geht in den Hintergrund). */
    fun flush() = steps.flush()

    /** Inhalt lesen; im Hintergrund aufrufen. */
    fun read(): String = writer.submit<String> { log?.read().orEmpty() }.get()

    fun clear() {
        writer.execute { log?.clear() }
    }

    private fun write(text: String) {
        val target = log ?: return
        val line = "${time()} $text"
        writer.execute { target.add(line) }
    }

    private fun time() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())

    private const val FILE = "protokoll/protokoll.txt"
}

package app.atelier.core.io.settings

import app.atelier.core.document.FillBoundary
import app.atelier.core.document.FillOptions
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** Versatz zwischen Spitze und Strich in Millimetern (Spec 13 §2.1): rechts und unten positiv. */
@Serializable
data class StylusOffset(val x: Float = 0f, val y: Float = 0f) {
    fun limited() = StylusOffset(limit(x), limit(y))

    private fun limit(v: Float) = if (v.isFinite()) v.coerceIn(-MAX_MM, MAX_MM) else 0f

    companion object {
        const val MAX_MM = 3f
    }
}

/**
 * Einstellungen aus Aktionen › Einstellungen (Spec 02 §4) samt Druck und Glättung (§4.2). Gilt für die ganze App,
 * nicht pro Leinwand. Prozentwerte liegen in 0..1.
 */
@Serializable
data class InterfaceSettings(
    val format: String = FORMAT,
    val version: Int = FORMAT_VERSION,
    /** Helle statt dunkler Oberfläche. */
    val lightInterface: Boolean = false,
    /** Seitenleiste rechts statt links („Rechtshändige Oberfläche", für Linkshänder:innen). */
    val rightHandedInterface: Boolean = false,
    /** Umriss des Pinsels unter Stift bzw. Finger. */
    val brushCursor: Boolean = true,
    /** Pinselgröße bezieht sich auf den Bildschirm: beim Hineinzoomen malt derselbe Wert feiner. */
    val dynamicBrushScaling: Boolean = false,
    /** Lasso-Füllung (Spec 13 §3.1): jeder Pinsel füllt die umfahrene Fläche … */
    val lassoFill: Boolean = false,
    /** … und zeigt bis zum Absetzen nur eine Linie statt der wachsenden Fläche. */
    val lassoOutline: Boolean = false,
    /** Verzögerung, bis Halten von Rückgängig/Wiederholen bzw. Zwei-Finger-Halten schnell wiederholt. */
    val rapidUndoDelayMs: Int = DEFAULT_RAPID_UNDO_MS,
    /** Deckkraft der Streifen über dem nicht Ausgewählten. */
    val selectionMaskVisibility: Float = 1f,
    /** Druck und Glättung (§4.2). */
    val stabilization: Float = 0f,
    val motionFilter: Float = 0f,
    val motionExpression: Float = 0f,
    /** Griffe der Druckkurve als x0, y0, x1, y1, …; Standard ist die Diagonale. */
    val pressureCurve: List<Float> = IDENTITY_CURVE,
    val tipBinding: Boolean = true,
    /** Druck für Finger aus der Geschwindigkeit (Spec 13 §2.1) und wie weit er bei schnellen Strichen sinkt. */
    val fingerPressure: Boolean = false,
    val fingerPressureInfluence: Float = DEFAULT_FINGER_INFLUENCE,
    /** Versatz je Stift (Kennung des Eingabegeräts). */
    val stylusOffsets: Map<String, StylusOffset> = emptyMap(),
    /** Der Hinweis auf den Drei-Finger-Screenshot des Systems war schon zu sehen. */
    val screenshotHintShown: Boolean = false,
    /** Kalibrierungsassistent abgeschlossen oder übersprungen. */
    val calibrated: Boolean = false,
    /** Zuletzt benutzte Schwellwerte von ColorDrop und SwatchDrop und die Flut beim Umfärben (Spec 05 §3, R03 §1.6/1.9). */
    val colorDropThreshold: Float = DEFAULT_FILL_THRESHOLD,
    val swatchDropThreshold: Float = DEFAULT_FILL_THRESHOLD,
    val recolorFlood: Float = DEFAULT_FILL_THRESHOLD,
    /** Füllen (Spec 13 §4.1): was begrenzt, Lückenschluss in Leinwandpixeln, mit Symmetrie auch gespiegelt. */
    val fillBoundary: FillBoundary = FillBoundary.Reference,
    val fillGapPx: Int = 0,
    val fillMirror: Boolean = false,
    /** Barrierefreiheit (R01 §3): Einzelfinger-Begleiter einblenden. */
    val singleTouchCompanion: Boolean = false,
    /** Lage des Begleiters (Oberflächenpixel, links oben); null = Standardlage. */
    val companionX: Float? = null,
    val companionY: Float? = null,
    /** Tipp-Assistenz: solange ein Finger liegt, zählen weitere Berührungen nicht. */
    val tapAssist: Boolean = false,
    /** Farbbeschreibung: Banner mit dem Farbnamen, wenn Pipette oder Palette die Farbe wechseln. */
    val colorDescription: Boolean = false,
    /** Feedback-Töne bei ausgeführter bzw. nicht möglicher Aktion. */
    val feedbackTones: Boolean = false,
    /** Erweiterte Einstellungen (R01 §8.3): Ansicht (Zoom, Drehung, Lage) pro Leinwand merken. */
    val rememberCanvasView: Boolean = false,
    /** Leinwand zwischen den Leisten einpassen statt darunter. */
    val fitWithinInterface: Boolean = false,
    /** Vereinfachtes Rückgängig: Schritte eines Modus (Auswahl, Verflüssigen …) als ein Block. */
    val simplifiedUndo: Boolean = true,
    /** Geschwindigkeit in Leinwandpixeln pro Sekunde, die als 100 % gilt (Geschwindigkeitsdynamik). */
    val speedDistancePx: Int = DEFAULT_SPEED_DISTANCE,
    /** Zeitraffer für alle Leinwände aus. */
    val timelapseDisabled: Boolean = false,
    /** Projekt-Leinwand (Spec 08 §9): an einem externen Display nur das Kunstwerk zeigen. */
    val projectCanvas: Boolean = true,
    /** Malfläche frei halten (Spec 13 §8.1): Leisten über der Leinwand treten während des Strichs zurück … */
    val autoHideBars: Boolean = true,
    /** … und kommen so lange nach dem Absetzen wieder. */
    val autoHidePauseMs: Int = DEFAULT_HIDE_PAUSE_MS,
    /** Malen neben einem offenen Panel schließt es nicht. */
    val keepPanelsOpen: Boolean = false,
    /** Auch die Leinwand hält Abstand zu Kameraausschnitt und Systemleisten (Bedienelemente tun es immer). */
    val keepEdgesFree: Boolean = true,
    /** Farbe um die Leinwand herum (0xAARRGGBB); null = Standard. */
    val workspaceColor: Int? = null,
    /** Größe der Oberfläche; 1 = wie vom System vorgegeben. */
    val interfaceScale: Float = 1f,
    /** Ansicht (Spec 13 §2.2), nur für den Bildschirm: Kontrast der Werteansicht … */
    val valueContrast: Float = 1f,
    /** … wie weit beim Durchpausen die übrigen Ebenen zurücktreten … */
    val traceStrength: Float = DEFAULT_TRACE,
    /** … und ob auch über 400 % geglättet wird, statt die Pixel zu zeigen. */
    val smoothZoom: Boolean = false,
    /** Zwei Finger zoomen und verschieben, drehen die Leinwand aber nicht. */
    val lockRotation: Boolean = false,
    /** Schnelles Zusammenziehen passt die Leinwand ein. */
    val flickToFit: Boolean = true,
    /** Kurzer Hinweis, welcher Schritt zurückgenommen oder wiederholt wurde. */
    val undoHints: Boolean = true,
) {
    val fillOptions: FillOptions get() = FillOptions(fillBoundary, fillGapPx, fillMirror)

    fun withRapidUndoDelay(ms: Int): InterfaceSettings = copy(rapidUndoDelayMs = ms.coerceIn(MIN_RAPID_UNDO_MS, MAX_RAPID_UNDO_MS))

    /** „Alles zurücksetzen" in Druck & Glättung. */
    fun pressureReset(): InterfaceSettings = copy(
        stabilization = 0f,
        motionFilter = 0f,
        motionExpression = 0f,
        pressureCurve = IDENTITY_CURVE,
        tipBinding = true,
        fingerPressure = false,
        fingerPressureInfluence = DEFAULT_FINGER_INFLUENCE,
        stylusOffsets = emptyMap(),
    )

    fun withStylusOffset(stylus: String, offset: StylusOffset): InterfaceSettings =
        copy(stylusOffsets = if (offset == StylusOffset()) stylusOffsets - stylus else stylusOffsets + (stylus to offset.limited()))

    /** Werte außerhalb ihrer Bereiche (Handarbeit an der Datei) werden begrenzt. */
    fun sanitized(): InterfaceSettings = copy(
        rapidUndoDelayMs = rapidUndoDelayMs.coerceIn(MIN_RAPID_UNDO_MS, MAX_RAPID_UNDO_MS),
        selectionMaskVisibility = selectionMaskVisibility.unit(),
        stabilization = stabilization.unit(),
        motionFilter = motionFilter.unit(),
        motionExpression = motionExpression.unit(),
        fingerPressureInfluence = fingerPressureInfluence.unit(),
        stylusOffsets = stylusOffsets.mapValues { it.value.limited() },
        colorDropThreshold = colorDropThreshold.unit(),
        swatchDropThreshold = swatchDropThreshold.unit(),
        recolorFlood = recolorFlood.unit(),
        fillGapPx = fillGapPx.coerceIn(0, FillOptions.MAX_GAP_PX),
        speedDistancePx = speedDistancePx.coerceIn(MIN_SPEED_DISTANCE, MAX_SPEED_DISTANCE),
        autoHidePauseMs = autoHidePauseMs.coerceIn(MIN_HIDE_PAUSE_MS, MAX_HIDE_PAUSE_MS),
        interfaceScale = if (interfaceScale.isFinite()) interfaceScale.coerceIn(MIN_SCALE, MAX_SCALE) else 1f,
        valueContrast = if (valueContrast.isFinite()) valueContrast.coerceIn(MIN_CONTRAST, MAX_CONTRAST) else 1f,
        traceStrength = if (traceStrength.isFinite()) traceStrength.coerceIn(MIN_TRACE, 1f) else DEFAULT_TRACE,
        companionX = companionX?.takeIf { it.isFinite() },
        companionY = companionY?.takeIf { it.isFinite() },
    )

    companion object {
        const val FORMAT = "atelier.settings"
        const val FORMAT_VERSION = 1
        const val DEFAULT_RAPID_UNDO_MS = 650
        const val DEFAULT_FINGER_INFLUENCE = 0.7f
        const val DEFAULT_FILL_THRESHOLD = 0.25f
        const val MIN_RAPID_UNDO_MS = 150
        const val MAX_RAPID_UNDO_MS = 1500
        const val DEFAULT_HIDE_PAUSE_MS = 700
        const val MIN_HIDE_PAUSE_MS = 200
        const val MAX_HIDE_PAUSE_MS = 3000
        const val MIN_SCALE = 0.8f
        const val MAX_SCALE = 1.3f
        const val MIN_CONTRAST = 0.5f
        const val MAX_CONTRAST = 2f
        const val DEFAULT_TRACE = 0.7f
        const val MIN_TRACE = 0.1f
        const val DEFAULT_SPEED_DISTANCE = 2500
        const val MIN_SPEED_DISTANCE = 250
        const val MAX_SPEED_DISTANCE = 10000
        val IDENTITY_CURVE = listOf(0f, 0f, 1f, 1f)

        private fun Float.unit(): Float = if (isNaN()) 0f else coerceIn(0f, 1f)
    }
}

/**
 * Speichert [InterfaceSettings] als JSON-Datei. Fehlt die Datei, gelten die Standards; ist sie unlesbar oder aus
 * einer neueren Version, bleibt sie als `<name>.unlesbar` liegen.
 */
class InterfaceStore(private val file: File) {

    fun load(): InterfaceSettings {
        if (!file.exists()) return InterfaceSettings()
        return try {
            val settings = decode(file.readText())
            if (settings.format != InterfaceSettings.FORMAT || settings.version > InterfaceSettings.FORMAT_VERSION) {
                throw SerializationException("Format ${settings.format} ${settings.version}")
            }
            settings.sanitized()
        } catch (e: SerializationException) {
            setAside()
            InterfaceSettings()
        } catch (e: IllegalArgumentException) {
            setAside()
            InterfaceSettings()
        } catch (e: IOException) {
            InterfaceSettings()
        }
    }

    /** Schreibt erst in eine Nachbardatei und ersetzt dann: ein Abbruch hinterlässt nie eine halbe Datei. */
    fun save(settings: InterfaceSettings) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".neu")
        temp.writeText(encode(settings))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("Einstellungen konnten nicht gespeichert werden: $file")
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

        fun encode(settings: InterfaceSettings): String = json.encodeToString(InterfaceSettings.serializer(), settings)

        fun decode(text: String): InterfaceSettings = json.decodeFromString(InterfaceSettings.serializer(), text)
    }
}

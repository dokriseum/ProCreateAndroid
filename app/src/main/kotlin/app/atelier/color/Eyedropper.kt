package app.atelier.color

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.atelier.engine.ColorSample

/**
 * Ablauf der Pipette (Spec 05 §2, R03 §1.10) ohne Android-Abhängigkeit: Beginnen, Ziehen und Loslassen fragen die
 * Farbe unter dem Finger an ([request]); die Antworten kommen über [onSample]. Ein zweiter Finger schaltet zwischen
 * fertigem Bild und aktiver Ebene um; der Modus bleibt für die Sitzung erhalten.
 */
class Eyedropper(private val request: (x: Float, y: Float, activeLayerOnly: Boolean) -> Long) {
    /** Läuft gerade eine Pipetten-Geste? */
    var active by mutableStateOf(false)
        private set
    var x by mutableStateOf(0f)
        private set
    var y by mutableStateOf(0f)
        private set

    /** Nur die aktive Ebene statt des fertigen Bilds; Startwert aus der Gestensteuerung. */
    var activeLayerOnly by mutableStateOf(false)

    /** Zuletzt gelieferte Farbe unter dem Finger (deckend); null, solange keine da ist oder die Stelle leer war. */
    var sampled by mutableStateOf<Int?>(null)
        private set

    private var lastRequest = 0L

    fun start(x: Float, y: Float) {
        active = true
        sampled = null
        move(x, y)
    }

    fun move(x: Float, y: Float) {
        if (!active) return
        this.x = x
        this.y = y
        lastRequest = request(x, y, activeLayerOnly)
    }

    /** Zweiter Finger: Quelle umschalten und an derselben Stelle neu anfragen. */
    fun toggleSource() {
        activeLayerOnly = !activeLayerOnly
        if (active) {
            sampled = null
            lastRequest = request(x, y, activeLayerOnly)
        }
    }

    fun onSample(sample: ColorSample) {
        if (!active) return
        if (sample.serial != 0L && sample.serial < lastRequest) return  // überholt; die neuere kommt noch
        // Leere oder Stellen außerhalb ändern nichts: die Lupe zeigt weiter die bisherige Farbe.
        sampled = if (sample.usable) sample.argb else null
    }

    /** Loslassen: die zuletzt gelieferte Farbe, wenn es eine gibt. */
    fun finish(): Int? {
        val result = if (active) sampled else null
        active = false
        sampled = null
        return result
    }

    fun cancel() {
        active = false
        sampled = null
    }
}

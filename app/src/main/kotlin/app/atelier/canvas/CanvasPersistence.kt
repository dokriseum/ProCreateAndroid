package app.atelier.canvas

import app.atelier.color.ColorState
import app.atelier.color.Hsb
import app.atelier.core.document.Document
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.LayerId
import app.atelier.core.document.TileBlob
import app.atelier.core.io.CanvasColors
import app.atelier.core.io.CanvasStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Was der Kern zum Speichern liefert: geänderte Tiles und, wenn möglich, ein kodiertes Vorschaubild. */
class SaveData(val tiles: List<TileBlob>, val thumbnail: ByteArray? = null)

/** Was zu einem Zeitpunkt gespeichert wird (auf dem Main-Thread erfasst). */
data class CanvasSnapshot(
    val document: Document,
    val name: String,
    val colors: ColorState,
    val guide: DrawingGuide? = null,
)

/**
 * Speichern der geöffneten Leinwand (Spec 09 §1): merkt sich Änderungen ([markChanged]) und schreibt bei [save] die
 * geänderten Tiles samt Manifest – im Hintergrund, nacheinander, ohne den Main-Thread zu blockieren (Spec 10:
 * 0 ms UI-Blockade). Scheitert ein Speichern, wird beim nächsten Mal alles neu übergeben, damit nichts verloren geht.
 *
 * [markChanged] und [save] auf dem Main-Thread aufrufen.
 */
class CanvasPersistence(
    private val store: CanvasStore,
    /** Geänderte Tiles und alle Tiles der übergebenen Ebenen samt Vorschaubild; blockiert, null bei Fehler. */
    private val exportTiles: (List<LayerId>) -> SaveData?,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val created: Long = clock(),
) {
    private val mutex = Mutex()
    private var version = 0L
    private var savedVersion = 0L
    private var exportEverything = false

    /** Gibt es Änderungen seit dem letzten erfolgreichen Speichern? */
    val dirty: Boolean get() = version != savedVersion

    fun markChanged() {
        version++
    }

    /**
     * Speichert [snapshot] (auf dem Main-Thread erfasst); true bei Erfolg. Läuft schon ein Speichern, wird danach
     * gespeichert. [force] speichert auch ohne vorgemerkte Änderung (z. B. eine neue Leinwand).
     */
    suspend fun save(snapshot: CanvasSnapshot, force: Boolean = false): Boolean {
        if (!dirty && !force) return true
        val captured = version
        val ok = withContext(io) {
            mutex.withLock {
                val document = snapshot.document
                val full = if (exportEverything) document.pixelLayerIds else store.layersWithoutTiles(document)
                val data = exportTiles(full) ?: return@withLock false
                try {
                    store.save(
                        document, snapshot.name, snapshot.colors.toCanvasColors(), data.tiles,
                        now = clock(), created = created, thumbnail = data.thumbnail, guide = snapshot.guide,
                    )
                    exportEverything = false
                    true
                } catch (e: IOException) {
                    exportEverything = true  // die Tiles gelten im Kern schon als gespeichert
                    false
                }
            }
        }
        if (ok && captured > savedVersion) savedVersion = captured
        return ok
    }
}

/** Farben der Leinwand für die Datei. */
fun ColorState.toCanvasColors() = CanvasColors(
    primary = listOf(primary.h, primary.s, primary.b),
    secondary = listOf(secondary.h, secondary.s, secondary.b),
    history = history,
)

/** Farben aus der Datei; ungültige Werte ergeben die Standardfarben. */
fun CanvasColors.toColorState(): ColorState {
    fun hsb(v: List<Float>, fallback: Hsb) = runCatching { Hsb(v[0].coerceIn(0f, 359.99f), v[1].coerceIn(0f, 1f), v[2].coerceIn(0f, 1f)) }
        .getOrDefault(fallback)
    val defaults = ColorState()
    return ColorState(
        primary = hsb(primary, defaults.primary),
        secondary = hsb(secondary, defaults.secondary),
        history = history.take(ColorState.HISTORY_SIZE),
    )
}

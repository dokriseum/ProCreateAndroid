package app.atelier.core.io.palette

import kotlinx.serialization.Serializable
import java.util.UUID

/** Farbfeld einer Palette: deckende Farbe (ARGB) und optional ein Name (z. B. aus importierten Dateien). */
@Serializable
data class PaletteColor(val argb: Int, val name: String? = null) {
    init {
        require(argb ushr 24 == 0xFF) { "Palettenfarben sind deckend" }
    }

    companion object {
        fun of(argb: Int, name: String? = null) = PaletteColor(argb or (0xFF shl 24), name?.takeIf { it.isNotBlank() })
    }
}

/**
 * Palette (Spec 05 §1.5): Felder in fester Reihenfolge, leere Felder sind null. Angezeigt werden immer mindestens
 * [MIN_SLOTS] Felder in ganzen Zeilen zu [ROW]; ist alles belegt, kommt eine neue Zeile dazu.
 */
@Serializable
data class Palette(val id: String, val name: String, val colors: List<PaletteColor?> = emptyList()) {

    /** Felder für die Anzeige: belegte und leere, aufgefüllt auf ganze Zeilen und mindestens [MIN_SLOTS]. */
    val slots: List<PaletteColor?>
        get() {
            val used = colors.indexOfLast { it != null } + 1
            val wanted = maxOf(MIN_SLOTS, ((used + 1 + ROW - 1) / ROW) * ROW)
            return colors.take(wanted) + List(maxOf(0, wanted - colors.size)) { null }
        }

    val filled: List<PaletteColor> get() = colors.filterNotNull()

    /** Feld [index] belegen bzw. leeren (null); hinten überzählige leere Felder fallen weg. */
    fun withSlot(index: Int, color: PaletteColor?): Palette {
        require(index >= 0) { "Index $index" }
        val list = colors.toMutableList()
        while (list.size <= index) list += null
        list[index] = color
        while (list.isNotEmpty() && list.last() == null) list.removeAt(list.lastIndex)
        return copy(colors = list)
    }

    /** Erstes leeres Feld (für „aktuelle Farbe speichern"). */
    val firstEmpty: Int get() = slots.indexOfFirst { it == null }.let { if (it < 0) slots.size else it }

    companion object {
        const val ROW = 10
        const val MIN_SLOTS = 30

        fun create(name: String, colors: List<PaletteColor> = emptyList()) =
            Palette(UUID.randomUUID().toString(), name.ifBlank { "Palette" }, colors)
    }
}

/**
 * Alle Paletten der App (nicht pro Leinwand) und die Standardpalette, die in jedem Farbtab unten erscheint.
 * Unveränderlich; neue Paletten kommen oben dazu.
 */
@Serializable
data class PaletteLibrary(
    val palettes: List<Palette> = emptyList(),
    val defaultId: String? = null,
    val format: String = FORMAT,
    val version: Int = FORMAT_VERSION,
) {
    val default: Palette? get() = palettes.firstOrNull { it.id == defaultId } ?: palettes.firstOrNull()

    fun palette(id: String) = palettes.firstOrNull { it.id == id }

    /** Neue Palette oben; die erste wird Standard. */
    fun add(palette: Palette) = copy(palettes = listOf(palette) + palettes, defaultId = defaultId ?: palette.id)

    fun update(palette: Palette) = copy(palettes = palettes.map { if (it.id == palette.id) palette else it })

    fun remove(id: String): PaletteLibrary {
        val rest = palettes.filter { it.id != id }
        return copy(palettes = rest, defaultId = if (defaultId == id) rest.firstOrNull()?.id else defaultId)
    }

    /** Kopie direkt unter dem Original, mit neuem Namen. */
    fun duplicate(id: String, name: String): PaletteLibrary {
        val index = palettes.indexOfFirst { it.id == id }
        if (index < 0) return this
        val copy = Palette.create(name, emptyList()).copy(colors = palettes[index].colors)
        return copy(palettes = palettes.take(index + 1) + copy + palettes.drop(index + 1))
    }

    fun setDefault(id: String) = if (palette(id) == null) this else copy(defaultId = id)

    companion object {
        const val FORMAT = "atelier-palettes"
        const val FORMAT_VERSION = 1
    }
}

package app.atelier.core.io.gallery

import app.atelier.core.io.CanvasInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/** Sortierung der Galerie (Spec 01 §1); [Manual] folgt der gespeicherten Reihenfolge. */
enum class GallerySort { Manual, Name, Modified, Created }

/** Stack (Spec 01 §4): benannter Ordner mit Leinwänden, ohne Verschachtelung. */
@Serializable
data class GalleryStack(val id: String, val name: String = "", val items: List<String> = emptyList())

/**
 * Anordnung der Galerie (Spec 01 §1, §4): Reihenfolge der obersten Ebene (Leinwand-Ids und Stack-Ids), die Stacks
 * mit ihrer eigenen Reihenfolge und die Sortierung. Leinwände, die hier noch fehlen (neu angelegt oder importiert),
 * stehen vorne; Ids, die es nicht mehr gibt, fallen beim Anordnen weg.
 */
@Serializable
data class GalleryLayout(
    val sort: GallerySort = GallerySort.Manual,
    val order: List<String> = emptyList(),
    val stacks: List<GalleryStack> = emptyList(),
) {
    fun stack(id: String): GalleryStack? = stacks.firstOrNull { it.id == id }

    fun isStack(key: String): Boolean = stacks.any { it.id == key }

    /** Stack, in dem die Leinwand [canvasId] liegt. */
    fun stackOf(canvasId: String): GalleryStack? = stacks.firstOrNull { canvasId in it.items }

    /** Leinwand-Ids hinter [keys]: Stacks stehen für ihren Inhalt. */
    fun canvasIds(keys: Collection<String>): List<String> =
        keys.flatMap { key -> stack(key)?.items ?: listOf(key) }.distinct()

    // ------------------------------------------------------------------ Anordnen

    /**
     * Die Kacheln der obersten Ebene bzw. eines Stacks in Anzeigereihenfolge. Leere Stacks entfallen, nur noch
     * vorhandene Leinwände zählen.
     */
    fun arrange(canvases: List<CanvasInfo>): List<GalleryItem> {
        val byId = canvases.associateBy { it.id.value }
        val stacked = HashSet<String>()
        val stackItems = stacks.mapNotNull { s ->
            val members = s.items.filter { it in byId && stacked.add(it) }.map { byId.getValue(it) }
            if (members.isEmpty()) null else GalleryItem.Stack(s.id, s.name, sorted(members, s.items))
        }.associateBy { it.key }
        val known = order.toSet()
        val fresh = canvases.filter { it.id.value !in known && it.id.value !in stacked }.sortedByDescending { it.modified }
        val ordered = fresh.map { GalleryItem.Canvas(it) } + order.mapNotNull { key ->
            stackItems[key] ?: byId[key]?.takeIf { key !in stacked }?.let { GalleryItem.Canvas(it) }
        }
        // Stacks, die in der Reihenfolge fehlen (alte Datei), hinten anfügen.
        val placed = ordered.map { it.key }.toSet()
        val all = (ordered + stackItems.values.filter { it.key !in placed }).distinctBy { it.key }
        return when (sort) {
            GallerySort.Manual -> all
            GallerySort.Name -> all.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.sortName })
            GallerySort.Modified -> all.sortedByDescending { it.modified }
            GallerySort.Created -> all.sortedByDescending { it.created }
        }
    }

    private fun sorted(members: List<CanvasInfo>, manual: List<String>): List<CanvasInfo> = when (sort) {
        GallerySort.Manual -> members.sortedBy { manual.indexOf(it.id.value) }
        GallerySort.Name -> members.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        GallerySort.Modified -> members.sortedByDescending { it.modified }
        GallerySort.Created -> members.sortedByDescending { it.created }
    }

    /** Die angezeigte Reihenfolge fest übernehmen (vor dem Umsortieren, damit neue Leinwände ihren Platz behalten). */
    fun settled(canvases: List<CanvasInfo>): GalleryLayout {
        val items = arrange(canvases)
        return copy(
            order = items.map { it.key },
            stacks = items.filterIsInstance<GalleryItem.Stack>().map { s ->
                GalleryStack(s.key, s.name, s.canvases.map { it.id.value })
            },
        )
    }

    // ------------------------------------------------------------------ Ändern

    /**
     * Umsortieren (Spec 01 §3): [key] an die Stelle von [beforeKey] setzen; liegt beides in einem Stack, innerhalb
     * des Stacks. Die Sortierung wird manuell.
     */
    fun move(canvases: List<CanvasInfo>, key: String, beforeKey: String): GalleryLayout {
        if (key == beforeKey) return this
        val base = settled(canvases).copy(sort = GallerySort.Manual)
        val stackA = base.stackOf(key)
        val stackB = base.stackOf(beforeKey)
        if (stackA != null && stackA == stackB) {
            val items = reorder(stackA.items, key, beforeKey)
            return base.copy(stacks = base.stacks.map { if (it.id == stackA.id) it.copy(items = items) else it })
        }
        if (key !in base.order || beforeKey !in base.order) return base
        return base.copy(order = reorder(base.order, key, beforeKey))
    }

    private fun reorder(list: List<String>, key: String, beforeKey: String): List<String> {
        val from = list.indexOf(key)
        val to = list.indexOf(beforeKey)
        if (from < 0 || to < 0) return list
        val out = list.toMutableList()
        out.removeAt(from)
        out.add(to, key)
        return out
    }

    /**
     * Stapeln (Spec 01 §3–4): [keys] kommen in den Stack [target] bzw. bilden mit der Leinwand [target] einen neuen
     * Stack an deren Platz. Ohne [target] entsteht der neue Stack an der Stelle der ersten Kachel. Stacks in [keys]
     * geben ihren Inhalt ab (keine Verschachtelung).
     */
    fun stack(
        canvases: List<CanvasInfo>,
        keys: List<String>,
        target: String?,
        newId: String = newStackId(),
        name: String = "",
    ): GalleryLayout {
        val base = settled(canvases)
        val join = target?.let { base.stack(it) ?: base.stackOf(it) }
        val moving = base.canvasIds(keys.filter { it != join?.id && it != target })
        val merged = keys.filter { base.isStack(it) && it != join?.id }.toSet()
        var order = base.order.filter { it !in moving && it !in merged }
        var stacks = base.stacks.filter { it.id !in merged }.map { it.copy(items = it.items - moving.toSet()) }
        if (join != null) {
            stacks = stacks.map { if (it.id == join.id) it.copy(items = it.items + moving) else it }
        } else {
            val anchor = target ?: keys.firstOrNull { it in base.order } ?: return base
            val members = (listOfNotNull(target) + moving).distinct()
            if (members.isEmpty()) return base
            val anchorIndex = base.order.indexOf(anchor)
            order = order.filter { it != target }
            val insertAt = order.count { base.order.indexOf(it) in 0 until anchorIndex }
            order = order.toMutableList().apply { add(insertAt, newId) }
            stacks = stacks.map { it.copy(items = it.items - members.toSet()) } + GalleryStack(newId, name, members)
        }
        val empty = stacks.filter { it.items.isEmpty() }.map { it.id }.toSet()
        return base.copy(order = order.filter { it !in empty }, stacks = stacks.filter { it.id !in empty })
    }

    /** Aus dem Stack nehmen (Spec 01 §4): die Leinwände stehen danach direkt hinter ihrem Stack. */
    fun unstack(canvases: List<CanvasInfo>, canvasIds: List<String>): GalleryLayout {
        val base = settled(canvases)
        var order = base.order
        for (s in base.stacks) {
            val out = s.items.filter { it in canvasIds }
            if (out.isEmpty()) continue
            val at = order.indexOf(s.id)
            order = order.toMutableList().apply { addAll(if (at < 0) size else at + 1, out) }
        }
        return base.copy(
            order = order.filter { key -> base.stacks.none { it.id == key && it.items.all { i -> i in canvasIds } } },
            stacks = base.stacks.map { it.copy(items = it.items - canvasIds.toSet()) }.filter { it.items.isNotEmpty() },
        )
    }

    fun renameStack(id: String, name: String): GalleryLayout =
        copy(stacks = stacks.map { if (it.id == id) it.copy(name = name) else it })

    /** Kopie ([copyId]) direkt hinter dem Original ([sourceId]), im selben Stack. */
    fun placeCopy(canvases: List<CanvasInfo>, sourceId: String, copyId: String): GalleryLayout {
        val base = settled(canvases.filter { it.id.value != copyId })
        val s = base.stackOf(sourceId)
        if (s != null) {
            val items = s.items.toMutableList().apply { add(indexOf(sourceId) + 1, copyId) }
            return base.copy(stacks = base.stacks.map { if (it.id == s.id) it.copy(items = items) else it })
        }
        val order = base.order.toMutableList().apply { add((indexOf(sourceId) + 1).coerceAtLeast(0), copyId) }
        return base.copy(order = order)
    }

    companion object {
        const val STACK_PREFIX = "stack-"

        fun newStackId(): String = STACK_PREFIX + UUID.randomUUID()
    }
}

/** Kachel der Galerie: eine Leinwand oder ein Stack. */
sealed interface GalleryItem {
    val key: String
    val sortName: String
    val modified: Long
    val created: Long

    data class Canvas(val info: CanvasInfo) : GalleryItem {
        override val key: String get() = info.id.value
        override val sortName: String get() = info.name
        override val modified: Long get() = info.modified
        override val created: Long get() = info.created
    }

    data class Stack(override val key: String, val name: String, val canvases: List<CanvasInfo>) : GalleryItem {
        override val sortName: String get() = name
        override val modified: Long get() = canvases.maxOf { it.modified }
        override val created: Long get() = canvases.maxOf { it.created }
    }
}

/** `galerie.json` mit der Anordnung; eine kaputte Datei gilt als leer. */
class GalleryLayoutStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): GalleryLayout = runCatching {
        if (file.isFile) json.decodeFromString(GalleryLayout.serializer(), file.readText()) else GalleryLayout()
    }.getOrDefault(GalleryLayout())

    fun save(layout: GalleryLayout) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.encodeToString(GalleryLayout.serializer(), layout))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("Galerie-Anordnung nicht gespeichert")
        }
    }
}

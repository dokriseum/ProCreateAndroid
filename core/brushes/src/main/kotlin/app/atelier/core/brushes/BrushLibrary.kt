package app.atelier.core.brushes

import app.atelier.engine.BrushTool
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.util.UUID

/** Neue Ids für Pinsel und Sets; austauschbar für Tests. */
fun interface IdSource {
    fun next(): String

    companion object {
        val Random = IdSource { UUID.randomUUID().toString() }
    }
}

/**
 * Pinselbibliothek (Spec 03 §1, R02 §2): Sets mit Pinseln, „Zuletzt verwendet", der gewählte Pinsel je Werkzeug und
 * die Slider-Werte je Pinsel und Werkzeug. Unveränderlich; jede Änderung liefert eine neue Bibliothek. Eine
 * Änderung, die nicht erlaubt ist (unbekannte Id, unzulässiger Name, letzter Pinsel), liefert dieselbe Instanz.
 *
 * Es bleibt immer mindestens ein Pinsel, und jedes Werkzeug hat einen gewählten Pinsel.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BrushLibrary(
    @EncodeDefault val format: String = FORMAT,
    @EncodeDefault val version: Int = FORMAT_VERSION,
    val sets: List<BrushSet>,
    val brushes: Map<String, Brush>,
    /** Zuletzt gewählt, neueste zuerst, ohne angeheftete. */
    val recent: List<String> = emptyList(),
    /** Angeheftet: stehen oben in „Zuletzt verwendet" und fallen nicht heraus. */
    val pinned: List<String> = emptyList(),
    val selected: Map<BrushTool, String> = emptyMap(),
    /** Slider-Werte; Schlüssel siehe [memoryKey]. */
    val memory: Map<String, ToolValues> = emptyMap(),
    /** Stand der Startpinsel, die schon angeboten wurden ([StarterBrushes.upgrade]); fehlt in alten Dateien = 1. */
    val starterLevel: Int = 1,
) {
    fun brush(id: String): Brush? = brushes[id]

    fun set(id: String): BrushSet? = sets.firstOrNull { it.id == id }

    /** Set, in dem der Pinsel liegt („Finden"). */
    fun findSet(brushId: String): BrushSet? = sets.firstOrNull { brushId in it.brushIds }

    /** Gewählter Pinsel des Werkzeugs; fällt auf den ersten Pinsel zurück. */
    fun selectedBrush(tool: BrushTool): Brush =
        selected[tool]?.let(brushes::get) ?: firstBrush()

    /** „Zuletzt verwendet": angeheftete oben, dann die neuesten, zusammen höchstens [MAX_RECENT]. */
    val recentEntries: List<String>
        get() = (pinned + recent.filter { it !in pinned }).take(maxOf(MAX_RECENT, pinned.size))

    fun isPinned(brushId: String) = brushId in pinned

    /** Slider-Werte des Pinsels für das Werkzeug; ohne gespeicherte die Startwerte des Pinsels. */
    fun values(brushId: String, tool: BrushTool): ToolValues {
        memory[memoryKey(brushId, tool)]?.let { return it }
        val brush = brushes[brushId] ?: return ToolValues()
        val opacity = when (tool) {
            BrushTool.Paint -> brush.opacity
            BrushTool.Smudge -> DEFAULT_SMUDGE_STRENGTH
            BrushTool.Erase -> 1f
        }
        return ToolValues(size = brush.size, opacity = opacity)
    }

    // --- Ändern ---

    /** Wählt den Pinsel für das Werkzeug und setzt ihn an den Anfang von „Zuletzt verwendet". */
    fun select(tool: BrushTool, brushId: String): BrushLibrary {
        if (brushId !in brushes) return this
        return copy(selected = selected + (tool to brushId), recent = touched(brushId))
    }

    fun remember(brushId: String, tool: BrushTool, values: ToolValues): BrushLibrary {
        if (brushId !in brushes) return this
        val key = memoryKey(brushId, tool)
        return if (memory[key] == values) this else copy(memory = memory + (key to values))
    }

    fun pin(brushId: String): BrushLibrary {
        if (brushId !in brushes || brushId in pinned) return this
        return copy(pinned = pinned + brushId, recent = recent - brushId)
    }

    fun unpin(brushId: String): BrushLibrary {
        if (brushId !in pinned) return this
        return copy(pinned = pinned - brushId, recent = listOf(brushId) + recent)
    }

    /** Nimmt den Pinsel nur aus „Zuletzt verwendet" heraus. */
    fun removeRecent(brushId: String): BrushLibrary {
        if (brushId !in recent && brushId !in pinned) return this
        return copy(recent = recent - brushId, pinned = pinned - brushId)
    }

    fun rename(brushId: String, name: String): BrushLibrary {
        val brush = brushes[brushId] ?: return this
        val clean = BrushNames.clean(name) ?: return this
        return copy(brushes = brushes + (brushId to brush.copy(name = clean)))
    }

    /**
     * Ersetzt den Pinsel gleicher Id (Pinselstudio). Unbekannte Id oder unzulässiger Name: unverändert. Unveränderte
     * Pinsel liefern dieselbe Instanz.
     */
    fun update(brush: Brush): BrushLibrary {
        val old = brushes[brush.id] ?: return this
        val clean = BrushNames.clean(brush.name) ?: return this
        val next = brush.copy(name = clean)
        return if (old == next) this else copy(brushes = brushes + (brush.id to next))
    }

    /** Neuer Pinsel mit Standardwerten am Ende des Sets (Spec 03 §1 „+"); Name mit Nummer, falls vergeben. */
    fun addBrush(setId: String, name: String, now: Long, ids: IdSource = IdSource.Random): Pair<BrushLibrary, String>? {
        val set = set(setId) ?: return null
        val clean = BrushNames.clean(name) ?: return null
        val taken = brushes.values.map { it.name }
        val unique = if (clean in taken) BrushNames.numbered(clean, taken) else clean
        val id = ids.next()
        val brush = Brush(id = id, name = unique, created = now)
        return copy(
            brushes = brushes + (id to brush),
            sets = sets.map { if (it.id == set.id) it.copy(brushIds = it.brushIds + id) else it },
        ) to id
    }

    /**
     * Kombiniert zwei Einzelpinsel desselben Sets zu einem Dual Brush (Spec 03 §3.14, R02 §5): neuer Pinsel mit dem
     * Namen des ersten direkt unter ihm, zweiter Teil = [secondaryId]. Liefert die neue Bibliothek und die neue Id;
     * null, wenn es nicht geht (verschiedene Sets, schon kombiniert, gleicher Pinsel).
     */
    fun combine(primaryId: String, secondaryId: String, ids: IdSource = IdSource.Random): Pair<BrushLibrary, String>? {
        if (!canCombine(primaryId, secondaryId)) return null
        val primary = brushes.getValue(primaryId)
        val secondary = brushes.getValue(secondaryId)
        val id = ids.next()
        val combined = primary.copy(id = id, dual = BrushPart(secondary.style, secondary.shape, secondary.grain), resetPoint = null)
        val set = findSet(primaryId)!!
        return copy(
            brushes = brushes + (id to combined),
            sets = sets.map { s ->
                if (s.id != set.id) s else s.copy(brushIds = s.brushIds.toMutableList().apply { add(indexOf(primaryId) + 1, id) })
            },
        ) to id
    }

    fun canCombine(primaryId: String, secondaryId: String): Boolean {
        val primary = brushes[primaryId] ?: return false
        val secondary = brushes[secondaryId] ?: return false
        return primaryId != secondaryId && !primary.isDual && !secondary.isDual &&
            findSet(primaryId) != null && findSet(primaryId) == findSet(secondaryId)
    }

    /**
     * Trennt einen Dual Brush (R02 §5): der Pinsel verliert seinen zweiten Teil, der als eigener Pinsel direkt
     * darunter erscheint (Name mit Nummer). Liefert die Bibliothek und die Id des neuen Pinsels.
     */
    fun split(brushId: String, ids: IdSource = IdSource.Random): Pair<BrushLibrary, String>? {
        val brush = brushes[brushId] ?: return null
        val part = brush.secondaryView() ?: return null
        val set = findSet(brushId) ?: return null
        val id = ids.next()
        val name = BrushNames.numbered(brush.name, brushes.values.map { it.name })
        val second = part.copy(id = id, name = name, resetPoint = null)
        return copy(
            brushes = brushes + (brushId to brush.copy(dual = null)) + (id to second),
            sets = sets.map { s ->
                if (s.id != set.id) s else s.copy(brushIds = s.brushIds.toMutableList().apply { add(indexOf(brushId) + 1, id) })
            },
        ) to id
    }

    /**
     * Übernimmt gelesene Pinsel (Spec 09 §4) mit neuen Ids: aus einer Set-Datei ([setName] gesetzt) als neues Set
     * ans Ende, einzelne Pinsel ins Set „[importedName]" (wird bei Bedarf angelegt). Liefert die Bibliothek und die
     * Id des Sets; null ohne Pinsel.
     */
    fun importBrushes(
        setName: String?,
        brushes: List<Brush>,
        ids: IdSource = IdSource.Random,
        importedName: String = IMPORTED_SET,
    ): Pair<BrushLibrary, String>? {
        if (brushes.isEmpty()) return null
        val added = brushes.map { it.copy(id = ids.next(), name = BrushNames.clean(it.name) ?: DEFAULT_BRUSH_NAME) }
        val existing = if (setName == null) sets.firstOrNull { it.name == importedName } else null
        val targetSet = existing?.let { it.copy(brushIds = it.brushIds + added.map(Brush::id)) }
            ?: BrushSet(ids.next(), setName?.let(BrushNames::clean) ?: importedName, added.map(Brush::id))
        val nextSets = if (existing != null) sets.map { if (it.id == existing.id) targetSet else it } else sets + targetSet
        return copy(brushes = this.brushes + added.associateBy(Brush::id), sets = nextSets) to targetSet.id
    }

    /** Ursprünglicher Stand eines Startpinsels („Pinsel zurücksetzen"); null für eigene Pinsel. */
    fun original(brushId: String): Brush? = StarterBrushes.brushes[brushId]

    /** Kopie direkt unter dem Original, mit Nummer im Namen und denselben Slider-Werten. */
    fun duplicate(brushId: String, ids: IdSource = IdSource.Random): BrushLibrary {
        val brush = brushes[brushId] ?: return this
        val set = findSet(brushId) ?: return this
        val id = ids.next()
        val name = BrushNames.numbered(brush.name, brushes.values.map { it.name })
        val copied = memory.filterKeys { it.startsWith("$brushId/") }
            .mapKeys { (key, _) -> id + key.removePrefix(brushId) }
        return copy(
            brushes = brushes + (id to brush.copy(id = id, name = name)),
            sets = sets.map { s ->
                if (s.id != set.id) s else s.copy(brushIds = s.brushIds.toMutableList().apply { add(indexOf(brushId) + 1, id) })
            },
            memory = memory + copied,
        )
    }

    fun canDelete(brushId: String) = brushId in brushes && brushes.size > 1

    /** Löscht den Pinsel überall; Werkzeuge, die ihn gewählt hatten, bekommen den ersten verbliebenen. */
    fun delete(brushId: String): BrushLibrary {
        if (!canDelete(brushId)) return this
        return without(setOf(brushId))
    }

    /** Verschiebt den Pinsel in ein Set, an die Stelle index (ans Ende, wenn außerhalb). */
    fun move(brushId: String, toSetId: String, index: Int = Int.MAX_VALUE): BrushLibrary {
        if (brushId !in brushes || set(toSetId) == null) return this
        val removed = sets.map { it.copy(brushIds = it.brushIds - brushId) }
        return copy(
            sets = removed.map { s ->
                if (s.id != toSetId) s else s.copy(brushIds = s.brushIds.toMutableList().apply { add(index.coerceIn(0, size), brushId) })
            },
        )
    }

    /** Neues, leeres Set ganz oben (R02 §2.2: „Neues Set"). */
    fun addSet(name: String, ids: IdSource = IdSource.Random): BrushLibrary {
        val clean = BrushNames.clean(name) ?: return this
        return copy(sets = listOf(BrushSet(ids.next(), clean)) + sets)
    }

    fun renameSet(setId: String, name: String): BrushLibrary {
        val clean = BrushNames.clean(name) ?: return this
        if (set(setId) == null) return this
        return copy(sets = sets.map { if (it.id == setId) it.copy(name = clean) else it })
    }

    /** Ein Set lässt sich löschen, solange danach noch ein Pinsel bleibt. */
    fun canDeleteSet(setId: String): Boolean {
        val set = set(setId) ?: return false
        return brushes.keys.any { it !in set.brushIds }
    }

    /** Löscht das Set samt seiner Pinsel. */
    fun deleteSet(setId: String): BrushLibrary {
        if (!canDeleteSet(setId)) return this
        val set = set(setId)!!
        return without(set.brushIds.toSet()).let { it.copy(sets = it.sets.filter { s -> s.id != setId }) }
    }

    /**
     * Entfernt Verweise auf fehlende Pinsel und ergänzt fehlende Auswahl – für eingelesene Dateien. Pinsel, die in
     * keinem Set liegen, kommen in das erste Set.
     */
    fun repaired(): BrushLibrary {
        if (brushes.isEmpty()) return this
        val placed = mutableSetOf<String>()
        var fixedSets = sets.map { s ->
            s.copy(brushIds = s.brushIds.filter { it in brushes && placed.add(it) })
        }
        val orphans = brushes.keys.filter { it !in placed }
        if (orphans.isNotEmpty()) {
            fixedSets = if (fixedSets.isEmpty()) {
                listOf(BrushSet("set-${orphans.first()}", "Pinsel", orphans))
            } else {
                listOf(fixedSets.first().copy(brushIds = fixedSets.first().brushIds + orphans)) + fixedSets.drop(1)
            }
        }
        val first = fixedSets.first { it.brushIds.isNotEmpty() }.brushIds.first()
        return copy(
            sets = fixedSets,
            recent = recent.filter { it in brushes }.distinct(),
            pinned = pinned.filter { it in brushes }.distinct(),
            selected = BrushTool.entries.associateWith { tool -> selected[tool]?.takeIf { it in brushes } ?: first },
            memory = memory.filterKeys { it.substringBefore('/') in brushes },
        )
    }

    private fun firstBrush(): Brush =
        sets.firstNotNullOfOrNull { s -> s.brushIds.firstNotNullOfOrNull(brushes::get) } ?: brushes.values.first()

    private fun touched(brushId: String): List<String> =
        if (brushId in pinned) recent else (listOf(brushId) + (recent - brushId)).take(MAX_RECENT)

    private fun without(ids: Set<String>): BrushLibrary {
        val remaining = brushes - ids
        val next = copy(
            brushes = remaining,
            sets = sets.map { it.copy(brushIds = it.brushIds.filter { id -> id !in ids }) },
            recent = recent.filter { it !in ids },
            pinned = pinned.filter { it !in ids },
            memory = memory.filterKeys { it.substringBefore('/') !in ids },
        )
        val fallback = next.firstBrush().id
        return next.copy(selected = selected.mapValues { (_, id) -> if (id in ids) fallback else id })
    }

    companion object {
        const val FORMAT = "atelier-brush-library"
        /** 2: Pinsel mit Kopplungen an Druck, Neigung und Drehung (M1-BR-07); Version 1 wird beim Laden umgeschrieben. */
        const val FORMAT_VERSION = 2

        /** Set für einzeln importierte Pinsel. */
        const val IMPORTED_SET = "Importiert"
        const val DEFAULT_BRUSH_NAME = "Pinsel"
        const val MAX_RECENT = 8
        const val DEFAULT_SMUDGE_STRENGTH = 0.6f

        fun memoryKey(brushId: String, tool: BrushTool) = "$brushId/${tool.name}"
    }
}

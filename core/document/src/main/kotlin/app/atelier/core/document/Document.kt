package app.atelier.core.document

/** Ergebnis von [Document.mergeLayers]: neues Dokument, Quellebenen (Geschwister, unten nach oben) und Zielebene. */
data class MergeResult(val document: Document, val sources: List<LayerId>, val target: LayerId)

/** Ergebnis von [Document.duplicateLayer]: neues Dokument und die Pixel-Kopien (von → nach), auch für Masken. */
data class DuplicateResult(val document: Document, val copies: List<Pair<LayerId, LayerId>>)

/** Wohin [Document.moveLayer] eine Ebene legt, bezogen auf eine andere. */
enum class Placement {
    /** Direkt über der anderen, in derselben Gruppe. */
    Above,

    /** Direkt unter der anderen (unter ihrem ganzen Inhalt), in derselben Gruppe. */
    Below,

    /** Als oberstes Kind in die andere, die eine Gruppe sein muss. */
    Into,
}

/**
 * Leinwand mit Ebenenstapel (Architektur §5, Spec 04). Unveränderlich: jede Operation liefert ein neues
 * Dokument. Das ist die Grundlage für Undo/Redo (M1-UI-01) und für den Abgleich mit dem Native-Kern, der
 * den Stapel nach jeder Änderung vollständig erhält.
 *
 * Der Stapel ist flach von unten nach oben. Eine Gruppe steht über ihrem Inhalt: ihre Nachkommen bilden den
 * zusammenhängenden Abschnitt direkt unter ihr (Tiefensuche, Kinder vor der Gruppe). Die aktive Ebene ist eine
 * Raster- oder Gruppenebene; mit [maskSelected] wird auf ihrer Maske gemalt.
 *
 * Noch nicht enthalten (folgen mit den jeweiligen Paketen): Farbprofil, Bittiefe, gespeicherte Auswahlen.
 */
data class Document(
    val id: DocumentId,
    val width: Int,
    val height: Int,
    /** Von unten nach oben; mindestens eine Rasterebene. */
    val layers: List<Layer>,
    val activeLayerId: LayerId,
    val background: Background = Background(),
    /** Nummer für den Standardnamen der nächsten neuen Ebene („Ebene 2" …). */
    val nextLayerNumber: Int = layers.size + 1,
    /** Nächste freie LayerId (auch für Masken); Ids werden nie wiederverwendet, auch nicht nach dem Löschen. */
    val nextLayerId: Long = (layers.flatMap { listOfNotNull(it.id, it.mask?.id) }.maxOfOrNull { it.value } ?: 0L) + 1,
    /** Gemalt wird auf der Maske der aktiven Ebene statt auf ihr selbst. */
    val maskSelected: Boolean = false,
    /**
     * Es gibt eine Auswahl (Spec 06 §1). Die Maske selbst hält der Native-Kern; hier nur, ob eine besteht, damit
     * Rückgängig und Oberfläche sie kennen. Wird nicht gespeichert.
     */
    val selectionActive: Boolean = false,
    /**
     * Solo-Sichtbarkeit (Spec 04 Ergänzungen): nur diese Ebene (bzw. Gruppe) wird angezeigt; vorher ausgeblendete
     * bleiben ausgeblendet. Gilt nur für die Anzeige – Export, Vorschaubild und Zeitraffer sehen die Sichtbarkeit davor.
     * Kein Rückgängig-Schritt, wird nicht gespeichert. Eine Id, die es nicht mehr gibt, zählt als aus.
     */
    val soloLayerId: LayerId? = null,
    /**
     * Seitenassistent (Spec 08 §11, [pages]): jeder oberste Knoten ist eine Seite, gezeigt werden nur die aktuelle und
     * die Hintergrundseite. Gehört zur Ansicht (kein Rückgängig-Schritt), wird aber mit der Leinwand gespeichert.
     */
    val pageAssist: Boolean = false,
    /**
     * Hintergrundseite (Spec 08 §11): liegt unter allen Seiten. Gilt nur, solange die Ebene ganz links (unten) liegt,
     * siehe [backgroundPage]. Gehört zum Inhalt und damit zum Verlauf.
     */
    val backgroundPageId: LayerId? = null,
    /**
     * Animationsassistent (Spec 08 §6, [frames]): jeder oberste Knoten ist ein Frame, gezeigt werden der aktuelle,
     * Hinter- und Vordergrund und die Zwiebelhaut. Gehört zur Ansicht, wird mit der Leinwand gespeichert.
     */
    val animationAssist: Boolean = false,
    /** Einstellungen des Animationsassistenten (Ansicht, gespeichert). */
    val animation: AnimationSettings = AnimationSettings(),
    /**
     * Vordergrund-Frame (Spec 08 §6): liegt über allen Frames. Gilt nur, solange er ganz rechts (oben) liegt, siehe
     * [foregroundFrame]. Gehört zum Inhalt und damit zum Verlauf.
     */
    val foregroundFrameId: LayerId? = null,
    /**
     * 3D-Leinwand (Spec 08 §8): Lichtstudio, Kamera und Malen mit dem Finger; null = flache Leinwand. Das Netz liegt
     * getrennt (model.bin). Gehört zur Ansicht, wird mit der Leinwand gespeichert.
     */
    val scene3D: Scene3DSettings? = null,
    /** Farbprofil (Spec 01 §2), beim Erstellen festgelegt. */
    val colorProfile: ColorProfile = ColorProfile.Srgb,
    /** 16-Bit-Leinwand (Spec 01 §2): Ebenen in RGBA16F; beim Erstellen festgelegt. */
    val deepColor: Boolean = false,
    /** Papier (Spec 13 §3.2); null = glatte Leinwand. */
    val paper: Paper? = null,
) {
    init {
        require(width > 0 && height > 0) { "Leinwandgröße muss positiv sein: ${width}x$height" }
        require(layers.any { !it.isGroup }) { "Ein Dokument hat mindestens eine Rasterebene" }
        val ids = layers.flatMap { listOfNotNull(it.id, it.mask?.id) }
        require(ids.toSet().size == ids.size) { "LayerIds müssen eindeutig sein" }
        require(layers.any { it.id == activeLayerId }) { "Aktive Ebene $activeLayerId gehört nicht zum Dokument" }
        require(ids.all { it.value < nextLayerId }) { "nextLayerId $nextLayerId ist bereits vergeben" }
        require(!maskSelected || layers.first { it.id == activeLayerId }.mask != null) { "Ausgewählte Maske fehlt" }
        require(layers.count { it.reference } <= 1) { "Höchstens eine Referenz-Ebene" }
        requireTree()
    }

    val activeLayer: Layer
        get() = layers.first { it.id == activeLayerId }

    val activeIndex: Int
        get() = layers.indexOfFirst { it.id == activeLayerId }

    /** Wohin gemalt wird: die aktive Ebene oder ihre Maske. */
    val paintTargetId: LayerId
        get() = if (maskSelected) activeLayer.mask!!.id else activeLayerId

    fun layer(id: LayerId): Layer? = layers.firstOrNull { it.id == id }

    /** Die Solo-Ebene, falls Solo-Sichtbarkeit an ist. */
    val soloLayer: Layer? get() = soloLayerId?.let(::layer)

    /** Solo an [id] oder aus (null). */
    fun setSolo(id: LayerId?): Document {
        if (id != null) requireLayer(id)
        return if (id == soloLayerId) this else copy(soloLayerId = id)
    }

    /**
     * Blendet Solo die Ebene aus? Sichtbar bleiben die Solo-Ebene, die Gruppen über ihr und (bei einer Gruppe) ihr Inhalt.
     */
    fun isSoloHidden(id: LayerId): Boolean {
        val solo = soloLayer?.id ?: return false
        return id != solo && !isInside(solo, id) && !isInside(id, solo)
    }

    /** Ebene privat machen oder wieder normal (nur Rasterebenen). */
    fun setPrivate(id: LayerId, on: Boolean): Document = updateRaster(id) { it.copy(isPrivate = on) }

    /** Ebene, zu der die Maske [maskId] gehört; null, wenn es keine solche Maske gibt. */
    fun maskOwner(maskId: LayerId): Layer? = layers.firstOrNull { it.mask?.id == maskId }

    /** Alle Ids des Dokuments: Ebenen und Masken. */
    val allIds: Set<LayerId>
        get() = layers.flatMapTo(mutableSetOf()) { listOfNotNull(it.id, it.mask?.id) }

    /** Alle Ids mit Pixeln im Native-Kern: Rasterebenen und Masken, von unten nach oben. */
    val pixelLayerIds: List<LayerId>
        get() = layers.flatMap { listOfNotNull(it.id.takeIf { _ -> it.hasPixels }, it.mask?.id) }

    /** Kinder einer Gruppe (null = oberste Ebene), von unten nach oben. */
    fun children(parent: LayerId?): List<Layer> = layers.filter { it.parentId == parent }

    /** Verschachtelungstiefe: 0 für Ebenen ohne Gruppe. */
    fun depth(id: LayerId): Int = generateSequence(layer(id)?.parentId) { layer(it)?.parentId }.count()

    /** Liegt [id] in der Gruppe [ancestor] (auch tiefer verschachtelt)? */
    fun isInside(id: LayerId, ancestor: LayerId): Boolean =
        generateSequence(layer(id)?.parentId) { layer(it)?.parentId }.any { it == ancestor }

    /** Ist die Ebene samt allen Gruppen darüber sichtbar? */
    fun isShown(id: LayerId): Boolean {
        val layer = layer(id) ?: return false
        return layer.visible && (layer.parentId?.let(::isShown) ?: true)
    }

    /** Gesperrt durch sich selbst oder eine Gruppe darüber. */
    fun isLockedEffectively(id: LayerId): Boolean {
        val layer = layer(id) ?: return false
        return layer.locked || (layer.parentId?.let(::isLockedEffectively) ?: false)
    }

    /** Index des untersten Elements der Ebene samt ihrem Inhalt (bei Rasterebenen sie selbst). */
    fun subtreeStart(id: LayerId): Int {
        val index = indexOf(id)
        var start = index
        while (start > 0 && isInside(layers[start - 1].id, id)) start--
        return start
    }

    /** Neue, leere Ebene direkt über der aktiven, in derselben Gruppe (Spec 04 §1: „+"); sie wird aktiv. */
    fun addLayer(name: String): Document {
        val layer = Layer(LayerId(nextLayerId), name, parentId = activeLayer.parentId)
        val updated = layers.toMutableList().apply { add(activeIndex + 1, layer) }
        return copy(
            layers = updated,
            activeLayerId = layer.id,
            nextLayerNumber = nextLayerNumber + 1,
            nextLayerId = nextLayerId + 1,
            maskSelected = false,
        )
    }

    /** Neue Textebene direkt über der aktiven (Spec 08 §4: Text hinzufügen); sie wird aktiv. */
    fun addTextLayer(content: TextContent, fallbackName: String): Document {
        val added = addLayer(content.layerName(fallbackName))
        return added.update(added.activeLayerId) { it.copy(text = content) }
    }

    /**
     * Inhalt einer Textebene ändern. Der Ebenenname folgt dem Text, solange er noch der aus dem alten Text ist
     * (ein umbenannter Name bleibt).
     */
    fun setText(id: LayerId, content: TextContent, fallbackName: String): Document = updateRaster(id) { layer ->
        val old = requireNotNull(layer.text) { "Ebene $id ist keine Textebene" }
        val followsText = layer.name == old.layerName(fallbackName)
        layer.copy(text = content, name = if (followsText) content.layerName(fallbackName) else layer.name)
    }

    /**
     * Textebene in eine gewöhnliche Rasterebene wandeln; die Pixel bleiben. Eine Filterebene wird zur Ebene mit dem
     * sichtbaren Ergebnis (DocumentRenderer.rasterizeFilterPixels vor dem Abgleich): Deckkraft, Füllmethode und Maske
     * sind darin eingerechnet.
     */
    fun rasterize(id: LayerId): Document {
        if (layer(id)?.isFilter != true) return updateRaster(id) { it.copy(text = null) }
        val unmasked = if (layer(id)?.mask != null) deleteMask(id) else this
        return unmasked.update(id) { it.copy(filter = null, opacity = 1f, blendMode = BlendMode.Normal) }
    }

    /** Neue Filterebene direkt über der aktiven (Spec 13 §5.2); sie wird aktiv. */
    fun addFilterLayer(content: FilterContent, name: String): Document {
        val added = addLayer(name)
        return added.update(added.activeLayerId) { it.copy(filter = content) }
    }

    /** Werte einer Filterebene ändern. */
    fun setFilter(id: LayerId, content: FilterContent): Document {
        require(layer(id)?.isFilter == true) { "Ebene $id ist keine Filterebene" }
        return update(id) { it.copy(filter = content) }
    }

    fun selectLayer(id: LayerId): Document {
        requireLayer(id)
        return if (id == activeLayerId && !maskSelected) this else copy(activeLayerId = id, maskSelected = false)
    }

    /** Maske der Ebene [id] zum Malen auswählen. */
    fun selectMask(id: LayerId): Document {
        require(layer(id)?.mask != null) { "Ebene $id hat keine Maske" }
        return copy(activeLayerId = id, maskSelected = true)
    }

    fun setVisible(id: LayerId, visible: Boolean): Document = update(id) { it.copy(visible = visible) }

    /** Deckkraft wird auf 0..1 begrenzt. */
    fun setOpacity(id: LayerId, opacity: Float): Document = update(id) { it.copy(opacity = opacity.coerceIn(0f, 1f)) }

    /** Dieselbe Deckkraft für mehrere Ebenen (Spec 13 §5.1). */
    fun setOpacity(ids: Collection<LayerId>, opacity: Float): Document =
        updateAll(ids) { it.copy(opacity = opacity.coerceIn(0f, 1f)) }

    /** Farbmarkierung für Ebenen und Gruppen setzen oder entfernen (null). */
    fun setTag(ids: Collection<LayerId>, tag: LayerTag?): Document = updateAll(ids) { it.copy(tag = tag) }

    /** Bei Gruppen beendet eine Füllmethode das Durchreichen. */
    fun setBlendMode(id: LayerId, mode: BlendMode): Document = update(id) { it.copy(blendMode = mode, passThrough = false) }

    /** Nur Gruppen: Füllmethode „Durchreichen". */
    fun setPassThrough(id: LayerId): Document {
        require(layer(id)?.isGroup == true) { "Durchreichen gibt es nur für Gruppen" }
        return update(id) { it.copy(passThrough = true, blendMode = BlendMode.Normal) }
    }

    fun setLocked(id: LayerId, locked: Boolean): Document = update(id) { it.copy(locked = locked) }

    fun rename(id: LayerId, name: String): Document = update(id) { it.copy(name = name) }

    fun setAlphaLock(id: LayerId, on: Boolean): Document = updateRaster(id) { it.copy(alphaLock = on) }

    fun setClipping(id: LayerId, on: Boolean): Document = updateRaster(id) { it.copy(clipping = on) }

    /** Assistiertes Zeichnen auf der Ebene (Spec 08 §1). */
    fun setAssisted(id: LayerId, on: Boolean): Document = updateRaster(id) { it.copy(assisted = on) }

    /** Referenz-Ebene setzen; eine andere verliert die Markierung (es gibt nur eine). */
    fun setReference(id: LayerId, on: Boolean): Document {
        require(layer(id)?.hasPixels == true) { "Nur Rasterebenen können Referenz sein" }
        return copy(layers = layers.map { it.copy(reference = if (it.id == id) on else it.reference && !on) })
    }

    /** Die Referenz-Ebene, falls es eine gibt. */
    val referenceLayer: Layer? get() = layers.firstOrNull { it.reference }

    fun setCollapsed(id: LayerId, collapsed: Boolean): Document {
        require(layer(id)?.isGroup == true) { "Nur Gruppen lassen sich einklappen" }
        return update(id) { it.copy(collapsed = collapsed) }
    }

    /** Neue, leere Maske (alles sichtbar); sie wird zum Malen ausgewählt. */
    fun addMask(id: LayerId): Document {
        val layer = requireNotNull(layer(id)) { "Ebene $id gehört nicht zum Dokument" }
        require(!layer.isGroup && layer.mask == null) { "Ebene $id kann keine weitere Maske bekommen" }
        val mask = LayerMask(LayerId(nextLayerId))
        return copy(
            layers = layers.map { if (it.id == id) it.copy(mask = mask) else it },
            activeLayerId = id,
            maskSelected = true,
            nextLayerId = nextLayerId + 1,
        )
    }

    /** Maske entfernen (auch nach dem Anwenden); ihre Pixel hält der Kern, solange die Historie sie braucht. */
    fun deleteMask(id: LayerId): Document {
        require(layer(id)?.isGroup == false) { "Ebene $id ist keine Rasterebene" }
        return copy(
            layers = layers.map { if (it.id == id) it.copy(mask = null) else it },
            maskSelected = maskSelected && id != activeLayerId,
        )
    }

    fun setMaskVisible(id: LayerId, visible: Boolean): Document = updateRaster(id) {
        it.copy(mask = requireNotNull(it.mask) { "Ebene $id hat keine Maske" }.copy(visible = visible))
    }

    /**
     * Entfernt die Ebene samt Inhalt (Gruppen) und Maske. Gesperrte Ebenen lassen sich nicht löschen, ebenso nicht die
     * letzte Rasterebene. War sie aktiv, wird die darunterliegende aktiv (bzw. die neue unterste).
     */
    fun deleteLayer(id: LayerId): Document {
        val index = indexOf(id)
        require(!layers[index].locked) { "Gesperrte Ebene kann nicht gelöscht werden" }
        val start = subtreeStart(id)
        val remaining = layers.filterIndexed { i, _ -> i !in start..index }
        require(remaining.any { it.hasPixels }) { "Die letzte Ebene kann nicht gelöscht werden" }
        val activeGone = activeLayerId == id || isInside(activeLayerId, id)
        val active = if (activeGone) remaining[(start - 1).coerceAtLeast(0)].id else activeLayerId
        return copy(layers = remaining, activeLayerId = active, maskSelected = maskSelected && !activeGone)
    }

    /** Lässt sich [id] löschen (nicht gesperrt, danach bleibt eine Rasterebene)? */
    fun canDelete(id: LayerId): Boolean {
        if (layer(id)?.locked != false) return false
        val start = subtreeStart(id)
        val index = indexOf(id)
        return layers.filterIndexed { i, _ -> i !in start..index }.any { it.hasPixels }
    }

    /**
     * Kopie direkt über der Ebene (Gruppen samt Inhalt, Masken mit), mit allen Eigenschaften und demselben Namen; sie
     * wird aktiv. Die Pixel kopiert der Native-Kern (DocumentRenderer.copyLayerPixels je Paar nach dem Abgleich).
     */
    fun duplicateLayer(id: LayerId): DuplicateResult {
        val index = indexOf(id)
        val start = subtreeStart(id)
        var next = nextLayerId
        val newIds = mutableMapOf<LayerId, LayerId>()
        val copies = mutableListOf<Pair<LayerId, LayerId>>()
        val duplicated = layers.subList(start, index + 1).map { layer ->
            val newId = LayerId(next++)
            newIds[layer.id] = newId
            if (layer.hasPixels) copies += layer.id to newId
            val mask = layer.mask?.let { m -> LayerId(next++).also { copies += m.id to it }.let { m.copy(id = it) } }
            layer.copy(id = newId, mask = mask, reference = false, locked = if (layer.id == id) false else layer.locked)
        }.map { it.copy(parentId = it.parentId?.let { p -> newIds[p] ?: p }) }
        val copy = duplicated.last()
        return DuplicateResult(
            copy(
                layers = layers.toMutableList().apply { addAll(index + 1, duplicated) },
                activeLayerId = copy.id,
                nextLayerId = next,
                maskSelected = false,
            ),
            copies,
        )
    }

    /**
     * Mehrere Ebenen duplizieren (Spec 04 Ergänzungen, Sammelmenü): jede Kopie direkt über ihrem Original. Ebenen, deren
     * Gruppe mitgewählt ist, kopiert die Gruppe mit. Die oberste Kopie wird aktiv.
     */
    fun duplicateLayers(ids: Collection<LayerId>): DuplicateResult {
        ids.forEach(::requireLayer)
        val roots = ids.filter { id -> ids.none { it != id && isInside(id, it) } }.sortedBy { indexOf(it) }
        var doc = this
        val copies = mutableListOf<Pair<LayerId, LayerId>>()
        var top: LayerId? = null
        for (id in roots) {
            val result = doc.duplicateLayer(id)
            doc = result.document
            copies += result.copies
            top = doc.activeLayerId
        }
        return DuplicateResult(doc.copy(activeLayerId = top ?: activeLayerId), copies)
    }

    /**
     * Verschiebt die Ebene samt Inhalt relativ zu [anchor] (Spec 04 §1: lange drücken und ziehen). Eine Gruppe lässt
     * sich nicht in sich selbst verschieben; dann bleibt alles, wie es ist.
     */
    fun moveLayer(id: LayerId, anchor: LayerId, placement: Placement): Document {
        if (id == anchor || isInside(anchor, id)) return this
        val target = requireNotNull(layer(anchor)) { "Ebene $anchor gehört nicht zum Dokument" }
        require(placement != Placement.Into || target.isGroup) { "Nur in Gruppen lässt sich etwas hineinlegen" }
        val start = subtreeStart(id)
        val end = indexOf(id)
        val moved = layers.subList(start, end + 1).toMutableList()
        val rest = layers.filterIndexed { i, _ -> i !in start..end }.toMutableList()
        val parent = if (placement == Placement.Into) target.id else target.parentId
        moved[moved.lastIndex] = moved.last().copy(parentId = parent)
        val anchorIndex = rest.indexOfFirst { it.id == anchor }
        val at = when (placement) {
            Placement.Above, Placement.Into -> anchorIndex + if (placement == Placement.Into) 0 else 1
            Placement.Below -> {
                var s = anchorIndex
                while (s > 0 && isInsideIn(rest, rest[s - 1].id, anchor)) s--
                s
            }
        }
        rest.addAll(at, moved)
        return if (rest == layers) this else copy(layers = rest)
    }

    /**
     * Fasst Ebenen zu einer neuen Gruppe [name] zusammen (Spec 04 §1, §6: Gruppieren; Ziehen auf eine andere Ebene).
     * Die Gruppe entsteht an der Stelle der obersten; die Reihenfolge bleibt. Ebenen, deren Gruppe mitgewählt ist,
     * wandern mit ihr.
     */
    fun groupLayers(ids: Collection<LayerId>, name: String): Document {
        require(ids.isNotEmpty()) { "Gruppieren braucht mindestens eine Ebene" }
        ids.forEach(::requireLayer)
        val roots = ids.filter { id -> ids.none { it != id && isInside(id, it) } }.toSet()
        val top = roots.maxBy { indexOf(it) }
        val members = layers.filter { layer -> layer.id in roots || roots.any { isInside(layer.id, it) } }
        val group = Layer(LayerId(nextLayerId), name, kind = LayerKind.Group, parentId = layer(top)!!.parentId)
        val rest = layers.filterNot { it in members }.toMutableList()
        // Einfügen dort, wo die oberste Ebene stand: hinter allem, was vorher darunter lag und bleibt.
        val at = layers.subList(0, indexOf(top)).count { it !in members }
        rest.addAll(at, members.map { if (it.id in roots) it.copy(parentId = group.id) else it } + group)
        return copy(layers = rest, nextLayerId = nextLayerId + 1)
    }

    /** Nachbarin darunter in derselben Gruppe (für „Nach unten zusammenführen/kombinieren"); null ohne. */
    fun layerBelow(id: LayerId): Layer? {
        val layer = requireNotNull(layer(id)) { "Ebene $id gehört nicht zum Dokument" }
        return children(layer.parentId).let { siblings -> siblings.getOrNull(siblings.indexOf(layer) - 1) }
    }

    /**
     * Führt Geschwister von der untersten bis zur obersten der Auswahl zusammen (Pinch über mehrere Ebenen, Spec 04 §1,
     * R02 §6: alles dazwischen gehört dazu; Gruppen samt Inhalt). Ergebnis ist die untere Ebene mit ihrem Namen;
     * Deckkraft, Füllmethoden, Masken und Clipping sind eingebacken, Alpha-Sperre entfällt. Die Pixel setzt der
     * Native-Kern zusammen (DocumentRenderer.mergeLayerPixels vor dem Abgleich). Auswahl in verschiedenen Gruppen:
     * zusammengeführt wird in der Gruppe der aktiven bzw. ersten Ebene.
     */
    fun mergeLayers(ids: Collection<LayerId>): MergeResult {
        require(ids.size >= 2) { "Zusammenführen braucht mindestens zwei Ebenen" }
        val parent = (layer(activeLayerId)?.takeIf { it.id in ids } ?: layer(ids.first()))!!.parentId
        val siblings = children(parent)
        val chosen = ids.mapNotNull { id -> siblings.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
        require(chosen.size >= 2) { "Zusammenführen braucht mindestens zwei Ebenen derselben Gruppe" }
        val sources = siblings.subList(chosen.min(), chosen.max() + 1)
        return mergeInto(sources.map { it.id }, sources.first().id, keepLook = false)
    }

    /** „Nach unten zusammenführen" (Spec 04 §3): die Ebene mit ihrer unteren Nachbarin. */
    fun mergeDown(id: LayerId): MergeResult {
        val below = requireNotNull(layerBelow(id)) { "Unter der untersten Ebene gibt es nichts zum Zusammenführen" }
        return mergeLayers(listOf(below.id, id))
    }

    /** „Nach unten kombinieren" (Spec 04 §3): die Ebene und ihre untere Nachbarin in eine neue Gruppe. */
    fun combineDown(id: LayerId, groupName: String): Document {
        val below = requireNotNull(layerBelow(id)) { "Unter der untersten Ebene gibt es nichts zum Kombinieren" }
        return groupLayers(listOf(below.id, id), groupName)
    }

    /**
     * Gruppe glätten (Spec 04 §6): ihr Inhalt wird eine Rasterebene an ihrer Stelle, mit Namen, Deckkraft und
     * Füllmethode der Gruppe (Durchreichen wird Normal). Quellen sind die Kinder, Ziel die Gruppe selbst.
     */
    fun flattenGroup(id: LayerId): MergeResult {
        require(layer(id)?.isGroup == true) { "Nur Gruppen lassen sich glätten" }
        val children = children(id)
        require(children.isNotEmpty()) { "Leere Gruppe" }
        return mergeInto(children.map { it.id }, id, keepLook = true)
    }

    private fun mergeInto(sources: List<LayerId>, target: LayerId, keepLook: Boolean): MergeResult {
        val old = layer(target)!!
        val removed = layers.filter { l -> l.id != target && (l.id in sources || sources.any { isInside(l.id, it) } || isInside(l.id, target)) }
            .map { it.id }.toSet()
        val result = if (keepLook) {
            Layer(old.id, old.name, old.visible, old.opacity, if (old.passThrough) BlendMode.Normal else old.blendMode,
                old.locked, parentId = old.parentId, tag = old.tag)
        } else {
            Layer(old.id, old.name, parentId = old.parentId, locked = old.locked, tag = old.tag)
        }
        val merged = layers.mapNotNull {
            when {
                it.id == target -> result
                it.id in removed -> null
                else -> it
            }
        }
        val activeGone = activeLayerId in removed
        return MergeResult(
            copy(
                layers = merged,
                activeLayerId = if (activeGone) target else activeLayerId,
                maskSelected = maskSelected && !activeGone && activeLayerId != target,
            ),
            sources,
            target,
        )
    }

    fun setBackgroundVisible(visible: Boolean): Document = copy(background = background.copy(visible = visible))

    fun setPaper(paper: Paper?): Document = copy(paper = paper)

    fun setBackgroundColor(argb: Int): Document = copy(background = background.copy(color = argb))

    private fun update(id: LayerId, change: (Layer) -> Layer): Document {
        requireLayer(id)
        return copy(layers = layers.map { if (it.id == id) change(it) else it })
    }

    private fun updateAll(ids: Collection<LayerId>, change: (Layer) -> Layer): Document {
        ids.forEach(::requireLayer)
        return copy(layers = layers.map { if (it.id in ids) change(it) else it })
    }

    private fun updateRaster(id: LayerId, change: (Layer) -> Layer): Document {
        require(layer(id)?.isGroup == false) { "Ebene $id ist keine Rasterebene" }
        return update(id, change)
    }

    private fun requireLayer(id: LayerId) {
        require(layers.any { it.id == id }) { "Ebene $id gehört nicht zum Dokument" }
    }

    private fun indexOf(id: LayerId): Int {
        val index = layers.indexOfFirst { it.id == id }
        require(index >= 0) { "Ebene $id gehört nicht zum Dokument" }
        return index
    }

    /** Baum prüfen: Eltern sind Gruppen weiter oben, Inhalt einer Gruppe steht zusammenhängend direkt unter ihr. */
    private fun requireTree() {
        val position = layers.withIndex().associate { (i, l) -> l.id to i }
        for ((i, layer) in layers.withIndex()) {
            val parent = layer.parentId ?: continue
            val p = requireNotNull(position[parent]) { "Gruppe $parent von ${layer.id} fehlt" }
            require(layers[p].isGroup && p > i) { "Ebene ${layer.id} liegt nicht unter ihrer Gruppe $parent" }
        }
        // Zusammenhängend: von unten gelesen sind die offenen Gruppen genau die Vorfahren der aktuellen Ebene (oder ein
        // Anfang davon, dann öffnen sich die fehlenden). Eine Gruppe schließt bei ihrer eigenen Zeile.
        val byId = layers.associateBy { it.id }
        val open = ArrayList<LayerId>()
        for (layer in layers) {
            if (open.lastOrNull() == layer.id) open.removeAt(open.lastIndex)
            val chain = generateSequence(layer.parentId) { byId[it]?.parentId }.toList().asReversed()
            require(open.size <= chain.size && open == chain.subList(0, open.size)) {
                "Inhalt der Gruppe ${open.last()} ist nicht zusammenhängend"
            }
            open.addAll(chain.subList(open.size, chain.size))
        }
    }

    companion object {
        /** Neue Leinwand wie im Referenzprodukt: eine leere Ebene auf weißem Hintergrund. */
        fun create(
            id: DocumentId,
            width: Int,
            height: Int,
            firstLayerName: String,
            colorProfile: ColorProfile = ColorProfile.Srgb,
            deepColor: Boolean = false,
        ): Document {
            val first = Layer(LayerId(1), firstLayerName)
            return Document(id, width, height, listOf(first), first.id, colorProfile = colorProfile, deepColor = deepColor)
        }

        private fun isInsideIn(layers: List<Layer>, id: LayerId, ancestor: LayerId): Boolean {
            val byId = layers.associateBy { it.id }
            return generateSequence(byId[id]?.parentId) { byId[it]?.parentId }.any { it == ancestor }
        }
    }
}

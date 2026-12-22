package app.atelier.core.document

/*
 * Seitenassistent (Spec 08 §11, R04 §5). Seiten sind die obersten Knoten des Stapels – Rasterebenen oder Gruppen –,
 * in der Zeitleiste von links nach rechts in derselben Reihenfolge wie im Stapel von unten nach oben. Die aktuelle
 * Seite ist die, in der die aktive Ebene liegt.
 */

/** Alle Seiten von links (unten) nach rechts (oben), die Hintergrundseite eingeschlossen. */
val Document.pages: List<Layer>
    get() = layers.filter { it.parentId == null }

/** Die Hintergrundseite, solange sie die Seite ganz links ist; sonst keine. */
val Document.backgroundPage: Layer?
    get() {
        val id = backgroundPageId ?: return null
        return pages.firstOrNull()?.takeIf { it.id == id }
    }

/** Die Seite, in der [id] liegt (bei einer Seite sie selbst). */
fun Document.pageOf(id: LayerId): Layer? {
    var layer = layer(id) ?: maskOwner(id) ?: return null
    while (true) layer = layer.parentId?.let(::layer) ?: return layer
}

/** Die Seite der aktiven Ebene. */
val Document.currentPage: Layer
    get() = pageOf(activeLayerId)!!

/** Position der aktuellen Seite in [pages]. */
val Document.currentPageIndex: Int
    get() = pages.indexOfFirst { it.id == currentPage.id }

/**
 * Blendet der Seiten- oder Animationsassistent [id] aus? Sichtbar bleiben die aktuelle Seite und die Hintergrundseite
 * samt Inhalt, im Animationsassistenten auch der Vordergrund. Die Zwiebelhaut zeigt die Anzeige zusätzlich, siehe
 * [onionSkinOf].
 */
fun Document.isPageHidden(id: LayerId): Boolean {
    if (!pageAssist && !animationAssist) return false
    val page = pageOf(id) ?: return false
    return page.id != currentPage.id && page.id != backgroundPage?.id &&
        !(animationAssist && page.id == foregroundFrame?.id)
}

/** Seitenassistent an oder aus; schaltet den Animationsassistenten ab (beide teilen sich die Zeitleiste). */
fun Document.setPageAssist(on: Boolean): Document = when {
    on == pageAssist -> this
    on -> copy(pageAssist = true, animationAssist = false)
    else -> copy(pageAssist = false)
}

/** Seite [id] wählen: sie wird aktiv (bei einer Gruppe die Gruppe). */
fun Document.selectPage(id: LayerId): Document {
    val page = requireNotNull(pages.firstOrNull { it.id == id }) { "$id ist keine Seite" }
    return if (currentPage.id == page.id) this else selectLayer(page.id)
}

/** Nächste Seite; auf der letzten wird eine neue [name] rechts angelegt. */
fun Document.nextPage(name: String): Document {
    val all = pages
    val index = currentPageIndex
    return if (index == all.lastIndex) addPage(name) else selectLayer(all[index + 1].id)
}

/** Vorherige Seite; null auf der ersten. */
fun Document.previousPage(): Document? {
    val index = currentPageIndex
    return if (index <= 0) null else selectLayer(pages[index - 1].id)
}

/**
 * Neue, leere Seite [name] direkt rechts neben der aktuellen; sie wird aktiv. Ist die aktuelle der Vordergrund-Frame,
 * entsteht sie links von ihm – an ihm kommt keine vorbei.
 */
fun Document.addPage(name: String): Document {
    val layer = Layer(LayerId(nextLayerId), name)
    val current = currentPage
    val at = if (current.id == foregroundFrame?.id) {
        layers.indexOfFirst { it.id == current.id || isInside(it.id, current.id) }
    } else {
        layers.indexOfFirst { it.id == current.id } + 1
    }
    return copy(
        layers = layers.toMutableList().apply { add(at, layer) },
        activeLayerId = layer.id,
        nextLayerNumber = nextLayerNumber + 1,
        nextLayerId = nextLayerId + 1,
        maskSelected = false,
    )
}

/**
 * Seite [id] um eine Stelle nach links ([step] < 0) oder rechts verschieben. Die Hintergrundseite bleibt ganz links,
 * der Vordergrund-Frame ganz rechts: sie selbst rücken nicht, und keine Seite rückt an ihnen vorbei. Unverändert, wenn
 * es nicht geht.
 */
fun Document.movePage(id: LayerId, step: Int): Document {
    if (!canMovePage(id, step)) return this
    val all = pages
    val index = all.indexOfFirst { it.id == id }
    val neighbour = all[index + step.coerceIn(-1, 1)]
    return moveLayer(id, neighbour.id, if (step < 0) Placement.Below else Placement.Above)
}

/** Lässt sich Seite [id] um eine Stelle in Richtung [step] verschieben? */
fun Document.canMovePage(id: LayerId, step: Int): Boolean {
    val all = pages
    val index = all.indexOfFirst { it.id == id }
    if (index < 0 || step == 0) return false
    val target = index + step.coerceIn(-1, 1)
    if (target !in all.indices) return false
    val fixed = setOfNotNull(backgroundPage?.id, foregroundFrame?.id)
    return id !in fixed && all[target].id !in fixed
}

/** Kann [id] Hintergrundseite werden? Nur die Seite ganz links, und nur wenn es weitere Seiten gibt. */
fun Document.canBeBackground(id: LayerId): Boolean {
    val all = pages
    return all.size > 1 && all.first().id == id && foregroundFrame?.id != id
}

/** Seite [id] zur Hintergrundseite machen ([on]) oder wieder zur normalen Seite. Es gibt höchstens eine. */
fun Document.setBackgroundPage(id: LayerId, on: Boolean): Document {
    if (on) {
        require(canBeBackground(id)) { "Nur die Seite ganz links kann Hintergrund sein" }
        return if (backgroundPageId == id) this else copy(backgroundPageId = id)
    }
    return if (backgroundPage?.id == id) copy(backgroundPageId = null) else this
}

/** Nur in der Anzeige ausgeblendet – durch Solo oder den Seitenassistenten? */
fun Document.isViewHidden(id: LayerId): Boolean = isSoloHidden(id) || isPageHidden(id)

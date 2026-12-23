package app.atelier.core.document

/*
 * Animationsassistent (Spec 08 §6, R04 §4). Frames sind wie beim Seitenassistenten die obersten Knoten des Stapels
 * ([pages]), von links (unten) nach rechts (oben). Der Frame ganz links kann Hintergrund sein (die Hintergrundseite,
 * [backgroundPage]), der ganz rechts Vordergrund ([foregroundFrame]); beide sind in jedem Frame zu sehen. Jeder Frame
 * kann gehalten werden ([Layer.hold]): er steht dann so viele Frames länger.
 */

/** Wiedergabe der Animation. */
enum class PlaybackMode {
    /** Von vorn bis hinten, dann wieder von vorn. */
    Loop,

    /** Hin und zurück, ohne die Enden doppelt zu zeigen. */
    PingPong,

    /** Einmal bis zum letzten Frame. */
    Once,
}

/**
 * Einstellungen des Animationsassistenten (R04 §4.3). Gehören zur Ansicht (kein Rückgängig-Schritt), werden aber mit
 * der Leinwand gespeichert. Zwiebelhaut ist beim ersten Öffnen an.
 */
data class AnimationSettings(
    val playback: PlaybackMode = PlaybackMode.Loop,
    /** Frames pro Sekunde, [MIN_FPS]..[MAX_FPS]. */
    val fps: Int = DEFAULT_FPS,
    /** Zwiebelhaut-Frames je Richtung, 0 (keine) bis [MAX_ONION_FRAMES]. */
    val onionFrames: Int = DEFAULT_ONION_FRAMES,
    /** Deckkraft des nächstgelegenen Zwiebelhaut-Frames, 0..1; weiter entfernte werden schwächer. */
    val onionOpacity: Float = DEFAULT_ONION_OPACITY,
    /** Aktuellen Frame halbtransparent zeigen, damit die Zwiebelhaut darunter durchscheint. */
    val blendPrimary: Boolean = false,
    /** Farbe der vorherigen Frames (ARGB). */
    val previousColor: Int = DEFAULT_PREVIOUS,
    /** Farbe der folgenden Frames (ARGB). */
    val nextColor: Int = DEFAULT_NEXT,
) {
    init {
        require(fps in MIN_FPS..MAX_FPS) { "Frames pro Sekunde in $MIN_FPS..$MAX_FPS, war $fps" }
        require(onionFrames in 0..MAX_ONION_FRAMES) { "Zwiebelhaut-Frames in 0..$MAX_ONION_FRAMES, war $onionFrames" }
        require(onionOpacity in 0f..1f) { "Zwiebelhaut-Deckkraft in 0..1, war $onionOpacity" }
    }

    /** Ist Zwiebelhaut zu sehen (Frames und Deckkraft über null)? */
    val showsOnionSkin: Boolean get() = onionFrames > 0 && onionOpacity > 0f

    /** Zwiebelhaut aus- oder mit [frames] Frames je Richtung wieder einschalten. */
    fun withOnionSkin(on: Boolean, frames: Int = DEFAULT_ONION_FRAMES): AnimationSettings = when {
        on == showsOnionSkin -> this
        !on -> copy(onionFrames = 0)
        else -> copy(
            onionFrames = if (onionFrames > 0) onionFrames else frames.coerceIn(1, MAX_ONION_FRAMES),
            onionOpacity = if (onionOpacity > 0f) onionOpacity else DEFAULT_ONION_OPACITY,
        )
    }

    companion object {
        const val MIN_FPS = 1
        const val MAX_FPS = 60
        const val DEFAULT_FPS = 12
        const val MAX_ONION_FRAMES = 12
        const val DEFAULT_ONION_FRAMES = 2
        const val DEFAULT_ONION_OPACITY = 0.5f
        const val MAX_HOLD = 120
        const val DEFAULT_PREVIOUS = 0xFFE53935.toInt()
        const val DEFAULT_NEXT = 0xFF43A047.toInt()
    }
}

/** Zwiebelhaut eines Frames: Farbe (ARGB) und Deckkraft-Faktor 0..1. */
data class OnionSkin(val color: Int, val opacity: Float)

/** Alle Frames von links nach rechts, Hinter- und Vordergrund eingeschlossen (wie [pages]). */
val Document.frames: List<Layer>
    get() = pages

/** Der Vordergrund-Frame, solange er der Frame ganz rechts ist; sonst keiner. */
val Document.foregroundFrame: Layer?
    get() {
        val id = foregroundFrameId ?: return null
        return pages.lastOrNull()?.takeIf { it.id == id && it.id != backgroundPage?.id }
    }

/** Die Frames, die nacheinander laufen: ohne Hinter- und Vordergrund (sind es nur diese, alle). */
val Document.animatedFrames: List<Layer>
    get() {
        val fixed = setOfNotNull(backgroundPage?.id, foregroundFrame?.id)
        return pages.filter { it.id !in fixed }.ifEmpty { pages }
    }

/** Animationsassistent an oder aus; schaltet den Seitenassistenten ab (beide teilen sich die Zeitleiste). */
fun Document.setAnimationAssist(on: Boolean): Document = when {
    on == animationAssist -> this
    on -> copy(animationAssist = true, pageAssist = false)
    else -> copy(animationAssist = false)
}

/** Einstellungen ändern (Ansicht). */
fun Document.setAnimationSettings(settings: AnimationSettings): Document =
    if (settings == animation) this else copy(animation = settings)

/** Kann [id] Vordergrund werden? Nur der Frame ganz rechts, nicht der Hintergrund, und nur mit weiteren Frames. */
fun Document.canBeForeground(id: LayerId): Boolean {
    val all = pages
    return all.size > 1 && all.last().id == id && backgroundPage?.id != id
}

/** Frame [id] zum Vordergrund machen ([on]) oder wieder zum normalen Frame. Es gibt höchstens einen. */
fun Document.setForegroundFrame(id: LayerId, on: Boolean): Document {
    if (on) {
        require(canBeForeground(id)) { "Nur der Frame ganz rechts kann Vordergrund sein" }
        return if (foregroundFrameId == id) this else copy(foregroundFrameId = id)
    }
    return if (foregroundFrame?.id == id) copy(foregroundFrameId = null) else this
}

/** Haltedauer von Frame [id]: so viele Frames bleibt er zusätzlich stehen, 0..[AnimationSettings.MAX_HOLD]. */
fun Document.setHold(id: LayerId, frames: Int): Document {
    val page = requireNotNull(pages.firstOrNull { it.id == id }) { "$id ist kein Frame" }
    val hold = frames.coerceIn(0, AnimationSettings.MAX_HOLD)
    if (page.hold == hold) return this
    return copy(layers = layers.map { if (it.id == id) it.copy(hold = hold) else it })
}

/**
 * Frame [id] duplizieren: die Kopie steht direkt rechts daneben und wird aktiv. Vom Vordergrund entsteht die Kopie
 * links von ihm, damit er ganz rechts bleibt.
 */
fun Document.duplicateFrame(id: LayerId): DuplicateResult {
    val foreground = foregroundFrame?.id
    val result = duplicateLayer(id)
    if (foreground == null) return result
    val doc = result.document
    val copy = doc.pages.last().takeIf { it.id != foreground } ?: return result
    return result.copy(document = doc.moveLayer(copy.id, foreground, Placement.Below))
}

/**
 * Bildfolge der Wiedergabe und des Exports: jeder laufende Frame so oft, wie er steht (1 + Haltedauer), bei Ping-Pong
 * danach rückwärts ohne die beiden Enden doppelt.
 */
fun Document.frameSequence(mode: PlaybackMode = animation.playback): List<LayerId> {
    val forward = animatedFrames.flatMap { frame -> List(1 + frame.hold) { frame.id } }
    if (mode != PlaybackMode.PingPong) return forward
    val frames = animatedFrames
    if (frames.size < 3) return forward
    val back = frames.subList(1, frames.lastIndex).asReversed().flatMap { frame -> List(1 + frame.hold) { frame.id } }
    return forward + back
}

/**
 * Zwiebelhaut der Anzeige: je Richtung bis zu [AnimationSettings.onionFrames] laufende Frames um den aktuellen,
 * vorherige in [AnimationSettings.previousColor], folgende in [AnimationSettings.nextColor]; der nächste mit der vollen
 * Zwiebelhaut-Deckkraft, jeder weitere schwächer. Leer ohne Animationsassistent oder auf Hinter- und Vordergrund.
 */
fun Document.onionSkins(): Map<LayerId, OnionSkin> {
    if (!animationAssist || !animation.showsOnionSkin) return emptyMap()
    val frames = animatedFrames
    val index = frames.indexOfFirst { it.id == currentPage.id }
    if (index < 0) return emptyMap()
    val n = animation.onionFrames
    val out = LinkedHashMap<LayerId, OnionSkin>()
    for (d in 1..n) {
        val opacity = animation.onionOpacity * (n - d + 1) / n
        frames.getOrNull(index - d)?.let { out[it.id] = OnionSkin(animation.previousColor, opacity) }
        frames.getOrNull(index + d)?.let { out[it.id] = OnionSkin(animation.nextColor, opacity) }
    }
    return out
}

/** Zeigt die Anzeige [id] als Zwiebelhaut (der Frame selbst oder Inhalt eines solchen)? */
fun Document.onionSkinOf(id: LayerId): OnionSkin? {
    val skins = onionSkins()
    if (skins.isEmpty()) return null
    val page = pageOf(id) ?: return null
    return skins[page.id]
}

/**
 * Dieser Frame allein, wie er abgespielt oder exportiert wird: mit Hinter- und Vordergrund, ohne Zwiebelhaut und ohne
 * Primärframe-Mischung.
 */
fun Document.frameForOutput(id: LayerId): Document = selectLayer(id).copy(
    animationAssist = true,
    pageAssist = false,
    animation = animation.copy(onionFrames = 0, blendPrimary = false),
)

/** Dauer der Bildfolge in Millisekunden bei [fps]. */
fun Document.animationDurationMs(fps: Int = animation.fps): Long = frameSequence().size * 1000L / fps.coerceAtLeast(1)

/** Ein Frame der Bildfolge und wie viele Bilder lang er hintereinander steht. */
data class FrameRun(val frame: LayerId, val count: Int)

/** [frameSequence] mit aufeinanderfolgenden gleichen Frames zusammengefasst (gehaltene Frames werden ein langes Bild). */
fun Document.frameRuns(mode: PlaybackMode = animation.playback): List<FrameRun> {
    val out = ArrayList<FrameRun>()
    for (id in frameSequence(mode)) {
        val last = out.lastOrNull()
        if (last != null && last.frame == id) out[out.lastIndex] = last.copy(count = last.count + 1) else out += FrameRun(id, 1)
    }
    return out
}

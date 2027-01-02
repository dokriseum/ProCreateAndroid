package app.atelier.core.io.settings

import kotlinx.serialization.Serializable

/** Funktionen der Gestensteuerung (Spec 02 §3.1); die Reihenfolge entscheidet bei Konflikten. */
@Serializable
enum class GestureFunction(val triggers: List<GestureTrigger>, val defaultDelayMs: Int = 0) {
    Smudge(GestureTrigger.strokeTriggers),
    Erase(GestureTrigger.strokeTriggers),
    AssistedDrawing(GestureTrigger.strokeTriggers - GestureTrigger.Touch),
    Eyedropper(
        listOf(
            GestureTrigger.ModifyTap, GestureTrigger.ModifyTouch, GestureTrigger.ModifyStylus, GestureTrigger.TouchHold,
            GestureTrigger.StylusPrimary, GestureTrigger.StylusSecondary,
        ),
        defaultDelayMs = 500,
    ),

    /** Zeichnen und halten rastet den laufenden Strich ein; die übrigen Auslöser wandeln den letzten Strich um. */
    QuickShape(
        listOf(
            GestureTrigger.DrawHold, GestureTrigger.ModifyTap, GestureTrigger.ModifyTouch, GestureTrigger.ModifyStylus,
            GestureTrigger.StylusPrimary, GestureTrigger.StylusSecondary,
        ),
        defaultDelayMs = 400,
    ),
    QuickMenu(
        listOf(
            GestureTrigger.ModifyTap, GestureTrigger.ModifyTouch, GestureTrigger.ModifyStylus, GestureTrigger.TouchHold,
            GestureTrigger.StylusPrimary, GestureTrigger.StylusSecondary,
        ),
        defaultDelayMs = 500,
    ),
    Fullscreen(listOf(GestureTrigger.FourFingerTap, GestureTrigger.ModifyTap)),
    ClearLayer(listOf(GestureTrigger.ThreeFingerScrub)),
    CopyPaste(listOf(GestureTrigger.ThreeFingerSwipe, GestureTrigger.ModifyTap)),

    /** Ebenenauswahl per Berührung (Spec 04 Ergänzungen): Ebene unter dem Finger hervorheben, Loslassen wählt. */
    LayerSelect(
        listOf(
            GestureTrigger.ModifyTouch, GestureTrigger.ModifyStylus, GestureTrigger.TouchHold,
            GestureTrigger.StylusPrimary, GestureTrigger.StylusSecondary,
        ),
        defaultDelayMs = 500,
    ),

    /** Nur die Seitentasten (Spec 13 §2.1): wirken beim Drücken, auch wenn der Stift nur schwebt. */
    Undo(listOf(GestureTrigger.StylusPrimary, GestureTrigger.StylusSecondary)),
    PreviousBrush(listOf(GestureTrigger.StylusPrimary, GestureTrigger.StylusSecondary)),
    ;

    /** Wirkt schon beim Drücken der Stifttaste statt beim Aufsetzen. */
    val onPress: Boolean get() = this == Undo || this == PreviousBrush
}

/**
 * Auslöser (Spec 02 §3.1). „□" ist der Modify-Knopf der Seitenleiste. Die Stifttasten gelten, solange sie beim Aufsetzen
 * gedrückt sind; einen Doppeltipp des Stifts meldet Android nicht allgemein.
 */
@Serializable
enum class GestureTrigger {
    /** Finger malt (Wischen, Radieren). */
    Touch,
    ModifyTap,
    ModifyStylus,
    ModifyTouch,

    /** Finger ruhig halten. */
    TouchHold,

    /** Strich zeichnen und am Ende halten. */
    DrawHold,
    StylusPrimary,
    StylusSecondary,
    FourFingerTap,
    ThreeFingerScrub,
    ThreeFingerSwipe,
    ;

    val holds: Boolean get() = this == TouchHold || this == DrawHold

    companion object {
        val strokeTriggers = listOf(Touch, ModifyStylus, ModifyTouch, StylusPrimary, StylusSecondary)
    }
}

/** Handflächenerkennung: Kontaktfläche, ab der ein Kontakt als Handballen gilt (Aus = nie, Fein = schon kleinere). */
@Serializable
enum class PalmRejection(val majorMm: Float) {
    Off(Float.POSITIVE_INFINITY),
    Standard(25f),
    Fine(15f),
}

/** Belegung einer Funktion: welche Auslöser aktiv sind und die Haltezeit (nur Halte-Auslöser). */
@Serializable
data class GestureBinding(
    val triggers: Set<GestureTrigger> = emptySet(),
    val delayMs: Int = 0,
)

/**
 * Gestensteuerung (Spec 02 §3.1) samt QuickMenu-Sets (§5), app-weit gespeichert. Eine Funktion darf mehrere Auslöser
 * haben; ein Auslöser bei mehreren Funktionen ist ein Konflikt ([conflicts]) – dann gilt die erste in der Reihenfolge
 * von [GestureFunction].
 */
@Serializable
data class GestureSettings(
    val format: String = FORMAT,
    val version: Int = FORMAT_VERSION,
    val bindings: Map<GestureFunction, GestureBinding> = DEFAULT_BINDINGS,
    /** Ein Finger malt; aus: Finger nur für Gesten (und Wischen/Radieren, wenn so belegt). */
    val fingerPainting: Boolean = true,
    /** Sobald ein Stift die Leinwand berührt hat, malt der Finger nicht mehr (Gesten bleiben). */
    val fingerOffWithStylus: Boolean = false,
    /** Zwei-/Drei-Finger-Tipp für Rückgängig und Wiederholen. */
    val fingerUndo: Boolean = true,
    val palmRejection: PalmRejection = PalmRejection.Standard,
    /** Pipette beginnt in jeder Leinwand mit der aktiven Ebene statt mit dem fertigen Bild (Spec 13 §5.1). */
    val eyedropperLayerOnly: Boolean = false,
    val quickMenus: List<QuickMenuSet> = listOf(QuickMenuSet.default()),
    val activeQuickMenu: Int = 0,
) {
    fun binding(function: GestureFunction): GestureBinding =
        bindings[function] ?: GestureBinding(delayMs = function.defaultDelayMs)

    fun delayMs(function: GestureFunction): Int = binding(function).delayMs.takeIf { it > 0 } ?: function.defaultDelayMs

    /** Die Funktion, die [trigger] auslöst (bei Konflikt die erste), oder null. */
    fun functionFor(trigger: GestureTrigger): GestureFunction? =
        GestureFunction.entries.firstOrNull { trigger in it.triggers && trigger in binding(it).triggers }

    fun isBound(function: GestureFunction, trigger: GestureTrigger): Boolean = functionFor(trigger) == function

    /** Auslöser, die bei mehr als einer Funktion eingeschaltet sind. */
    val conflicts: Set<GestureTrigger>
        get() = GestureTrigger.entries.filterTo(HashSet()) { t ->
            GestureFunction.entries.count { t in it.triggers && t in binding(it).triggers } > 1
        }

    /** Schaltet [trigger] für [function] ein oder aus (nur Auslöser, die die Funktion kennt). */
    fun toggled(function: GestureFunction, trigger: GestureTrigger, on: Boolean): GestureSettings {
        if (trigger !in function.triggers) return this
        val b = binding(function)
        val next = if (on) b.triggers + trigger else b.triggers - trigger
        return copy(bindings = bindings + (function to b.copy(triggers = next)))
    }

    fun withDelay(function: GestureFunction, delayMs: Int): GestureSettings {
        val b = binding(function)
        return copy(bindings = bindings + (function to b.copy(delayMs = delayMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS))))
    }

    val quickMenu: QuickMenuSet get() = quickMenus[activeQuickMenu.coerceIn(0, quickMenus.lastIndex)]

    fun withQuickMenu(index: Int, set: QuickMenuSet): GestureSettings =
        copy(quickMenus = quickMenus.mapIndexed { i, s -> if (i == index) set else s })

    fun addQuickMenu(name: String): GestureSettings =
        copy(quickMenus = quickMenus + QuickMenuSet.empty(name), activeQuickMenu = quickMenus.size)

    /** Profil umbenennen; leere Namen bleiben beim alten. */
    fun renameQuickMenu(index: Int, name: String): GestureSettings {
        val trimmed = name.trim().take(MAX_NAME)
        if (trimmed.isEmpty() || index !in quickMenus.indices) return this
        return withQuickMenu(index, quickMenus[index].copy(name = trimmed))
    }

    fun deleteQuickMenu(index: Int): GestureSettings {
        if (quickMenus.size <= 1 || index !in quickMenus.indices) return this
        val rest = quickMenus.filterIndexed { i, _ -> i != index }
        val active = when {
            activeQuickMenu > index -> activeQuickMenu - 1
            activeQuickMenu == index -> 0
            else -> activeQuickMenu
        }
        return copy(quickMenus = rest, activeQuickMenu = active)
    }

    companion object {
        const val FORMAT = "atelier.gestures"
        const val FORMAT_VERSION = 1
        const val MIN_DELAY_MS = 100
        const val MAX_DELAY_MS = 1500
        const val MAX_NAME = 40

        val DEFAULT_BINDINGS: Map<GestureFunction, GestureBinding> = mapOf(
            GestureFunction.Smudge to GestureBinding(),
            GestureFunction.Erase to GestureBinding(setOf(GestureTrigger.StylusPrimary)),
            GestureFunction.AssistedDrawing to GestureBinding(),
            GestureFunction.Eyedropper to GestureBinding(
                setOf(GestureTrigger.ModifyTap, GestureTrigger.ModifyTouch, GestureTrigger.ModifyStylus, GestureTrigger.TouchHold),
                delayMs = 500,
            ),
            GestureFunction.QuickShape to GestureBinding(setOf(GestureTrigger.DrawHold), delayMs = 400),
            // QuickMenu ist standardmäßig aus (Handbuch).
            GestureFunction.QuickMenu to GestureBinding(delayMs = 500),
            GestureFunction.Fullscreen to GestureBinding(setOf(GestureTrigger.FourFingerTap)),
            GestureFunction.ClearLayer to GestureBinding(setOf(GestureTrigger.ThreeFingerScrub)),
            GestureFunction.CopyPaste to GestureBinding(setOf(GestureTrigger.ThreeFingerSwipe)),
            // Ebenenauswahl ist standardmäßig aus (die Auslöser gehören sonst der Pipette).
            GestureFunction.LayerSelect to GestureBinding(delayMs = 500),
        )
    }
}

/** Aktionen für die Felder des QuickMenus (Spec 02 §5). */
@Serializable
enum class QuickAction {
    None,
    NewLayer,
    DuplicateLayer,
    MergeDown,
    ClearLayer,
    FillLayer,
    FlipHorizontal,
    FlipVertical,
    Copy,
    Cut,
    Paste,
    CopyAll,
    CopyPaste,
    AlphaLock,
    ClippingMask,
    HideLayer,
    Select,
    InvertSelection,
    Deselect,
    Transform,
    Eyedropper,
    /** Umfärben (R03 §1.9): nur über das QuickMenu erreichbar. */
    Recolor,
    Undo,
    Redo,
    Fullscreen,
    CopyPasteMenu,

    // Ab M2-UI-06 (R01 §7). Neue Einträge immer hinten anhängen: gespeichert wird der Name.
    /** Zeichenhilfe ein-/ausblenden. */
    DrawingGuide,
    /** Assistiertes Zeichnen der aktiven Ebene an/aus. */
    AssistedDrawing,
    /** QuickShape (Zeichnen und halten) an/aus. */
    QuickShapeToggle,
    ActualSize,
    FitScreen,
    Reference,
    DynamicBrushScaling,
    /** Einzelfinger-Verschieben bzw. -Zoomen (Barrierefreiheit): ein Finger ändert die Ansicht, bis erneut gewählt. */
    SingleFingerPan,
    SingleFingerZoom,
    Paint,
    Erase,
    Smudge,
    Liquify,
    Clone,
    /** Menü der Anpassungen (Zauberstab). */
    Adjustments,
    HueSaturationBrightness,
    ColorBalance,
    Curves,
    GaussianBlur,
    BrushLibrary,
    PreviousBrush,
    /** Aktuelle ↔ vorherige Farbe. */
    PreviousColor,
    ColorPanel,
    DeleteLayer,
    SelectLayerContent,
    /** Oberste sichtbare Ebene unter der Menümitte wählen. */
    LayerSelect,
    Solo,
    LayersPanel,
    CutPaste,
    AddText,
    /** Seitenassistent an/aus (Spec 08 §11). */
    PageAssist,
    /** Auf der letzten Seite: neue Seite anlegen. */
    NextPage,
    PreviousPage,
    /** Animationsassistent an/aus (Spec 08 §6). */
    AnimationAssist,
    /** Projekt-Leinwand an/aus (Spec 08 §9). */
    ProjectCanvas,

    /** Letzten Strich nachträglich in eine Form umwandeln; bei angebotener Form: deren perfekte Fassung (Spec 08 §2). */
    QuickShapeStroke,
    /** Auf dem letzten Frame: neuen Frame anlegen. */
    NextFrame,
    PreviousFrame,
    /** Zwiebelhaut an/aus. */
    OnionSkin,
    /** Regler für die Deckkraft der aktiven Ebene. */
    LayerOpacity,
    /** Lasso-Füllung für alle Pinsel an/aus (Spec 13 §3.1). */
    LassoFill,
    /** Ansichtshilfen, nur für den Bildschirm (Spec 13 §2.2). */
    ValueView,
    TraceLayers,
    MirrorView,
    /** Drehung der Ansicht zurücknehmen. */
    UprightView,
    LockRotation,
    ;

    /** Gruppe im Belegen-Menü (R01 §7). */
    val category: QuickActionCategory
        get() = when (this) {
            None -> QuickActionCategory.None
            DrawingGuide, AssistedDrawing, QuickShapeToggle, QuickShapeStroke, PageAssist, NextPage, PreviousPage,
            AnimationAssist, NextFrame, PreviousFrame, OnionSkin ->
                QuickActionCategory.Guides
            ActualSize, FitScreen, Fullscreen, Reference, DynamicBrushScaling, SingleFingerPan, SingleFingerZoom, ProjectCanvas,
            ValueView, TraceLayers, MirrorView, UprightView, LockRotation ->
                QuickActionCategory.View
            Paint, Erase, Smudge, Eyedropper, Recolor, Select, Transform, Liquify, Clone, Adjustments,
            HueSaturationBrightness, ColorBalance, Curves, GaussianBlur, InvertSelection, Deselect -> QuickActionCategory.Tools
            BrushLibrary, PreviousBrush, LassoFill, PreviousColor, ColorPanel -> QuickActionCategory.BrushColor
            NewLayer, DuplicateLayer, DeleteLayer, ClearLayer, FillLayer, MergeDown, SelectLayerContent, LayerSelect,
            HideLayer, Solo, LayerOpacity, AlphaLock, ClippingMask, LayersPanel, FlipHorizontal, FlipVertical -> QuickActionCategory.Layers
            Copy, CopyAll, Cut, Paste, CopyPaste, CutPaste, CopyPasteMenu -> QuickActionCategory.Clipboard
            Undo, Redo, AddText -> QuickActionCategory.History
        }
}

/** Gruppen des Aktionskatalogs, in der Reihenfolge des Belegen-Menüs. */
enum class QuickActionCategory { None, Guides, View, Tools, BrushColor, Layers, Clipboard, History }

/** Ein QuickMenu-Set: Name in der Mitte und sechs Felder im Uhrzeigersinn ab oben. */
@Serializable
data class QuickMenuSet(val name: String, val slots: List<QuickAction>) {
    init {
        require(slots.size == SLOTS) { "Ein QuickMenu hat $SLOTS Felder" }
    }

    fun withSlot(index: Int, action: QuickAction): QuickMenuSet =
        copy(slots = slots.mapIndexed { i, a -> if (i == index) action else a })

    companion object {
        const val SLOTS = 6

        /** Neues Profil (R01 §7): alle Felder leer. */
        fun empty(name: String) = QuickMenuSet(name, List(SLOTS) { QuickAction.None })

        /** Standardbelegung (Handbuch): Neue Ebene, Horizontal spiegeln, Kopieren, Nach unten zusammenführen, Ebene leeren,
         * Vertikal spiegeln. */
        fun default(name: String = "QuickMenu") = QuickMenuSet(
            name,
            listOf(
                QuickAction.NewLayer, QuickAction.FlipHorizontal, QuickAction.Copy,
                QuickAction.MergeDown, QuickAction.ClearLayer, QuickAction.FlipVertical,
            ),
        )
    }
}

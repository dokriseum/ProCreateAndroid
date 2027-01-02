package app.atelier.core.io

import app.atelier.core.document.AnimationSettings
import app.atelier.core.document.Background
import app.atelier.core.document.BlendMode
import app.atelier.core.document.Camera3D
import app.atelier.core.document.ColorProfile
import app.atelier.core.document.Environment3D
import app.atelier.core.document.Light3D
import app.atelier.core.document.Scene3DSettings
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.FilterContent
import app.atelier.core.document.GuidePoint
import app.atelier.core.document.GuideType
import app.atelier.core.document.Layer
import app.atelier.core.document.LayerId
import app.atelier.core.document.LayerKind
import app.atelier.core.document.LayerMask
import app.atelier.core.document.LayerTag
import app.atelier.core.document.Paper
import app.atelier.core.document.PlaybackMode
import app.atelier.core.document.SymmetryMode
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import app.atelier.core.document.TextDirection
import app.atelier.core.document.TextRun
import app.atelier.core.document.TextStyle
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * `manifest.json` einer Leinwand (Spec 09 §1): Formatversion, Leinwand-Metadaten, Ebenen samt ihrer Tile-Dateien
 * und die Farben der Leinwand. Tile-Dateien tragen die Revision im Namen (`<x>_<y>-<revision>.lz4`): eine
 * Speicherung schreibt neue Dateien und tauscht erst zum Schluss das Manifest – ein Abbruch hinterlässt immer
 * einen vollständigen alten oder neuen Stand.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CanvasManifest(
    @EncodeDefault val format: String = FORMAT,
    @EncodeDefault val version: Int = VERSION,
    /** App-Version, die zuletzt gespeichert hat (Diagnose). */
    val app: String = "",
    val id: String,
    val name: String = "",
    val created: Long = 0,
    val modified: Long = 0,
    /** Zählt die Speicherungen; Teil der Tile-Dateinamen. */
    val revision: Long = 0,
    val width: Int,
    val height: Int,
    /** Auflösung für Druck und Maße in mm/in (Spec 01 §2); ändert keine Pixel. */
    val dpi: Int = DEFAULT_DPI,
    val tileSize: Int = TILE_SIZE,
    val background: ManifestBackground = ManifestBackground(),
    /** Von unten nach oben; der Inhalt einer Gruppe steht direkt unter ihr. */
    val layers: List<ManifestLayer>,
    val activeLayer: Long,
    /** Gemalt wird auf der Maske der aktiven Ebene. */
    val maskSelected: Boolean = false,
    val nextLayerNumber: Int,
    val nextLayerId: Long,
    val colors: CanvasColors? = null,
    /** Zeichenhilfe der Leinwand (Spec 08 §1); null = nie eingerichtet. */
    val guide: ManifestGuide? = null,
    /** Seitenassistent an (Spec 08 §11). */
    val pageAssist: Boolean = false,
    /** Hintergrundseite; 0 = keine. */
    val backgroundPage: Long = 0,
    /** Animationsassistent an (Spec 08 §6). */
    val animationAssist: Boolean = false,
    /** Einstellungen des Animationsassistenten; null = nie geändert. */
    val animation: ManifestAnimation? = null,
    /** Vordergrund-Frame; 0 = keiner. */
    val foregroundFrame: Long = 0,
    /** 3D-Leinwand (Spec 08 §8): Szene des Lichtstudios; das Netz liegt in [CanvasStore.MODEL]. null = flach. */
    val scene3D: ManifestScene3D? = null,
    /** Farbprofil (Spec 01 §2, [ColorProfile.code]); fehlt in älteren Dateien = sRGB. */
    val colorProfile: String = ColorProfile.Srgb.code,
    /** Bit je Kanal der Ebenen: 8 oder 16 (Tiles dann RGBA16F, siehe tile_codec.h). */
    val bitDepth: Int = 8,
    /** Papier (Spec 13 §3.2); null = keins. */
    val paper: ManifestPaper? = null,
) {
    fun toDocument(): Document = Document(
        id = DocumentId(id),
        width = width,
        height = height,
        layers = layers.map { it.toLayer() },
        activeLayerId = LayerId(activeLayer),
        background = Background(background.color, background.visible),
        nextLayerNumber = nextLayerNumber,
        nextLayerId = nextLayerId,
        maskSelected = maskSelected && layers.any { it.id == activeLayer && it.mask != null },
        pageAssist = pageAssist,
        backgroundPageId = backgroundPage.takeIf { id -> id > 0L && layers.any { it.id == id } }?.let(::LayerId),
        animationAssist = animationAssist && !pageAssist,
        animation = animation?.toSettings() ?: AnimationSettings(),
        foregroundFrameId = foregroundFrame.takeIf { id -> id > 0L && layers.any { it.id == id } }?.let(::LayerId),
        scene3D = scene3D?.toSettings(),
        colorProfile = ColorProfile.of(colorProfile),
        deepColor = bitDepth == 16,
        paper = paper?.toPaper(),
    )

    companion object {
        const val FORMAT = "atelier-canvas"
        /** 2: Gruppen, Masken, Clipping, Alpha-Sperre und Referenz (M2-LY-04). */
        const val VERSION = 2
        const val TILE_SIZE = 256
        const val DEFAULT_DPI = 132
    }
}

@Serializable
data class ManifestBackground(val color: Int = Background.WHITE, val visible: Boolean = true)

/** Papier: [texture] ist der Name einer Körnung, eigene Bilder liegen in der Bildablage der App. */
@Serializable
data class ManifestPaper(
    val texture: String,
    val scale: Float = 1f,
    val strength: Float = 0.6f,
    val tooth: Float = 0.3f,
    val visibility: Float = 0.5f,
) {
    fun toPaper(): Paper? = Paper.of(texture, scale, strength, tooth, visibility)

    companion object {
        fun of(p: Paper) = ManifestPaper(p.texture, p.scale, p.strength, p.tooth, p.visibility)
    }
}

@Serializable
data class ManifestLayer(
    val id: Long,
    val name: String,
    val visible: Boolean = true,
    val opacity: Float = 1f,
    /** [BlendMode.code]; unbekannte Werte werden zu Normal. */
    val blendMode: Int = 0,
    val locked: Boolean = false,
    /** Tile „x_y" → Dateiname unter `layers/<id>/tiles/`; leere Tiles fehlen. */
    val tiles: Map<String, String> = emptyMap(),
    /** true = Gruppe (keine Tiles). */
    val group: Boolean = false,
    /** Gruppe, in der die Ebene liegt; 0 = oberste Ebene. */
    val parent: Long = 0,
    val alphaLock: Boolean = false,
    val clipping: Boolean = false,
    val reference: Boolean = false,
    val collapsed: Boolean = false,
    /** Nur Gruppen: Durchreichen. */
    val passThrough: Boolean = true,
    val mask: ManifestMask? = null,
    /** Folgt der Zeichenhilfe (Assistiertes Zeichnen). */
    val assisted: Boolean = false,
    /** Textebene (Spec 08 §4); die Tiles halten das zuletzt gezeichnete Bild. */
    val text: ManifestText? = null,
    /** Private Ebene: fehlt im Vorschaubild und im Zeitraffer. */
    val privateLayer: Boolean = false,
    /** Haltedauer als Frame im Animationsassistenten. */
    val hold: Int = 0,
    /** Farbmarkierung ([LayerTag.key]); fehlt = keine, Unbekanntes wird ignoriert. */
    val tag: String? = null,
    /** Filterebene (Spec 13 §5.2): Werte statt Tiles; einen unbekannten Filter behält die Ebene unverändert. */
    val filter: ManifestFilter? = null,
) {
    fun toLayer() = Layer(
        id = LayerId(id),
        name = name,
        visible = visible,
        opacity = opacity.coerceIn(0f, 1f),
        blendMode = BlendMode.entries.firstOrNull { it.code == blendMode } ?: BlendMode.Normal,
        locked = locked,
        kind = if (group) LayerKind.Group else LayerKind.Raster,
        parentId = parent.takeIf { it > 0 }?.let(::LayerId),
        alphaLock = alphaLock && !group,
        clipping = clipping && !group,
        reference = reference && !group,
        mask = mask?.takeIf { !group }?.let { LayerMask(LayerId(it.id), it.visible) },
        collapsed = collapsed && group,
        passThrough = passThrough,
        assisted = assisted && !group,
        text = text?.takeIf { !group }?.toContent(),
        isPrivate = privateLayer && !group,
        hold = hold.coerceIn(0, AnimationSettings.MAX_HOLD),
        tag = LayerTag.fromKey(tag),
        filter = filter?.takeIf { !group && text == null }?.let { FilterContent(it.type, it.values) },
    )
}

/** Einstellungen des Animationsassistenten (Spec 08 §6); Wiedergabe als Name, Werte beim Laden begrenzt. */
@Serializable
data class ManifestAnimation(
    val playback: String = PlaybackMode.Loop.name,
    val fps: Int = AnimationSettings.DEFAULT_FPS,
    val onionFrames: Int = 2,
    val onionOpacity: Float = 0.5f,
    val blendPrimary: Boolean = false,
    val previousColor: Int = AnimationSettings.DEFAULT_PREVIOUS,
    val nextColor: Int = AnimationSettings.DEFAULT_NEXT,
) {
    fun toSettings() = AnimationSettings(
        playback = PlaybackMode.entries.firstOrNull { it.name == playback } ?: PlaybackMode.Loop,
        fps = fps.coerceIn(AnimationSettings.MIN_FPS, AnimationSettings.MAX_FPS),
        onionFrames = onionFrames.coerceIn(0, AnimationSettings.MAX_ONION_FRAMES),
        onionOpacity = onionOpacity.coerceIn(0f, 1f),
        blendPrimary = blendPrimary,
        previousColor = previousColor,
        nextColor = nextColor,
    )

    companion object {
        fun of(s: AnimationSettings) = ManifestAnimation(
            s.playback.name, s.fps, s.onionFrames, s.onionOpacity, s.blendPrimary, s.previousColor, s.nextColor,
        )
    }
}

/** Szene einer 3D-Leinwand (Spec 08 §8); Umgebung als Name, Werte beim Laden begrenzt. */
@Serializable
data class ManifestScene3D(
    val lights: List<ManifestLight3D> = Scene3DSettings.DEFAULT_LIGHTS.map(ManifestLight3D::of),
    val environment: String = Environment3D.Studio.name,
    val showEnvironment: Boolean = false,
    val exposure: Float = 1f,
    val yaw: Float = Camera3D().yaw,
    val pitch: Float = Camera3D().pitch,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val fingerPainting: Boolean = false,
) {
    fun toSettings() = Scene3DSettings(
        lights = lights.take(Scene3DSettings.MAX_LIGHTS).map { it.toLight() },
        environment = Environment3D.entries.firstOrNull { it.name == environment } ?: Environment3D.Studio,
        showEnvironment = showEnvironment,
        exposure = exposure.coerceIn(0f, Scene3DSettings.MAX_EXPOSURE),
        camera = Camera3D(
            yaw = yaw,
            pitch = pitch.coerceIn(-Camera3D.MAX_PITCH, Camera3D.MAX_PITCH),
            zoom = zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM),
            panX = panX.coerceIn(-5f, 5f),
            panY = panY.coerceIn(-5f, 5f),
        ),
        fingerPainting = fingerPainting,
    )

    companion object {
        fun of(s: Scene3DSettings) = ManifestScene3D(
            lights = s.lights.map(ManifestLight3D::of),
            environment = s.environment.name,
            showEnvironment = s.showEnvironment,
            exposure = s.exposure,
            yaw = s.camera.yaw,
            pitch = s.camera.pitch,
            zoom = s.camera.zoom,
            panX = s.camera.panX,
            panY = s.camera.panY,
            fingerPainting = s.fingerPainting,
        )
    }
}

@Serializable
data class ManifestLight3D(
    val azimuth: Float = 0f,
    val elevation: Float = 40f,
    val color: Int = 0xFFFFFF,
    val intensity: Float = 1f,
) {
    fun toLight() = Light3D(
        azimuth = azimuth,
        elevation = elevation.coerceIn(-90f, 90f),
        color = color and 0xFFFFFF,
        intensity = intensity.coerceIn(0f, Light3D.MAX_INTENSITY),
    )

    companion object {
        fun of(l: Light3D) = ManifestLight3D(l.azimuth, l.elevation, l.color, l.intensity)
    }
}

/** Ebenenmaske (Spec 04 §4): Tiles unter `layers/<id>/tiles/` mit der Id der Maske. */
@Serializable
data class ManifestMask(
    val id: Long,
    val visible: Boolean = true,
    val tiles: Map<String, String> = emptyMap(),
)

/** Inhalt einer Filterebene, siehe [FilterContent]. */
@Serializable
data class ManifestFilter(val type: String, val values: Map<String, List<Float>> = emptyMap())

/**
 * Inhalt einer Textebene (Spec 08 §4); Ausrichtung und Schreibrichtung als Name. Der Grundstil steht flach wie vor
 * Spec 13 §7.4, damit ältere App-Versionen ihn weiter lesen; sie kennen nur [bold], den genauen Schnitt nennt [weight].
 */
@Serializable
data class ManifestText(
    val text: String = "",
    val font: String = TextContent.DEFAULT_FONT,
    val sizePt: Float = TextContent.DEFAULT_SIZE_PT,
    val color: Int = 0xFF000000.toInt(),
    val align: String = TextAlign.Left.name,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val outline: Boolean = false,
    val uppercase: Boolean = false,
    val tracking: Float = 0f,
    val lineSpacing: Float = 1f,
    val baseline: Float = 0f,
    val x: Float = 0f,
    val y: Float = 0f,
    val wrapWidth: Float = 0f,
    val weight: Int? = null,
    val kerning: Float = 0f,
    val direction: String = TextDirection.Auto.name,
    val vertical: Boolean = false,
    val runs: List<ManifestTextRun> = emptyList(),
) {
    fun toContent(): TextContent {
        val content = TextContent(
            text = text,
            font = font,
            sizePt = sizePt.coerceIn(TextContent.MIN_SIZE_PT, TextContent.MAX_SIZE_PT),
            color = color,
            align = TextAlign.entries.firstOrNull { it.name == align } ?: TextAlign.Left,
            weight = weight?.coerceIn(1, 1000) ?: if (bold) TextContent.BOLD else TextContent.NORMAL,
            italic = italic,
            underline = underline,
            outline = outline,
            uppercase = uppercase,
            tracking = tracking,
            lineSpacing = lineSpacing.coerceIn(0.5f, 4f),
            baseline = baseline,
            kerning = kerning,
            x = x,
            y = y,
            wrapWidth = wrapWidth.coerceAtLeast(0f),
            direction = TextDirection.entries.firstOrNull { it.name == direction } ?: TextDirection.Auto,
            vertical = vertical,
        )
        return content.copy(runs = TextContent.cleanRuns(text.length, content.style, runs.map { it.toRun() }))
    }

    companion object {
        fun of(t: TextContent) = ManifestText(
            t.text, t.font, t.sizePt, t.color, t.align.name, t.style.bold, t.italic, t.underline, t.outline, t.uppercase,
            t.tracking, t.lineSpacing, t.baseline, t.x, t.y, t.wrapWidth,
            weight = t.weight.takeIf { it != if (t.style.bold) TextContent.BOLD else TextContent.NORMAL },
            kerning = t.kerning, direction = t.direction.name, vertical = t.vertical, runs = t.runs.map(ManifestTextRun::of),
        )
    }
}

/** Zeichenbereich einer Textebene mit eigenem Stil (Spec 13 §7.4). */
@Serializable
data class ManifestTextRun(
    val start: Int,
    val end: Int,
    val font: String = TextContent.DEFAULT_FONT,
    val sizePt: Float = TextContent.DEFAULT_SIZE_PT,
    val color: Int = 0xFF000000.toInt(),
    val weight: Int = TextContent.NORMAL,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val outline: Boolean = false,
    val uppercase: Boolean = false,
    val tracking: Float = 0f,
    val baseline: Float = 0f,
    val kerning: Float = 0f,
) {
    fun toRun() = TextRun(
        start, end,
        TextStyle(
            font, sizePt.coerceIn(TextContent.MIN_SIZE_PT, TextContent.MAX_SIZE_PT), color, weight.coerceIn(1, 1000), italic,
            underline, outline, uppercase, tracking, baseline, kerning,
        ),
    )

    companion object {
        fun of(r: TextRun) = with(r.style) {
            ManifestTextRun(
                r.start, r.end, font, sizePt, color, weight, italic, underline, outline, uppercase, tracking, baseline, kerning,
            )
        }
    }
}

/** Zeichenhilfe (Spec 08 §1): Typ und Symmetrie als Codes, Fluchtpunkte als x/y-Paare in Leinwandpixeln. */
@Serializable
data class ManifestGuide(
    val enabled: Boolean = false,
    val type: Int = GuideType.Grid.code,
    val hue: Float = DrawingGuide.DEFAULT_HUE,
    val opacity: Float = 0.6f,
    val thickness: Float = 0.3f,
    val gridSize: Float = DrawingGuide.DEFAULT_GRID,
    val origin: List<Float>? = null,
    val rotation: Float = 0f,
    val vanishing: List<Float> = emptyList(),
    val symmetry: Int = 0,
    val rotational: Boolean = false,
    /** Segmente der Radialsymmetrie; fehlt in älteren Dateien = 8. */
    val sectors: Int = DrawingGuide.DEFAULT_SECTORS,
) {
    fun toGuide() = DrawingGuide(
        enabled = enabled,
        type = GuideType.entries.firstOrNull { it.code == type } ?: GuideType.Grid,
        hue = hue.coerceIn(0f, 360f),
        opacity = opacity.coerceIn(0f, 1f),
        thickness = thickness.coerceIn(0f, 1f),
        gridSize = gridSize.coerceIn(DrawingGuide.MIN_GRID, DrawingGuide.MAX_GRID),
        origin = origin?.takeIf { it.size == 2 }?.let { GuidePoint(it[0], it[1]) },
        rotation = rotation,
        vanishing = vanishing.chunked(2).filter { it.size == 2 }.take(DrawingGuide.MAX_VANISHING).map { GuidePoint(it[0], it[1]) },
        symmetry = SymmetryMode.entries.firstOrNull { it.code == symmetry } ?: SymmetryMode.Vertical,
        rotational = rotational,
    ).withSectors(sectors)

    companion object {
        fun of(guide: DrawingGuide) = ManifestGuide(
            enabled = guide.enabled,
            type = guide.type.code,
            hue = guide.hue,
            opacity = guide.opacity,
            thickness = guide.thickness,
            gridSize = guide.gridSize,
            origin = guide.origin?.let { listOf(it.x, it.y) },
            rotation = guide.rotation,
            vanishing = guide.vanishing.flatMap { listOf(it.x, it.y) },
            symmetry = guide.symmetry.code,
            rotational = guide.rotational,
            sectors = guide.sectors,
        )
    }
}

/**
 * Farben der Leinwand (Spec 05 §1: Verlauf pro Kunstwerk): Primär- und Sekundärfarbe als Farbton (0..360),
 * Sättigung und Helligkeit, dazu der Verlauf als ARGB, neueste zuerst.
 */
@Serializable
data class CanvasColors(
    val primary: List<Float>,
    val secondary: List<Float>,
    val history: List<Int> = emptyList(),
)

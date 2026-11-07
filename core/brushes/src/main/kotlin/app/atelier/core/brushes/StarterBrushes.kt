package app.atelier.core.brushes

import app.atelier.engine.BrushStyle
import app.atelier.engine.BrushTool
import app.atelier.engine.Curve
import app.atelier.engine.GrainMode
import app.atelier.engine.Modulation
import app.atelier.engine.PenDynamics
import app.atelier.engine.RenderMode
import app.atelier.engine.Taper

/**
 * Die 30 Startpinsel in sechs Sets (Spec 03 §1, Roadmap M1-BR-06): eigene Namen, eigene Parameter, Bilder aus
 * [BrushTextures]. Ids sind fest („start-…"), damit Speicherstände und das spätere Zurücksetzen sie wiederfinden.
 */
object StarterBrushes {
    const val DEFAULT_PAINT = "start-zeichenfeder"
    const val DEFAULT_SMUDGE = "start-weiche-airbrush"
    const val DEFAULT_ERASE = "start-harte-airbrush"

    private class SetBuilder(val id: String, val name: String) {
        val brushes = mutableListOf<Brush>()

        fun brush(
            slug: String,
            name: String,
            size: Float,
            shape: String? = null,
            grain: String? = null,
            opacity: Float = 1f,
            previewScale: Float = 1f,
            style: BrushStyle,
        ) {
            brushes += Brush("start-$slug", name, style, shape, grain, size, opacity, previewScale)
        }
    }

    private fun sizeRange(min: Float) = PenDynamics.sizeRange(min)

    /** Bleistift und Kohle: geneigt breiter und heller (Schattieren mit der Flanke), leichter Druck heller. */
    private fun pencil(min: Float) = PenDynamics(
        size = Modulation(pressure = 1f - min, tilt = -0.8f),
        flow = Modulation(pressure = 0.4f, tilt = 0.5f),
    )

    /** Airbrush: Größe fest, Farbmenge folgt dem Druck mit weichem Einsatz. */
    private val airbrush = PenDynamics(
        size = Modulation(),
        flow = Modulation(pressure = 1f, pressureCurve = Curve(listOf(0f, 0f, 0.5f, 0.25f, 1f, 1f))),
    )

    private val inkTaper = Taper(start = 0.3f, end = 0.4f, size = 1f)
    private val brushPenTaper = Taper(start = 0.5f, end = 0.6f, size = 1f)

    private fun sets(): List<SetBuilder> = listOf(
        SetBuilder("start-set-skizze", "Skizze").apply {
            brush("hb-bleistift", "HB-Bleistift", 0.08f, grain = "papier", opacity = 0.9f,
                style = BrushStyle(spacing = 0.08f, hardness = 0.9f, flow = 0.85f, dynamics = pencil(0.5f),
                    grainDepth = 0.9f, streamLine = 0.1f))
            brush("6b-bleistift", "6B-Bleistift", 0.14f, grain = "papier",
                style = BrushStyle(spacing = 0.06f, hardness = 0.7f, flow = 0.7f, dynamics = pencil(0.35f)))
            brush("roetelstift", "Rötelstift", 0.16f, shape = "kreide", grain = "papier",
                style = BrushStyle(spacing = 0.1f, flow = 0.8f, dynamics = sizeRange(0.5f), rotation = 1f))
            brush("technischer-stift", "Technischer Stift", 0.07f,
                style = BrushStyle(spacing = 0.05f, hardness = 1f, dynamics = sizeRange(1f), streamLine = 0.3f))
            brush("druckbleistift", "Druckbleistift", 0.05f, grain = "papier",
                style = BrushStyle(spacing = 0.05f, hardness = 0.95f, dynamics = sizeRange(0.7f), grainDepth = 0.5f))
        },
        SetBuilder("start-set-tusche", "Tusche").apply {
            brush("zeichenfeder", "Zeichenfeder", 0.12f,
                style = BrushStyle(spacing = 0.04f, hardness = 1f, dynamics = sizeRange(0.1f), streamLine = 0.35f,
                    pressureTaper = inkTaper, touchTaper = inkTaper))
            brush("pinselstift", "Pinselstift", 0.2f,
                style = BrushStyle(spacing = 0.03f, hardness = 0.95f, dynamics = sizeRange(0.05f), streamLine = 0.25f,
                    pressureTaper = brushPenTaper, touchTaper = brushPenTaper))
            brush("fineliner", "Fineliner", 0.06f,
                style = BrushStyle(spacing = 0.04f, hardness = 1f, dynamics = sizeRange(1f), streamLine = 0.2f))
            brush("trockene-tusche", "Trockene Tusche", 0.18f, grain = "rauh",
                style = BrushStyle(spacing = 0.04f, hardness = 0.9f, dynamics = sizeRange(0.3f), grainDepth = 0.8f,
                    pressureTaper = Taper(start = 0.2f, end = 0.3f), touchTaper = Taper(start = 0.2f, end = 0.3f)))
            brush("kalligrafie", "Kalligrafie", 0.22f, shape = "feder45",
                style = BrushStyle(spacing = 0.02f, dynamics = sizeRange(0.4f), streamLine = 0.3f))
        },
        SetBuilder("start-set-malen", "Malen").apply {
            brush("oelborste", "Ölborste", 0.3f, shape = "borste", grain = "leinwand",
                style = BrushStyle(spacing = 0.03f, rotation = 1f, grainDepth = 0.4f, dynamics = sizeRange(0.6f)))
            brush("gouache", "Gouache", 0.3f, shape = "fleck", grain = "papier",
                style = BrushStyle(spacing = 0.06f, flow = 0.9f, rotation = 1f, grainDepth = 0.3f, dynamics = sizeRange(0.6f)))
            brush("aquarell", "Aquarell", 0.35f, grain = "papier", opacity = 0.8f,
                style = BrushStyle(spacing = 0.05f, hardness = 0f, flow = 0.45f,
                    dynamics = sizeRange(0.6f).copy(flow = Modulation(pressure = 0.6f)),
                    renderMode = RenderMode.LightGlaze, grainDepth = 0.6f))
            brush("flachpinsel", "Flachpinsel", 0.3f, shape = "flach", grain = "leinwand",
                style = BrushStyle(spacing = 0.02f, flow = 0.9f, rotation = 1f, grainDepth = 0.3f, dynamics = sizeRange(0.7f)))
            brush("spachtel", "Spachtel", 0.35f, shape = "flach",
                style = BrushStyle(spacing = 0.015f, flow = 0.6f, rotation = 1f, dynamics = sizeRange(0.8f),
                    renderMode = RenderMode.IntenseBlending))
        },
        SetBuilder("start-set-airbrush", "Airbrush").apply {
            brush("weiche-airbrush", "Weiche Airbrush", 0.45f, opacity = 0.8f,
                style = BrushStyle(spacing = 0.05f, hardness = 0f, flow = 0.08f, dynamics = airbrush,
                    renderMode = RenderMode.UniformBlending))
            brush("mittlere-airbrush", "Mittlere Airbrush", 0.35f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.5f, flow = 0.15f, dynamics = airbrush,
                    renderMode = RenderMode.UniformBlending))
            brush("harte-airbrush", "Harte Airbrush", 0.25f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.95f, dynamics = sizeRange(1f)))
            brush("spruehdose", "Sprühdose", 0.35f, shape = "spritzer",
                style = BrushStyle(spacing = 0.3f, flow = 0.8f, dynamics = sizeRange(1f), scatter = 1f,
                    jitterLateral = 0.3f, count = 3))
            brush("feiner-nebel", "Feiner Nebel", 0.7f, opacity = 0.7f,
                style = BrushStyle(spacing = 0.05f, hardness = 0f, flow = 0.03f, dynamics = sizeRange(1f),
                    jitterLateral = 0.2f, renderMode = RenderMode.UniformBlending))
        },
        SetBuilder("start-set-struktur", "Struktur").apply {
            brush("schwammtupfer", "Schwammtupfer", 0.3f, shape = "tupfer",
                style = BrushStyle(spacing = 0.4f, scatter = 1f, jitterLateral = 0.2f, randomized = true,
                    dynamics = sizeRange(0.7f)))
            brush("leinwandstruktur", "Leinwandstruktur", 0.45f, grain = "leinwand",
                style = BrushStyle(spacing = 0.05f, hardness = 0.3f, flow = 0.7f, dynamics = sizeRange(0.8f)))
            brush("rauputz", "Rauputz", 0.35f, shape = "fleck", grain = "rauh",
                style = BrushStyle(spacing = 0.25f, scatter = 1f, dynamics = sizeRange(0.8f), grainMode = GrainMode.Moving))
            brush("gras", "Gras", 0.3f, shape = "halm",
                style = BrushStyle(spacing = 0.2f, count = 4, countJitter = 0.5f, jitterLateral = 0.6f,
                    scatter = 0.08f, dynamics = sizeRange(0.6f)))
            brush("punkte", "Punkte", 0.1f, previewScale = 0.7f,
                style = BrushStyle(spacing = 1.5f, hardness = 1f, dynamics = sizeRange(1f)))
        },
        SetBuilder("start-set-kohle-kreide", "Kohle und Kreide").apply {
            brush("zeichenkohle", "Zeichenkohle", 0.2f, shape = "kreide", grain = "kohle",
                style = BrushStyle(spacing = 0.06f, flow = 0.8f, rotation = 1f, dynamics = pencil(0.6f)))
            brush("weiche-kohle", "Weiche Kohle", 0.3f, grain = "kohle",
                style = BrushStyle(spacing = 0.05f, hardness = 0.2f, flow = 0.5f, dynamics = sizeRange(0.6f),
                    grainDepth = 0.9f, renderMode = RenderMode.IntenseGlaze))
            brush("pastellkreide", "Pastellkreide", 0.22f, shape = "kreide", grain = "papier",
                style = BrushStyle(spacing = 0.08f, flow = 0.9f, rotation = 1f, scatter = 0.1f, dynamics = sizeRange(0.6f)))
            brush("oelkreide", "Ölkreide", 0.2f, shape = "kreide", grain = "rauh",
                style = BrushStyle(spacing = 0.04f, rotation = 1f, grainDepth = 0.5f, dynamics = sizeRange(0.7f)))
            brush("graphitblock", "Graphitblock", 0.3f, shape = "flach", grain = "papier",
                style = BrushStyle(spacing = 0.04f, flow = 0.7f, rotation = 1f, grainDepth = 0.9f, dynamics = sizeRange(0.7f)))
        },
    )

    /** Alle Startpinsel nach Id. */
    val brushes: Map<String, Brush> by lazy { sets().flatMap { it.brushes }.associateBy { it.id } }

    /** Frische Bibliothek mit allen Startpinseln (erster Start, unlesbare Datei). */
    fun library(): BrushLibrary {
        val sets = sets()
        return BrushLibrary(
            sets = sets.map { s -> BrushSet(s.id, s.name, s.brushes.map { it.id }) },
            brushes = sets.flatMap { it.brushes }.associateBy { it.id },
            selected = mapOf(
                BrushTool.Paint to DEFAULT_PAINT,
                BrushTool.Smudge to DEFAULT_SMUDGE,
                BrushTool.Erase to DEFAULT_ERASE,
            ),
        )
    }
}

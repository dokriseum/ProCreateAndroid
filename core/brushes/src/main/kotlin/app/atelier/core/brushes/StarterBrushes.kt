package app.atelier.core.brushes

import app.atelier.engine.BrushStyle
import app.atelier.engine.ColorDynamics
import app.atelier.engine.ColorJitter
import app.atelier.engine.ColorResponse
import app.atelier.engine.SpeedDynamics
import app.atelier.engine.WetMix
import app.atelier.engine.BrushTool
import app.atelier.engine.Curve
import app.atelier.engine.GrainMode
import app.atelier.engine.Modulation
import app.atelier.engine.PenDynamics
import app.atelier.engine.RenderMode
import app.atelier.engine.Taper

/**
 * Die 150 Startpinsel in 18 Sets (Spec 03 §1): eigene Namen, eigene Parameter, Bilder aus [BrushTextures]. Ids sind
 * fest („start-…"), damit Speicherstände und das Zurücksetzen sie wiederfinden. Jeder Pinsel trägt den Stand, mit
 * dem er dazukam ([LEVEL]): 1 = die ersten 30 (M1-BR-06), 2 = M2-BR-09. Bestehende Bibliotheken bekommen neue
 * Startpinsel über [upgrade], ohne dass gelöschte zurückkehren.
 */
object StarterBrushes {
    const val DEFAULT_PAINT = "start-zeichenfeder"
    const val DEFAULT_SMUDGE = "start-weiche-airbrush"
    const val DEFAULT_ERASE = "start-harte-airbrush"

    /** Aktueller Stand der Startpinsel. */
    const val LEVEL = 2

    private class SetBuilder(val id: String, val name: String, val since: Int = 1) {
        val brushes = mutableListOf<Brush>()
        val levels = mutableMapOf<String, Int>()

        fun brush(
            slug: String,
            name: String,
            size: Float,
            shape: String? = null,
            grain: String? = null,
            opacity: Float = 1f,
            previewScale: Float = 1f,
            since: Int = this.since,
            style: BrushStyle,
        ) {
            brushes += Brush("start-$slug", name, style, shape, grain, size, opacity, previewScale)
            levels["start-$slug"] = since
        }
    }

    // --- Bausteine -------------------------------------------------------------------------------------------

    private fun stamp(hue: Float = 0f, saturation: Float = 0f, brightness: Float = 0f, darkness: Float = 0f, secondary: Float = 0f) =
        ColorDynamics(stamp = ColorJitter(hue, saturation, brightness, darkness, secondary))

    private fun wet(pull: Float, dilution: Float = 0f, charge: Float = 0f, blur: Float = 0f, grade: Float = 0f) =
        WetMix(pull = pull, dilution = dilution, charge = charge, blur = blur, grade = grade)

    /** Leuchten: weich, additiv, mit hellem Kern. */
    private fun glow(flow: Float) = BrushStyle(spacing = 0.06f, hardness = 0f, flow = flow, renderMode = RenderMode.IntenseGlaze,
        dynamics = PenDynamics(size = Modulation(pressure = 0.5f)))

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

    private fun sets(): List<SetBuilder> = firstSets().also { first ->
        fun extend(id: String, block: SetBuilder.() -> Unit) = first.first { it.id == id }.block()
        extend("start-set-skizze") {
            brush("graphitstift", "Graphitstift", 0.1f, grain = "papier", since = 2,
                style = BrushStyle(spacing = 0.07f, hardness = 0.85f, flow = 0.8f, dynamics = pencil(0.45f), grainDepth = 0.8f))
            brush("schraffurstift", "Schraffurstift", 0.09f, grain = "linien", since = 2,
                style = BrushStyle(spacing = 0.06f, hardness = 0.9f, flow = 0.75f, dynamics = pencil(0.6f), grainDepth = 0.6f))
            brush("vorzeichenstift", "Vorzeichenstift", 0.08f, grain = "papier", opacity = 0.5f, since = 2,
                style = BrushStyle(spacing = 0.08f, hardness = 0.8f, flow = 0.6f, dynamics = pencil(0.6f), streamLine = 0.2f))
        }
        extend("start-set-tusche") {
            brush("federkiel", "Federkiel", 0.1f, since = 2,
                style = BrushStyle(spacing = 0.03f, hardness = 1f, dynamics = sizeRange(0f), streamLine = 0.3f,
                    pressureTaper = Taper(start = 0.4f, end = 0.6f, tip = 0f), touchTaper = Taper(start = 0.4f, end = 0.6f)))
            brush("tuschepinsel", "Tuschepinsel", 0.24f, shape = "borste", since = 2,
                style = BrushStyle(spacing = 0.02f, rotation = 1f, dynamics = sizeRange(0.05f), pressureTaper = brushPenTaper,
                    touchTaper = brushPenTaper))
            brush("marker", "Marker", 0.18f, opacity = 0.8f, since = 2,
                style = BrushStyle(spacing = 0.04f, hardness = 0.85f, dynamics = sizeRange(1f), renderMode = RenderMode.LightGlaze))
        }
        extend("start-set-malen") {
            brush("acryl", "Acryl", 0.3f, shape = "borste", grain = "leinwand", since = 2,
                style = BrushStyle(spacing = 0.03f, rotation = 1f, flow = 0.9f, grainDepth = 0.5f, dynamics = sizeRange(0.6f),
                    wetMix = wet(pull = 0.2f, charge = 0.6f)))
            brush("impasto", "Impasto", 0.35f, shape = "flach", since = 2,
                style = BrushStyle(spacing = 0.015f, rotation = 1f, dynamics = sizeRange(0.8f), renderMode = RenderMode.IntenseBlending,
                    wetMix = wet(pull = 0.35f, grade = 0.3f)))
            brush("nasser-pinsel", "Nasser Pinsel", 0.35f, since = 2,
                style = BrushStyle(spacing = 0.03f, hardness = 0.4f, dynamics = sizeRange(0.5f), wetMix = wet(pull = 0.6f, charge = 0.4f)))
        }
        extend("start-set-airbrush") {
            brush("feine-airbrush", "Feine Airbrush", 0.12f, since = 2,
                style = BrushStyle(spacing = 0.05f, hardness = 0.2f, flow = 0.2f, dynamics = airbrush, renderMode = RenderMode.UniformBlending))
            brush("strukturierte-airbrush", "Strukturierte Airbrush", 0.4f, grain = "rauh", since = 2,
                style = BrushStyle(spacing = 0.05f, hardness = 0f, flow = 0.1f, grainDepth = 0.8f, dynamics = airbrush,
                    renderMode = RenderMode.UniformBlending))
            brush("spruehnebel-grob", "Grober Sprühnebel", 0.6f, shape = "spritzer", since = 2,
                style = BrushStyle(spacing = 0.15f, flow = 0.5f, scatter = 1f, jitterLateral = 0.5f, count = 4, dynamics = sizeRange(1f)))
        }
        extend("start-set-struktur") {
            brush("beton", "Beton", 0.45f, grain = "beton", since = 2,
                style = BrushStyle(spacing = 0.05f, hardness = 0.4f, flow = 0.8f, grainDepth = 1f, dynamics = sizeRange(0.8f)))
            brush("holzmaserung", "Holzmaserung", 0.45f, grain = "holz", since = 2,
                style = BrushStyle(spacing = 0.04f, hardness = 0.5f, flow = 0.8f, grainDepth = 0.9f, dynamics = sizeRange(0.8f)))
            brush("stoffstruktur", "Stoffstruktur", 0.45f, grain = "stoff", since = 2,
                style = BrushStyle(spacing = 0.05f, hardness = 0.4f, flow = 0.75f, grainDepth = 0.8f, dynamics = sizeRange(0.8f)))
        }
        extend("start-set-kohle-kreide") {
            brush("kohlestift", "Kohlestift", 0.14f, shape = "brocken", grain = "kohle", since = 2,
                style = BrushStyle(spacing = 0.06f, rotation = 1f, scatter = 0.2f, dynamics = pencil(0.5f)))
            brush("wachskreide", "Wachskreide", 0.2f, shape = "brocken", grain = "rauh", since = 2,
                style = BrushStyle(spacing = 0.05f, rotation = 1f, grainDepth = 0.7f, dynamics = sizeRange(0.7f)))
            brush("grobe-kreide", "Grobe Kreide", 0.3f, shape = "kreide", grain = "beton", since = 2,
                style = BrushStyle(spacing = 0.08f, rotation = 1f, scatter = 0.2f, grainDepth = 0.9f, dynamics = sizeRange(0.6f)))
        }
    } + newSets()

    private fun newSets(): List<SetBuilder> = listOf(
        SetBuilder("start-set-zeichnen", "Zeichnen", since = 2).apply {
            brush("kugelschreiber", "Kugelschreiber", 0.05f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.95f, flow = 0.85f, dynamics = sizeRange(0.6f), streamLine = 0.25f))
            brush("filzstift", "Filzstift", 0.12f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.9f, dynamics = sizeRange(1f), renderMode = RenderMode.LightGlaze))
            brush("buntstift", "Buntstift", 0.1f, grain = "papier",
                style = BrushStyle(spacing = 0.06f, hardness = 0.85f, flow = 0.75f, grainDepth = 0.9f, dynamics = pencil(0.5f)))
            brush("farbstift-hart", "Harter Farbstift", 0.07f, grain = "papier",
                style = BrushStyle(spacing = 0.05f, hardness = 0.95f, flow = 0.7f, grainDepth = 0.7f, dynamics = pencil(0.7f)))
            brush("kreidestift", "Kreidestift", 0.12f, shape = "kreide", grain = "papier",
                style = BrushStyle(spacing = 0.07f, rotation = 1f, flow = 0.85f, dynamics = pencil(0.5f)))
            brush("konturstift", "Konturstift", 0.09f,
                style = BrushStyle(spacing = 0.03f, hardness = 1f, dynamics = sizeRange(0.4f), streamLine = 0.5f,
                    pressureTaper = Taper(start = 0.15f, end = 0.2f)))
            brush("gelstift", "Gelstift", 0.07f,
                style = BrushStyle(spacing = 0.03f, hardness = 1f, dynamics = sizeRange(0.8f), streamLine = 0.3f))
            brush("feiner-marker", "Feiner Marker", 0.08f, opacity = 0.85f,
                style = BrushStyle(spacing = 0.04f, hardness = 0.9f, dynamics = sizeRange(1f), renderMode = RenderMode.LightGlaze))
        },
        SetBuilder("start-set-kuenstlerisch", "Künstlerisch", since = 2).apply {
            brush("pointillismus", "Pointillismus", 0.12f, previewScale = 0.8f,
                style = BrushStyle(spacing = 1.2f, hardness = 0.9f, jitterLateral = 0.6f, dynamics = sizeRange(0.8f),
                    colorDynamics = stamp(hue = 0.08f, brightness = 0.2f, darkness = 0.2f)))
            brush("expressiv", "Expressiv", 0.35f, shape = "borste", grain = "leinwand",
                style = BrushStyle(spacing = 0.04f, rotation = 1f, scatter = 0.15f, jitterLateral = 0.1f, dynamics = sizeRange(0.4f),
                    colorDynamics = ColorDynamics(stroke = ColorJitter(hue = 0.05f, brightness = 0.15f))))
            brush("impressionist", "Impressionist", 0.3f, shape = "fleck",
                style = BrushStyle(spacing = 0.35f, scatter = 0.6f, jitterLateral = 0.3f, dynamics = sizeRange(0.6f),
                    colorDynamics = stamp(hue = 0.05f, saturation = 0.2f, brightness = 0.25f)))
            brush("pastos", "Pastos", 0.35f, shape = "borste",
                style = BrushStyle(spacing = 0.02f, rotation = 1f, dynamics = sizeRange(0.7f), renderMode = RenderMode.IntenseBlending,
                    wetMix = wet(pull = 0.4f, charge = 0.5f, grade = 0.2f)))
            brush("kubist", "Kubist", 0.25f, shape = "quadrat",
                style = BrushStyle(spacing = 0.6f, scatter = 0.25f, randomized = true, dynamics = sizeRange(0.7f),
                    colorDynamics = stamp(brightness = 0.2f, darkness = 0.2f)))
            brush("spachteltechnik", "Spachteltechnik", 0.4f, shape = "flach",
                style = BrushStyle(spacing = 0.03f, rotation = 1f, scatter = 0.1f, dynamics = sizeRange(0.9f),
                    renderMode = RenderMode.IntenseBlending, wetMix = wet(pull = 0.5f)))
            brush("lasurpinsel", "Lasurpinsel", 0.4f, opacity = 0.6f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.3f, flow = 0.5f, renderMode = RenderMode.LightGlaze, dynamics = sizeRange(0.6f)))
            brush("trockenpinsel", "Trockenpinsel", 0.3f, shape = "borste", grain = "rauh",
                style = BrushStyle(spacing = 0.03f, rotation = 1f, flow = 0.6f, grainDepth = 1f, dynamics = sizeRange(0.7f)))
        },
        SetBuilder("start-set-kalligrafie", "Kalligrafie", since = 2).apply {
            brush("breitfeder", "Breitfeder", 0.2f, shape = "flach",
                style = BrushStyle(spacing = 0.015f, dynamics = sizeRange(0.6f), streamLine = 0.3f))
            brush("spitzfeder", "Spitzfeder", 0.1f,
                style = BrushStyle(spacing = 0.03f, hardness = 1f, dynamics = sizeRange(0f), streamLine = 0.4f,
                    pressureTaper = Taper(start = 0.25f, end = 0.35f)))
            brush("pinselschrift", "Pinselschrift", 0.18f,
                style = BrushStyle(spacing = 0.02f, hardness = 0.98f, dynamics = sizeRange(0.03f), streamLine = 0.45f,
                    pressureTaper = brushPenTaper, touchTaper = brushPenTaper))
            brush("monoline", "Monoline", 0.08f,
                style = BrushStyle(spacing = 0.03f, hardness = 1f, dynamics = sizeRange(1f), streamLine = 0.5f))
            brush("kanzleifeder", "Kanzleifeder", 0.22f, shape = "feder45", grain = "papier",
                style = BrushStyle(spacing = 0.015f, grainDepth = 0.3f, dynamics = sizeRange(0.5f), streamLine = 0.3f))
            brush("tuschepinsel-asiatisch", "Asiatischer Pinsel", 0.3f, shape = "borste",
                style = BrushStyle(spacing = 0.015f, rotation = 1f, dynamics = sizeRange(0f), streamLine = 0.3f,
                    pressureTaper = Taper(start = 0.5f, end = 0.8f), wetMix = wet(pull = 0f, dilution = 0.1f)))
            brush("gotische-feder", "Gotische Feder", 0.24f, shape = "flach",
                style = BrushStyle(spacing = 0.015f, rotation = 0f, dynamics = sizeRange(0.8f), streamLine = 0.3f))
            brush("schreibschrift", "Schreibschrift", 0.1f,
                style = BrushStyle(spacing = 0.03f, hardness = 1f, dynamics = sizeRange(0.3f), streamLine = 0.6f, stabilization = 0.2f))
            brush("filzkalligrafie", "Filzkalligrafie", 0.2f, shape = "feder45", opacity = 0.9f,
                style = BrushStyle(spacing = 0.02f, dynamics = sizeRange(0.8f), renderMode = RenderMode.LightGlaze, streamLine = 0.3f))
        },
        SetBuilder("start-set-abstrakt", "Abstrakt", since = 2).apply {
            brush("farbwirbel", "Farbwirbel", 0.3f, shape = "fleck",
                style = BrushStyle(spacing = 0.1f, scatter = 0.5f, dynamics = sizeRange(0.6f),
                    colorDynamics = ColorDynamics(stroke = ColorJitter(hue = 0.5f), stamp = ColorJitter(hue = 0.1f))))
            brush("konfetti", "Konfetti", 0.15f, shape = "quadrat", previewScale = 0.8f,
                style = BrushStyle(spacing = 0.8f, scatter = 1f, jitterLateral = 1f, count = 3, randomized = true,
                    dynamics = sizeRange(1f), colorDynamics = stamp(hue = 1f)))
            brush("zickzack", "Zickzack", 0.08f,
                style = BrushStyle(spacing = 0.05f, hardness = 1f, jitterLateral = 1f, dynamics = sizeRange(1f)))
            brush("farbrauschen", "Farbrauschen", 0.4f, grain = "rauh",
                style = BrushStyle(spacing = 0.06f, hardness = 0.3f, grainDepth = 1f, dynamics = sizeRange(0.8f),
                    colorDynamics = stamp(hue = 0.3f, brightness = 0.3f)))
            brush("streifen", "Streifen", 0.3f, shape = "schraffur",
                style = BrushStyle(spacing = 0.05f, rotation = 1f, dynamics = sizeRange(0.8f)))
            brush("geometrie", "Geometrie", 0.25f, shape = "ring",
                style = BrushStyle(spacing = 0.7f, scatter = 0.1f, dynamics = sizeRange(0.4f), speedDynamics = SpeedDynamics(jitterSize = 0.6f)))
            brush("klecksmuster", "Klecksmuster", 0.3f, shape = "fleck",
                style = BrushStyle(spacing = 0.5f, scatter = 1f, jitterLateral = 0.5f, dynamics = sizeRange(0.5f),
                    colorDynamics = stamp(secondary = 0.5f)))
            brush("netz", "Netz", 0.4f, grain = "raster",
                style = BrushStyle(spacing = 0.05f, hardness = 0.5f, grainDepth = 1f, dynamics = sizeRange(0.8f)))
            brush("farbverlauf", "Farbverlauf", 0.35f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.2f, dynamics = sizeRange(0.8f),
                    colorDynamics = ColorDynamics(pressure = ColorResponse(secondary = 1f))))
        },
        SetBuilder("start-set-elemente", "Elemente", since = 2).apply {
            brush("wolken", "Wolken", 0.5f, shape = "wolke",
                style = BrushStyle(spacing = 0.3f, flow = 0.4f, scatter = 1f, jitterLateral = 0.4f, randomized = true,
                    dynamics = sizeRange(0.5f), renderMode = RenderMode.UniformBlending))
            brush("regen", "Regen", 0.25f, shape = "tropfen",
                style = BrushStyle(spacing = 0.5f, rotation = 1f, jitterLateral = 1f, count = 3, dynamics = sizeRange(0.5f),
                    speedDynamics = SpeedDynamics(jitterSize = 0.5f, jitterOpacity = 0.5f)))
            brush("schnee", "Schnee", 0.15f, previewScale = 0.8f,
                style = BrushStyle(spacing = 0.6f, hardness = 0.6f, jitterLateral = 1f, count = 4, dynamics = sizeRange(1f),
                    speedDynamics = SpeedDynamics(jitterSize = 0.7f)))
            brush("feuer", "Feuer", 0.35f, shape = "funke",
                style = BrushStyle(spacing = 0.1f, flow = 0.5f, scatter = 0.3f, renderMode = RenderMode.IntenseGlaze, dynamics = sizeRange(0.4f),
                    colorDynamics = ColorDynamics(pressure = ColorResponse(hue = 0.15f), stamp = ColorJitter(hue = 0.05f, brightness = 0.3f))))
            brush("rauch", "Rauch", 0.6f, shape = "wolke", opacity = 0.7f,
                style = BrushStyle(spacing = 0.15f, flow = 0.15f, scatter = 1f, randomized = true, dynamics = sizeRange(0.6f),
                    renderMode = RenderMode.UniformBlending, wetMix = wet(pull = 0.3f, blur = 0.5f)))
            brush("wellen", "Wellen", 0.25f,
                style = BrushStyle(spacing = 0.04f, hardness = 0.8f, jitterLateral = 0.15f, dynamics = sizeRange(0.4f),
                    pressureTaper = Taper(start = 0.3f, end = 0.3f)))
            brush("blitz", "Blitz", 0.06f, previewScale = 0.35f,
                style = BrushStyle(spacing = 0.04f, hardness = 1f, jitterLateral = 0.35f, dynamics = sizeRange(0.6f),
                    pressureTaper = Taper(end = 0.6f)))
            brush("sterne", "Sterne", 0.15f, shape = "stern",
                style = BrushStyle(spacing = 0.8f, scatter = 1f, jitterLateral = 1f, count = 2, dynamics = sizeRange(1f),
                    speedDynamics = SpeedDynamics(jitterSize = 0.7f)))
            brush("nebelschwaden", "Nebelschwaden", 0.7f, opacity = 0.5f,
                style = BrushStyle(spacing = 0.05f, hardness = 0f, flow = 0.05f, jitterLateral = 0.3f,
                    renderMode = RenderMode.UniformBlending, dynamics = sizeRange(1f)))
        },
        SetBuilder("start-set-spruehfarbe", "Sprühfarbe", since = 2).apply {
            brush("spruehdose-fein", "Feine Sprühdose", 0.2f, shape = "spritzer",
                style = BrushStyle(spacing = 0.2f, flow = 0.7f, scatter = 1f, jitterLateral = 0.2f, count = 2, dynamics = sizeRange(1f)))
            brush("spruehdose-grob", "Grobe Sprühdose", 0.45f, shape = "spritzer",
                style = BrushStyle(spacing = 0.3f, scatter = 1f, jitterLateral = 0.4f, count = 4, dynamics = sizeRange(1f)))
            brush("farbspritzer", "Farbspritzer", 0.5f, shape = "spritzer",
                style = BrushStyle(spacing = 1.2f, scatter = 1f, jitterLateral = 0.8f, randomized = true, dynamics = sizeRange(0.6f),
                    speedDynamics = SpeedDynamics(jitterSize = 0.6f)))
            brush("schablone", "Schablonensprüher", 0.4f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.7f, flow = 0.3f, dynamics = airbrush,
                    renderMode = RenderMode.UniformBlending))
            brush("graffiti-marker", "Graffiti-Marker", 0.25f,
                style = BrushStyle(spacing = 0.03f, hardness = 0.75f, dynamics = sizeRange(0.9f), renderMode = RenderMode.LightGlaze))
            brush("tropfspur", "Tropfspur", 0.2f, shape = "tropfen",
                style = BrushStyle(spacing = 0.08f, rotation = 0f, dynamics = sizeRange(0.6f), speedDynamics = SpeedDynamics(size = -0.5f)))
            brush("spruehnebel", "Sprühnebel", 0.6f, shape = "spritzer", opacity = 0.7f,
                style = BrushStyle(spacing = 0.1f, flow = 0.3f, scatter = 1f, jitterLateral = 0.6f, count = 5, dynamics = sizeRange(1f)))
            brush("laufnase", "Laufnase", 0.25f,
                style = BrushStyle(spacing = 0.04f, hardness = 0.9f, dynamics = sizeRange(0.8f), fallOff = 0.6f,
                    speedDynamics = SpeedDynamics(size = 0.4f)))
        },
        SetBuilder("start-set-materialien", "Materialien", since = 2).apply {
            brush("metall-gebuerstet", "Gebürstetes Metall", 0.45f, shape = "faser", grain = "linien",
                style = BrushStyle(spacing = 0.03f, rotation = 1f, flow = 0.6f, grainDepth = 0.8f, dynamics = sizeRange(0.9f)))
            brush("rost", "Rost", 0.4f, shape = "fleck", grain = "rost",
                style = BrushStyle(spacing = 0.3f, scatter = 1f, grainDepth = 1f, dynamics = sizeRange(0.7f),
                    colorDynamics = stamp(brightness = 0.15f, darkness = 0.25f)))
            brush("leder", "Leder", 0.45f, grain = "stoff",
                style = BrushStyle(spacing = 0.05f, hardness = 0.4f, flow = 0.7f, grainDepth = 0.6f, dynamics = sizeRange(0.8f)))
            brush("stein", "Stein", 0.45f, shape = "brocken", grain = "beton",
                style = BrushStyle(spacing = 0.3f, scatter = 1f, randomized = true, grainDepth = 0.9f, dynamics = sizeRange(0.6f)))
            brush("holzbrett", "Holzbrett", 0.5f, grain = "holz",
                style = BrushStyle(spacing = 0.04f, hardness = 0.8f, grainDepth = 1f, grainMode = GrainMode.Textured, dynamics = sizeRange(1f)))
            brush("marmor", "Marmor", 0.4f,
                style = BrushStyle(spacing = 0.03f, hardness = 0.3f, dynamics = sizeRange(0.5f), wetMix = wet(pull = 0.7f, blur = 0.8f)))
            brush("kork", "Kork", 0.4f, grain = "schwamm",
                style = BrushStyle(spacing = 0.05f, hardness = 0.5f, grainDepth = 1f, dynamics = sizeRange(0.8f)))
            brush("papierstruktur", "Papierstruktur", 0.5f, grain = "buetten",
                style = BrushStyle(spacing = 0.05f, hardness = 0.3f, flow = 0.6f, grainDepth = 1f, dynamics = sizeRange(0.9f)))
        },
        SetBuilder("start-set-retro", "Retro", since = 2).apply {
            brush("rasterpunkte", "Rasterpunkte", 0.4f, grain = "raster",
                style = BrushStyle(spacing = 0.05f, hardness = 0.9f, grainDepth = 1f, dynamics = sizeRange(1f)))
            brush("halbton", "Halbton", 0.5f, grain = "raster",
                style = BrushStyle(spacing = 0.05f, hardness = 0.2f, grainDepth = 1f, grainScale = 2f, dynamics = sizeRange(1f)))
            brush("pixel", "Pixel", 0.04f, shape = "quadrat", previewScale = 0.8f,
                style = BrushStyle(spacing = 1f, dynamics = sizeRange(1f), roundness = 1f))
            brush("siebdruck", "Siebdruck", 0.45f, grain = "rauh",
                style = BrushStyle(spacing = 0.04f, hardness = 0.95f, grainDepth = 0.5f, renderMode = RenderMode.HeavyGlaze, dynamics = sizeRange(1f)))
            brush("comicstift", "Comicstift", 0.12f,
                style = BrushStyle(spacing = 0.03f, hardness = 1f, dynamics = sizeRange(0.2f), streamLine = 0.4f,
                    pressureTaper = inkTaper, touchTaper = inkTaper))
            brush("linoldruck", "Linoldruck", 0.35f, shape = "brocken", grain = "rauh",
                style = BrushStyle(spacing = 0.04f, rotation = 1f, grainDepth = 0.6f, renderMode = RenderMode.IntenseGlaze, dynamics = sizeRange(0.8f)))
            brush("fotokopie", "Fotokopie", 0.4f, grain = "rauh", opacity = 0.9f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.9f, grainDepth = 0.4f, renderMode = RenderMode.HeavyGlaze, dynamics = sizeRange(1f)))
            brush("neon-achtziger", "Achtziger-Neon", 0.3f, shape = "funke",
                style = glow(0.4f).copy(colorDynamics = ColorDynamics(stroke = ColorJitter(hue = 0.15f))))
        },
        SetBuilder("start-set-leuchten", "Leuchten", since = 2).apply {
            brush("neon", "Neon", 0.25f, style = glow(0.25f))
            brush("lichtstrahl", "Lichtstrahl", 0.4f, opacity = 0.7f,
                style = glow(0.12f).copy(pressureTaper = Taper(start = 0.5f, end = 0.8f)))
            brush("funkeln", "Funkeln", 0.25f, shape = "funke",
                style = BrushStyle(spacing = 0.9f, scatter = 1f, jitterLateral = 1f, renderMode = RenderMode.IntenseGlaze, dynamics = sizeRange(1f),
                    speedDynamics = SpeedDynamics(jitterSize = 0.7f)))
            brush("gluehen", "Glühen", 0.7f, opacity = 0.6f, style = glow(0.06f))
            brush("lichtpunkte", "Lichtpunkte", 0.2f, previewScale = 0.8f,
                style = BrushStyle(spacing = 1.2f, hardness = 0f, jitterLateral = 0.8f, renderMode = RenderMode.IntenseGlaze,
                    dynamics = sizeRange(1f), speedDynamics = SpeedDynamics(jitterSize = 0.8f)))
            brush("lichtschweif", "Lichtschweif", 0.3f, style = glow(0.2f).copy(fallOff = 0.4f))
            brush("glimmer", "Glimmer", 0.1f, shape = "funke", previewScale = 0.6f,
                style = BrushStyle(spacing = 1.5f, scatter = 1f, jitterLateral = 1f, count = 2, renderMode = RenderMode.IntenseGlaze,
                    dynamics = sizeRange(1f), colorDynamics = stamp(brightness = 0.6f)))
            brush("aura", "Aura", 0.8f, opacity = 0.5f, style = glow(0.04f).copy(jitterLateral = 0.2f))
            brush("leuchtstift", "Leuchtstift", 0.08f, style = glow(0.5f).copy(hardness = 0.6f, streamLine = 0.3f))
        },
        SetBuilder("start-set-industrie", "Industrie", since = 2).apply {
            brush("beton-grob", "Grober Beton", 0.5f, shape = "brocken", grain = "beton",
                style = BrushStyle(spacing = 0.2f, scatter = 1f, randomized = true, grainDepth = 1f, dynamics = sizeRange(0.8f)))
            brush("technische-schraffur", "Technische Schraffur", 0.3f, shape = "schraffur",
                style = BrushStyle(spacing = 0.05f, rotation = 0f, dynamics = sizeRange(1f)))
            brush("rostflecken", "Rostflecken", 0.4f, shape = "fleck", grain = "rost",
                style = BrushStyle(spacing = 0.6f, scatter = 1f, jitterLateral = 0.5f, randomized = true, grainDepth = 1f, dynamics = sizeRange(0.5f)))
            brush("asphalt", "Asphalt", 0.5f, grain = "rauh",
                style = BrushStyle(spacing = 0.05f, hardness = 0.5f, grainDepth = 1f, grainScale = 0.5f, dynamics = sizeRange(1f)))
            brush("kratzer", "Kratzer", 0.3f, shape = "faser",
                style = BrushStyle(spacing = 0.08f, rotation = 1f, flow = 0.7f, jitterLateral = 0.2f, dynamics = sizeRange(0.6f),
                    speedDynamics = SpeedDynamics(jitterOpacity = 0.6f)))
            brush("schweissnaht", "Schweißnaht", 0.15f, shape = "ring",
                style = BrushStyle(spacing = 0.25f, dynamics = sizeRange(0.8f)))
            brush("blech", "Blech", 0.5f, grain = "linien",
                style = BrushStyle(spacing = 0.04f, hardness = 0.8f, grainDepth = 0.6f, dynamics = sizeRange(1f)))
            brush("schmierfett", "Schmierfett", 0.35f, grain = "rauh",
                style = BrushStyle(spacing = 0.03f, hardness = 0.5f, dynamics = sizeRange(0.5f), wetMix = wet(pull = 0.5f, grade = 0.4f)))
        },
        SetBuilder("start-set-organisch", "Organisch", since = 2).apply {
            brush("blaetter", "Blätter", 0.3f, shape = "blatt",
                style = BrushStyle(spacing = 0.5f, scatter = 0.4f, jitterLateral = 0.6f, rotation = 1f, dynamics = sizeRange(0.6f),
                    colorDynamics = stamp(hue = 0.04f, brightness = 0.2f, darkness = 0.2f)))
            brush("moos", "Moos", 0.25f, shape = "tupfer",
                style = BrushStyle(spacing = 0.3f, scatter = 1f, jitterLateral = 0.4f, count = 3, dynamics = sizeRange(0.6f),
                    colorDynamics = stamp(brightness = 0.25f, darkness = 0.25f)))
            brush("rinde", "Rinde", 0.45f, grain = "holz",
                style = BrushStyle(spacing = 0.05f, hardness = 0.7f, grainDepth = 1f, grainScale = 0.7f, dynamics = sizeRange(0.8f)))
            brush("ranken", "Ranken", 0.08f,
                style = BrushStyle(spacing = 0.03f, hardness = 1f, dynamics = sizeRange(0.2f), streamLine = 0.5f,
                    pressureTaper = Taper(start = 0.6f, end = 1f)))
            brush("fell", "Fell", 0.3f, shape = "faser",
                style = BrushStyle(spacing = 0.04f, rotation = 1f, jitterLateral = 0.1f, dynamics = sizeRange(0.5f),
                    pressureTaper = Taper(end = 0.5f)))
            brush("gras-dicht", "Dichtes Gras", 0.4f, shape = "halm",
                style = BrushStyle(spacing = 0.1f, count = 8, countJitter = 0.5f, jitterLateral = 0.8f, scatter = 0.1f,
                    dynamics = sizeRange(0.6f), colorDynamics = stamp(brightness = 0.2f, darkness = 0.3f)))
            brush("flechten", "Flechten", 0.3f, shape = "fleck", grain = "schwamm",
                style = BrushStyle(spacing = 0.4f, scatter = 1f, grainDepth = 1f, dynamics = sizeRange(0.5f)))
            brush("blueten", "Blüten", 0.2f, shape = "stern",
                style = BrushStyle(spacing = 0.9f, scatter = 1f, jitterLateral = 0.8f, dynamics = sizeRange(0.6f),
                    colorDynamics = stamp(hue = 0.15f, secondary = 0.3f)))
            brush("zweige", "Zweige", 0.12f, shape = "faser",
                style = BrushStyle(spacing = 0.15f, rotation = 1f, jitterLateral = 0.3f, dynamics = sizeRange(0.4f)))
        },
        SetBuilder("start-set-wasser", "Wasser", since = 2).apply {
            brush("nasse-farbe", "Nasse Farbe", 0.35f,
                style = BrushStyle(spacing = 0.03f, hardness = 0.5f, dynamics = sizeRange(0.6f), wetMix = wet(pull = 0.5f, charge = 0.5f)))
            brush("aquarell-nass", "Nasses Aquarell", 0.45f, grain = "buetten", opacity = 0.8f,
                style = BrushStyle(spacing = 0.04f, hardness = 0f, flow = 0.5f, grainDepth = 0.5f, dynamics = sizeRange(0.6f),
                    wetMix = wet(pull = 0.4f, dilution = 0.4f, blur = 0.5f)))
            brush("aquarell-trocken", "Trockenes Aquarell", 0.35f, grain = "buetten", opacity = 0.8f,
                style = BrushStyle(spacing = 0.05f, hardness = 0.2f, flow = 0.45f, grainDepth = 0.9f, renderMode = RenderMode.LightGlaze,
                    dynamics = sizeRange(0.6f)))
            brush("lavierung", "Lavierung", 0.7f, opacity = 0.6f,
                style = BrushStyle(spacing = 0.05f, hardness = 0f, flow = 0.3f, renderMode = RenderMode.LightGlaze, dynamics = sizeRange(0.9f),
                    wetMix = wet(pull = 0f, dilution = 0.5f)))
            brush("wassertropfen", "Wassertropfen", 0.2f, shape = "tropfen",
                style = BrushStyle(spacing = 1f, scatter = 0.2f, jitterLateral = 1f, dynamics = sizeRange(0.6f),
                    speedDynamics = SpeedDynamics(jitterSize = 0.6f)))
            brush("verwischen", "Verwischen", 0.4f,
                style = BrushStyle(spacing = 0.03f, hardness = 0.2f, dynamics = sizeRange(0.6f), wetMix = wet(pull = 0.9f, blur = 1f)))
            brush("tusche-nass", "Nasse Tusche", 0.25f,
                style = BrushStyle(spacing = 0.02f, hardness = 0.7f, dynamics = sizeRange(0.2f), pressureTaper = brushPenTaper,
                    wetMix = wet(pull = 0.3f, dilution = 0.2f)))
            brush("salzstruktur", "Salzstruktur", 0.45f, grain = "schwamm", opacity = 0.8f,
                style = BrushStyle(spacing = 0.05f, hardness = 0f, flow = 0.5f, grainDepth = 1f, renderMode = RenderMode.LightGlaze,
                    dynamics = sizeRange(0.8f)))
            brush("regenbogen-aquarell", "Regenbogen-Aquarell", 0.4f, grain = "buetten", opacity = 0.8f,
                style = BrushStyle(spacing = 0.04f, hardness = 0f, flow = 0.5f, grainDepth = 0.5f, renderMode = RenderMode.LightGlaze,
                    dynamics = sizeRange(0.6f), colorDynamics = ColorDynamics(stroke = ColorJitter(hue = 0.3f))))
        },
    )

    private fun firstSets(): List<SetBuilder> = listOf(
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

    /** Stand, mit dem ein Startpinsel dazukam. */
    private val levels: Map<String, Int> by lazy { sets().flatMap { it.levels.entries }.associate { it.key to it.value } }

    /** Mitgelieferte (deutsche) Namen der Startpinsel und -Sets nach Id; die App übersetzt sie (Spec 10 §5). */
    val defaultNames: Map<String, String> by lazy {
        sets().flatMap { s -> listOf(s.id to s.name) + s.brushes.map { it.id to it.name } }.toMap()
    }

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
            starterLevel = LEVEL,
        )
    }

    /**
     * Ergänzt eine ältere Bibliothek um die Startpinsel, die nach ihrem [BrushLibrary.starterLevel] dazukamen: in ihr
     * Set, sofern es noch existiert, sonst als neues Set. Was dort schon war oder gelöscht wurde, bleibt, wie es ist.
     */
    fun upgrade(library: BrushLibrary): BrushLibrary {
        if (library.starterLevel >= LEVEL) return library
        var sets = library.sets
        var brushes = library.brushes
        for (set in sets()) {
            val fresh = set.brushes.filter { (levels[it.id] ?: 1) > library.starterLevel && it.id !in brushes }
            if (fresh.isEmpty()) continue
            brushes = brushes + fresh.associateBy { it.id }
            val ids = fresh.map { it.id }
            sets = if (sets.any { it.id == set.id }) {
                sets.map { if (it.id == set.id) it.copy(brushIds = it.brushIds + ids) else it }
            } else {
                sets + BrushSet(set.id, set.name, ids)
            }
        }
        return library.copy(sets = sets, brushes = brushes, starterLevel = LEVEL)
    }
}

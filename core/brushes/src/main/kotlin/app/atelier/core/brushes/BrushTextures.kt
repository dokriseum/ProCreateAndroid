package app.atelier.core.brushes

import app.atelier.engine.BrushImage
import app.atelier.engine.DualStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Eingebaute Form- und Körnungsbilder der Startpinsel, vollständig aus Rauschen und Geometrie errechnet (eigene
 * Assets, keine Fremddaten). Deterministisch: gleicher Name, gleiche Bytes.
 *
 * Formen sind 128² groß, weiß = Farbe, Rand schwarz. Körnungen sind 256² groß und nahtlos kachelbar, weiß = volle
 * Deckung, dunkle Stellen lassen Papier durchscheinen.
 */
object BrushTextures {
    const val SHAPE_SIZE = 128
    const val GRAIN_SIZE = 256

    /** Formen: Name → Erzeuger. */
    private val shapes: Map<String, () -> FloatArray> = linkedMapOf(
        "kreide" to ::chalk,
        "borste" to ::bristles,
        "flach" to ::flat,
        "feder45" to ::nib45,
        "spritzer" to ::splatter,
        "fleck" to ::blot,
        "tupfer" to ::sponge,
        "halm" to ::blade,
        // Seit M2-BR-09
        "stern" to ::star,
        "blatt" to ::leaf,
        "wolke" to ::cloud,
        "ring" to ::ring,
        "quadrat" to ::square,
        "schraffur" to ::hatch,
        "funke" to ::sparkle,
        "tropfen" to ::drop,
        "brocken" to ::chunk,
        "faser" to ::fibre,
    )

    /** Körnungen: Name → Erzeuger. */
    private val grains: Map<String, () -> FloatArray> = linkedMapOf(
        "papier" to ::paper,
        "leinwand" to ::canvas,
        "rauh" to ::rough,
        "kohle" to ::charcoal,
        "schwamm" to ::spongeGrain,
        // Seit M2-BR-09
        "beton" to ::concrete,
        "holz" to ::wood,
        "stoff" to ::fabric,
        "buetten" to ::handmade,
        "rost" to ::rust,
        "raster" to ::halftone,
        "linien" to ::lines,
    )

    /** Die ersten Bilder (M1-BR-06) behalten ihre Plätze; neue kommen dahinter. */
    private val legacy = listOf(
        "kreide", "borste", "flach", "feder45", "spritzer", "fleck", "tupfer", "halm",
        "papier", "leinwand", "rauh", "kohle", "schwamm",
    )

    /** Alle eingebauten Namen; die Reihenfolge ist fest (Ids in [BrushImageIds]). */
    val names: List<String> = legacy + (shapes.keys + grains.keys).filter { it !in legacy }

    /** Eingebaute Formen bzw. Körnungen in Anzeigereihenfolge. */
    val shapeNames: List<String> get() = shapes.keys.toList()
    val grainNames: List<String> get() = grains.keys.toList()

    /** Vorsilben eigener Bilder (BrushImageStore). */
    const val CUSTOM_SHAPE = "form-"
    const val CUSTOM_GRAIN = "korn-"

    private val customName = Regex("(form|korn)-[0-9a-f]{16}")

    fun isCustom(name: String) = customName.matches(name)

    fun isShape(name: String) = name in shapes || (isCustom(name) && name.startsWith(CUSTOM_SHAPE))

    fun isGrain(name: String) = name in grains || (isCustom(name) && name.startsWith(CUSTOM_GRAIN))

    fun isBuiltIn(name: String) = name in shapes || name in grains

    /** Das Bild zum Namen; null für unbekannte Namen. */
    fun generate(name: String): BrushImage? {
        val (size, values) = shapes[name]?.let { SHAPE_SIZE to it() }
            ?: grains[name]?.let { GRAIN_SIZE to it() }
            ?: return null
        val gray = ByteArray(values.size) { (values[it].coerceIn(0f, 1f) * 255f).roundToInt().toByte() }
        return BrushImage(size, size, gray)
    }

    // --- Rauschen ---------------------------------------------------------------------------------------------

    /** Ganzzahl-Hash → [0, 1). */
    private fun hash(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7FFFFFFF) / 2147483648f
    }

    private fun smooth(t: Float) = t * t * (3f - 2f * t)

    /** Wertrauschen mit Periode period (kachelbar), Gitterabstand 1. */
    private fun valueNoise(x: Float, y: Float, period: Int, seed: Int): Float {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = smooth(x - x0)
        val fy = smooth(y - y0)
        fun at(ix: Int, iy: Int) = hash(Math.floorMod(ix, period), Math.floorMod(iy, period), seed)
        val a = at(x0, y0) + (at(x0 + 1, y0) - at(x0, y0)) * fx
        val b = at(x0, y0 + 1) + (at(x0 + 1, y0 + 1) - at(x0, y0 + 1)) * fx
        return a + (b - a) * fy
    }

    /**
     * Fraktales Rauschen über size Pixel, kachelbar: Oktave o hat cells·2ᵒ Zellen über die Fläche. Ergebnis etwa 0..1.
     */
    private fun fbm(px: Float, py: Float, size: Int, cells: Int, octaves: Int, seed: Int): Float {
        var sum = 0f
        var amplitude = 0.5f
        var total = 0f
        var c = cells
        for (o in 0 until octaves) {
            sum += amplitude * valueNoise(px / size * c, py / size * c, c, seed + o * 31)
            total += amplitude
            amplitude *= 0.5f
            c *= 2
        }
        return sum / total
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Kontrast um die Mitte 0,5. */
    private fun contrast(v: Float, amount: Float) = ((v - 0.5f) * amount + 0.5f).coerceIn(0f, 1f)

    private inline fun image(size: Int, value: (x: Float, y: Float) -> Float): FloatArray {
        val out = FloatArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) out[y * size + x] = value(x + 0.5f, y + 0.5f)
        }
        return out
    }

    /** Formkoordinaten: Mitte 0, Rand ±1. */
    private inline fun shape(value: (u: Float, v: Float) -> Float): FloatArray {
        val half = SHAPE_SIZE / 2f
        return image(SHAPE_SIZE) { x, y -> value((x - half) / half, (y - half) / half) }
    }

    // --- Formen -----------------------------------------------------------------------------------------------

    /** Kreide: ausgefranster Fleck mit körnigem Inneren. */
    private fun chalk() = shape { u, v ->
        val angle = atan2(v, u)
        val edge = 0.72f + 0.16f * (fbm(cos(angle) * 40f + 64f, sin(angle) * 40f + 64f, SHAPE_SIZE, 4, 3, 11) - 0.5f) * 2f
        val r = hypot(u, v)
        val inside = 1f - smoothstep(edge - 0.12f, edge, r)
        val speckle = fbm((u + 1f) * 64f, (v + 1f) * 64f, SHAPE_SIZE, 16, 3, 12)
        inside * (0.45f + 0.55f * smoothstep(0.3f, 0.6f, speckle))
    }

    /** Borsten: Punkte quer zur Strichrichtung (senkrecht in der Form), verschieden stark. */
    private fun bristles(): FloatArray {
        val dots = (0 until 13).map { i ->
            val t = (i + 0.5f) / 13f * 2f - 1f
            Triple(
                0.12f * (hash(i, 0, 21) - 0.5f) * 2f,             // x
                t * 0.82f + 0.04f * (hash(i, 1, 21) - 0.5f),      // y
                0.06f + 0.05f * hash(i, 2, 21),                   // Radius
            ) to (0.55f + 0.45f * hash(i, 3, 21))                 // Stärke
        }
        return shape { u, v ->
            var value = 0f
            for ((dot, strength) in dots) {
                val (x, y, r) = dot
                val d = hypot(u - x, (v - y) * 1.3f)
                value = maxOf(value, strength * (1f - smoothstep(r * 0.6f, r, d)))
            }
            value
        }
    }

    /** Flach: abgerundeter, schmaler Balken (Flachpinsel, Spachtel); quer zur Strichrichtung. */
    private fun flat() = shape { u, v ->
        val dx = abs(u) - 0.16f
        val dy = abs(v) - 0.8f
        val outside = hypot(maxOf(dx, 0f), maxOf(dy, 0f)) + minOf(maxOf(dx, dy), 0f)
        val fibres = 0.8f + 0.2f * fbm(64f, (v + 1f) * 64f, SHAPE_SIZE, 24, 2, 31)
        (1f - smoothstep(-0.04f, 0.04f, outside)) * fibres
    }

    /** Breitfeder, fest um 45° geneigt: Kalligrafie mit dicken und dünnen Zügen. */
    private fun nib45() = shape { u, v ->
        val c = sqrt(0.5f)
        val a = c * u + c * v   // entlang der Kante
        val b = -c * u + c * v  // quer
        val dx = abs(b) - 0.09f
        val dy = abs(a) - 0.85f
        val outside = hypot(maxOf(dx, 0f), maxOf(dy, 0f)) + minOf(maxOf(dx, dy), 0f)
        1f - smoothstep(-0.03f, 0.03f, outside)
    }

    /** Spritzer: Tröpfchen verschiedener Größe, zur Mitte dichter. */
    private fun splatter(): FloatArray {
        val drops = (0 until 28).map { i ->
            val angle = hash(i, 0, 41) * 2f * PI.toFloat()
            val dist = sqrt(hash(i, 1, 41)) * 0.85f
            Triple(cos(angle) * dist, sin(angle) * dist, 0.025f + 0.07f * hash(i, 2, 41) * (1f - dist * 0.7f))
        }
        return shape { u, v ->
            var value = 0f
            for ((x, y, r) in drops) value = maxOf(value, 1f - smoothstep(r * 0.7f, r, hypot(u - x, v - y)))
            value
        }
    }

    /** Fleck: unregelmäßiger, weicher Klecks mit etwas Struktur (Gouache, Schwammtupfer). */
    private fun blot() = shape { u, v ->
        val angle = atan2(v, u)
        val edge = 0.7f + 0.22f * (fbm(cos(angle) * 30f + 64f, sin(angle) * 30f + 64f, SHAPE_SIZE, 3, 3, 51) - 0.5f) * 2f
        val inside = 1f - smoothstep(edge - 0.25f, edge, hypot(u, v))
        inside * (0.75f + 0.25f * fbm((u + 1f) * 64f, (v + 1f) * 64f, SHAPE_SIZE, 8, 3, 52))
    }

    /** Tupfer: Schwammabdruck – löchrige Scheibe. */
    private fun sponge() = shape { u, v ->
        val inside = 1f - smoothstep(0.7f, 0.9f, hypot(u, v))
        val holes = smoothstep(0.42f, 0.55f, fbm((u + 1f) * 64f, (v + 1f) * 64f, SHAPE_SIZE, 10, 3, 61))
        inside * holes
    }

    /** Halm: schmale, gebogene Spitze längs der Form – mit „folgt dem Strich" ergibt das Gras. */
    private fun blade() = shape { u, v ->
        val t = (v + 1f) / 2f  // 0 oben (Spitze) … 1 unten
        val center = 0.25f * (1f - t) * (1f - t)
        val width = 0.02f + 0.12f * t
        val d = abs(u - center)
        (1f - smoothstep(width * 0.6f, width, d)) * smoothstep(0.02f, 0.12f, t) * (1f - smoothstep(0.92f, 1f, t))
    }

    /** Stern: fünf Zacken, weicher Rand. */
    private fun star() = shape { u, v ->
        val angle = atan2(v, u) + PI.toFloat() / 2f
        val spikes = 0.45f + 0.4f * abs(cos(angle * 2.5f))
        1f - smoothstep(spikes - 0.06f, spikes, hypot(u, v))
    }

    /** Blatt: spitzes Oval mit Mittelrippe, längs der Form. */
    private fun leaf() = shape { u, v ->
        val t = (v + 1f) / 2f
        val width = 0.42f * sin(PI.toFloat() * t.coerceIn(0f, 1f))
        val inside = 1f - smoothstep(width * 0.85f, width, abs(u))
        val rib = smoothstep(0.015f, 0.04f, abs(u))
        inside * (0.65f + 0.35f * rib) * smoothstep(0.02f, 0.08f, t) * (1f - smoothstep(0.94f, 1f, t))
    }

    /** Wolke: mehrere weiche Kreise mit Rauschen. */
    private fun cloud(): FloatArray {
        val puffs = listOf(Triple(-0.35f, 0.1f, 0.38f), Triple(0.05f, -0.15f, 0.48f), Triple(0.42f, 0.12f, 0.35f), Triple(0f, 0.25f, 0.4f))
        return shape { u, v ->
            var value = 0f
            for ((x, y, r) in puffs) value = maxOf(value, 1f - smoothstep(r * 0.5f, r, hypot(u - x, v - y)))
            value * (0.7f + 0.3f * fbm((u + 1f) * 64f, (v + 1f) * 64f, SHAPE_SIZE, 8, 3, 151))
        }
    }

    /** Ring: Kreislinie. */
    private fun ring() = shape { u, v ->
        val d = abs(hypot(u, v) - 0.65f)
        1f - smoothstep(0.08f, 0.14f, d)
    }

    /** Quadrat: harte Fläche mit schmalem Rand (Pixel, Geometrie). */
    private fun square() = shape { u, v ->
        val d = maxOf(abs(u), abs(v))
        1f - smoothstep(0.86f, 0.9f, d)
    }

    /** Schraffur: parallele Striche quer zur Strichrichtung. */
    private fun hatch() = shape { u, v ->
        val lines = smoothstep(0.55f, 0.75f, abs(sin((v + 1f) * PI.toFloat() * 3.5f)))
        val inside = 1f - smoothstep(0.75f, 0.9f, hypot(u * 1.6f, v))
        inside * lines * (0.8f + 0.2f * fbm((u + 1f) * 64f, 64f, SHAPE_SIZE, 16, 2, 161))
    }

    /** Funke: heller Kern mit vier Strahlen, weich auslaufend (Leuchten). */
    private fun sparkle() = shape { u, v ->
        val r = hypot(u, v)
        val core = 1f - smoothstep(0f, 0.35f, r)
        val rays = (1f - smoothstep(0f, 0.05f, minOf(abs(u), abs(v)))) * (1f - smoothstep(0.2f, 0.95f, r))
        maxOf(core * core, rays)
    }

    /** Tropfen: runder Bauch, spitz nach oben auslaufend. */
    private fun drop() = shape { u, v ->
        val t = (v + 1f) / 2f
        val width = if (t > 0.55f) sqrt(maxOf(0f, 1f - ((t - 0.72f) / 0.27f).let { it * it })) * 0.38f else 0.38f * (t / 0.55f) * (t / 0.55f)
        (1f - smoothstep(width * 0.8f, width + 0.01f, abs(u))) * smoothstep(0.03f, 0.08f, t) * (1f - smoothstep(0.97f, 1f, t))
    }

    /** Brocken: kantiges, unregelmäßiges Stück (Kohlestift, Wachs). */
    private fun chunk() = shape { u, v ->
        val angle = atan2(v, u)
        val sector = floor((angle + PI.toFloat()) / (2f * PI.toFloat()) * 7f).toInt()
        val edge = 0.6f + 0.25f * hash(sector, 0, 171)
        val inside = 1f - smoothstep(edge - 0.05f, edge, hypot(u, v))
        inside * (0.55f + 0.45f * smoothstep(0.3f, 0.65f, fbm((u + 1f) * 64f, (v + 1f) * 64f, SHAPE_SIZE, 12, 3, 172)))
    }

    /** Faser: viele dünne Strähnen quer zur Strichrichtung (Fell, Kratzer, gebürstetes Metall). */
    private fun fibre(): FloatArray {
        val strands = (0 until 22).map { i -> Pair((i + 0.5f) / 22f * 1.7f - 0.85f, 0.004f + 0.012f * hash(i, 0, 181)) }
        return shape { u, v ->
            var value = 0f
            for ((i, strand) in strands.withIndex()) {
                val (y, w) = strand
                val wave = y + 0.05f * sin(u * 3f + i)
                value = maxOf(value, (0.4f + 0.6f * hash(i, 1, 181)) * (1f - smoothstep(w, w * 2.5f, abs(v - wave))))
            }
            value * (1f - smoothstep(0.55f, 0.85f, abs(u)))
        }
    }

    // --- Körnungen --------------------------------------------------------------------------------------------

    /** Papier: feines, gleichmäßiges Korn. */
    private fun paper() = image(GRAIN_SIZE) { x, y ->
        val fine = fbm(x, y, GRAIN_SIZE, 64, 2, 101)
        val coarse = fbm(x, y, GRAIN_SIZE, 8, 3, 102)
        contrast(0.6f * fine + 0.4f * coarse, 2.2f) * 0.55f + 0.45f
    }

    /** Leinwand: Webmuster mit leichtem Rauschen. */
    private fun canvas() = image(GRAIN_SIZE) { x, y ->
        val period = GRAIN_SIZE / 32f
        val warp = sin(x / period * PI.toFloat())
        val weft = sin(y / period * PI.toFloat())
        // Fäden hell, Zwischenräume dunkel.
        val threads = 0.5f * (smoothstep(0.15f, 0.75f, abs(warp)) + smoothstep(0.15f, 0.75f, abs(weft)))
        val noise = fbm(x, y, GRAIN_SIZE, 32, 2, 111)
        (0.25f + 0.75f * (0.8f * threads + 0.2f * noise)).coerceIn(0f, 1f)
    }

    /** Rauh: grobe, kontrastreiche Struktur (Putz, trockener Pinsel). */
    private fun rough() = image(GRAIN_SIZE) { x, y ->
        contrast(fbm(x, y, GRAIN_SIZE, 16, 4, 121), 3.2f)
    }

    /** Kohle: in die Länge gezogenes Korn wie Zeichenkohle auf Bütten. */
    private fun charcoal() = image(GRAIN_SIZE) { x, y ->
        val streak = fbm(x, y * 4f, GRAIN_SIZE, 8, 3, 131)
        val tooth = fbm(x, y, GRAIN_SIZE, 48, 2, 132)
        contrast(0.55f * streak + 0.45f * tooth, 2.8f)
    }

    /** Beton: grobes Korn mit Poren. */
    private fun concrete() = image(GRAIN_SIZE) { x, y ->
        val base = contrast(fbm(x, y, GRAIN_SIZE, 24, 4, 191), 1.8f)
        val pores = smoothstep(0.18f, 0.3f, fbm(x, y, GRAIN_SIZE, 48, 2, 192))
        (0.35f + 0.65f * base) * (0.5f + 0.5f * pores)
    }

    /** Holz: Jahresringe in Längsrichtung mit Maserung. */
    private fun wood() = image(GRAIN_SIZE) { x, y ->
        val warp = fbm(x, y, GRAIN_SIZE, 4, 3, 201) * 6f
        val rings = abs(sin((x / GRAIN_SIZE * 12f + warp) * PI.toFloat()))
        val fibres = fbm(x * 4f, y, GRAIN_SIZE, 64, 2, 202)  // ganzzahlig gestreckt: bleibt kachelbar
        (0.3f + 0.5f * smoothstep(0.2f, 0.9f, rings) + 0.2f * fibres).coerceIn(0f, 1f)
    }

    /** Stoff: feines Köpergewebe (diagonale Fäden). */
    private fun fabric() = image(GRAIN_SIZE) { x, y ->
        val period = GRAIN_SIZE / 64f
        val twill = abs(sin((x + y) / period * PI.toFloat() / 2f))
        val cross = abs(sin((x - y) / (period * 4f) * PI.toFloat()))
        (0.35f + 0.45f * twill * (0.6f + 0.4f * cross) + 0.2f * fbm(x, y, GRAIN_SIZE, 32, 2, 211)).coerceIn(0f, 1f)
    }

    /** Bütten: Aquarellpapier mit wolkigen Mulden. */
    private fun handmade() = image(GRAIN_SIZE) { x, y ->
        val dips = fbm(x, y, GRAIN_SIZE, 6, 4, 221)
        val tooth = fbm(x, y, GRAIN_SIZE, 64, 2, 222)
        contrast(0.6f * dips + 0.4f * tooth, 2.4f) * 0.7f + 0.3f
    }

    /** Rost: fleckige, aufgeplatzte Struktur. */
    private fun rust() = image(GRAIN_SIZE) { x, y ->
        val patches = smoothstep(0.4f, 0.65f, fbm(x, y, GRAIN_SIZE, 8, 4, 231))
        val speckle = smoothstep(0.5f, 0.7f, fbm(x, y, GRAIN_SIZE, 64, 2, 232))
        (0.2f + 0.5f * patches + 0.3f * speckle).coerceIn(0f, 1f)
    }

    /** Raster: Halbtonpunkte, Reihen versetzt (Retro, Siebdruck); 32 Zellen pro Kachel, also nahtlos. */
    private fun halftone() = image(GRAIN_SIZE) { x, y ->
        val cell = GRAIN_SIZE / 32f
        val row = floor(y / cell)
        val a = x / cell + if (row.toInt() % 2 == 0) 0f else 0.5f
        val b = y / cell
        val d = hypot(a - floor(a) - 0.5f, b - floor(b) - 0.5f)
        1f - smoothstep(0.28f, 0.34f, d)
    }

    /** Linien: feine, ungleichmäßige Längsstreifen (Blech, gebürstet, technische Schraffur). */
    private fun lines() = image(GRAIN_SIZE) { x, y ->
        val streak = fbm(x * 8f, y, GRAIN_SIZE, 64, 3, 241)  // quer schnell, längs langsam: Streifen längs
        contrast(streak, 2.6f) * 0.75f + 0.25f
    }

    /** Schwamm: offene Poren. */
    private fun spongeGrain() = image(GRAIN_SIZE) { x, y ->
        smoothstep(0.38f, 0.58f, fbm(x, y, GRAIN_SIZE, 24, 3, 141))
    }
}

/**
 * Feste Ids der Bilder für Engine und Vorschau: Index in [BrushTextures.names] + 1. 0 bedeutet „kein Bild".
 */
object BrushImageIds {
    private val custom = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val next = java.util.concurrent.atomic.AtomicInteger(BrushTextures.names.size + 1)

    /** Id eines eingebauten oder registrierten eigenen Bilds; 0 für keins oder unbekannt. */
    fun idOf(name: String?): Int {
        if (name == null) return 0
        val index = BrushTextures.names.indexOf(name)
        return if (index >= 0) index + 1 else custom[name] ?: 0
    }

    /**
     * Eigenes Bild (BrushImageStore) anmelden; gleiche Namen behalten ihre Id für die Laufzeit des Prozesses, eingebaute
     * ihre feste.
     */
    fun register(name: String): Int {
        val index = BrushTextures.names.indexOf(name)
        return if (index >= 0) index + 1 else custom.computeIfAbsent(name) { next.getAndIncrement() }
    }

    /** Alle eingebauten Bilder mit ihren Ids. */
    fun all(): Map<Int, String> = BrushTextures.names.withIndex().associate { (i, name) -> i + 1 to name }
}

/** Parameter für die Engine: die Bildnamen werden zu Ids. */
fun Brush.engineStyle() = style.copy(shape = BrushImageIds.idOf(shape), grain = BrushImageIds.idOf(grain))

/** Zweiter Teil eines Dual Brush für die Engine; null für Einzelpinsel. */
fun Brush.engineDual(): DualStyle? = dual?.let {
    DualStyle(it.style.copy(shape = BrushImageIds.idOf(it.shape), grain = BrushImageIds.idOf(it.grain)), it.combineMode)
}

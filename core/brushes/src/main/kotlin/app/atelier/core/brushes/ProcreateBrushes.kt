package app.atelier.core.brushes

import app.atelier.core.io.formats.TooLargeException
import app.atelier.core.io.formats.ReadGuard
import app.atelier.core.io.formats.KeyedArchive
import app.atelier.core.io.formats.Plist
import app.atelier.core.io.formats.PlistException
import app.atelier.core.io.formats.ZipEntries
import app.atelier.engine.BrushImage
import app.atelier.engine.BrushStyle
import app.atelier.engine.GrainMode
import app.atelier.engine.Modulation
import app.atelier.engine.PenDynamics
import app.atelier.engine.ShapeInput
import app.atelier.engine.SpeedDynamics
import app.atelier.engine.Taper
import app.atelier.engine.WetMix
import java.io.IOException

/**
 * Interop-Import `.brush` und `.brushset` (Spec 09 §2): ZIP mit `Brush.archive` (NSKeyedArchiver, `SilicaBrush`) und
 * optional `Shape.png`/`Grain.png`, beim Set je Pinsel ein Ordner und `brushset.plist` (Name, Reihenfolge).
 *
 * Die Parameter werden näherungsweise auf die eigene Engine abgebildet; nur Werte, die in der Datei stehen, ändern
 * den Standard. Mitgelieferte Bilder werden eigene Bilder; Verweise auf eingebaute Bilder des Originals gibt es hier
 * nicht – dann bleibt die runde Form bzw. keine Körnung.
 */
object ProcreateBrushes {
    private const val ARCHIVE = "Brush.archive"
    private const val SET_PLIST = "brushset.plist"
    private const val MAX_ENTRY_BYTES = 32L shl 20
    private const val MAX_TOTAL_BYTES = 256L shl 20
    private const val MAX_ENTRIES = 40_000

    fun looksLike(bytes: ByteArray): Boolean = ZipEntries.names(bytes, MAX_ENTRIES).any { it == ARCHIVE || it.endsWith("/$ARCHIVE") }

    /** @throws IOException wenn kein Pinsel lesbar ist. */
    fun read(bytes: ByteArray): BrushArchive.Contents = ReadGuard.run("Pinseldatei") { readAll(bytes) }

    private fun readAll(bytes: ByteArray): BrushArchive.Contents {
        val entries = ZipEntries.read(bytes, MAX_ENTRY_BYTES, MAX_TOTAL_BYTES, MAX_ENTRIES)
        val folders = entries.keys.filter { it == ARCHIVE || it.endsWith("/$ARCHIVE") }.map { it.removeSuffix(ARCHIVE) }
        if (folders.isEmpty()) throw IOException("Keine Pinseldatei (Brush.archive fehlt)")
        var setName: String? = null
        var order = folders
        entries[SET_PLIST]?.let { data ->
            val p = runCatching { Plist.parse(data) as? Map<*, *> }.getOrNull()
            setName = (p?.get("name") as? String)?.takeIf { it.isNotBlank() }
            val known = folders.toSet()
            val listed = (p?.get("brushes") as? List<*>)?.map { "$it/" }.orEmpty().filterTo(LinkedHashSet()) { it in known }
            order = listed.toList() + folders.filter { it !in listed }
        }
        val byLowerName = entries.entries.associate { (name, data) -> name.lowercase() to data }
        val budget = BrushArchive.ImageBudget()
        val image = { name: String -> byLowerName[name.lowercase()]?.let { readable { budget.decode(it) } } }
        val brushes = order.mapNotNull { folder -> readable { entry(entries, folder, image) } }
        if (brushes.isEmpty()) throw IOException("Pinseldatei unlesbar")
        val isSet = entries.containsKey(SET_PLIST) || folders.size > 1
        return BrushArchive.Contents(if (isSet) setName ?: "" else null, brushes)
    }

    /** null statt eines Fehlers, damit ein kaputter Teil den Rest nicht aufhält; zu groß gilt für die ganze Datei. */
    private inline fun <T> readable(read: () -> T): T? = try {
        ReadGuard.run("Pinsel", read)
    } catch (e: TooLargeException) {
        throw e
    } catch (e: IOException) {
        null
    }

    private fun entry(entries: Map<String, ByteArray>, folder: String, image: (String) -> BrushImage?): BrushArchive.Entry {
        val a = try {
            KeyedArchive(Plist.parse(entries.getValue(folder + ARCHIVE)))
        } catch (e: PlistException) {
            throw IOException("Brush.archive unlesbar", e)
        }
        val root = a.root() ?: throw IOException("Brush.archive ohne Pinsel")
        fun num(key: String): Float? = a.number(root[key])?.toFloat()?.takeIf { it.isFinite() }
        fun unit(key: String): Float? = num(key)?.coerceIn(0f, 1f)
        fun flag(key: String): Boolean? = a.bool(root[key])
        val images = buildMap<BrushArchive.Slot, BrushImage> {
            image(folder + "Shape.png")?.let { put(BrushArchive.Slot.Shape, it) }
            image(folder + "Grain.png")?.let { put(BrushArchive.Slot.Grain, it) }
        }
        val d = BrushStyle()
        val dyn = d.dynamics
        val taper = Taper(
            start = unit("taperStartLength") ?: 0f,
            end = unit("taperEndLength") ?: 0f,
            size = unit("taperSize") ?: 1f,
            opacity = unit("taperOpacity") ?: 0f,
        )
        val movement = unit("textureMovement")
        val style = d.copy(
            spacing = num("plotSpacing")?.coerceIn(0.01f, 4f) ?: d.spacing,
            flow = unit("dynamicsGlazedFlow") ?: d.flow,
            jitterLateral = unit("plotJitter") ?: d.jitterLateral,
            fallOff = unit("dynamicsFalloff") ?: d.fallOff,
            invertShape = flag("shapeInverted") ?: d.invertShape,
            shapeInput = if (num("shapeOrientation")?.let { it >= 1f } == true) ShapeInput.Azimuth else d.shapeInput,
            rotation = num("shapeRotation")?.coerceIn(-1f, 1f) ?: d.rotation,
            scatter = unit("shapeScatter") ?: d.scatter,
            count = num("shapeCount")?.toInt()?.coerceIn(1, BrushStyle.MAX_COUNT) ?: d.count,
            countJitter = unit("shapeCountJitter") ?: d.countJitter,
            randomized = flag("shapeRandomise") ?: d.randomized,
            flipX = flag("shapeFlipX") ?: d.flipX,
            flipY = flag("shapeFlipY") ?: d.flipY,
            roundness = num("shapeRoundness")?.coerceIn(0.01f, 1f) ?: d.roundness,
            grainMode = if (movement != null && movement > 0f) GrainMode.Moving else d.grainMode,
            grainMovement = movement ?: d.grainMovement,
            grainScale = num("textureScale")?.let { (it * 2f).coerceIn(0.1f, 8f) } ?: d.grainScale,
            grainRotation = num("textureRotation")?.coerceIn(-1f, 1f) ?: d.grainRotation,
            grainDepth = unit("textureDepth") ?: d.grainDepth,
            grainDepthMin = unit("textureDepthMinimum") ?: d.grainDepthMin,
            grainDepthJitter = unit("textureDepthJitter") ?: d.grainDepthJitter,
            grainOffsetJitter = flag("textureOffsetJitter")?.let { if (it) 1f else 0f } ?: d.grainOffsetJitter,
            streamLine = unit("plotSmoothing") ?: d.streamLine,
            pressureTaper = taper,
            touchTaper = taper,
            dynamics = PenDynamics(
                size = Modulation(pressure = num("dynamicsPressureSize")?.coerceIn(-1f, 1f) ?: dyn.size.pressure,
                    tilt = num("dynamicsTiltSize")?.coerceIn(-1f, 1f) ?: dyn.size.tilt),
                flow = Modulation(pressure = num("dynamicsPressureFlow")?.coerceIn(-1f, 1f) ?: dyn.flow.pressure),
                opacity = Modulation(pressure = num("dynamicsPressureOpacity")?.coerceIn(-1f, 1f) ?: dyn.opacity.pressure,
                    tilt = num("dynamicsTiltOpacity")?.coerceIn(-1f, 1f) ?: dyn.opacity.tilt),
                roundness = dyn.roundness, grainDepth = dyn.grainDepth, spacingJitter = dyn.spacingJitter,
                jitterLateral = dyn.jitterLateral, jitterLinear = dyn.jitterLinear, scatter = dyn.scatter, attack = dyn.attack,
            ),
            speedDynamics = SpeedDynamics(
                size = num("dynamicsSpeedSize")?.coerceIn(-1f, 1f) ?: d.speedDynamics.size,
                opacity = num("dynamicsSpeedOpacity")?.coerceIn(-1f, 1f) ?: d.speedDynamics.opacity,
                spacing = d.speedDynamics.spacing,
                jitterSize = unit("dynamicsJitterSize") ?: d.speedDynamics.jitterSize,
                jitterOpacity = unit("dynamicsJitterOpacity") ?: d.speedDynamics.jitterOpacity,
            ),
            wetMix = WetMix(
                dilution = unit("dynamicsDilution") ?: d.wetMix.dilution,
                charge = unit("dynamicsLoad") ?: d.wetMix.charge,
                attack = unit("dynamicsWetAccumulation") ?: d.wetMix.attack,
                pull = unit("dynamicsPull") ?: d.wetMix.pull,
                grade = unit("dynamicsGrade") ?: d.wetMix.grade,
                blur = unit("dynamicsBlur") ?: d.wetMix.blur,
            ),
        )
        val minSize = unit("minSize")
        val maxSize = unit("maxSize")
        val minOpacity = unit("minOpacity")
        val maxOpacity = unit("maxOpacity")
        val limits = BrushLimits(
            minSize = minOf(minSize ?: 0f, maxSize ?: 1f),
            maxSize = maxOf(minSize ?: 0f, maxSize ?: 1f).coerceAtLeast(0.001f),
            minOpacity = minOf(minOpacity ?: 0f, maxOpacity ?: 1f),
            maxOpacity = maxOf(minOpacity ?: 0f, maxOpacity ?: 1f).coerceAtLeast(0.001f),
        )
        val name = a.string(root["name"])?.trim()?.takeIf { it.isNotEmpty() }
            ?: folder.trimEnd('/').substringAfterLast('/').ifEmpty { "Pinsel" }
        val brush = Brush(
            id = "",
            name = name,
            style = style,
            size = unit("paintSize") ?: ToolValues.DEFAULT_SIZE,
            opacity = unit("paintOpacity") ?: 1f,
            limits = limits,
        )
        return BrushArchive.Entry(brush, images)
    }
}

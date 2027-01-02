package app.atelier.core.io

import app.atelier.core.document.setAnimationSettings
import app.atelier.core.document.setHold
import app.atelier.core.document.setForegroundFrame
import app.atelier.core.document.setAnimationAssist
import app.atelier.core.document.PlaybackMode
import app.atelier.core.document.AnimationSettings
import app.atelier.core.document.BlendMode
import app.atelier.core.document.ColorProfile
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.DrawingGuide
import app.atelier.core.document.GuidePoint
import app.atelier.core.document.GuideType
import app.atelier.core.document.LayerId
import app.atelier.core.document.LayerTag
import app.atelier.core.document.Paper
import app.atelier.core.document.SymmetryMode
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import app.atelier.core.document.TextDirection
import app.atelier.core.document.TextStyle
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.FilterContent
import app.atelier.core.document.TileBlob
import app.atelier.core.document.addPage
import app.atelier.core.document.setBackgroundPage
import app.atelier.core.document.setPageAssist
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CanvasStoreTest {

    @TempDir
    lateinit var root: File

    private val store by lazy { CanvasStore(root, "test") }

    /** 600 × 300: 3 × 2 Tiles. */
    private fun document(): Document = Document.create(DocumentId.random(), 600, 300, "Ebene 1")
        .addLayer("Ebene 2")
        .setBlendMode(LayerId(2), BlendMode.Multiply)
        .setOpacity(LayerId(2), 0.5f)
        .setLocked(LayerId(1), true)

    private fun blob(layer: Long, tile: Int, vararg bytes: Int) =
        TileBlob(LayerId(layer), tile, ByteArray(bytes.size) { bytes[it].toByte() })

    private val colors = CanvasColors(listOf(10f, 1f, 1f), listOf(0f, 0f, 1f), listOf(0xFFFF0000.toInt()))

    private fun tileFiles(doc: Document, layer: Long) =
        File(store.directory(doc.id), "layers/$layer/tiles").listFiles().orEmpty().map { it.name }.sorted()

    @Test
    fun `Speichern und Laden ergeben Dokument, Farben und Tiles`() {
        val doc = document()
        store.save(doc, "Skizze", colors, listOf(blob(1, 0, 1, 2), blob(2, 4, 3), blob(2, 5, 4, 5, 6)), now = 1000)
        val loaded = store.load(doc.id)
        assertEquals(doc, loaded.document)
        assertEquals("Skizze", loaded.name)
        assertEquals(colors, loaded.colors)
        assertEquals(1000, loaded.created)
        assertEquals(
            setOf(blob(1, 0, 1, 2), blob(2, 4, 3), blob(2, 5, 4, 5, 6)),
            loaded.tiles.toSet(),
        )
        assertEquals(listOf("1_1-1.lz4", "2_1-1.lz4"), tileFiles(doc, 2), "Tile 4 = (1, 1), Tile 5 = (2, 1)")
    }

    @Test
    fun `Papier wird gespeichert, unbrauchbare Werte werden begrenzt`() {
        val doc = document().setPaper(Paper("korn-abc", 2f, 0.7f, 0.2f, 0.4f))
        store.save(doc, "", null, emptyList(), now = 1000)
        assertEquals(doc, store.load(doc.id).document)
        assertEquals(Paper("papier", Paper.MAX_SCALE, 1f, 0f, 0.5f), ManifestPaper("papier", 99f, 7f, -1f, 0.5f).toPaper())
        assertEquals(null, ManifestPaper("papier", Float.NaN).toPaper())
        assertEquals(null, ManifestPaper("").toPaper())

        val plain = document()
        store.save(plain, "", null, emptyList(), now = 1000)
        assertEquals(null, store.load(plain.id).document.paper)
        assertFalse(File(store.directory(plain.id), "manifest.json").readText().contains("\"paper\""))
    }

    @Test
    fun `Tiles kommen auf Wunsch Ebene fuer Ebene`() {
        val doc = document()
        store.save(doc, "", null, listOf(blob(1, 0, 1), blob(2, 4, 3), blob(2, 5, 4)), now = 1000)
        val opened = store.open(doc.id)
        assertEquals(doc, opened.document)
        assertEquals(1000, opened.modified)
        assertTrue(opened.tiles.isEmpty())
        val parts = mutableListOf<List<TileBlob>>()
        store.loadTiles(doc.id) { parts += it }
        assertEquals(listOf(setOf(blob(1, 0, 1)), setOf(blob(2, 4, 3), blob(2, 5, 4))), parts.map { it.toSet() })
    }

    @Test
    fun `inkrementell, leere Tiles und entfernte Ebenen raeumen auf`() {
        val doc = document()
        store.save(doc, "", null, listOf(blob(1, 0, 1), blob(2, 1, 2), blob(2, 2, 3)), now = 1)
        // Nur Tile 1 von Ebene 2 ändert sich, Tile 2 wird leer.
        store.save(doc, "", null, listOf(blob(2, 1, 9), blob(2, 2)), now = 2)
        assertEquals(listOf("1_0-2.lz4"), tileFiles(doc, 2))
        assertEquals(listOf("0_0-1.lz4"), tileFiles(doc, 1), "unverändert bleibt die alte Datei")
        assertEquals(setOf(blob(1, 0, 1), blob(2, 1, 9)), store.load(doc.id).tiles.toSet())

        val without = doc.setLocked(LayerId(1), false).deleteLayer(LayerId(1))
        store.save(without, "", null, emptyList(), now = 3)
        assertFalse(File(store.directory(doc.id), "layers/1").exists())
        assertEquals(listOf(LayerId(2)), store.load(doc.id).document.layers.map { it.id })
        assertEquals(1, store.load(doc.id).created, "Erstellzeit bleibt")
    }

    @Test
    fun `Ebenen ohne gespeicherte Tiles muessen ganz uebergeben werden`() {
        val doc = document()
        assertEquals(listOf(LayerId(1), LayerId(2)), store.layersWithoutTiles(doc), "neue Leinwand")
        store.save(doc, "", null, emptyList(), now = 1)
        assertTrue(store.layersWithoutTiles(doc).isEmpty())
        val more = doc.addLayer("Ebene 3")
        assertEquals(listOf(LayerId(3)), store.layersWithoutTiles(more))
        // Auch ein frischer Store (nach Neustart) liest es aus der Datei.
        assertEquals(listOf(LayerId(3)), CanvasStore(root).layersWithoutTiles(more))
    }

    @Test
    fun `abgebrochenes Speichern hinterlaesst den alten Stand`() {
        val doc = document()
        store.save(doc, "alt", null, listOf(blob(1, 0, 1)), now = 1)
        val dir = store.directory(doc.id)
        // Abbruch nach dem Schreiben neuer Tiles, vor dem Manifest: halbe Datei und neue Tiles liegen herum.
        File(dir, "layers/1/tiles/0_0-2.lz4").writeBytes(byteArrayOf(7))
        File(dir, "manifest.json.neu").writeText("{ halb")
        val fresh = CanvasStore(root)
        assertEquals("alt", fresh.load(doc.id).name)
        assertEquals(listOf(blob(1, 0, 1)), fresh.load(doc.id).tiles)
        fresh.save(doc, "neu", null, emptyList(), now = 2)
        assertFalse(File(dir, "manifest.json.neu").exists())
        assertFalse(File(dir, "layers/1/tiles/0_0-2.lz4").exists(), "Waise entfernt")
    }

    @Test
    fun `Liste nach Aenderung, neuere Formate und Unlesbares`() {
        val a = document()
        val b = document()
        store.save(a, "A", null, emptyList(), now = 5)
        store.save(b, "B", null, emptyList(), now = 9)
        assertEquals(listOf("B", "A"), store.list().map { it.name })
        File(root, "kaputt").mkdirs()
        File(root, "kaputt/manifest.json").writeText("nein")
        assertEquals(2, store.list().size)

        val manifest = File(store.directory(a.id), CanvasStore.MANIFEST)
        manifest.writeText(manifest.readText().replace("\"version\": ${CanvasManifest.VERSION}", "\"version\": 7"))
        assertThrows<CanvasLoadException> { CanvasStore(root).load(a.id) }
        manifest.writeText("{}")
        assertThrows<CanvasLoadException> { CanvasStore(root).load(a.id) }
    }

    @Test
    fun `Gruppen, Masken und Ebenenoptionen ueberstehen Speichern und Laden`() {
        // 1 | Gruppe 3 (2 mit Maske 4) ; 2 beschnitten, mit Alpha-Sperre; 1 Referenz.
        val doc = Document.create(DocumentId.random(), 600, 300, "Ebene 1")
            .addLayer("Ebene 2")
            .groupLayers(listOf(LayerId(2)), "Gruppe")
            .setCollapsed(LayerId(3), true)
            .setBlendMode(LayerId(3), BlendMode.Screen)
            .setClipping(LayerId(2), true)
            .setAlphaLock(LayerId(2), true)
            .setReference(LayerId(1), true)
            .setPrivate(LayerId(1), true)
            .setTag(listOf(LayerId(1)), LayerTag.Turquoise)
            .setTag(listOf(LayerId(3)), LayerTag.Grey)
            .addMask(LayerId(2))
            .setMaskVisible(LayerId(2), false)
        assertEquals(LayerId(4), doc.layer(LayerId(2))!!.mask!!.id)
        store.save(doc, "", null, listOf(blob(2, 0, 1), blob(4, 1, 7, 7)), now = 1)
        val loaded = store.load(doc.id)
        assertEquals(doc, loaded.document)
        assertTrue(loaded.document.layer(LayerId(1))!!.isPrivate)
        assertEquals(LayerTag.Grey, loaded.document.layer(LayerId(3))!!.tag, "Markierung der Gruppe")
        assertEquals(null, ManifestLayer(id = 1, name = "neu", tag = "pink").toLayer().tag, "Farbe aus einer neueren Version")
        // Solo gehört zur Ansicht und wird nicht gespeichert.
        store.save(doc.setSolo(LayerId(1)), "", null, emptyList(), now = 1)
        assertEquals(null, store.load(doc.id).document.soloLayerId)
        assertEquals(setOf(blob(2, 0, 1), blob(4, 1, 7, 7)), loaded.tiles.toSet())
        assertEquals(listOf("1_0-1.lz4"), tileFiles(doc, 4), "Masken-Tiles unter ihrer eigenen Id")
        assertTrue(store.layersWithoutTiles(doc).isEmpty())
        // Maske entfernt: ihre Tiles verschwinden beim nächsten Speichern.
        store.save(doc.deleteMask(LayerId(2)), "", null, emptyList(), now = 2)
        assertTrue(tileFiles(doc, 4).isEmpty())
    }

    @Test
    fun `gespeicherte Auswahlen ueberstehen Speichern und Laden`() {
        val doc = document()
        store.save(doc, "", null, emptyList(), now = 1)
        val size = doc.width * doc.height
        val a = ByteArray(size) { if (it % 7 == 0) 255.toByte() else 0 }
        val b = ByteArray(size) { 128.toByte() }
        store.saveSelections(doc.id, listOf(a, b))
        val loaded = store.loadSelections(doc.id, size)
        assertEquals(2, loaded.size)
        assertTrue(a.contentEquals(loaded[0]))
        assertTrue(b.contentEquals(loaded[1]))
        assertTrue(store.loadSelections(doc.id, size + 1).isEmpty(), "falsche Größe wird übergangen")
        store.saveSelections(doc.id, listOf(b))
        assertEquals(1, store.loadSelections(doc.id, size).size)
    }

    @Test
    fun `Zuschneiden ersetzt alle Tiles, Vorschaubild und Auswahlen`() {
        val doc = document()
        store.save(doc, "", null, listOf(blob(1, 0, 1), blob(2, 5, 2)), now = 1, thumbnail = byteArrayOf(9))
        store.saveSelections(doc.id, listOf(ByteArray(doc.width * doc.height)))
        val cropped = doc.copy(width = 300, height = 200)
        store.save(cropped, "", null, listOf(blob(2, 0, 7)), now = 2, dpi = 300, replaceAll = true)
        val loaded = store.load(doc.id)
        assertEquals(300, loaded.document.width)
        assertEquals(300, loaded.dpi)
        assertEquals(setOf(blob(2, 0, 7)), loaded.tiles.toSet())
        assertTrue(tileFiles(doc, 1).isEmpty(), "alte Tiles entfernt")
        assertFalse(File(store.directory(doc.id), CanvasStore.THUMBNAIL).exists())
        assertFalse(File(store.directory(doc.id), CanvasStore.SELECTIONS).exists())
    }

    @Test
    fun `Zeichenhilfe und Unterstuetzt ueberstehen Speichern und Laden`() {
        val doc = document().setAssisted(LayerId(2), true)
        val guide = DrawingGuide(
            enabled = true,
            type = GuideType.Perspective,
            hue = 120f,
            gridSize = 80f,
            origin = GuidePoint(10f, 20f),
            rotation = 0.5f,
            vanishing = listOf(GuidePoint(1f, 2f), GuidePoint(3f, 4f)),
            symmetry = SymmetryMode.Radial,
            rotational = true,
            sectors = 5,
        )
        store.save(doc, "Skizze", colors, emptyList(), now = 1000, guide = guide)
        val loaded = store.load(doc.id)
        assertEquals(doc, loaded.document)
        assertEquals(guide, loaded.guide)
        // Ohne neue Hilfe bleibt die gespeicherte erhalten.
        store.save(doc, "Skizze", colors, emptyList(), now = 2000)
        assertEquals(guide, store.load(doc.id).guide)
    }

    @Test
    fun `Radialsymmetrie ohne gespeicherte Segmentzahl behaelt acht`() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString<ManifestGuide>("""{"enabled":true,"type":4,"symmetry":3}""").toGuide()
        assertEquals(SymmetryMode.Radial, old.symmetry)
        assertEquals(8, old.sectors)
        // Unsinnige Werte fremder Dateien kommen in die Grenzen, gespiegelt auf eine gerade Zahl.
        assertEquals(32, json.decodeFromString<ManifestGuide>("""{"sectors":500}""").toGuide().sectors)
        assertEquals(2, json.decodeFromString<ManifestGuide>("""{"sectors":-3}""").toGuide().sectors)
        assertEquals(6, json.decodeFromString<ManifestGuide>("""{"sectors":5}""").toGuide().sectors)
        assertEquals(5, json.decodeFromString<ManifestGuide>("""{"sectors":5,"rotational":true}""").toGuide().sectors)
    }

    @Test
    fun `Seitenassistent und Hintergrundseite ueberstehen Speichern und Laden`() {
        val doc = Document.create(DocumentId.random(), 600, 300, "Seite 1").setPageAssist(true).addPage("Seite 2")
            .setBackgroundPage(LayerId(1), true)
        store.save(doc, "Heft", colors, emptyList(), now = 1000)
        val loaded = store.load(doc.id).document
        assertEquals(doc, loaded)
        assertTrue(loaded.pageAssist)
        assertEquals(LayerId(1), loaded.backgroundPageId)
    }

    @Test
    fun `Animationsassistent mit Einstellungen, Vordergrund und Haltedauer uebersteht Speichern und Laden`() {
        val settings = AnimationSettings(
            playback = PlaybackMode.PingPong, fps = 24, onionFrames = 5, onionOpacity = 0.3f, blendPrimary = true,
            previousColor = 0xFF0000FF.toInt(), nextColor = 0xFFFFFF00.toInt(),
        )
        val doc = Document.create(DocumentId.random(), 600, 300, "Frame 1").setAnimationAssist(true).addPage("Frame 2")
            .addPage("Frame 3").setForegroundFrame(LayerId(3), true).setHold(LayerId(2), 7).setAnimationSettings(settings)
        store.save(doc, "Trickfilm", colors, emptyList(), now = 1000)
        val loaded = store.load(doc.id).document
        assertEquals(doc, loaded)
        assertEquals(settings, loaded.animation)
        assertEquals(7, loaded.layer(LayerId(2))!!.hold)
        assertEquals(LayerId(3), loaded.foregroundFrameId)
        // Standardwerte schreiben nichts.
        val plain = Document.create(DocumentId.random(), 10, 10, "a")
        store.save(plain, "x", colors, emptyList(), now = 1000)
        assertFalse(java.io.File(store.directory(plain.id), "manifest.json").readText().contains("\"animation\""))
    }

    @Test
    fun `Textebenen ueberstehen Speichern und Laden`() {
        val content = TextContent(
            text = "Hallo\nWelt", font = "file:Eigen.ttf", sizePt = 36f, color = 0xFF112233.toInt(), align = TextAlign.Justify,
            weight = 700, italic = true, underline = true, outline = true, uppercase = true, tracking = 0.1f,
            lineSpacing = 1.5f, baseline = 2f, x = 10f, y = 20f, wrapWidth = 300f,
        )
        val doc = document().addTextLayer(content, "Text")
        store.save(doc, "Skizze", colors, emptyList(), now = 1000)
        assertEquals(doc, store.load(doc.id).document)
    }

    @Test
    fun `Zeichenbereiche ueberstehen Speichern und Laden, alte Texte bleiben lesbar`() {
        val content = TextContent(
            text = "Hallo Welt", weight = 300, kerning = 0.1f, wrapWidth = 80f, direction = TextDirection.RightToLeft, vertical = true,
        ).restyled(2, 5) { TextStyle("file:Eigen.ttf", 12f, 0x11223344, 900, true, true, true, true, 0.3f, 4f, -0.2f) }
            .restyled(7, 10) { it.copy(color = 5) }
        val doc = document().addTextLayer(content, "Text")
        store.save(doc, "Skizze", colors, emptyList(), now = 1000)
        assertEquals(doc, store.load(doc.id).document)

        val old = Json.decodeFromString<ManifestText>("""{"text":"Alt","bold":true}""").toContent()
        assertEquals(TextContent(text = "Alt", weight = 700), old)
        // Ältere Versionen lesen den Schnitt weiter aus „bold", neue Felder fehlen bei einfachem Text.
        val plain = Json.encodeToString(ManifestText.of(old))
        assertTrue("\"bold\":true" in plain)
        assertFalse(listOf("weight", "runs", "kerning", "direction", "vertical").any { it in plain })
    }

    @Test
    fun `Filterebenen ueberstehen Speichern und Laden, auch unbekannte`() {
        val filter = FilterContent.of(AdjustmentKind.Curves, mapOf("master" to listOf(0f, 0f, 0.5f, 0.7f, 1f, 1f)))
        val doc = document().addFilterLayer(filter, "Kurven").addMask(LayerId(3))
            .addFilterLayer(FilterContent("aus-der-zukunft", mapOf("x" to listOf(1f, 2f))), "Neu")
        store.save(doc, "Skizze", colors, listOf(blob(3, 0, 1), blob(4, 0, 2)), now = 1000)
        val loaded = store.load(doc.id)
        assertEquals(doc, loaded.document)
        assertEquals(setOf(blob(4, 0, 2)), loaded.tiles.toSet(), "nur die Maske hat Pixel")
        assertFalse(File(store.directory(doc.id), "manifest.json").readText().contains("\"filter\": null"))
    }

    @Test
    fun `Farbprofil und Farbtiefe ueberstehen Speichern und Laden, aeltere Dateien sind sRGB in 8 Bit`() {
        val doc = Document.create(DocumentId.random(), 600, 300, "Ebene 1", ColorProfile.CmykUncoated, deepColor = true)
        store.create(doc, "Druck", dpi = 300, now = 1000)
        val loaded = store.load(doc.id).document
        assertEquals(ColorProfile.CmykUncoated, loaded.colorProfile)
        assertTrue(loaded.deepColor)
        val manifest = File(store.directory(doc.id), "manifest.json").readText().filterNot { it.isWhitespace() }
        assertTrue("\"colorProfile\":\"cmyk-uncoated\"" in manifest && "\"bitDepth\":16" in manifest, manifest)

        val plain = document()
        store.save(plain, "", colors, emptyList(), now = 1000)
        val text = File(store.directory(plain.id), "manifest.json").readText()
        assertFalse("colorProfile" in text || "bitDepth" in text) { "Standardwerte werden nicht geschrieben" }
        val again = store.load(plain.id).document
        assertEquals(ColorProfile.Srgb, again.colorProfile)
        assertFalse(again.deepColor)
        assertEquals(ColorProfile.Srgb, ColorProfile.of("unbekannt"))
    }
}

package app.atelier.canvas

import app.atelier.core.document.FillBoundary
import app.atelier.core.document.FillOptions
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.BlendMode
import app.atelier.core.document.FilterContent
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.DocumentRenderer
import app.atelier.core.document.HistoryLabel
import app.atelier.core.document.LayerId
import app.atelier.core.document.LayerTag
import app.atelier.core.document.Paper
import app.atelier.core.document.StrokeStep
import app.atelier.core.document.currentPage
import app.atelier.core.document.pages
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CanvasControllerTest {

    /** Zeichnet die Aufrufe in Reihenfolge auf (ohne die häufigen retain-Aufrufe). */
    private class RecordingRenderer : DocumentRenderer {
        val calls = mutableListOf<String>()
        var retainedLayers: Set<LayerId> = emptySet()
        var retainedRecords: Set<Long> = emptySet()

        /** Was der Kern irgendwann freigeben durfte. */
        val dropped = mutableListOf<String>()
        override fun setDocument(document: Document) {
            calls += "doc(" + document.layers.joinToString(",") { it.id.value.toString() } + ")"
        }
        override fun copyLayerPixels(from: LayerId, to: LayerId) {
            calls += "copy($from>$to)"
        }
        override fun mergeLayerPixels(sources: List<LayerId>, target: LayerId, record: Long) {
            calls += "merge(${sources.joinToString(",")}>$target#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun clearLayerPixels(id: LayerId, record: Long) {
            calls += "clear($id#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun swapPixels(record: Long) {
            val local = if (record >= CanvasController.FIRST_DOCUMENT_RECORD) "#${record - CanvasController.FIRST_DOCUMENT_RECORD}" else "s$record"
            calls += "swap($local)"
        }
        override fun fillPreview(id: LayerId, x: Float, y: Float, argb: Int, threshold: Float, recolor: Boolean, options: FillOptions) {
            fillOptions = options
            calls += (if (recolor) "recolor" else "fill") + "($id,$x,$y,$threshold)"
        }
        override fun fillCommit(record: Long) {
            calls += "fillCommit(#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        var fillOptions = FillOptions()
        override fun fillCancel(record: Long) {
            calls += if (record == 0L) "fillCancel" else "fillCancel(#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun applyMaskPixels(owner: LayerId, record: Long) {
            calls += "applyMask($owner#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun rasterizeFilterPixels(layer: LayerId, record: Long) {
            calls += "rasterizeFilter($layer#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun invertLayerPixels(id: LayerId, record: Long) {
            calls += "invert($id#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun fillLayerPixels(id: LayerId, argb: Int, record: Long) {
            calls += "fillLayer($id,${Integer.toHexString(argb)}#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun select(op: app.atelier.core.document.SelectionOp, record: Long) {
            calls += "select(${op::class.simpleName}#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun copySelectionPixels(from: LayerId, to: LayerId) {
            calls += "copySel($from>$to)"
        }
        override fun adjustBegin(layer: LayerId, pen: Boolean) {
            calls += "adjustBegin($layer,$pen)"
        }
        override fun adjustSet(params: app.atelier.core.document.AdjustmentParams) {
            calls += "adjustSet(${params.kind})"
        }
        override fun adjustPaint(points: FloatArray, radius: Float, opacity: Float) {
            calls += "adjustPaint(${points.size / 2})"
        }
        override fun adjustCommit(record: Long) {
            calls += "adjustCommit(#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun adjustCancel() {
            calls += "adjustCancel"
        }
        override fun placeImage(id: LayerId, canvasPixels: ByteArray) {
            calls += "place($id,${canvasPixels.size})"
        }
        override fun pasteMaskPixels(mask: LayerId, canvasPixels: ByteArray, record: Long) {
            calls += "pasteMask($mask,${canvasPixels.size}#${record - CanvasController.FIRST_DOCUMENT_RECORD})"
        }
        override fun retainHistory(layers: Set<LayerId>, records: Set<Long>) {
            dropped += (retainedLayers - layers).map { "Ebene ${it.value}" } + (retainedRecords - records).map { "Eintrag $it" }
            retainedLayers = layers
            retainedRecords = records
        }
    }

    private val renderer = RecordingRenderer()
    private val changes = mutableListOf<Document>()
    private var historyChanges = 0
    private fun controller(capacity: Int = 250) = CanvasController(
        Document.create(DocumentId.random(), 2048, 2048, "Ebene 1"),
        renderer,
        layerName = { "Ebene $it" },
        onChange = { changes += it },
        onHistoryChange = { historyChanges++ },
        capacity = capacity,
    )

    @Test
    fun `Papier - Regler ziehen ist ein Schritt, neue Textur ein eigener`() {
        val c = controller()
        c.setPaper(Paper("papier"))
        for (s in listOf(0.7f, 0.8f, 0.9f)) c.setPaper(Paper("papier", strength = s))
        c.setPaper(Paper("leinwand"))
        c.setPaper(null)
        assertNull(c.document.paper)
        c.undo()
        assertEquals("leinwand", c.document.paper?.texture)
        c.undo()
        assertEquals(0.9f, c.document.paper?.strength)
        c.undo()
        assertEquals(0.6f, c.document.paper?.strength)
        c.undo()
        assertNull(c.document.paper)
        assertFalse(c.canUndo)
    }

    @Test
    fun `Startdokument wird sofort uebergeben`() {
        val c = controller()
        assertEquals(listOf("doc(1)"), renderer.calls)
        assertFalse(c.canUndo)
    }

    private fun hsb(hue: Float) = FilterContent.of(AdjustmentKind.HueSaturationBrightness, mapOf(FilterContent.HSB to listOf(hue, 0f, 0f)))

    @Test
    fun `Filterebene anlegen und einstellen ist ein Schritt, Verwerfen entfernt sie`() {
        val c = controller()
        c.addFilter(hsb(0f), "Farbton")
        assertFalse(c.canUndo)
        c.endFilterEdit(apply = false)
        assertEquals(listOf(LayerId(1)), c.document.layers.map { it.id })
        c.addFilter(hsb(0f), "Farbton")
        val id = c.document.activeLayerId
        assertEquals(LayerId(3), id, "Ids werden nicht wiederverwendet")
        for (h in listOf(0.1f, 0.2f)) c.previewFilter(id, hsb(h))
        c.endFilterEdit(apply = true)
        assertEquals(HistoryLabel.AddFilter, c.undo()?.label)
        assertEquals(1, c.document.layers.size)
        c.redo()
        assertEquals(hsb(0.2f), c.document.layer(id)?.filter)
    }

    @Test
    fun `Filter aendern - Abbrechen stellt her, ein anderer Schritt schliesst ab`() {
        val c = controller()
        c.addFilter(hsb(0.1f), "Farbton")
        c.endFilterEdit(apply = true)
        val id = c.document.activeLayerId
        c.previewFilter(id, hsb(0.5f))
        c.endFilterEdit(apply = false)
        assertEquals(hsb(0.1f), c.document.layer(id)?.filter)
        c.previewFilter(id, hsb(0.5f))
        c.setOpacity(id, 0.5f)
        assertEquals(HistoryLabel.Opacity, c.undo()?.label)
        assertEquals(hsb(0.5f), c.document.layer(id)?.filter)
        assertEquals(HistoryLabel.EditFilter, c.undo()?.label)
        assertEquals(hsb(0.1f), c.document.layer(id)?.filter)
    }

    @Test
    fun `Filterebene nimmt keine Pixel an, ihre Maske schon`() {
        val c = controller()
        c.addFilter(hsb(0.1f), "Farbton")
        c.endFilterEdit(apply = true)
        val id = c.document.activeLayerId
        assertFalse(c.canPaint() || c.beginAdjust(pen = false) || c.beginTransform())
        assertFalse(c.clear(id) || c.invert(id) || c.fill(id, 0) || c.copyPasteSelection("x") || c.applyMask(id))
        c.addMask(id)
        assertTrue(c.canPaint())
        assertEquals(listOf(c.document.activeLayer.mask!!.id), c.transformTargets())
        c.addLayer()
        assertFalse(c.canMergeDown(c.document.activeLayerId), "auf einen Filter lässt sich nichts legen")
        assertFalse(c.merge(listOf(id, c.document.activeLayerId)))
        assertTrue(c.canMergeDown(id))
    }

    @Test
    fun `Filterebene rasterisieren uebergibt erst die Pixel, dann den Stapel`() {
        val c = controller()
        c.addFilter(hsb(0.1f), "Farbton")
        c.endFilterEdit(apply = true)
        val id = c.document.activeLayerId
        renderer.calls.clear()
        c.rasterize(id)
        assertEquals(listOf("rasterizeFilter(2#0)", "doc(1,2)"), renderer.calls)
        assertTrue(c.document.activeLayer.hasPixels)
        c.undo()
        assertEquals("swap(#0)", renderer.calls.last())
        assertTrue(c.document.activeLayer.isFilter)
    }

    @Test
    fun `Duplizieren uebergibt erst den Stapel, dann die Pixel`() {
        val c = controller()
        c.duplicate(LayerId(1))
        assertEquals(listOf("doc(1)", "doc(1,2)", "copy(1>2)"), renderer.calls)
        assertEquals(LayerId(2), c.document.activeLayerId)
    }

    @Test
    fun `Zusammenfuehren sichert das Ziel und uebergibt erst die Pixel, dann den Stapel`() {
        val c = controller()
        c.addLayer()
        c.setBlendMode(LayerId(2), BlendMode.Multiply)
        renderer.calls.clear()
        assertTrue(c.mergeDown(LayerId(2)))
        assertEquals(listOf("merge(1,2>1#0)", "doc(1)"), renderer.calls)
        assertEquals(BlendMode.Normal, c.document.activeLayer.blendMode)
    }

    @Test
    fun `Rueckgaengig nach Zusammenfuehren belebt die Ebene und tauscht das Ziel`() {
        val c = controller()
        c.addLayer()
        c.mergeDown(LayerId(2))
        renderer.calls.clear()
        assertEquals(HistoryLabel.MergeLayers, c.undo()!!.label)
        assertEquals(listOf("doc(1,2)", "swap(#0)"), renderer.calls)
        assertEquals(2, c.document.layers.size)
        renderer.calls.clear()
        c.redo()
        assertEquals(listOf("doc(1)", "swap(#0)"), renderer.calls)
        assertEquals(1, c.document.layers.size)
    }

    @Test
    fun `Fuellen ist ein Schritt mit gesicherten Pixeln`() {
        val c = controller()
        renderer.calls.clear()
        assertTrue(c.previewFill(10f, 20f, 0xFFFF0000.toInt(), 0.2f))
        assertTrue(c.previewFill(10f, 20f, 0xFFFF0000.toInt(), 0.4f))
        assertFalse(c.canUndo, "Vorschau ist noch kein Schritt")
        c.commitFill()
        c.commitFill()  // ohne Vorschau wirkungslos
        assertEquals(listOf("fill(1,10.0,20.0,0.2)", "fill(1,10.0,20.0,0.4)", "fillCommit(#0)"), renderer.calls)
        assertEquals(HistoryLabel.Fill, c.undo()!!.label)
        assertEquals("swap(#0)", renderer.calls.last())

        renderer.calls.clear()
        c.previewFill(1f, 1f, 0, 0f)
        c.cancelFill()
        c.cancelFill()
        assertEquals(listOf("fill(1,1.0,1.0,0.0)", "fillCancel"), renderer.calls)

        c.setLocked(LayerId(1), true)
        renderer.calls.clear()
        assertFalse(c.previewFill(1f, 1f, 0, 0f), "gesperrte Ebene")
        c.setLocked(LayerId(1), false)
        c.setVisible(LayerId(1), false)
        assertFalse(c.previewFill(1f, 1f, 0, 0f), "ausgeblendete Ebene")
        assertTrue(renderer.calls.none { it.startsWith("fill") })
    }

    @Test
    fun `Uebernommene Fuellung laesst sich abbrechen und verschwindet aus der Historie`() {
        val c = controller()
        assertFalse(c.abortFill(), "noch nichts gefüllt")
        val options = FillOptions(FillBoundary.Visible, 8, true)
        c.previewFill(10f, 20f, 0xFFFF0000.toInt(), 0.2f, options = options)
        assertEquals(options, renderer.fillOptions)
        assertFalse(c.abortFill(), "eine Vorschau verwirft cancelFill")
        c.commitFill()
        renderer.calls.clear()
        assertTrue(c.abortFill())
        assertEquals("fillCancel(#0)", renderer.calls.first())
        assertFalse(c.canUndo)
        assertFalse(c.canRedo, "kein Wiederholen einer halben Füllung")
        assertTrue(renderer.retainedRecords.isEmpty())

        // Inzwischen ist etwas anderes geschehen: dieser Schritt bleibt.
        c.previewFill(10f, 20f, 0xFFFF0000.toInt(), 0.2f)
        c.commitFill()
        c.addLayer()
        assertFalse(c.abortFill())
        assertTrue(c.canUndo)
    }

    @Test
    fun `Umfaerben ist ein eigener Schritt, Rueckgaengig verwirft eine stehende Vorschau`() {
        val c = controller()
        renderer.calls.clear()
        assertTrue(c.previewFill(5f, 6f, 0xFF00FF00.toInt(), 0.3f, recolor = true))
        assertTrue(c.fillPreviewing)
        c.commitFill()
        assertEquals(listOf("recolor(1,5.0,6.0,0.3)", "fillCommit(#0)"), renderer.calls)
        assertTrue(c.canUndo)

        // Neue Vorschau, dann Rückgängig: die Vorschau verschwindet, der vorige Schritt wird zurückgenommen.
        c.previewFill(5f, 6f, 0xFF0000FF.toInt(), 0.3f, recolor = true)
        renderer.calls.clear()
        assertEquals(HistoryLabel.Recolor, c.undo()!!.label)
        assertEquals("fillCancel", renderer.calls.first())
        assertFalse(c.fillPreviewing)
        assertTrue(c.canRedo)
    }

    @Test
    fun `Vereinfachtes Rueckgaengig nimmt einen beendeten Modus als Block`() {
        val c = controller()
        c.addLayer()
        c.beginModeGroup()
        c.setOpacity(c.document.activeLayerId, 0.5f)
        c.setVisible(c.document.activeLayerId, false)
        // Solange der Modus läuft: Schritt für Schritt.
        assertEquals(HistoryLabel.Visibility, c.undo()!!.label)
        c.redo()
        c.endModeGroup()
        // Danach beide auf einmal, der Schritt davor bleibt.
        c.undo()
        assertEquals(1f, c.document.activeLayer.opacity)
        assertTrue(c.document.activeLayer.visible)
        assertEquals(2, c.document.layers.size)
        c.redo()
        assertFalse(c.document.activeLayer.visible)
        assertEquals(0.5f, c.document.activeLayer.opacity)
        // Ausgeschaltet: wieder einzeln.
        c.simplifiedUndo = false
        c.undo()
        assertEquals(0.5f, c.document.activeLayer.opacity)
        assertTrue(c.document.activeLayer.visible)
    }

    @Test
    fun `Bild einfuegen legt eine Ebene an, Rueckgaengig nimmt sie wieder weg`() {
        val c = controller()
        renderer.calls.clear()
        c.insertImage("Eingefügtes Bild", ByteArray(12))
        assertEquals(listOf("doc(1,2)", "place(2,12)"), renderer.calls)
        assertEquals("Eingefügtes Bild", c.document.activeLayer.name)
        renderer.calls.clear()
        assertEquals(HistoryLabel.InsertImage, c.undo()!!.label)
        assertEquals(listOf("doc(1)"), renderer.calls)
        renderer.calls.clear()
        c.redo()
        assertEquals(listOf("doc(1,2)"), renderer.calls, "der Kern belebt die Ebene samt Pixeln")
    }

    @Test
    fun `Striche werden zu eigenen Schritten`() {
        val c = controller()
        c.onStrokeCommitted(1, LayerId(1))
        c.onStrokeCommitted(2, LayerId(1))
        assertTrue(c.canUndo)
        renderer.calls.clear()
        assertEquals(HistoryLabel.Stroke, c.undo()!!.label)
        assertEquals(listOf("swap(s2)"), renderer.calls)
        c.redo()
        assertEquals(listOf("swap(s2)", "swap(s2)"), renderer.calls)  // Wiederholen = erneut tauschen
        assertTrue(changes.isEmpty())  // das Dokument selbst bleibt gleich
    }

    @Test
    fun `Loeschen rueckgaengig bringt die Ebene zurueck, bis die Historie sie vergisst`() {
        val c = controller()
        c.addLayer()
        c.onStrokeCommitted(1, LayerId(2))
        c.delete(LayerId(2))
        assertTrue(LayerId(2) in renderer.retainedLayers)  // Pixel bleiben im Kern
        c.undo()
        assertEquals(listOf(LayerId(1), LayerId(2)), c.document.layers.map { it.id })
        c.redo()  // wieder gelöscht
        c.undo()
        c.undo()  // Strich
        c.undo()  // neue Ebene
        assertEquals(listOf(LayerId(1)), c.document.layers.map { it.id })
        c.addLayer()  // neuer Schritt: das Wiederholbare mit Ebene 2 ist weg
        // Die neue Ebene bekommt eine frische Id, nie die einer aufbewahrten (sonst erschiene alter Inhalt).
        assertEquals(LayerId(3), c.document.activeLayerId)
        assertFalse(LayerId(2) in renderer.retainedLayers)
        assertEquals(emptySet<Long>(), renderer.retainedRecords)
    }

    @Test
    fun `Leeren sichert unter eigener Nummer und laesst sich zuruecknehmen`() {
        val c = controller()
        renderer.calls.clear()
        assertTrue(c.clear(LayerId(1)))
        assertEquals(listOf("clear(1#0)"), renderer.calls)
        c.undo()
        assertEquals(listOf("clear(1#0)", "doc(1)", "swap(#0)"), renderer.calls)
        assertEquals(setOf(CanvasController.FIRST_DOCUMENT_RECORD), renderer.retainedRecords)
    }

    @Test
    fun `Deckkraft ziehen ergibt einen einzigen Schritt`() {
        val c = controller()
        for (o in listOf(0.9f, 0.7f, 0.5f, 0.3f)) c.setOpacity(LayerId(1), o)
        c.undo()
        assertEquals(1f, c.document.activeLayer.opacity)
        assertFalse(c.canUndo)
    }

    @Test
    fun `Seitenassistent ist Ansicht, neue Seiten und Hintergrund sind Schritte`() {
        val c = controller()
        c.setPageAssist(true)
        assertFalse(c.canUndo, "Einschalten ist kein Schritt")
        c.nextPage()
        assertEquals(2, c.document.pages.size, "auf der letzten Seite legt Weiter eine neue an")
        assertEquals(HistoryLabel.AddPage, c.undo()!!.label)
        assertTrue(c.document.pageAssist, "Rückgängig schaltet den Seitenassistenten nicht aus")
        c.redo()
        assertTrue(c.previousPage())
        assertEquals(LayerId(1), c.document.currentPage.id)
        assertFalse(c.previousPage(), "erste Seite")
        assertTrue(c.setBackgroundPage(LayerId(1), true))
        assertFalse(c.movePage(LayerId(2), -1), "nicht links neben die Hintergrundseite")
        assertFalse(c.setBackgroundPage(LayerId(2), true), "nur die Seite ganz links")
        assertEquals(HistoryLabel.BackgroundPage, c.undo()!!.label)
        assertTrue(c.movePage(LayerId(2), -1))
        assertEquals(listOf(LayerId(2), LayerId(1)), c.document.pages.map { it.id })
        c.setPageAssist(false)
        assertEquals(HistoryLabel.MovePage, c.undo()!!.label)
        assertFalse(c.document.pageAssist)
    }

    @Test
    fun `Animationsassistent – Frames, Haltedauer und Vordergrund sind Schritte, Einstellungen nicht`() {
        val c = controller()
        c.setAnimationAssist(true)
        c.setAnimationSettings(c.document.animation.copy(fps = 24, onionFrames = 1))
        assertFalse(c.canUndo, "Einschalten und Einstellungen sind Ansicht")
        c.addPage()
        c.nextPage()
        assertEquals(3, c.document.pages.size, "auf dem letzten Frame legt Weiter einen neuen an")
        assertEquals(HistoryLabel.AddFrame, c.undo()!!.label)
        c.redo()
        c.setHold(LayerId(2), 3)
        c.setHold(LayerId(2), 5)
        assertEquals(5, c.document.layer(LayerId(2))!!.hold)
        assertEquals(HistoryLabel.Hold, c.undo()!!.label)
        assertEquals(0, c.document.layer(LayerId(2))!!.hold, "aufeinanderfolgende Änderungen sind ein Schritt")
        assertFalse(c.setForegroundFrame(LayerId(1), true), "nur der Frame ganz rechts")
        assertTrue(c.setForegroundFrame(LayerId(3), true))
        assertFalse(c.movePage(LayerId(2), 1), "nicht rechts neben den Vordergrund")
        c.duplicateFrame(LayerId(3))
        assertEquals(LayerId(3), c.document.pages.last().id, "die Kopie des Vordergrunds kommt links davor")
        assertEquals(HistoryLabel.DuplicateFrame, c.undo()!!.label)
        assertEquals(HistoryLabel.ForegroundFrame, c.undo()!!.label)
        assertTrue(c.movePage(LayerId(1), 2))
        assertEquals(HistoryLabel.MoveFrame, c.undo()!!.label)
        assertTrue(c.document.animationAssist, "Rückgängig schaltet den Assistenten nicht aus")
        assertEquals(24, c.document.animation.fps)
    }

    @Test
    fun `Auswahl der aktiven Ebene ist kein Schritt`() {
        val c = controller()
        c.addLayer()
        c.select(LayerId(1))
        assertEquals(LayerId(1), c.document.activeLayerId)
        assertEquals(HistoryLabel.AddLayer, c.undo()!!.label)
        assertNull(c.undo())
    }

    @Test
    fun `Gesperrte Ebenen werden nicht geloescht, geleert oder zusammengefuehrt`() {
        val c = controller()
        c.addLayer()
        c.setLocked(LayerId(2), true)
        renderer.calls.clear()
        assertFalse(c.delete(LayerId(2)))
        assertFalse(c.clear(LayerId(2)))
        assertFalse(c.mergeDown(LayerId(2)))
        assertFalse(c.merge(setOf(LayerId(1), LayerId(2))))
        assertTrue(renderer.calls.isEmpty())
    }

    @Test
    fun `letzte Ebene laesst sich nicht loeschen`() {
        val c = controller()
        assertFalse(c.delete(LayerId(1)))
        c.addLayer()
        assertTrue(c.delete(LayerId(2)))
    }

    @Test
    fun `Speicherbudget verwirft aelteste Schritte`() {
        val c = controller()
        c.onStrokeCommitted(1, LayerId(1))
        c.onStrokeCommitted(2, LayerId(1))
        c.enforceBudget(historyBytes = 500, budgetBytes = 1000)
        assertEquals(setOf(1L, 2L), renderer.retainedRecords)
        c.enforceBudget(historyBytes = 5000, budgetBytes = 1000)
        assertEquals(setOf(2L), renderer.retainedRecords)
        c.enforceBudget(historyBytes = 5000, budgetBytes = 1000)
        assertEquals(setOf(2L), renderer.retainedRecords)  // der letzte Schritt bleibt
    }

    @Test
    fun `Tiefe der Historie ist begrenzt`() {
        val c = controller(capacity = 2)
        repeat(5) { c.onStrokeCommitted(it + 1L, LayerId(1)) }
        assertEquals(setOf(4L, 5L), renderer.retainedRecords)
    }

    @Test
    fun `Umbenennen ignoriert leere Namen`() {
        val c = controller()
        c.rename(LayerId(1), "   ")
        assertFalse(c.canUndo)
        c.rename(LayerId(1), "  Skizze ")
        assertEquals("Skizze", c.document.activeLayer.name)
        assertTrue(historyChanges > 0)
    }

    // --- Gruppen, Masken und Ebenenoptionen (Spec 04 §2–6) ---

    @Test
    fun `Gruppe glaetten setzt erst die Pixel zusammen und ist ein Schritt`() {
        val c = controller()
        c.addLayer()
        c.combineDown(LayerId(2))  // Gruppe 3 aus 1 und 2
        renderer.calls.clear()
        assertTrue(c.flatten(LayerId(3)))
        assertEquals(listOf("merge(1,2>3#0)", "doc(3)"), renderer.calls)
        assertEquals(HistoryLabel.Flatten, c.undo()!!.label)
        assertEquals(listOf(1L, 2L, 3L), c.document.layers.map { it.id.value })
        assertFalse(c.flatten(LayerId(1)), "nur Gruppen")
    }

    @Test
    fun `Gruppe duplizieren kopiert die Pixel jeder Ebene und Maske`() {
        val c = controller()
        c.addLayer()
        c.addMask(LayerId(2))  // Maske 3
        c.group(listOf(LayerId(1), LayerId(2)))  // Gruppe 4
        renderer.calls.clear()
        c.duplicate(LayerId(4))
        assertEquals(listOf("doc(1,2,4,5,6,8)", "copy(1>5)", "copy(2>6)", "copy(3>7)"), renderer.calls)
    }

    @Test
    fun `Maske anwenden backt sie ein und entfernt sie`() {
        val c = controller()
        c.addMask(LayerId(1))
        assertTrue(c.document.maskSelected)
        renderer.calls.clear()
        assertTrue(c.applyMask(LayerId(1)))
        assertEquals(listOf("applyMask(1#0)", "doc(1)"), renderer.calls)
        assertNull(c.document.layer(LayerId(1))!!.mask)
        renderer.calls.clear()
        c.undo()
        assertEquals(listOf("doc(1)", "swap(#0)"), renderer.calls)
        assertEquals(LayerId(2), c.document.layer(LayerId(1))!!.mask!!.id)
    }

    @Test
    fun `Umkehren und Fuellen sind Pixel-Schritte, auf der Maske in Graustufen`() {
        val c = controller()
        assertTrue(c.invert(LayerId(1)))
        assertTrue(c.fill(LayerId(1), 0xFFFF0000.toInt()))
        c.addMask(LayerId(1))
        assertTrue(c.fill(LayerId(2), 0xFFFF0000.toInt()))
        assertEquals(
            listOf("invert(1#0)", "fillLayer(1,ffff0000#1)", "fillLayer(2,ff4d4d4d#2)"),
            renderer.calls.filter { it.startsWith("invert") || it.startsWith("fillLayer") },
        )
        assertEquals(HistoryLabel.FillLayer, c.undo()!!.label)
        c.setLocked(LayerId(1), true)
        assertFalse(c.invert(LayerId(1)))
        assertFalse(c.fill(LayerId(2), 0))
    }

    @Test
    fun `ColorDrop fuellt auf der Maske in Graustufen und nicht in Gruppen`() {
        val c = controller()
        c.addMask(LayerId(1))
        assertTrue(c.previewFill(1f, 2f, 0xFF00FF00.toInt(), 0.1f))
        assertEquals("fill(2,1.0,2.0,0.1)", renderer.calls.last())
        assertEquals(0xFF969696.toInt(), c.paintColor(0xFF00FF00.toInt()))
        c.cancelFill()
        c.select(LayerId(1))
        c.group(listOf(LayerId(1)))
        c.select(LayerId(3))
        assertFalse(c.canPaint(), "auf eine Gruppe wird nicht gemalt")
        assertFalse(c.previewFill(1f, 2f, 0, 0.1f))
        c.select(LayerId(1))
        c.setVisible(LayerId(3), false)
        assertFalse(c.canPaint(), "Ebene in ausgeblendeter Gruppe")
    }

    @Test
    fun `Optionen Alpha-Sperre Clipping Referenz und Maske sind Schritte`() {
        val c = controller()
        c.addLayer()
        c.setAlphaLock(LayerId(2), true)
        c.setClipping(LayerId(2), true)
        c.setReference(LayerId(1), true)
        c.addMask(LayerId(2))
        c.setMaskVisible(LayerId(2), false)
        val layer = c.document.layer(LayerId(2))!!
        assertTrue(layer.alphaLock && layer.clipping)
        assertFalse(layer.mask!!.visible)
        assertEquals(LayerId(1), c.document.referenceLayer!!.id)
        assertEquals(HistoryLabel.Mask, c.undo()!!.label)
        assertEquals(HistoryLabel.Mask, c.undo()!!.label)
        assertEquals(HistoryLabel.Reference, c.undo()!!.label)
        assertEquals(HistoryLabel.Clipping, c.undo()!!.label)
        assertEquals(HistoryLabel.AlphaLock, c.undo()!!.label)
        // Masken-Ids bleiben für die Historie erreichbar.
        c.redo(); c.redo(); c.redo(); c.redo()
        assertTrue(LayerId(3) in renderer.retainedLayers)
    }

    // --- Auswahl (Spec 06 §1) ---

    @Test
    fun `Auswahl ist ein Schritt, Ziehen am Schwellwert bleibt derselbe`() {
        val c = controller()
        renderer.calls.clear()
        c.select(app.atelier.core.document.SelectionOp.Flood(1f, 2f, 0.1f))
        c.select(app.atelier.core.document.SelectionOp.Flood(1f, 2f, 0.3f), continuing = true)
        c.endSelection()
        assertTrue(c.document.selectionActive)
        assertEquals(listOf("select(Flood#0)", "doc(1)", "select(Flood#0)"), renderer.calls)
        // Neue Geste: neuer Eintrag; Rückgängig tauscht ihn zurück.
        c.select(app.atelier.core.document.SelectionOp.Clear)
        assertFalse(c.document.selectionActive)
        renderer.calls.clear()
        assertEquals(HistoryLabel.Selection, c.undo()!!.label)
        assertEquals(listOf("doc(1)", "swap(#1)"), renderer.calls)
        assertTrue(c.document.selectionActive)
        // Aufheben ohne Auswahl ist kein Schritt.
        c.undo()
        renderer.calls.clear()
        c.select(app.atelier.core.document.SelectionOp.Clear)
        assertTrue(renderer.calls.isEmpty())
    }

    @Test
    fun `Kopieren und Einfuegen legt eine Ebene an und kopiert die Auswahl`() {
        val c = controller()
        renderer.calls.clear()
        assertTrue(c.copyPasteSelection("Aus Auswahl"))
        assertEquals(listOf("doc(1,2)", "copySel(1>2)"), renderer.calls)
        assertEquals("Aus Auswahl", c.document.activeLayer.name)
        assertEquals(HistoryLabel.CopyPaste, c.undo()!!.label)
    }

    @Test
    fun `Ebeneninhalt auswaehlen`() {
        val c = controller()
        renderer.calls.clear()
        c.selectLayerContent(LayerId(1))
        assertEquals("select(FromLayer#0)", renderer.calls.first())
        assertTrue(c.document.selectionActive)
    }

    // --- Anpassungen (Spec 07) ---

    @Test
    fun `Anpassung anwenden ist ein Schritt, ohne Aenderung oder abgebrochen keiner`() {
        val c = controller()
        renderer.calls.clear()
        assertTrue(c.beginAdjust(pen = false))
        c.updateAdjust(app.atelier.core.document.AdjustmentParams(app.atelier.core.document.AdjustmentKind.Sharpen, floatArrayOf(0.5f)))
        c.endAdjust(apply = true)
        assertEquals(listOf("adjustBegin(1,false)", "adjustSet(Sharpen)", "adjustCommit(#0)"), renderer.calls)
        assertEquals(HistoryLabel.Adjustment, c.undo()!!.label)
        renderer.calls.clear()
        c.beginAdjust(pen = true)
        c.paintAdjust(floatArrayOf(1f, 2f, 3f, 4f), 10f, 1f)
        c.endAdjust(apply = false)
        assertEquals(listOf("adjustBegin(1,true)", "adjustPaint(2)", "adjustCancel"), renderer.calls)
        renderer.calls.clear()
        c.beginAdjust(pen = false)
        c.endAdjust(apply = true)  // nichts geändert
        assertEquals(listOf("adjustBegin(1,false)", "adjustCancel"), renderer.calls)
    }

    @Test
    fun `Anpassung nicht auf Gruppen und auf der Maske, wenn sie ausgewaehlt ist`() {
        val c = controller()
        c.addMask(LayerId(1))
        renderer.calls.clear()
        assertTrue(c.beginAdjust(pen = false))
        assertEquals("adjustBegin(2,false)", renderer.calls.first())
        c.endAdjust(apply = false)
        c.select(LayerId(1))
        c.group(listOf(LayerId(1)))
        c.select(LayerId(3))
        assertFalse(c.beginAdjust(pen = false))
    }

    @Test
    fun `Solo ist kein Schritt, bleibt beim Rueckgaengig und endet vor dem Zusammenfuehren`() {
        val c = controller()
        c.addLayer()
        c.toggleSolo(LayerId(2))
        assertEquals(LayerId(2), c.document.soloLayerId)
        assertTrue(c.document.isSoloHidden(LayerId(1)))
        c.setVisible(LayerId(1), false)
        c.undo()
        assertEquals(LayerId(2), c.document.soloLayerId, "Rückgängig ändert die Ansicht nicht")
        assertTrue(c.document.layer(LayerId(1))!!.visible)
        c.undo()
        assertEquals(HistoryLabel.AddLayer, c.redo()!!.label)
        c.toggleSolo(LayerId(2))
        assertNull(c.document.soloLayerId, "erneut halten schaltet aus")
        c.toggleSolo(LayerId(2))
        assertTrue(c.merge(listOf(LayerId(1), LayerId(2))))
        assertNull(c.document.soloLayerId)
    }

    @Test
    fun `Sammelmenue dupliziert und loescht in einem Schritt, privates Bild`() {
        val c = controller()
        c.addLayer()
        c.addLayer()
        c.duplicateAll(listOf(LayerId(1), LayerId(3)))
        assertEquals(listOf(1L, 4L, 2L, 3L, 5L), c.document.layers.map { it.id.value })
        assertEquals(HistoryLabel.DuplicateLayer, c.undo()!!.label)
        assertEquals(listOf(1L, 2L, 3L), c.document.layers.map { it.id.value })
        c.setLocked(LayerId(2), true)
        assertTrue(c.deleteAll(listOf(LayerId(2), LayerId(3))))
        assertEquals(listOf(1L, 2L), c.document.layers.map { it.id.value }, "gesperrte bleibt")
        assertFalse(c.deleteAll(listOf(LayerId(2))))
        c.insertImage("Privates Foto", ByteArray(4), asPrivate = true)
        assertTrue(c.document.activeLayer.isPrivate)
        c.setPrivate(c.document.activeLayerId, false)
        assertFalse(c.document.activeLayer.isPrivate)
        assertEquals(HistoryLabel.Private, c.undo()!!.label)
    }

    // --- Ebenenkomfort (Spec 13 §5.1) ---

    @Test
    fun `Deckkraft und Farbmarkierung fuer mehrere Ebenen sind je ein Schritt`() {
        val c = controller()
        c.addLayer()
        c.addLayer()
        val ids = listOf(LayerId(1), LayerId(3))
        for (o in listOf(0.8f, 0.6f, 0.5f)) c.setOpacityAll(ids, o)
        assertEquals(listOf(0.5f, 1f, 0.5f), c.document.layers.map { it.opacity })
        assertEquals(HistoryLabel.Opacity, c.undo()!!.label)
        assertEquals(listOf(1f, 1f, 1f), c.document.layers.map { it.opacity })
        c.setTag(ids, LayerTag.Violet)
        assertEquals(listOf(LayerTag.Violet, null, LayerTag.Violet), c.document.layers.map { it.tag })
        assertEquals(HistoryLabel.Tag, c.undo()!!.label)
        assertEquals(listOf(null, null, null), c.document.layers.map { it.tag })
        c.redo()
        assertEquals(LayerTag.Violet, c.document.layer(LayerId(1))!!.tag)
    }

    @Test
    fun `Einfuegen in eine Maske ist ein Schritt und laesst die Ebenen, wie sie sind`() {
        val c = controller()
        c.addMask(LayerId(1))
        val before = c.document
        renderer.calls.clear()
        assertTrue(c.pasteIntoMask(LayerId(2), ByteArray(12)))
        assertEquals(before, c.document)
        assertEquals(1, renderer.calls.count { it.startsWith("pasteMask(2,12#") })
        assertEquals(HistoryLabel.PasteMask, c.undo()!!.label)
        assertTrue(renderer.calls.last().startsWith("swap(#"))
        c.setLocked(LayerId(1), true)
        assertFalse(c.pasteIntoMask(LayerId(2), ByteArray(12)), "gesperrt")
        assertFalse(c.pasteIntoMask(LayerId(1), ByteArray(12)), "keine Maske")
    }

    // --- Striche, die der Kern noch fertig zeichnet (Spec 13 §1.3) ---

    /** Controller, dessen Kern beim Abwarten die Striche aus [waiting] meldet. */
    private fun settling(waiting: ArrayDeque<Long>): CanvasController {
        lateinit var c: CanvasController
        c = CanvasController(
            Document.create(DocumentId.random(), 2048, 2048, "Ebene 1"),
            renderer,
            layerName = { "Ebene $it" },
            settle = { while (waiting.isNotEmpty()) c.onStrokeCommitted(waiting.removeFirst(), LayerId(1)) },
        )
        return c
    }

    @Test
    fun `Rueckgaengig direkt nach dem Absetzen nimmt den eben gezogenen Strich zurueck`() {
        val waiting = ArrayDeque<Long>()
        val c = settling(waiting)
        c.onStrokeCommitted(1, LayerId(1))
        waiting += 2L
        renderer.calls.clear()
        c.undo()
        assertEquals(listOf("swap(s2)"), renderer.calls)
        c.undo()
        assertEquals("swap(s1)", renderer.calls.last())
        waiting += 3L
        assertEquals(null, c.redo(), "ein neuer Strich beendet das Wiederholen")
    }

    @Test
    fun `offene Striche stehen vor dem naechsten Schritt in der Historie, ohne dass etwas verloren geht`() {
        val waiting = ArrayDeque<Long>()
        val c = settling(waiting)
        waiting += 1L
        assertTrue(c.clear(LayerId(1)))
        waiting += 2L
        c.addLayer()
        waiting += 3L
        assertTrue(c.delete(LayerId(1)))
        // Alles, was die Historie erreicht, bleibt durchgehend im Kern: auch die gelöschte Ebene und jeder Pixel-Eintrag.
        assertEquals(emptyList<String>(), renderer.dropped)
        assertTrue(LayerId(1) in renderer.retainedLayers)
        assertEquals(setOf(1L, 2L, 3L, CanvasController.FIRST_DOCUMENT_RECORD), renderer.retainedRecords)
        val undone = generateSequence { c.undo() }.map { if (it is StrokeStep) "s${it.record}" else it.label.name }.toList()
        assertEquals(listOf("DeleteLayer", "s3", "AddLayer", "s2", "ClearLayer", "s1"), undone)
    }
}

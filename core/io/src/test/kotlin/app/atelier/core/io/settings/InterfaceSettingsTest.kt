package app.atelier.core.io.settings

import app.atelier.core.document.FillBoundary
import app.atelier.core.document.FillOptions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Einstellungen (Spec 02 §4) und Druck & Glättung (§4.2). */
class InterfaceSettingsTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `Standards dunkel, Seitenleiste links, Cursor an, Diagonale`() {
        val s = InterfaceSettings()
        assertFalse(s.lightInterface)
        assertFalse(s.rightHandedInterface)
        assertTrue(s.brushCursor)
        assertEquals(InterfaceSettings.IDENTITY_CURVE, s.pressureCurve)
        assertTrue(s.tipBinding)
        assertEquals(650, s.rapidUndoDelayMs)
    }

    @Test
    fun `Speichern und Laden, fehlende Datei gibt Standards`() {
        val file = File(dir, "einstellungen.json")
        val store = InterfaceStore(file)
        assertEquals(InterfaceSettings(), store.load())
        val s = InterfaceSettings(
            lightInterface = true,
            rightHandedInterface = true,
            stabilization = 0.4f,
            pressureCurve = listOf(0f, 0f, 0.3f, 0.6f, 1f, 1f),
            calibrated = true,
        )
        store.save(s)
        assertEquals(s, store.load())
    }

    @Test
    fun `Unlesbare Datei wird beiseitegelegt, Werte ausserhalb begrenzt`() {
        val file = File(dir, "einstellungen.json")
        file.writeText("{ kaputt")
        assertEquals(InterfaceSettings(), InterfaceStore(file).load())
        assertTrue(File(dir, "einstellungen.json.unlesbar").exists())

        file.writeText("""{"format":"atelier.settings","version":1,"rapidUndoDelayMs":99999,"stabilization":4}""")
        val s = InterfaceStore(file).load()
        assertEquals(InterfaceSettings.MAX_RAPID_UNDO_MS, s.rapidUndoDelayMs)
        assertEquals(1f, s.stabilization)
    }

    @Test
    fun `Malflaeche frei halten hat Standards, wird gemerkt und begrenzt`() {
        val standard = InterfaceSettings()
        assertTrue(standard.autoHideBars && standard.keepEdgesFree && standard.undoHints)
        assertFalse(standard.keepPanelsOpen)
        assertEquals(700, standard.autoHidePauseMs)
        val file = File(dir, "einstellungen.json")
        val s = InterfaceSettings(keepPanelsOpen = true, workspaceColor = -0x7f7f80, interfaceScale = 1.2f, undoHints = false)
        InterfaceStore(file).save(s)
        assertEquals(s, InterfaceStore(file).load())

        file.writeText("""{"format":"atelier.settings","version":1,"autoHidePauseMs":1,"interfaceScale":9}""")
        val limited = InterfaceStore(file).load()
        assertEquals(InterfaceSettings.MIN_HIDE_PAUSE_MS, limited.autoHidePauseMs)
        assertEquals(InterfaceSettings.MAX_SCALE, limited.interfaceScale)
    }

    @Test
    fun `Schwellwerte von ColorDrop und SwatchDrop und die Flut werden gemerkt`() {
        assertEquals(0.25f, InterfaceSettings().colorDropThreshold)
        val file = File(dir, "einstellungen.json")
        val s = InterfaceSettings(colorDropThreshold = 0.1f, swatchDropThreshold = 0.7f, recolorFlood = 0.4f)
        InterfaceStore(file).save(s)
        assertEquals(s, InterfaceStore(file).load())
        file.writeText("""{"format":"atelier.settings","version":1,"swatchDropThreshold":3,"recolorFlood":-1}""")
        val loaded = InterfaceStore(file).load()
        assertEquals(1f, loaded.swatchDropThreshold)
        assertEquals(0f, loaded.recolorFlood)
    }

    @Test
    fun `Grenze, Lueckenschluss und Symmetrie der Fuellung werden gemerkt und begrenzt`() {
        assertEquals(FillOptions(FillBoundary.Reference, 0, false), InterfaceSettings().fillOptions)
        val file = File(dir, "einstellungen.json")
        val s = InterfaceSettings(fillBoundary = FillBoundary.Visible, fillGapPx = 12, fillMirror = true)
        InterfaceStore(file).save(s)
        assertEquals(FillOptions(FillBoundary.Visible, 12, true), InterfaceStore(file).load().fillOptions)
        file.writeText("""{"format":"atelier.settings","version":1,"fillBoundary":"Unbekannt","fillGapPx":400}""")
        assertEquals(FillOptions(FillBoundary.Reference, 32, false), InterfaceStore(file).load().fillOptions)
    }

    @Test
    fun `Ansichtshilfen werden gespeichert und begrenzt`() {
        val d = InterfaceSettings()
        assertEquals(0.7f, d.traceStrength)
        assertFalse(d.smoothZoom, "Standard: Pixel sichtbar")
        assertTrue(d.flickToFit)
        val file = File(dir, "einstellungen.json")
        val s = d.copy(valueContrast = 1.5f, traceStrength = 0.4f, smoothZoom = true, lockRotation = true, flickToFit = false)
        InterfaceStore(file).save(s)
        assertEquals(s, InterfaceStore(file).load())
        file.writeText("""{"format":"atelier.settings","version":1,"valueContrast":9,"traceStrength":0}""")
        val limited = InterfaceStore(file).load()
        assertEquals(InterfaceSettings.MAX_CONTRAST, limited.valueContrast)
        assertEquals(InterfaceSettings.MIN_TRACE, limited.traceStrength)
    }

    @Test
    fun `Barrierefreiheit und erweiterte Einstellungen werden gespeichert und begrenzt`() {
        val d = InterfaceSettings()
        assertTrue(d.simplifiedUndo, "Vereinfachtes Rückgängig ist standardmäßig an")
        assertEquals(InterfaceSettings.DEFAULT_SPEED_DISTANCE, d.speedDistancePx)
        val file = File(dir, "einstellungen.json")
        val s = InterfaceSettings(
            singleTouchCompanion = true, companionX = 10f, companionY = 20f, tapAssist = true, colorDescription = true,
            feedbackTones = true, rememberCanvasView = true, fitWithinInterface = true, simplifiedUndo = false,
            speedDistancePx = 4000, timelapseDisabled = true,
        )
        InterfaceStore(file).save(s)
        assertEquals(s, InterfaceStore(file).load())
        file.writeText("""{"format":"atelier.settings","version":1,"speedDistancePx":5}""")
        val loaded = InterfaceStore(file).load()
        assertEquals(InterfaceSettings.MIN_SPEED_DISTANCE, loaded.speedDistancePx)
    }

    @Test
    fun `Alles zuruecksetzen betrifft nur Druck und Glaettung`() {
        val s = InterfaceSettings(lightInterface = true, stabilization = 0.5f, motionFilter = 0.2f, tipBinding = false,
            pressureCurve = listOf(0f, 0.2f, 1f, 0.8f), calibrated = true).pressureReset()
        assertTrue(s.lightInterface)
        assertTrue(s.calibrated)
        assertEquals(0f, s.stabilization)
        assertEquals(0f, s.motionFilter)
        assertTrue(s.tipBinding)
        assertEquals(InterfaceSettings.IDENTITY_CURVE, s.pressureCurve)
    }

    @Test
    fun `Projekt-Leinwand standardmaessig an, auch in aelteren Dateien`() {
        assertTrue(InterfaceSettings().projectCanvas)
        val file = File(dir, "einstellungen.json")
        file.writeText("""{"format":"${InterfaceSettings.FORMAT}","version":1,"brushCursor":false}""")
        val loaded = InterfaceStore(file).load()
        assertFalse(loaded.brushCursor)
        assertTrue(loaded.projectCanvas)
        InterfaceStore(file).save(loaded.copy(projectCanvas = false))
        assertFalse(InterfaceStore(file).load().projectCanvas)
    }

    @Test
    fun `Versatz je Stift, begrenzt und mit Alles zuruecksetzen weg`() {
        val s = InterfaceSettings().withStylusOffset("a", StylusOffset(0.5f, -9f)).withStylusOffset("b", StylusOffset(1f, 0f))
        assertEquals(StylusOffset(0.5f, -StylusOffset.MAX_MM), s.stylusOffsets["a"])
        assertEquals(s, InterfaceStore.decode(InterfaceStore.encode(s)))
        assertEquals(setOf("b"), s.withStylusOffset("a", StylusOffset()).stylusOffsets.keys)
        assertEquals(InterfaceSettings(), s.copy(fingerPressure = true, fingerPressureInfluence = 0.2f).pressureReset())
        val broken = s.copy(fingerPressureInfluence = 7f, stylusOffsets = mapOf("a" to StylusOffset(Float.NaN, 5f))).sanitized()
        assertEquals(1f, broken.fingerPressureInfluence)
        assertEquals(StylusOffset(0f, StylusOffset.MAX_MM), broken.stylusOffsets["a"])
    }
}

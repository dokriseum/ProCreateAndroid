package app.atelier

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import app.atelier.core.io.WorkStep
import app.atelier.brushes.imageNames
import app.atelier.brushes.defineImages
import app.atelier.brushes.LazyImages
import app.atelier.brushes.BrushImages
import app.atelier.share.writeSteps
import app.atelier.share.readFile
import app.atelier.share.orNull
import app.atelier.share.importEach
import app.atelier.share.WorkCard
import app.atelier.share.MediaSaver
import app.atelier.share.ImportReportDialog
import app.atelier.share.ImportProblem
import app.atelier.share.ImportIssue
import app.atelier.share.ImportException
import app.atelier.share.ExportTarget
import app.atelier.share.BackgroundWork
import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import app.atelier.canvas.ActionsPanel
import app.atelier.canvas.CanvasActions
import app.atelier.share.ExportFormat
import app.atelier.share.ImageCodec
import app.atelier.share.ImageFit
import app.atelier.share.ImageShare
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.compose.material3.TextButton
import app.atelier.core.ui.AlertDialog
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import app.atelier.canvas.BarRetreat
import app.atelier.canvas.SidebarLayout
import app.atelier.canvas.RetreatBar
import app.atelier.canvas.retreating
import app.atelier.prefs.DEFAULT_WORKSPACE
import app.atelier.prefs.InterfacePanel
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import app.atelier.canvas.CanvasController
import app.atelier.canvas.CanvasHud
import app.atelier.core.document.Interpolation
import app.atelier.adjust.ADJUST_MARKER_RADIUS
import app.atelier.color.PaletteActions
import app.atelier.core.io.palette.Palette
import app.atelier.core.io.palette.PaletteCodecs
import app.atelier.core.io.palette.PaletteColor
import app.atelier.core.io.palette.PaletteExtractor
import app.atelier.core.io.palette.PaletteFormat
import app.atelier.core.io.palette.PaletteLibrary
import app.atelier.core.io.palette.PaletteStore
import app.atelier.adjust.AdjustMenu
import app.atelier.adjust.AdjustOverlay
import app.atelier.canvas.QuickShapeBanner
import app.atelier.core.document.DrawingGuide
import app.atelier.guide.GUIDE_GRAB
import app.atelier.guide.GUIDE_ROTATE_HANDLE
import app.atelier.guide.GuideEditTouch
import app.atelier.guide.GuideEditorPanel
import app.atelier.guide.GuideOverlay
import app.atelier.core.document.TextContent
import app.atelier.text.FontLibrary
import app.atelier.core.input.InputFlags
import app.atelier.core.input.MotionEventSampler
import app.atelier.core.input.StylusButtons
import app.atelier.core.input.ToolType
import app.atelier.core.io.settings.GestureFunction
import app.atelier.core.io.settings.GestureSettings
import app.atelier.core.io.settings.GestureStore
import app.atelier.core.io.settings.GestureTrigger
import app.atelier.core.io.settings.QuickAction
import app.atelier.quickmenu.CanvasClipboard
import app.atelier.quickmenu.CopyPasteAction
import app.atelier.quickmenu.CopyPasteMenu
import app.atelier.quickmenu.GestureSettingsPanel
import app.atelier.quickmenu.QUICK_MENU_RADIUS
import app.atelier.quickmenu.QUICK_MENU_SLOT
import app.atelier.quickmenu.QuickMenu
import app.atelier.quickmenu.QuickMenuMath
import app.atelier.reference.ReferenceMode
import app.atelier.reference.ReferenceView
import app.atelier.reference.ReferenceWindow
import app.atelier.reference.ReferenceWindowState
import app.atelier.canvas.TimelapseState
import app.atelier.core.io.timelapse.TimelapseQuality
import app.atelier.core.io.timelapse.TimelapseStore
import app.atelier.timelapse.TimelapseExporter
import app.atelier.timelapse.TimelapsePlayer
import app.atelier.timelapse.TimelapseRecorder
import app.atelier.text.TEXT_HANDLE_GRAB
import app.atelier.text.TextBoxOverlay
import app.atelier.text.TextBoxTouch
import app.atelier.text.TextEdit
import app.atelier.text.TextEditorPanel
import app.atelier.text.TextEditorState
import app.atelier.text.TextRenderer
import app.atelier.canvas.QuickShapeHandles
import app.atelier.canvas.SHAPE_HANDLE_GRAB
import app.atelier.canvas.ShapeEditTouch
import app.atelier.engine.QuickShapeInfo
import app.atelier.adjust.AdjustMode
import app.atelier.adjust.AdjustPanel
import app.atelier.adjust.AdjustSettings
import app.atelier.adjust.adjustmentLabel
import app.atelier.canvas.toCanvasColors
import app.atelier.core.document.AdjustmentKind
import app.atelier.core.document.AnimationSettings
import app.atelier.crop.CropModel
import app.atelier.crop.CropOverlay
import app.atelier.crop.CropPanel
import app.atelier.crop.CropTool
import app.atelier.crop.maxLayers
import app.atelier.engine.resizeCanvasTiles
import app.atelier.gallery.CanvasTemplates
import app.atelier.core.document.SelectionOp
import app.atelier.transform.CanvasMapping
import app.atelier.transform.CanvasRect
import app.atelier.transform.TransformBar
import app.atelier.transform.TransformModel
import app.atelier.transform.TransformOverlay
import app.atelier.transform.TransformTool
import app.atelier.selection.SelectionActions
import app.atelier.selection.SelectionBar
import app.atelier.selection.SelectionBarActions
import app.atelier.selection.SelectionPreview
import app.atelier.selection.SelectionTool
import app.atelier.canvas.CanvasViewport
import app.atelier.canvas.FullscreenExitButton
import app.atelier.canvas.ViewportHud
import app.atelier.canvas.repeatAccelerating
import app.atelier.core.input.PressureCurve
import app.atelier.core.io.formats.ImageLayer
import app.atelier.core.io.formats.LayeredDocument
import app.atelier.core.io.formats.LayeredImage
import app.atelier.core.io.formats.PsdCodec
import app.atelier.core.io.formats.layerFileNames
import app.atelier.share.CanvasExporter
import app.atelier.share.OffscreenCanvas
import app.atelier.share.DocumentFiles
import app.atelier.share.ExportOptions
import app.atelier.share.LayerExport
import app.atelier.share.PdfQuality
import app.atelier.core.io.settings.InterfaceSettings
import app.atelier.core.io.settings.InterfaceStore
import app.atelier.core.document.backgroundPage
import app.atelier.core.document.pages
import app.atelier.paper.PaperPanel
import app.atelier.paper.luminance
import app.atelier.paper.showPaper
import app.atelier.pages.PageActions
import app.atelier.pages.PageAssistBar
import app.atelier.animation.AnimationActions
import app.atelier.core.document.Camera3D
import app.atelier.core.document.Mesh3D
import app.atelier.core.document.Scene3DSettings
import app.atelier.engine.Scene3DState
import app.atelier.model3d.LightStudioPanel
import app.atelier.model3d.Model3DExport
import app.atelier.model3d.Orbit3D
import app.atelier.model3d.Share3D
import app.atelier.animation.AnimationAssistBar
import app.atelier.animation.AnimationExportDialog
import app.atelier.animation.AnimationExportOptions
import app.atelier.animation.AnimationExporter
import app.atelier.animation.AnimationFormat
import app.atelier.animation.AnimationSettingsPanel
import app.atelier.animation.VideoEncoders
import app.atelier.core.document.Paper
import app.atelier.core.document.PlaybackMode
import app.atelier.core.document.frameForOutput
import app.atelier.core.document.frameSequence
import app.atelier.prefs.BrushCursorOverlay
import app.atelier.prefs.CalibrationDialog
import app.atelier.prefs.PressurePanel
import app.atelier.prefs.strokeDiameter
import app.atelier.prefs.withGlobalSmoothing
import app.atelier.prefs.withLasso
import app.atelier.core.input.GestureListener
import app.atelier.canvas.CanvasSidebar
import app.atelier.canvas.CanvasTopBar
import app.atelier.canvas.HistoryBanner
import app.atelier.canvas.Tool
import app.atelier.color.ColorDrop
import app.atelier.color.Recolor
import app.atelier.color.ColorNaming
import app.atelier.canvas.SingleTouchCompanion
import app.atelier.canvas.SingleTouchMode
import app.atelier.canvas.SingleTouchView
import app.atelier.canvas.TapAssist
import app.atelier.keys.KeyAction
import app.atelier.keys.KeyCommand
import app.atelier.keys.KeyboardShortcuts
import app.atelier.prefs.AdvancedSettingsPanel
import app.atelier.prefs.ShortcutOverview
import app.atelier.color.RecolorBar
import app.atelier.color.RecolorReticle
import app.atelier.color.RETICLE_SIZE
import app.atelier.color.ColorPanel
import app.atelier.color.ContinueFillBanner
import app.atelier.color.FillBusyBanner
import app.atelier.color.FillOptionsPanel
import app.atelier.canvas.ViewAidsPanel
import app.atelier.canvas.ViewAidsState
import app.atelier.core.document.canTrace
import app.atelier.color.ThresholdBar
import app.atelier.canvas.ColorDrag
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import app.atelier.display.ProjectCanvas
import app.atelier.share.CanvasDrop
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import app.atelier.color.ColorState
import app.atelier.color.Eyedropper
import app.atelier.color.EyedropperLoupe
import app.atelier.color.Hsb
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import app.atelier.canvas.ToolState
import app.atelier.canvas.historyBannerText
import app.atelier.canvas.SaveProblem
import app.atelier.diagnostics.ActivityLog
import app.atelier.gallery.galleryCheckText
import app.atelier.prefs.LogPanel
import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.HistoryStep
import app.atelier.core.document.LayerId
import app.atelier.core.ui.theme.AtelierTheme
import app.atelier.debug.LatencyOverlay
import app.atelier.engine.EngineFacade
import app.atelier.engine.SessionLoss
import app.atelier.canvas.EngineMemory
import app.atelier.canvas.PreviewPace
import app.atelier.engine.EngineInputListener
import app.atelier.engine.EngineSurfaceCallback
import app.atelier.layers.LayerOpacityBar
import app.atelier.layers.LayerPanel
import app.atelier.layers.CarryBar
import app.atelier.layers.LayerCarry
import app.atelier.layers.LayerHitTest
import app.atelier.layers.LayerPickOverlay
import app.atelier.layers.LayerPickState
import app.atelier.brushes.BrushLibraryPanel
import app.atelier.brushes.BrushPreviews
import app.atelier.brushstudio.BrushStudio
import app.atelier.brushstudio.toImageBitmap
import app.atelier.engine.BrushImage
import app.atelier.brushes.adoptPaintBrush
import app.atelier.brushes.rememberAll
import app.atelier.brushes.syncedWith
import app.atelier.brushes.withStarterNames
import app.atelier.core.brushes.BrushImageIds
import androidx.compose.ui.graphics.asAndroidBitmap
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.BrushImageStore
import app.atelier.core.brushes.BrushArchive
import app.atelier.core.brushes.BrushLibrary
import app.atelier.core.brushes.BrushLibraryStore
import app.atelier.core.brushes.BrushTextures
import app.atelier.core.brushes.PaperPhoto
import app.atelier.core.brushes.engineDual
import app.atelier.core.brushes.engineStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withTimeoutOrNull
import app.atelier.canvas.CanvasPersistence
import app.atelier.canvas.SaveData
import android.widget.Toast
import app.atelier.canvas.CanvasSnapshot
import app.atelier.canvas.toColorState
import app.atelier.core.io.CanvasStore

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private lateinit var engine: EngineFacade

    private lateinit var controller: CanvasController

    // Bis Galerie und Dateiformat (M1-IO-01/02) gibt es genau eine Leinwand, die nur im Speicher lebt.
    private var document by mutableStateOf<Document?>(null)

    /** Zählt Änderungen der Historie, damit Compose die Pfeile neu bewertet. */
    private var historyVersion by mutableIntStateOf(0)

    /** Zuletzt zurückgenommener bzw. wiederholter Schritt für den Banner. */
    private var bannerStep by mutableStateOf<Pair<HistoryStep, Boolean>?>(null)
    private var bannerToken by mutableIntStateOf(0)

    /** Werkzeug, Größe, Deckkraft und Farbe aus oberer Leiste und Seitenleiste. */
    private var tools by mutableStateOf(ToolState())
    private var layersOpen by mutableStateOf(false)

    // Anpassungen (Spec 07)
    private var adjustSettings by mutableStateOf<AdjustSettings?>(null)
    private var adjustMenuOpen by mutableStateOf(false)
    private var adjustDragStart = Offset.Zero
    private var adjustDragValue = 0f
    private var adjustLastPoint: Offset? = null
    /** Gezogene Markierung: 0 keine, 1 Punkt (Unschärfe/Aberration), 2 Klonquelle. */
    private var adjustMarkerDrag = 0
    /** Seit dem Beginn der Sitzung gemalt (Klonen: eine neue Quelle beginnt dann einen neuen Schritt). */
    private var adjustPainted = false

    private fun startAdjust(kind: AdjustmentKind, mode: AdjustMode) {
        finishAdjust(apply = true)
        finishTransform()
        endContinueFill()
        if (selecting) {
            selecting = false
            selectionTool.reset()
        }
        if (engine.isClosed || !controller.beginAdjust(mode == AdjustMode.Pen)) {
            Toast.makeText(this, R.string.adjust_not_possible, Toast.LENGTH_SHORT).show()
            return
        }
        layersOpen = false
        libraryOpen = false
        colorOpen = false
        actionsOpen = false
        val settings = AdjustSettings(
            kind, mode, seed = (System.currentTimeMillis() % 100000).toInt(), inkColor = tools.colorArgb or 0xFF000000.toInt(),
        )
        adjustSettings = settings
        adjustPainted = false
        controller.updateAdjust(adjustParams(settings))
    }

    private fun longSide(): Int = controller.document.let { maxOf(it.width, it.height) }

    private fun adjustParams(settings: AdjustSettings) = controller.document.let { settings.params(it.width, it.height) }

    /** Zurücksetzen; beim Verflüssigen beginnt die Sitzung neu (das Verschiebungsfeld wird verworfen). */
    private fun resetAdjust() {
        val settings = adjustSettings ?: return
        if (settings.kind == AdjustmentKind.Liquify) {
            controller.endAdjust(apply = false)
            if (!controller.beginAdjust(pen = false)) {
                adjustSettings = null
                return
            }
            val next = settings.reset()
            adjustSettings = next
            controller.updateAdjust(adjustParams(next))
        } else {
            updateAdjust(settings.reset())
        }
    }

    /** Filterebene, deren Werte das Bedienfeld gerade ändert; null = Anpassung der aktiven Ebene. */
    private var filterEditing by mutableStateOf<LayerId?>(null)

    /** Neue Filterebene (Spec 13 §5.2) mit offenem Bedienfeld; Abbrechen entfernt sie wieder. */
    private fun addFilter(kind: AdjustmentKind) {
        if (engine.isClosed) return
        prepareFilterEdit()
        val settings = AdjustSettings(kind)
        controller.addFilter(settings.toFilter(), getString(adjustmentLabel(kind)))
        filterEditing = controller.document.activeLayerId
        adjustSettings = settings
    }

    private fun editFilter(id: LayerId) {
        if (engine.isClosed || controller.document.isLockedEffectively(id)) return
        val settings = controller.document.layer(id)?.filter?.let(AdjustSettings::of) ?: return
        prepareFilterEdit()
        controller.select(id)
        filterEditing = id
        adjustSettings = settings
    }

    private fun prepareFilterEdit() {
        finishAdjust(apply = true)
        finishTransform()
        endContinueFill()
        if (selecting) {
            selecting = false
            selectionTool.reset()
        }
        libraryOpen = false
        layersOpen = false
        colorOpen = false
        actionsOpen = false
    }

    /** Neue Einstellungen übernehmen; ein Wechsel Ebene ↔ Stift beginnt die Sitzung neu (andere Maske). */
    private fun updateAdjust(next: AdjustSettings) {
        val previous = adjustSettings ?: return
        adjustSettings = next
        filterEditing?.let {
            controller.previewFilter(it, next.toFilter())
            return
        }
        if (next.mode != previous.mode) {
            controller.endAdjust(apply = false)
            if (!controller.beginAdjust(next.mode == AdjustMode.Pen)) {
                adjustSettings = null
                return
            }
        }
        controller.updateAdjust(adjustParams(next))
    }

    /** Anpassung beenden: anwenden (ein Rückgängig-Schritt) oder verwerfen. */
    private fun finishAdjust(apply: Boolean) {
        if (adjustSettings == null) return
        if (filterEditing != null) controller.endFilterEdit(apply) else controller.endAdjust(apply)
        filterEditing = null
        adjustSettings = null
    }

    // Zuschneiden & Größe ändern (Spec 06 §4)
    private var cropTool by mutableStateOf<CropTool?>(null)
    private var cropBusy by mutableStateOf(false)
    private var canvasDpi = CanvasTemplates.SCREEN_DPI

    /** Die Leinwand wurde neu geschrieben (Zuschneiden): diese Ansicht speichert nichts mehr. */
    private var canvasReplaced = false

    private fun startCrop() {
        finishTransform()
        endContinueFill()
        if (selecting) {
            selecting = false
            selectionTool.reset()
        }
        actionsOpen = false
        layersOpen = false
        val doc = controller.document
        cropTool = CropTool(CropModel(doc.width, doc.height)).also { it.dpi = canvasDpi }
        // Ganze Leinwand zwischen oberer Leiste und Bedienfeld zeigen, damit alle Griffe erreichbar sind.
        viewBeforeCrop = viewport
        val density = uiDensity
        val top = barHeightPx + CROP_MARGIN_DP * density
        val bottom = surfaceHeight - safeEdges.bottom - CROP_PANEL_DP * density
        if (surfaceWidth > 0 && bottom - top > 100f) {
            val area = CanvasViewport.fit(surfaceWidth, (bottom - top).toInt(), doc.width, doc.height, mirrored = viewAids.mirrored)
            showView(area.copy(originY = area.originY + top, fitted = false))
        }
    }

    private var viewBeforeCrop: CanvasViewport? = null

    /** Zuschneiden verlassen (ohne Anwenden): vorige Ansicht zurück. */
    private fun cancelCrop() {
        cropTool = null
        val previous = viewBeforeCrop
        viewBeforeCrop = null
        if (previous != null) {
            showView(if (previous.mirrored != viewAids.mirrored) previous.flipped(surfaceWidth / 2f) else previous)
        } else {
            fitCanvas()
        }
    }

    /** Verfügbare Ebenen bei einer Leinwandgröße (Spec 01 §6). */
    private fun layerLimit(width: Int, height: Int): Int {
        val am = getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val deep = if (::engine.isInitialized && !engine.isClosed) engine.deepColor else document?.deepColor == true
        return maxLayers(width, height, info.totalMem, am.largeMemoryClass, if (deep) 8 else 4)
    }

    /**
     * Zuschneiden anwenden: nach einem laufenden Speichern alle Tiles holen, in die neue Größe umrechnen, als neuen Stand
     * der Leinwand schreiben und die Leinwand neu öffnen (der Kern hat eine feste Größe; die Rückgängig-Liste beginnt neu).
     */
    private fun applyCrop() {
        val tool = cropTool ?: return
        val model = tool.model
        val doc = controller.document
        if (model.isIdentity && tool.dpi == canvasDpi) {
            cancelCrop()
            return
        }
        cropBusy = true
        canvasReplaced = true
        val name = canvasName
        val canvasColors = colors.toCanvasColors()
        val dpi = tool.dpi
        val snapshot = CanvasSnapshot(doc, name, colors, guide)
        val previous = saveJob
        saveJob = saveScope.launch {
            previous?.join()
            // Erst der jetzige Stand: er bleibt als früherer erhalten (Spec 13 §1.2).
            val saved = persistence.save(snapshot)
            afterSave()
            val ok = saved && withContext(Dispatchers.Default) {
                val exported = engine.exportForSave(doc.pixelLayerIds, 0)?.tiles ?: return@withContext false
                val resized = resizeCanvasTiles(
                    exported.filter { !it.empty }, doc.width, doc.height, model.newWidth, model.newHeight, model.toOld(),
                ) ?: return@withContext false
                val next = doc.copy(width = model.newWidth, height = model.newHeight, selectionActive = false)
                runCatching {
                    canvasStore.save(
                        next, name, canvasColors, resized, now = System.currentTimeMillis(), dpi = dpi, replaceAll = true,
                        keepPrevious = true,
                    )
                }.isSuccess
            }
            if (ok) {
                startActivity(
                    Intent(this@MainActivity, MainActivity::class.java).putExtra(EXTRA_CANVAS_ID, doc.id.value).putExtra(EXTRA_CONTINUED, true),
                )
                finish()
            } else {
                canvasReplaced = false
                cropBusy = false
                Toast.makeText(this@MainActivity, R.string.crop_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Transformieren (Spec 06 §2)
    private var transformTool by mutableStateOf<TransformTool?>(null)
    private var transformInterpolation by mutableStateOf(Interpolation.Bilinear)
    private var transformStarting = false

    /** Bildschirm ↔ Leinwand nach der aktuellen Ansicht (eingepasst, wenn keine gesetzt ist). */
    private fun canvasMapping(): CanvasMapping? {
        val v = viewport ?: fittedViewport() ?: return null
        return object : CanvasMapping {
            override fun toScreen(canvas: Offset) = Offset(v.screenX(canvas.x, canvas.y), v.screenY(canvas.x, canvas.y))
            override fun toCanvas(screen: Offset) = Offset(v.canvasX(screen.x, screen.y), v.canvasY(screen.x, screen.y))
            override val scale: Float get() = v.scale
        }
    }

    private fun startTransform() {
        finishAdjust(apply = true)
        if (transformTool != null || transformStarting) return
        endContinueFill()
        if (selecting) {
            selecting = false
            selectionTool.reset()
        }
        val doc = controller.document
        if (engine.isClosed || !controller.beginTransform()) {
            Toast.makeText(this, R.string.transform_nothing, Toast.LENGTH_SHORT).show()
            return
        }
        transformStarting = true
        lifecycleScope.launch {
            val bounds = withContext(Dispatchers.Default) { engine.transformBounds() }
            transformStarting = false
            if (bounds == null || bounds[2] <= 0f || bounds[3] <= 0f) {
                controller.endTransform(changed = false)
                Toast.makeText(this@MainActivity, R.string.transform_nothing, Toast.LENGTH_SHORT).show()
                return@launch
            }
            // Rahmen 2 Pixel größer: am Rand des Netzes liegt nur Transparenz (glatte Kanten).
            val source = CanvasRect(bounds[0] - 2f, bounds[1] - 2f, bounds[2] + 4f, bounds[3] + 4f)
            val tool = TransformTool(doc.width, doc.height, onChange = { controller.updateTransform(it.mesh()) })
            tool.begin(TransformModel.initial(source))
            transformTool = tool
            layersOpen = false
            libraryOpen = false
            colorOpen = false
            actionsOpen = false
        }
    }

    /** Transformation übernehmen (mit der gewählten Interpolation, auf dem Original) und beenden. */
    private fun finishTransform() {
        val tool = transformTool ?: return
        val model = tool.model
        val changed = model != null && !model.isIdentity
        if (changed) controller.updateTransform(model!!.mesh(transformInterpolation))
        controller.endTransform(changed)
        tool.end()
        transformTool = null
    }

    // Auswahl (Spec 06 §1)
    private var selectingState by mutableStateOf(false)

    /** Auswahlmodus; für „Vereinfachtes Rückgängig" bildet er einen Block (R01 §8.3). */
    private var selecting: Boolean
        get() = selectingState
        set(value) {
            if (value == selectingState) return
            selectingState = value
            if (value) controller.beginModeGroup() else controller.endModeGroup()
        }
    private var selectionColorFill by mutableStateOf(false)
    private val savedSelections = mutableStateListOf<ByteArray>()
    private val selectionTool: SelectionTool = SelectionTool(object : SelectionActions {
        override fun selectPolygon(points: FloatArray, subtract: Boolean) =
            controller.select(SelectionOp.Polygon(points, subtract))

        override fun selectFlood(x: Float, y: Float, threshold: Float, subtract: Boolean, continuing: Boolean) =
            controller.select(SelectionOp.Flood(x, y, threshold, subtract), continuing)

        override fun selectionGestureEnded() {
            controller.endSelection()
            // Farbfüllung: die neue Auswahl gleich mit der Farbe füllen.
            if (selectionColorFill && !selectionTool.subtract) controller.fill(controller.document.paintTargetId, colors.primary.argb)
        }
    })
    private val selectionBarActions = object : SelectionBarActions {
        override fun invert() {
            controller.select(SelectionOp.Invert)
            controller.endSelection()
        }

        override fun copyPaste() {
            controller.copyPasteSelection(getString(R.string.selection_pasted_layer))
        }

        override fun feather(amount: Float, done: Boolean) {
            val doc = controller.document
            controller.select(SelectionOp.Feather(amount * maxOf(doc.width, doc.height) * FEATHER_MAX), continuing = true)
            if (done) controller.endSelection()
        }

        override fun save() {
            val id = controller.document.id
            lifecycleScope.launch {
                val mask = withContext(Dispatchers.Default) { engine.readSelection() } ?: return@launch
                savedSelections += mask
                val masks = savedSelections.toList()
                withContext(Dispatchers.IO) { runCatching { canvasStore.saveSelections(id, masks) } }
            }
        }

        override fun load(index: Int) {
            val mask = savedSelections.getOrNull(index) ?: return
            controller.select(SelectionOp.Load(mask))
            controller.endSelection()
        }

        override fun clear() {
            controller.select(SelectionOp.Clear)
            controller.endSelection()
        }
    }

    /** Aktionen-Menü (Spec 02 §4). */
    private var actionsOpen by mutableStateOf(false)

    /** Lange Importe und Exporte, einer nach dem anderen, mit Fortschrittskarte (Spec 13 §1.5). */
    private val work = BackgroundWork(lifecycleScope)

    /** Dateien, die beim letzten Import fehlen; leer = kein Bericht offen. */
    private var importIssues by mutableStateOf<List<ImportIssue>>(emptyList())

    /** Fertige Datei für „Speichern unter", bis das Ziel gewählt ist (dann ist die GPU womöglich gerade weg). */
    private var pendingSave: ByteArray? = null

    /** Pinseldateien .atbrush / .atbrushset (Spec 09 §4); ihr MIME-Typ ist nicht festgelegt, daher alle Dateien. */
    private val pickBrushFile = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        importBrushFiles(uris)
    }
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> insertImages(uris) }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris -> insertImages(uris) }
    /** Privates Foto (Spec 04 Ergänzungen): als private Ebene, fehlt im Vorschaubild und im Zeitraffer. */
    private val pickPrivatePhoto = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        insertImages(uris, asPrivate = true)
    }
    /** „Speichern unter" (SAF) je MIME-Typ: der Typ gehört zum Vertrag und muss vor dem Start feststehen. */
    private val createFile: Map<String, androidx.activity.result.ActivityResultLauncher<String>> =
        (ExportFormat.entries.map { it.mimeType } + ZIP_MIME + AnimationFormat.entries.map { it.mimeType } + Share3D.entries.map { it.mimeType }).distinct().associateWith { mime ->
            registerForActivityResult(ActivityResultContracts.CreateDocument(mime)) { writePendingSave(it) }
        }

    /** Ebenen-Panel: wie der Controller, „Text bearbeiten" öffnet den Editor. */
    private val layerActions by lazy {
        object : app.atelier.layers.LayerActions by controller {
            override fun editText(id: LayerId) = startTextEdit(id)

            override fun addFilter(kind: AdjustmentKind) = this@MainActivity.addFilter(kind)

            override fun editFilter(id: LayerId) = this@MainActivity.editFilter(id)

            override fun flatten(id: LayerId): Boolean = flattenSafely(id)

            override fun shareLayers(ids: List<LayerId>) = exportLayers(LayerExport.PngFiles, ExportTarget.Share, only = ids)

            override fun carryLayers(ids: List<LayerId>) = this@MainActivity.carryLayers(ids)
        }
    }

    private val canvasActions = object : CanvasActions {
        override fun insertFile() = pickFile.launch(arrayOf("image/*"))

        override fun addText() = this@MainActivity.addText()

        override fun cropCanvas() = startCrop()

        override fun setDrawingGuide(on: Boolean) = updateGuide(guide.copy(enabled = on))

        override fun editDrawingGuide() = startGuideEdit()

        override fun openPaper() {
            closePanels()
            paperOpen = true
        }

        override fun openViewAids() {
            closePanels()
            viewAidsOpen = true
        }

        override fun fillOptions() = openFillOptions()

        override fun setReference(on: Boolean) = showReference(on)

        override fun setPageAssist(on: Boolean) = this@MainActivity.setPageAssist(on)

        override fun setAnimationAssist(on: Boolean) = this@MainActivity.setAnimationAssist(on)

        override fun setSoftProof(on: Boolean) {
            softProof = on
            applyColorProof(controller.document)
        }

        override fun exportAnimation() {
            actionsOpen = false
            animationExportOpen = true
        }

        override fun openLightStudio() {
            actionsOpen = false
            lightStudioOpen = true
        }

        override fun setView3D(on: Boolean) {
            view3D = on
        }

        override fun setFingerPainting3D(on: Boolean) {
            val scene = controller.document.scene3D ?: return
            controller.setScene3D(scene.copy(fingerPainting = on))
        }

        override fun resetView3D() {
            val scene = controller.document.scene3D ?: return
            camera3D = null
            controller.setScene3D(scene.copy(camera = Camera3D()))
        }

        override fun share3D(kind: Share3D, save: Boolean) =
            this@MainActivity.share3D(kind, if (save) ExportTarget.SaveAs else ExportTarget.Share)

        override fun share3DToGallery(kind: Share3D) = this@MainActivity.share3D(kind, ExportTarget.Gallery)

        override fun cut() = copyPaste(CopyPasteAction.Cut)

        override fun copy() = copyPaste(CopyPasteAction.Copy)

        override fun copyCanvas() = copyPaste(CopyPasteAction.CopyAll)

        override fun paste() = copyPaste(CopyPasteAction.Paste)

        override fun fullscreen() {
            actionsOpen = false
            fullscreen = true
        }

        override fun gestureControls() {
            actionsOpen = false
            gestureSettingsOpen = true
        }

        override fun interfaceSettings() {
            actionsOpen = false
            interfaceOpen = true
        }

        override fun pressureSettings() {
            actionsOpen = false
            pressureOpen = true
        }

        override fun updatePrefs(prefs: InterfaceSettings) = this@MainActivity.updatePrefs(prefs)

        override fun advancedSettings() {
            actionsOpen = false
            advancedOpen = true
        }

        override fun keyboardShortcuts() {
            actionsOpen = false
            shortcutsOpen = true
        }

        override fun checkGallery() {
            actionsOpen = false
            lifecycleScope.launch {
                val open = controller.document.id
                val result = withContext(Dispatchers.IO) {
                    try {
                        canvasStore.checkAll(System.currentTimeMillis(), except = setOf(open)) { getString(R.string.layer_default_name, it) }
                    } catch (e: IOException) {
                        null
                    }
                }
                ActivityLog.add("Galerie geprüft: $result")
                showNotice(galleryCheckText(resources, result))
            }
        }

        override fun showLog() {
            actionsOpen = false
            logOpen = true
        }

        override fun playTimelapse() = this@MainActivity.playTimelapse()

        override fun exportTimelapse(short: Boolean) = this@MainActivity.exportTimelapse(short, ExportTarget.Share)

        override fun timelapseToGallery(short: Boolean) = this@MainActivity.exportTimelapse(short, ExportTarget.Gallery)

        override fun setTimelapseRecording(on: Boolean) {
            val rec = timelapse ?: return
            lifecycleScope.launch {
                rec.setEnabled(on)
                refreshTimelapseState()
            }
        }

        override fun setTimelapseQuality(quality: TimelapseQuality) {
            val rec = timelapse ?: return
            lifecycleScope.launch {
                rec.setQuality(quality)
                refreshTimelapseState()
            }
        }

        override fun insertPhoto() =
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

        override fun insertPrivatePhoto() =
            pickPrivatePhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

        override fun share(options: ExportOptions) = exportImage(options, ExportTarget.Share)

        override fun saveAs(options: ExportOptions) = exportImage(options, ExportTarget.SaveAs)

        override fun saveToGallery(options: ExportOptions) = exportImage(options, ExportTarget.Gallery)

        override fun shareLayers(kind: LayerExport, save: Boolean) =
            exportLayers(kind, if (save) ExportTarget.SaveAs else ExportTarget.Share)
    }

    private fun exportImage(options: ExportOptions, target: ExportTarget) =
        exportFile(options.format.extension, options.format.mimeType, target) { doc, step ->
            CanvasExporter.build(engine, doc, options, canvasDpi, getString(R.string.layers_background), step)
        }

    /**
     * Datei erstellen (Spec 09 §3) und an ihr Ziel bringen. [build] bekommt das Dokument zum Zeitpunkt des Tippens und
     * läuft im Hintergrund, weil das Lesen aus dem Kern blockiert; null = gescheitert.
     */
    private fun exportFile(
        extension: String,
        mime: String,
        target: ExportTarget,
        title: Int = R.string.actions_busy,
        build: suspend (Document, WorkStep) -> ByteArray?,
    ) {
        if (engine.isClosed) return
        val doc = controller.document
        work.start(getString(title)) { step ->
            val bytes = withContext(Dispatchers.IO) { orNull { build(doc, step.part(0, 2)) } }
            deliverExport(bytes, extension, mime, target, step.part(1, 2))
        }
    }

    /** Fertige Datei teilen, über „Speichern unter" ablegen oder in die Galerie sichern; null meldet einen Fehler. */
    private suspend fun deliverExport(bytes: ByteArray?, extension: String, mime: String, target: ExportTarget, step: WorkStep) {
        if (bytes == null) {
            Toast.makeText(this@MainActivity, R.string.actions_export_error, Toast.LENGTH_SHORT).show()
            return
        }
        val name = ImageFit.fileName(canvasName, getString(R.string.gallery_untitled), extension)
        when (target) {
            ExportTarget.SaveAs -> {
                pendingSave = bytes
                createFile.getValue(mime).launch(name)
            }
            ExportTarget.Gallery -> saveToGallery(listOf(name to bytes), mime, step)
            ExportTarget.Share -> shareFiles(listOf(name to bytes), mime, getString(R.string.actions_share_title), step)
        }
    }

    /** Teilen: erst in den Teilen-Ordner schreiben, bei Abbruch wieder leeren. */
    private suspend fun shareFiles(files: List<Pair<String, ByteArray>>, mime: String, title: String, step: WorkStep) {
        try {
            val written = withContext(Dispatchers.IO) { orNull { ImageShare.writeFiles(this@MainActivity, files, step) } }
            if (written == null) {
                Toast.makeText(this, R.string.actions_export_error, Toast.LENGTH_SHORT).show()
                return
            }
            startActivity(
                if (written.size == 1) ImageShare.chooser(this, written[0], mime, title) else ImageShare.chooserMultiple(this, written, mime, title),
            )
        } catch (e: CancellationException) {
            ImageShare.clear(this)
            throw e
        }
    }

    private suspend fun saveToGallery(files: List<Pair<String, ByteArray>>, mime: String, step: WorkStep) {
        val ok = MediaSaver.inBackground(contentResolver) { MediaSaver.save(contentResolver, files, mime, step) } != null
        Toast.makeText(this, if (ok) R.string.actions_saved_gallery else R.string.actions_export_error, Toast.LENGTH_SHORT).show()
    }

    /**
     * Seitenassistent (Spec 08 §11): eine PDF-Seite je Seite, von links nach rechts, jeweils mit der Hintergrundseite
     * darunter (diese selbst wird keine eigene Seite). Für jede Seite zeigt der Kern kurz nur sie und liefert das
     * fertige Bild – so stimmen Füllmethoden und Gruppen; danach wieder die aktuelle Ansicht.
     */
    private fun exportPages(target: ExportTarget) =
        exportFile(ExportFormat.Pdf.extension, ExportFormat.Pdf.mimeType, target) { doc, step ->
            val background = doc.backgroundPage?.id
            val pages = doc.pages.filter { it.id != background }.ifEmpty { doc.pages }
            withShownDocuments {
                DocumentFiles.writePdfPages(pages.size, canvasDpi, PdfQuality.Best, step) { i -> imageOf(doc.selectLayer(pages[i].id)) }
            }
        }

    /** Der Kern zeigt [doc] kurz und liefert das fertige Bild; nur innerhalb von [withShownDocuments]. */
    private suspend fun imageOf(doc: Document): app.atelier.engine.CanvasImage? {
        val shown = withContext(Dispatchers.Main) { if (engine.isClosed) false else true.also { engine.setDocument(doc) } }
        return if (shown) engine.readImage() else null
    }

    /** Danach zeigt der Kern wieder die Leinwand, auch bei Abbruch. */
    private suspend fun <T> withShownDocuments(block: suspend () -> T): T = try {
        block()
    } finally {
        withContext(NonCancellable + Dispatchers.Main) { if (!engine.isClosed) engine.setDocument(controller.document) }
    }

    /** Ebenen teilen (Spec 09 §3): jede Rasterebene, unterste zuerst; als PNG-Dateien oder PDF-Seiten. */
    private fun exportLayers(kind: LayerExport, target: ExportTarget, only: Collection<LayerId>? = null) {
        if (engine.isClosed) return
        val now = controller.document
        val raster = if (only == null) now.layers.filter { it.hasPixels } else rasterOf(now, only)
        if (raster.isEmpty()) return
        val names = layerFileNames(canvasName.ifBlank { getString(R.string.gallery_untitled) }, raster.size, "png")
        when {
            kind == LayerExport.PdfPages && only == null && now.pageAssist -> exportPages(target)
            kind == LayerExport.PdfPages -> exportFile(ExportFormat.Pdf.extension, ExportFormat.Pdf.mimeType, target) { _, step ->
                DocumentFiles.writePdfPages(raster.size, canvasDpi, PdfQuality.Best, step) { engine.readLayer(raster[it].id) }
            }
            target == ExportTarget.SaveAs -> exportFile("zip", ZIP_MIME, target) { _, step ->
                DocumentFiles.zipPngs(names, step) { engine.readLayer(raster[it].id) }
            }
            // Teilen: mehrere PNG-Dateien auf einmal.
            else -> work.start(getString(R.string.actions_busy)) { step ->
                val files = withContext(Dispatchers.IO) {
                    orNull {
                        raster.mapIndexed { i, layer ->
                            step.at(i * 0.9f / raster.size)
                            names[i] to ImageCodec.encode(engine.readLayer(layer.id) ?: return@orNull null, ExportFormat.Png, 100)
                        }
                    }
                }
                if (files == null) {
                    Toast.makeText(this@MainActivity, R.string.actions_export_error, Toast.LENGTH_SHORT).show()
                } else {
                    shareFiles(files, ExportFormat.Png.mimeType, getString(R.string.actions_share_title), WorkStep { step.at(0.9f + it * 0.1f) })
                }
            }
        }
    }

    /** Rasterebenen unter [ids] (Gruppen samt Inhalt), von unten nach oben. */
    private fun rasterOf(doc: Document, ids: Collection<LayerId>): List<app.atelier.core.document.Layer> =
        doc.layers.filter { l -> l.hasPixels && (l.id in ids || ids.any { doc.isInside(l.id, it) }) }

    /**
     * Ebenen zwischen Leinwänden (Spec 04 Ergänzungen): die Pixel der Ebenen mitnehmen; abgelegt werden sie in der
     * Galerie (neue Leinwände) oder in einer anderen Leinwand ([dropCarried]).
     */
    private fun carryLayers(ids: List<LayerId>) {
        if (engine.isClosed) return
        val doc = controller.document
        val raster = rasterOf(doc, ids)
        if (raster.isEmpty()) return
        layersOpen = false
        val dpi = canvasDpi
        lifecycleScope.launch {
            val load = withContext(Dispatchers.IO) {
                runCatching {
                    val pixels = raster.map { l -> l.name to (engine.readLayer(l.id)?.rgba ?: return@runCatching null) }
                    LayerCarry.write(File(cacheDir, CARRY_DIR), doc.id, doc.width, doc.height, dpi, pixels)
                }.getOrNull()
            }
            if (load == null) {
                Toast.makeText(this@MainActivity, R.string.carry_failed, Toast.LENGTH_SHORT).show()
            } else {
                LayerCarry.publish(load)
            }
        }
    }

    /** Mitgenommene Ebenen hier ablegen: je eine neue Ebene als flaches Bild, bei anderer Größe eingepasst. */
    private fun dropCarried() {
        val load = LayerCarry.current ?: return
        val doc = controller.document
        lifecycleScope.launch {
            val layers = withContext(Dispatchers.IO) {
                runCatching {
                    load.items.map { item ->
                        val rgba = LayerCarry.read(load, item) ?: return@runCatching null
                        item.name to fitCarried(load, rgba, doc.width, doc.height)
                    }
                }.getOrNull()
            }
            if (layers == null || engine.isClosed) {
                Toast.makeText(this@MainActivity, R.string.carry_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            for ((name, pixels) in layers) controller.insertImage(name, pixels)
            LayerCarry.clear()
        }
    }

    private fun fitCarried(load: LayerCarry.Load, rgba: ByteArray, width: Int, height: Int): ByteArray {
        if (load.width == width && load.height == height) return rgba
        val bitmap = createBitmap(load.width, load.height)
        bitmap.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(rgba))  // RGBA8 premultiplied wie Bitmap intern
        return ImageCodec.canvasPixels(bitmap, width, height).also { bitmap.recycle() }
    }

    /** „Speichern unter": bei Fehler oder Abbruch verschwindet die angefangene Datei wieder. */
    private fun writePendingSave(uri: Uri?) {
        val bytes = pendingSave ?: return
        pendingSave = null
        if (uri == null) return
        val started = work.start(getString(R.string.work_saving)) { step ->
            var ok = false
            try {
                ok = withContext(Dispatchers.IO) {
                    orNull { contentResolver.openOutputStream(uri, "wt")?.use { writeSteps(it, bytes, step) } } != null
                }
            } finally {
                if (!ok) withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) }
                }
            }
            Toast.makeText(
                this@MainActivity, if (ok) R.string.actions_saved else R.string.actions_export_error, Toast.LENGTH_SHORT,
            ).show()
        }
        if (!started) Toast.makeText(this, R.string.work_busy, Toast.LENGTH_SHORT).show()
    }

    /** Import mit Karte; danach stehen die fehlenden Dateien im Bericht. */
    private fun importFiles(uris: List<Uri>, read: suspend (Uri, WorkStep) -> Unit, done: suspend () -> Unit = {}) {
        if (uris.isEmpty()) return
        val started = work.start(getString(R.string.work_importing)) { step ->
            val issues = importEach(contentResolver, uris, step, read)
            done()
            importIssues = issues
        }
        if (!started) Toast.makeText(this, R.string.work_busy, Toast.LENGTH_SHORT).show()
    }

    /**
     * Bilder einfügen (Spec 09 §2): jedes als neue Ebene über der aktiven, mittig, verkleinert, wenn es nicht passt.
     * Bei mehreren gilt das Ebenen-Limit der Leinwand.
     */
    private fun insertImages(uris: List<Uri>, asPrivate: Boolean = false) {
        actionsOpen = false
        importFiles(uris, { uri, step -> insertImage(uri, step, asPrivate, limited = uris.size > 1) })
    }

    /** Bild von [uri] als neue Ebene bzw. mit [mask] als Helligkeit in diese Maske. */
    private suspend fun insertImage(
        uri: Uri, step: WorkStep, asPrivate: Boolean = false, limited: Boolean = false, mask: LayerId? = null,
    ) {
        val doc = controller.document
        if (limited && doc.pixelLayerIds.size >= layerLimit(doc.width, doc.height)) throw ImportException(ImportProblem.TooManyLayers)
        val pixels = withContext(Dispatchers.IO) {
            val bitmap = ImageCodec.decode(contentResolver, uri, maxOf(doc.width, doc.height))
            try {
                step.at(0.6f)
                ImageCodec.canvasPixels(bitmap, doc.width, doc.height)
            } finally {
                bitmap.recycle()
            }
        }
        if (engine.isClosed) return
        // Inzwischen zugeschnitten oder gedreht: die Pixel passen nicht mehr.
        val now = controller.document
        if (now.width != doc.width || now.height != doc.height) throw ImportException(ImportProblem.Failed)
        if (mask != null) {
            if (!pasteIntoMask(mask, pixels)) throw ImportException(ImportProblem.Failed)
            return
        }
        controller.insertImage(getString(if (asPrivate) R.string.layer_private_photo else R.string.layer_inserted_image), pixels, asPrivate)
    }

    // Paletten (Spec 05 §1.5): gelten für die ganze App, nicht pro Leinwand.
    private var palettes by mutableStateOf<PaletteLibrary?>(null)
    private lateinit var paletteStore: PaletteStore
    private var paletteSave: kotlinx.coroutines.Job? = null
    private val pickPaletteFile = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        importPalettes(uris)
    }
    private val pickPalettePhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::paletteFromPhoto)
    }
    private val takePalettePhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        bitmap?.let { paletteFromBitmap(it, getString(R.string.palette_from_camera)) }
    }

    private val paletteActions = object : PaletteActions {
        override fun importFile() = pickPaletteFile.launch(arrayOf("*/*"))

        override fun fromPhoto() =
            pickPalettePhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

        override fun fromCamera() {
            try {
                takePalettePhoto.launch(null)
            } catch (e: android.content.ActivityNotFoundException) {
                Toast.makeText(this@MainActivity, R.string.palette_import_error, Toast.LENGTH_SHORT).show()
            }
        }

        override fun share(palette: Palette, format: PaletteFormat) {
            lifecycleScope.launch {
                val file = withContext(Dispatchers.IO) {
                    val name = palette.name.replace(Regex("[\\/:*?\"<>|]"), "_").ifBlank { "palette" }
                    ImageShare.writeFile(this@MainActivity, "$name.${format.extension}", PaletteCodecs.encode(palette, format))
                }
                startActivity(ImageShare.chooser(this@MainActivity, file, format.mimeType, getString(R.string.palette_share_title)))
            }
        }
    }

    /** Neue Paletten übernehmen und kurz danach speichern (mehrere Änderungen hintereinander = ein Schreiben). */
    private fun updatePalettes(next: PaletteLibrary) {
        palettes = next
        paletteSave?.cancel()
        paletteSave = lifecycleScope.launch {
            delay(LIBRARY_SAVE_DELAY_MS)
            withContext(Dispatchers.IO) {
                try {
                    paletteStore.save(next)
                } catch (e: IOException) {
                    // nächster Versuch mit der nächsten Änderung
                }
            }
        }
    }

    private fun addPalette(palette: Palette) {
        val lib = palettes ?: return
        updatePalettes(lib.add(palette))
        Toast.makeText(this, getString(R.string.palette_imported, palette.name), Toast.LENGTH_SHORT).show()
    }

    /** Paletten aus Dateien (.ase, .aco, .gpl oder eigenes Format); der Dateiname gilt, wenn sie keinen Namen tragen. */
    private fun importPalettes(uris: List<Uri>) {
        val read = ArrayList<Palette>()
        importFiles(uris, { uri, step ->
            read += withContext(Dispatchers.IO) {
                val name = ImageCodec.displayName(contentResolver, uri) ?: getString(R.string.palette_new_name)
                PaletteCodecs.decode(readFile(contentResolver, uri, MAX_PALETTE_FILE.toLong(), step), name)
            }
        }) {
            val lib = palettes
            if (read.size == 1) addPalette(read[0])
            else if (read.size > 1 && lib != null) {
                updatePalettes(read.fold(lib) { all, palette -> all.add(palette) })
                Toast.makeText(this, resources.getQuantityString(R.plurals.palettes_imported, read.size, read.size), Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Höchstens [limit] Bytes lesen (größere Dateien werden danach abgelehnt). */
    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun paletteFromPhoto(uri: Uri) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try {
                    ImageCodec.decode(contentResolver, uri, PALETTE_IMAGE_SIDE)
                } catch (e: IOException) {
                    null
                } catch (e: SecurityException) {
                    null
                }
            }
            if (bitmap == null) {
                Toast.makeText(this@MainActivity, R.string.palette_import_error, Toast.LENGTH_SHORT).show()
            } else {
                paletteFromBitmap(bitmap, getString(R.string.palette_from_photo))
            }
        }
    }

    /** k-means im Lab-Raum (30 Farben) über das verkleinerte Bild (Spec 05 §1.5). */
    private fun paletteFromBitmap(bitmap: android.graphics.Bitmap, name: String) {
        lifecycleScope.launch {
            val colors = withContext(Dispatchers.Default) {
                val w = bitmap.width
                val h = bitmap.height
                val pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                PaletteExtractor.extract(pixels)
            }
            if (colors.isEmpty()) {
                Toast.makeText(this@MainActivity, R.string.palette_import_error, Toast.LENGTH_SHORT).show()
            } else {
                addPalette(Palette.create(name, colors.map { PaletteColor.of(it) }))
            }
        }
    }

    /** Pinselbibliothek (Spec 03 §1); null, bis sie geladen ist. */
    private var library by mutableStateOf<BrushLibrary?>(null)
    private var libraryOpen by mutableStateOf(false)

    /** Pinsel, der gerade im Pinselstudio offen ist (Spec 03 §3); null = Studio zu. */
    private var studioBrushId by mutableStateOf<String?>(null)

    /** Eingebaute Form- und Körnungsbilder nach Id, sobald errechnet. */
    private var brushImageMap by mutableStateOf<Map<Int, BrushImage>?>(null)
    private val brushThumbnails = LazyImages<String>(lifecycleScope, THUMBNAILS_KEPT) { name ->
        brushImages.load(name)?.let { image ->
            withContext(Dispatchers.Default) { image.toImageBitmap(BRUSH_THUMBNAIL_SIDE) }
        }
    }
    private lateinit var brushImageStore: BrushImageStore
    private lateinit var brushImages: BrushImages

    /** Eigene Bilder, die der Kern schon hat. */
    private val engineImages = HashSet<String>()

    /** Namen der eigenen Bilder für die Bildauswahl im Studio. */
    private var customImageNames by mutableStateOf<List<String>>(emptyList())
    private lateinit var libraryStore: BrushLibraryStore
    private var librarySave: Job? = null
    private var libraryDirty = false
    private lateinit var previews: BrushPreviews

    /** Speichern der Leinwand (Spec 09 §1): Autosave alle 30 s bei Änderungen, beim Pausieren und Beenden. */
    private lateinit var canvasStore: CanvasStore
    private lateinit var persistence: CanvasPersistence
    private var canvasName = ""
    private var openFailed = false
    private var saveJob: Job? = null

    /** Speichern läuft im Hintergrund weiter, auch wenn die Activity endet. */
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Zur Galerie: erst speichern, solange die GPU noch da ist – nur dann entsteht das Vorschaubild –, dann schließen.
     * Dauert das zu lange, wird trotzdem geschlossen (onPause/onDestroy speichern weiter).
     */
    private fun closeToGallery() {
        if (cropBusy) return
        if (cropTool != null) cancelCrop()
        finishAdjust(apply = true)
        finishTransform()
        finishRecolor()
        if (closing) return
        closing = true
        saveCanvas(force = true)
        val job = saveJob
        lifecycleScope.launch {
            withTimeoutOrNull(SAVE_ON_EXIT_MS) { job?.join() }
            // Nicht gespeichert, weil das Gerät voll ist: offen lassen und fragen, statt die Arbeit still zu verlieren.
            if (persistence.dirty && persistence.problem != null) {
                closing = false
                leaveUnsaved = true
            } else {
                finish()
            }
        }
    }

    private var closing = false

    /** Rückfrage beim Schließen, wenn sich die letzten Änderungen nicht speichern ließen. */
    private var leaveUnsaved by mutableStateOf(false)

    /** Nach jedem Speichern: volles Gerät einmal melden und den Zeitraffer anhalten, bis es wieder gelingt. */
    private fun afterSave() {
        val problem = persistence.problem
        timelapse?.paused = problem == SaveProblem.DeviceFull
        // Im Hintergrund sieht die Meldung niemand: dann beim nächsten Versuch.
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        when (persistence.takeProblem()) {
            SaveProblem.DeviceFull -> R.string.save_device_full
            SaveProblem.WriteFailed -> R.string.save_failed
            null -> null
        }?.let {
            ActivityLog.add("Speichern gescheitert: $problem")
            showNotice(getString(it))
        }
    }

    /**
     * Gruppe glätten: erst speichern, damit genau dieser Stand als früherer erhalten bleibt (Spec 13 §1.2), dann glätten.
     * Lässt sich gerade nicht speichern, wird trotzdem geglättet; Rückgängig gibt es ja noch.
     */
    private fun flattenSafely(id: LayerId): Boolean {
        val group = controller.document.layer(id) ?: return false
        if (!group.isGroup || controller.document.isLockedEffectively(id) || controller.document.children(id).isEmpty()) return false
        saveCanvas()
        val job = saveJob
        lifecycleScope.launch {
            withTimeoutOrNull(SAVE_ON_EXIT_MS) { job?.join() }
            if (engine.isClosed || canvasReplaced) return@launch
            if (!persistence.dirty) persistence.keepLastSaved()
            controller.flatten(id)
        }
        return true
    }

    private var loggedGpu = ""

    /** Bilder seit dem letzten Mal ins Protokoll, nur wenn langsame dabei waren; die GPU, sobald sie bekannt ist. */
    private fun logFrames() {
        if (engine.isClosed) return
        val d = engine.takeDiagnostics()
        if (d.gpu.isNotEmpty() && d.gpu != loggedGpu) {
            loggedGpu = d.gpu
            ActivityLog.add("GPU: ${d.gpu} (${engine.latencyStats().backend})")
        }
        if (d.slowFrames > 0) {
            ActivityLog.add("Langsame Bilder: ${d.slowFrames} von ${d.frames}, längstes ${d.slowestMs.roundToInt()} ms, Pinsel $loggedBrush")
        }
    }

    private lateinit var previewPace: PreviewPace

    private var loggedBrush = ""

    private fun shareLog(text: String) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { ImageShare.writeFile(this@MainActivity, "atelier-protokoll.txt", text.toByteArray()) }
            startActivity(ImageShare.chooser(this@MainActivity, file, "text/plain", getString(R.string.actions_share_title)))
        }
    }

    /**
     * Die GPU ist ausgefallen oder hat keinen Speicher mehr (Spec 13 §1.1): die Leinwand aus dem letzten gespeicherten
     * Stand neu öffnen, wie beim Zuschneiden. Aus dem verlorenen Zustand wird nie gespeichert. Passiert es kurz darauf
     * noch einmal, zurück zur Galerie statt in eine Schleife.
     */
    private fun recoverFromLoss(loss: SessionLoss) {
        canvasReplaced = true
        if (loss == SessionLoss.OutOfMemory) EngineMemory.get(this).onShortage()
        val id = controller.document.id
        val now = android.os.SystemClock.elapsedRealtime()
        val last = intent.getLongExtra(EXTRA_LOST_AT, 0L)
        lifecycleScope.launch {
            saveJob?.join()  // ein laufendes Speichern schreibt entweder ganz oder gar nicht
            val again = last in 1..now && now - last < LOSS_REPEAT_MS
            if (again || !withContext(Dispatchers.IO) { canvasStore.exists(id) }) {
                Toast.makeText(this@MainActivity, R.string.gpu_lost_again, Toast.LENGTH_LONG).show()
            } else {
                startActivity(
                    Intent(this@MainActivity, MainActivity::class.java).putExtra(EXTRA_CANVAS_ID, id.value).putExtra(EXTRA_LOST_AT, now)
                        .putExtra(EXTRA_CONTINUED, true),
                )
            }
            finish()
        }
    }

    private fun saveCanvas(force: Boolean = false) {
        if (engine.isClosed || canvasReplaced) return
        val snapshot = CanvasSnapshot(controller.document, canvasName, colors, guide)
        val previous = saveJob
        saveJob = saveScope.launch {
            previous?.join()
            persistence.save(snapshot, force)
            afterSave()
        }
    }

    /** Farben (Spec 05 §1); die Primärfarbe malt. Verlauf pro Leinwand, bis M1-IO-01 nur im Speicher. */
    private var colors by mutableStateOf(ColorState())

    // Zeichenhilfe (Spec 08 §1): gehört zur Leinwand, nicht zum Rückgängig-Verlauf.
    private var guide by mutableStateOf(DrawingGuide())

    // Gestensteuerung (Spec 02 §3.1), QuickMenu (§5), Kopieren & Einfügen (§6); die Einstellungen gelten app-weit.
    private lateinit var gestureStore: GestureStore
    private var gestureSettings by mutableStateOf(GestureSettings())
    private var gestureSave: Job? = null
    private var gestureSettingsOpen by mutableStateOf(false)
    private var inputListener: EngineInputListener? = null
    private var quickMenuAt by mutableStateOf<Offset?>(null)
    private var quickMenuGlide = false
    private var quickMenuHighlight by mutableStateOf<Int?>(null)
    private var copyMenuOpen by mutableStateOf(false)
    private var layerOpacityOpen by mutableStateOf(false)
    private var clipboardPixels: ByteArray? = null
    private var clipboardSize = 0 to 0
    private var clipboardUri: Uri? = null
    private var copying = false
    private var bannerMessage by mutableStateOf<String?>(null)

    // Einstellungen (Spec 02 §4) samt Druck und Glättung (§4.2); gelten app-weit.
    private lateinit var interfaceStore: InterfaceStore
    private var prefs by mutableStateOf(InterfaceSettings())
    private var prefsSave: Job? = null
    private var pressureOpen by mutableStateOf(false)
    private var calibrationOpen by mutableStateOf(false)
    private var calibrationOffered = false

    // Pinselcursor: Lage unter Stift bzw. Finger (null = keiner) und Pinseldurchmesser in Leinwandpixeln.
    private var brushCursorAt by mutableStateOf<Offset?>(null)
    private var brushCanvasDiameter by mutableStateOf(0f)

    private fun updatePrefs(next: InterfaceSettings) {
        if (next == prefs) return
        prefs = next
        applyPrefs()
        prefsSave?.cancel()
        prefsSave = lifecycleScope.launch {
            delay(LIBRARY_SAVE_DELAY_MS)
            withContext(Dispatchers.IO) { runCatching { interfaceStore.save(next) } }
        }
    }

    /** Größe der Oberfläche eingerechnet: Pixel je dp der Bedienelemente, für Maße außerhalb von Compose. */
    private val uiDensity: Float get() = resources.displayMetrics.density * prefs.interfaceScale

    /**
     * Ränder der Oberfläche, die Kameraausschnitt und Systemleisten verdecken, in Pixeln. Null, wenn schon die ganze
     * Fläche Abstand hält („Rand frei halten").
     */
    private var safeEdges by mutableStateOf(androidx.compose.ui.geometry.Rect.Zero)

    private var interfaceOpen by mutableStateOf(false)

    /** Automatisches Vollbild (Spec 13 §8.1). */
    private val barRetreat = BarRetreat()
    private var barReturn: Job? = null
    private var retreatFrom: Offset? = null
    private var lastStrokeStylus = false

    /** Nach jedem Event an den Kern: läuft ein Strich, treten verdeckende Leisten zurück, sonst kommen sie nach der Pause. */
    private fun retreatBars(event: MotionEvent, slop: Int) {
        val stroking = inputListener?.isStroking == true
        if (!stroking) {
            retreatFrom = null
            if (barRetreat.hidden.isNotEmpty() && barReturn == null) {
                barReturn = lifecycleScope.launch {
                    delay(prefs.autoHidePauseMs.toLong())
                    barRetreat.showAll()
                    barReturn = null
                }
            }
            return
        }
        val stylus = (0 until event.pointerCount).firstOrNull { isStylus(event.getToolType(it)) }
        val p = Offset(event.getX(stylus ?: 0), event.getY(stylus ?: 0))
        lastStrokeStylus = stylus != null
        // Schon zurückgetretene Leisten bleiben weg, wenn der nächste Strich vor Ablauf der Pause beginnt.
        barReturn?.cancel()
        barReturn = null
        val from = retreatFrom ?: p.also { retreatFrom = it }
        // Erst eine echte Bewegung zählt: Tippen und beginnende Fingergesten lassen die Leisten stehen.
        if (!prefs.autoHideBars || (p - from).getDistance() <= slop) return
        val doc = document ?: return
        val mapping = if (is3DShown) null else canvasMapping()
        val w = doc.width.toFloat()
        val h = doc.height.toFloat()
        barRetreat.strokeRunning(mapping?.let { m -> listOf(Offset(0f, 0f), Offset(w, 0f), Offset(w, h), Offset(0f, h)).map(m::toScreen) })
    }

    private fun showBars() {
        barReturn?.cancel()
        barReturn = null
        barRetreat.showAll()
    }

    /**
     * Zurück-Geste (Spec 13 §8.1): immer das Innerste zuerst – Menü, Panel, Werkzeug, Vollbild, zuletzt die Leinwand.
     * Innere Ansichten eines Panels fangen die Geste selbst ab. Ein Werkzeug wird dabei wie beim Werkzeugwechsel
     * übernommen (Rückgängig nimmt es zurück); nur Zuschneiden wird verworfen.
     */
    private fun goBack() {
        when {
            cropBusy || closing -> Unit
            quickMenuAt != null -> closeQuickMenu()
            layerPick != null -> layerPick = null
            copyMenuOpen -> copyMenuOpen = false
            interfaceOpen -> interfaceOpen = false
            paperOpen -> paperOpen = false
            viewAidsOpen -> viewAidsOpen = false
            fillOptionsOpen -> fillOptionsOpen = false
            pressureOpen -> pressureOpen = false
            gestureSettingsOpen -> gestureSettingsOpen = false
            advancedOpen -> advancedOpen = false
            shortcutsOpen -> shortcutsOpen = false
            logOpen -> logOpen = false
            referenceOpen && referenceWindow.fullscreen && referenceWindow.mode == ReferenceMode.Face ->
                referenceWindow = referenceWindow.copy(fullscreen = false)
            layerOpacityOpen -> layerOpacityOpen = false
            animationSettingsOpen -> animationSettingsOpen = false
            !fullscreen && actionsOpen -> actionsOpen = false
            !fullscreen && colorOpen -> colorOpen = false
            !fullscreen && libraryOpen -> libraryOpen = false
            !fullscreen && layersOpen -> layersOpen = false
            lightStudioOpen -> lightStudioOpen = false
            animationJob != null -> stopAnimation()
            textEditing != null -> endTextEdit(apply = true)
            guideEditing -> endGuideEdit(apply = true)
            cropTool != null -> cancelCrop()
            adjustSettings != null -> finishAdjust(apply = true)
            transformTool != null -> finishTransform()
            selecting -> {
                selecting = false
                selectionTool.reset()
            }
            recolor.active || continueFill || continueOffer -> endContinueFill()
            shapeEditing -> dismissShape()
            eyedropperArmed -> eyedropperArmed = false
            fullscreen -> fullscreen = false
            else -> closeToGallery()
        }
    }

    /** Menüs schließt jede Berührung der Leinwand; Panels nur, wenn sie beim Malen nicht offen bleiben sollen. */
    private fun touchCloses(): Boolean = actionsOpen || copyMenuOpen || layerPick != null || (
        !prefs.keepPanelsOpen && (
            layersOpen || libraryOpen || colorOpen || paperOpen || viewAidsOpen || fillOptionsOpen || gestureSettingsOpen || pressureOpen || interfaceOpen || layerOpacityOpen
            )
        )

    /** Schließt, was [touchCloses] meint; true, wenn etwas offen war (dann malt die Berührung nicht). */
    private fun closeByTouch(): Boolean {
        if (!touchCloses()) return false
        actionsOpen = false
        copyMenuOpen = false
        layerPick = null
        if (!prefs.keepPanelsOpen) {
            layersOpen = false
            libraryOpen = false
            colorOpen = false
            paperOpen = false
            viewAidsOpen = false
            fillOptionsOpen = false
            gestureSettingsOpen = false
            pressureOpen = false
            interfaceOpen = false
            layerOpacityOpen = false
        }
        return true
    }

    /** Druckkurve und Spitzen-Anbindung an die Eingabe, Sichtbarkeit der Auswahlmaske an die Engine. */
    private fun applyPrefs() {
        inputListener?.pressure?.let {
            it.curve = PressureCurve.of(prefs.pressureCurve)
            it.tipBinding = prefs.tipBinding
        }
        inputListener?.fingerPressure?.let {
            it.enabled = prefs.fingerPressure
            it.influence = prefs.fingerPressureInfluence
        }
        if (!engine.isClosed) {
            engine.setSelectionVisibility(prefs.selectionMaskVisibility)
            engine.setSpeedDistance(prefs.speedDistancePx.toFloat())
            engine.setWorkspaceColor(prefs.workspaceColor ?: DEFAULT_WORKSPACE)
            applyViewAids()
        }
        controller.simplifiedUndo = prefs.simplifiedUndo
        timelapse?.globallyDisabled = prefs.timelapseDisabled
        projectCanvas.enabled = prefs.projectCanvas
        if (!prefs.autoHideBars) showBars()
        restoreView()
    }

    /** Zuletzt benutzter Stift (Kennung des Eingabegeräts), für den Versatz im Panel „Druck und Glättung". */
    private var stylusId by mutableStateOf<String?>(null)
    private var hoverAt: Offset? = null
    private var screenshotHintOpen by mutableStateOf(false)

    /**
     * Verschiebt ein Stift-Event um den eingestellten Versatz (Spec 13 §2.1), solange [block] läuft. So gilt er für alle
     * Werkzeuge und den Pinselcursor gleich.
     */
    private inline fun <T> withStylusOffset(event: MotionEvent, block: () -> T): T {
        if (!isStylus(event.getToolType(event.actionIndex))) return block()
        val id = event.device?.descriptor
        if (id != null && id != stylusId) stylusId = id
        val offset = prefs.stylusOffsets[id] ?: return block()
        val dx = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_MM, offset.x, resources.displayMetrics)
        val dy = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_MM, offset.y, resources.displayMetrics)
        event.offsetLocation(dx, dy)
        try {
            return block()
        } finally {
            event.offsetLocation(-dx, -dy)
        }
    }

    /** Seitentasten, die schon beim Drücken wirken (Rückgängig, Vorheriger Pinsel). */
    private val stylusButtons = StylusButtons { button ->
        val trigger = if (button == InputFlags.STYLUS_PRIMARY) GestureTrigger.StylusPrimary else GestureTrigger.StylusSecondary
        when (gestureSettings.functionFor(trigger)) {
            GestureFunction.Undo -> undo()
            GestureFunction.PreviousBrush -> previousBrush()
            else -> Unit
        }
    }

    /** Pinselcursor nachführen (Spec 02 §4): ein Zeiger, der malt oder schwebt. */
    private fun trackCursor(event: MotionEvent) {
        hoverAt = if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER || event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            Offset(event.x, event.y)
        } else {
            hoverAt
        }
        brushCursorAt = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE ->
                if (event.pointerCount == 1) Offset(event.x, event.y) else null
            else -> null
        }
    }

    private fun updateGestures(next: GestureSettings) {
        if (next == gestureSettings) return
        // Der Wechsel mit dem zweiten Finger bleibt, bis jemand die Einstellung selbst ändert.
        if (next.eyedropperLayerOnly != gestureSettings.eyedropperLayerOnly) eyedropper.activeLayerOnly = next.eyedropperLayerOnly
        gestureSettings = next
        applyGestureSettings()
        gestureSave?.cancel()
        gestureSave = lifecycleScope.launch {
            delay(LIBRARY_SAVE_DELAY_MS)
            withContext(Dispatchers.IO) { runCatching { gestureStore.save(next) } }
        }
    }

    /** Belegung an die Eingabe geben: Malen mit Finger, Handflächen, QuickShape-Haltezeit, Flags je Strich. */
    private fun applyGestureSettings() {
        val input = inputListener ?: return
        val s = gestureSettings
        input.fingerPainting = if (is3DShown) controller.document.scene3D?.fingerPainting == true else s.fingerPainting
        input.fingerOffWithStylus = s.fingerOffWithStylus
        input.palmMajorMm = s.palmRejection.majorMm
        input.strokeFlags = ::strokeFlags
        input.quickShapeDelayMs =
            if (s.isBound(GestureFunction.QuickShape, GestureTrigger.DrawHold)) s.delayMs(GestureFunction.QuickShape).toLong() else 0L
        input.configure()
    }

    private fun isStylus(tool: Int) = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER

    /** Auslöser beim Aufsetzen: Stifttaste, sonst □ gehalten (mit Stift bzw. Finger), sonst null. */
    private fun downTrigger(stylus: Boolean, buttonState: Int): GestureTrigger? = when {
        stylus && buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0 -> GestureTrigger.StylusPrimary
        stylus && buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY != 0 -> GestureTrigger.StylusSecondary
        modifyHeld -> if (stylus) GestureTrigger.ModifyStylus else GestureTrigger.ModifyTouch
        else -> null
    }

    /** Flags zu Beginn eines Strichs: Wischen, Radieren oder Assistiert, wenn ein Auslöser dafür belegt ist. */
    private fun strokeFlags(tool: ToolType, buttonState: Int): Int {
        val stylus = tool == ToolType.Stylus || tool == ToolType.Eraser
        val trigger = downTrigger(stylus, buttonState) ?: if (tool == ToolType.Finger) GestureTrigger.Touch else return 0
        return when (gestureSettings.functionFor(trigger)) {
            GestureFunction.Smudge -> InputFlags.TOOL_SMUDGE
            GestureFunction.Erase -> InputFlags.TOOL_ERASE
            GestureFunction.AssistedDrawing -> InputFlags.ASSISTED
            else -> 0
        }
    }

    // ------------------------------------------------------------ Seitenassistent (Spec 08 §11)

    /** Seitenassistent an oder aus; beim Einschalten zeigt die Ansicht das ganze Bild. */
    private fun setPageAssist(on: Boolean) {
        if (controller.document.pageAssist == on) return
        stopAnimation()
        animationSettingsOpen = false
        controller.setPageAssist(on)
        if (on) fitCanvas()
        showToggle(R.string.actions_page_assist, on)
    }

    /** Nächste Seite (auf der letzten: neue Seite); schaltet den Seitenassistenten bei Bedarf ein. */
    private fun nextPage() {
        if (!controller.document.pageAssist) setPageAssist(true)
        controller.nextPage()
    }

    private fun previousPage() {
        if (!controller.document.pageAssist) setPageAssist(true)
        if (!controller.previousPage()) {
            notPossible()
            showNotice(getString(R.string.page_first))
        }
    }

    /** Vorschaubild einer Seite: die Ebene selbst, bei einer Gruppe die oberste Rasterebene darin. */
    private fun pageThumbnail(id: LayerId): ImageBitmap? {
        thumbnails[id]?.let { return it }
        val doc = document ?: return null
        return doc.layers.lastOrNull { it.hasPixels && doc.isInside(it.id, id) }?.let { thumbnails[it.id] }
    }

    private val pageActions = object : PageActions {
        override fun select(id: LayerId) = controller.selectPage(id)
        override fun add() = controller.addPage()
        override fun duplicate(id: LayerId) = controller.duplicate(id)
        override fun delete(id: LayerId) {
            if (!controller.delete(id)) notPossible()
        }
        override fun move(id: LayerId, step: Int) {
            if (!controller.movePage(id, step)) notPossible()
        }
        override fun setBackground(id: LayerId, on: Boolean) {
            if (!controller.setBackgroundPage(id, on)) notPossible()
        }
    }

    // ------------------------------------------------------------ Animationsassistent (Spec 08 §6)

    /** Gerade abgespielter Frame; null = keine Wiedergabe. */
    private var animationFrame by mutableStateOf<LayerId?>(null)
    private var animationJob: Job? = null
    private var animationSettingsOpen by mutableStateOf(false)
    private var animationExportOpen by mutableStateOf(false)

    // ------------------------------------------------------------ 3D-Malen (Spec 08 §8)

    /** Netz einer 3D-Leinwand; null = flache Leinwand (oder das Netz ließ sich nicht laden). */
    private var mesh3D by mutableStateOf<Mesh3D?>(null)

    /** 3D-Ansicht statt der flachen Textur. */
    private var view3D by mutableStateOf(true)

    /** Kamera während einer Geste; erst am Ende in die Szene der Leinwand (sonst ein Dokumentwechsel je Bewegung). */
    private var camera3D by mutableStateOf<Camera3D?>(null)
    private var selectedPart by mutableIntStateOf(-1)
    private var partHighlight by mutableFloatStateOf(0f)
    private var highlightJob: Job? = null
    private var lightStudioOpen by mutableStateOf(false)

    /** Ein Werkzeug hat auf die flache Textur umgeschaltet; danach wieder die 3D-Ansicht. */
    private var view3DBeforeTool = false

    /** Zeigt die Leinwand gerade das Modell (Eingaben malen über den Strahltest)? */
    private val is3DShown: Boolean
        get() = mesh3D != null && view3D && controller.document.scene3D != null

    private fun scene3DState(scene: Scene3DSettings, camera: Camera3D = camera3D ?: scene.camera) = Scene3DState(
        active = mesh3D != null && view3D,
        settings = scene,
        camera = camera,
        selectedPart = selectedPart,
        highlight = partHighlight,
    )

    private fun pushScene3D() {
        if (engine.isClosed) return
        val scene = controller.document.scene3D
        engine.setScene(if (mesh3D == null || scene == null) Scene3DState(false, Scene3DSettings()) else scene3DState(scene))
    }

    /** Kamera während einer Geste ändern. */
    private fun moveCamera3D(change: (Camera3D) -> Camera3D) {
        val scene = controller.document.scene3D ?: return
        camera3D = change(camera3D ?: scene.camera)
    }

    /** Geste zu Ende: Kamera in die Szene (wird mit der Leinwand gespeichert). */
    private fun commitCamera3D() {
        val scene = controller.document.scene3D ?: return
        val camera = camera3D ?: return
        controller.setScene3D(scene.copy(camera = camera))
        camera3D = null
    }

    /** Tippen wählt den Teil unter dem Finger zum Malen (kurzes Blinken); erneutes Tippen oder daneben hebt es auf. */
    private fun selectPartAt(x: Float, y: Float) {
        val mesh = mesh3D ?: return
        if (mesh.parts.size <= 1) return
        val hit = engine.pick3D(x, y, anyPart = true)
        if (hit == null || hit.part == selectedPart || hit.part !in mesh.parts.indices) {
            if (selectedPart >= 0) {
                selectedPart = -1
                showNotice(getString(R.string.model3d_part_cleared))
            }
            return
        }
        selectedPart = hit.part
        showNotice(getString(R.string.model3d_part_selected, mesh.parts[hit.part].name))
        highlightJob?.cancel()
        highlightJob = lifecycleScope.launch {
            repeat(3) {
                partHighlight = 1f
                delay(HIGHLIGHT_BLINK_MS)
                partHighlight = 0f
                delay(HIGHLIGHT_BLINK_MS)
            }
        }
    }

    /**
     * In der 3D-Ansicht: Bildschirmpunkt über den Strahltest auf den Punkt der flachen Ansicht, den der Kern für Pipette
     * und Füllen erwartet; null daneben. Sonst unverändert.
     */
    private fun flatPoint(x: Float, y: Float): Offset? {
        if (!is3DShown) return Offset(x, y)
        val hit = engine.pick3D(x, y) ?: return null
        val doc = controller.document
        return canvasMapping()?.toScreen(Offset(hit.u * doc.width, hit.v * doc.height))
    }

    /** Teilen einer 3D-Leinwand (Spec 08 §8): Modell, Bild der Ansicht, Rundumansicht oder Textur. */
    private fun share3D(kind: Share3D, target: ExportTarget) {
        val mesh = mesh3D ?: return
        val scene = controller.document.scene3D ?: return
        if (engine.isClosed) return
        val name = canvasName.ifBlank { getString(R.string.gallery_untitled) }
        val state = scene3DState(scene).copy(active = true, selectedPart = -1, highlight = 0f)
        val width = surfaceWidth.coerceAtLeast(1)
        val height = surfaceHeight.coerceAtLeast(1)
        when (kind) {
            Share3D.Glb -> exportFile(kind.extension, kind.mimeType, target, R.string.model3d_exporting) { _, _ ->
                engine.readImage()?.let { Model3DExport.glb(mesh, it, name) }
            }
            Share3D.Obj -> exportFile(kind.extension, kind.mimeType, target, R.string.model3d_exporting) { _, _ ->
                engine.readImage()?.let { Model3DExport.objZip(mesh, it, name) }
            }
            Share3D.Texture -> exportFile(kind.extension, kind.mimeType, target) { _, _ -> engine.readImage()?.let(Model3DExport::png) }
            Share3D.Image -> exportFile(kind.extension, kind.mimeType, target) { _, _ ->
                engine.readView3D(state, width, height)?.let(Model3DExport::png)
            }
            Share3D.TurntableGif, Share3D.TurntableVideo -> {
                val (w, h) = Model3DExport.turntableSize(width, height)
                exportFile(kind.extension, kind.mimeType, target, R.string.model3d_exporting) { _, step ->
                    Model3DExport.turntable(kind, w, h, state.camera.yaw, cacheDir, step) { yaw ->
                        engine.readView3D(state.copy(camera = state.camera.copy(yaw = yaw)), w, h)
                    }
                }
            }
        }
    }

    /** Animationsassistent an oder aus; beim Einschalten zeigt die Ansicht das ganze Bild. */
    private fun setAnimationAssist(on: Boolean) {
        if (controller.document.animationAssist == on) return
        stopAnimation()
        animationSettingsOpen = false
        controller.setAnimationAssist(on)
        if (on) fitCanvas()
        showToggle(R.string.actions_animation_assist, on)
    }

    /**
     * Abspielen (R04 §4.1): die Bildfolge mit Haltedauer im eingestellten Takt, ohne Zwiebelhaut; der Kern zeigt je Bild
     * nur den Frame mit Hinter- und Vordergrund. „Einmal" endet auf dem letzten Bild; Tippen auf Leinwand oder
     * Zeitleiste hält an, danach wieder die normale Ansicht.
     */
    private fun startAnimation() {
        if (animationJob != null || engine.isClosed) return
        animationSettingsOpen = false
        animationJob = lifecycleScope.launch {
            try {
                var index = 0
                var next = android.os.SystemClock.uptimeMillis()
                while (true) {
                    val doc = controller.document
                    if (!doc.animationAssist || engine.isClosed) break
                    val sequence = doc.frameSequence()
                    if (sequence.isEmpty()) break
                    if (index >= sequence.size) {
                        if (doc.animation.playback == PlaybackMode.Once) break
                        index = 0
                    }
                    val frame = sequence[index]
                    if (frame != animationFrame || index == 0) {
                        engine.setDocument(doc.frameForOutput(frame))
                        animationFrame = frame
                    }
                    index++
                    next += 1000L / doc.animation.fps
                    kotlinx.coroutines.delay((next - android.os.SystemClock.uptimeMillis()).coerceAtLeast(1))
                }
            } finally {
                animationFrame = null
                animationJob = null
                if (!engine.isClosed) engine.setDocument(controller.document)
            }
        }
    }

    /** Nächster Frame (auf dem letzten: neuer Frame); schaltet den Animationsassistenten bei Bedarf ein. */
    private fun nextFrame() {
        stopAnimation()
        setAnimationAssist(true)
        controller.nextPage()
    }

    private fun previousFrame() {
        stopAnimation()
        setAnimationAssist(true)
        if (!controller.previousPage()) {
            notPossible()
            showNotice(getString(R.string.frame_first))
        }
    }

    /** Frames je Richtung vor dem Ausschalten der Zwiebelhaut, damit Einschalten sie zurückbringt. */
    private var lastOnionFrames = AnimationSettings.DEFAULT_ONION_FRAMES

    /** Zwiebelhaut an oder aus; ohne Animationsassistent wird er mit Zwiebelhaut eingeschaltet. */
    private fun toggleOnionSkin() {
        val settings = controller.document.animation
        val on = !controller.document.animationAssist || !settings.showsOnionSkin
        if (settings.onionFrames > 0) lastOnionFrames = settings.onionFrames
        setAnimationAssist(true)
        controller.setAnimationSettings(settings.withOnionSkin(on, lastOnionFrames))
        showToggle(R.string.quick_action_onion_skin, on)
    }

    private fun stopAnimation() {
        animationJob?.cancel()
    }

    private val animationActions = object : AnimationActions {
        override fun select(id: LayerId) = controller.selectPage(id)
        override fun add() = controller.addPage()
        override fun duplicate(id: LayerId) = controller.duplicateFrame(id)
        override fun delete(id: LayerId) {
            if (!controller.delete(id)) notPossible()
        }
        override fun move(id: LayerId, step: Int) {
            if (!controller.movePage(id, step)) notPossible()
        }
        override fun setBackground(id: LayerId, on: Boolean) {
            if (!controller.setBackgroundPage(id, on)) notPossible()
        }
        override fun setForeground(id: LayerId, on: Boolean) {
            if (!controller.setForegroundFrame(id, on)) notPossible()
        }
        override fun setHold(id: LayerId, frames: Int) = controller.setHold(id, frames)
        override fun togglePlayback() {
            if (animationJob != null) stopAnimation() else startAnimation()
        }
        override fun toggleSettings() {
            stopAnimation()
            animationSettingsOpen = !animationSettingsOpen
        }
    }

    /**
     * Animation exportieren (Spec 08 §6): je Bild der Bildfolge zeigt der Kern kurz nur diesen Frame (mit Hinter- und
     * Vordergrund, ohne Zwiebelhaut; bei Transparenz ohne Hintergrundfarbe, bei Video immer mit) und liefert das fertige
     * Bild; danach wieder die aktuelle Ansicht.
     */
    private fun exportAnimation(options: AnimationExportOptions, target: ExportTarget) {
        if (work.busy || engine.isClosed) return
        stopAnimation()
        animationExportOpen = false
        exportFile(options.format.extension, options.format.mimeType, target, R.string.animation_exporting) { doc, step ->
            val transparent = options.transparent && options.format.transparency
            val base = doc.copy(background = doc.background.copy(visible = !transparent))
            val file = File(cacheDir, "animation.${options.format.extension}")
            try {
                val ok = withShownDocuments { AnimationExporter(base, options).export(file, step) { id -> imageOf(base.frameForOutput(id)) } }
                if (ok) file.readBytes() else null
            } finally {
                file.delete()
            }
        }
    }

    /** Länge und Größe für den Exportdialog. */
    private fun animationSummary(options: AnimationExportOptions): String {
        val exporter = AnimationExporter(controller.document, options)
        val frames = exporter.frameCount
        val seconds = "%.1f".format(java.util.Locale.getDefault(), frames.toFloat() / options.fps)
        return getString(R.string.animation_export_summary, frames, seconds, exporter.size.first, exporter.size.second)
    }

    private fun closePanels() {
        layersOpen = false
        libraryOpen = false
        colorOpen = false
        actionsOpen = false
        copyMenuOpen = false
        paperOpen = false
        viewAidsOpen = false
        fillOptionsOpen = false
        pressureOpen = false
        interfaceOpen = false
        advancedOpen = false
        shortcutsOpen = false
        logOpen = false
        layerOpacityOpen = false
    }

    /** QuickMenu an einem Oberflächenpunkt öffnen; [glide]: der Finger liegt noch und wählt beim Loslassen. */
    private fun openQuickMenu(x: Float, y: Float, glide: Boolean) {
        closePanels()
        endContinueFill()
        val outer = (QUICK_MENU_RADIUS + QUICK_MENU_SLOT / 2).value * uiDensity
        val edge = safeEdges
        quickMenuAt = QuickMenuMath.clampCenter(
            Offset(x - edge.left, y - edge.top), outer, surfaceWidth - edge.left - edge.right, surfaceHeight - edge.top - edge.bottom,
        ) + Offset(edge.left, edge.top)
        quickMenuGlide = glide
        quickMenuHighlight = null
    }

    // Ebenenauswahl per Berührung (Spec 04 Ergänzungen): Anzeige neben dem Finger, nach dem Loslassen ggf. Liste.
    private var layerPick by mutableStateOf<LayerPickState?>(null)

    /** Getroffene Ebenen am Oberflächenpunkt (aus den Ebenen-Vorschaubildern). */
    private fun layerPickAt(x: Float, y: Float): LayerPickState {
        val doc = controller.document
        val c = canvasMapping()?.toCanvas(Offset(x, y)) ?: return LayerPickState(Offset(x, y), emptyList())
        val ids = LayerHitTest.layersAt(doc, c.x / doc.width, c.y / doc.height, ::thumbnailAlpha)
        return LayerPickState(Offset(x, y), ids)
    }

    /** Deckung 0..255 im Vorschaubild der Ebene an der relativen Stelle, mit einem Pixel Spielraum für den Finger. */
    private fun thumbnailAlpha(id: LayerId, u: Float, v: Float): Int? {
        val bitmap = thumbnails[id]?.asAndroidBitmap() ?: return null
        val cx = (u * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val cy = (v * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        var best = 0
        for (y in (cy - 1).coerceAtLeast(0)..(cy + 1).coerceAtMost(bitmap.height - 1)) {
            for (x in (cx - 1).coerceAtLeast(0)..(cx + 1).coerceAtMost(bitmap.width - 1)) {
                best = maxOf(best, bitmap.getPixel(x, y) ushr 24)
            }
        }
        return best
    }

    /** Loslassen: eine getroffene Ebene wird aktiv, bei mehreren bleibt die Liste zum Wählen. */
    private fun finishLayerPick(x: Float, y: Float) {
        val state = layerPickAt(x, y)
        when (state.candidates.size) {
            0 -> {
                layerPick = null
                showNotice(getString(R.string.layer_select_none))
            }
            1 -> {
                layerPick = null
                controller.select(state.candidates[0])
            }
            else -> layerPick = state.copy(choosing = true)
        }
    }

    private fun closeQuickMenu() {
        quickMenuAt = null
        quickMenuGlide = false
        quickMenuHighlight = null
    }

    /** Kurzer Hinweis oben mittig (Spec 02 §7), z. B. „Ebene 3 geleert". */
    private fun showNotice(text: String) {
        bannerStep = null
        bannerMessage = text
        bannerToken++
    }

    private fun notPossible() {
        actionFailed = true
        tone(ok = false)
        showNotice(getString(R.string.notice_not_possible))
    }

    // Barrierefreiheit (R01 §3): Feedback-Töne und Farbbeschreibung.
    private var actionFailed = false
    private var toneGenerator: android.media.ToneGenerator? = null
    private var colorNameJob: Job? = null

    /** Ton bei ausgeführter bzw. nicht möglicher Aktion (Einstellung „Feedback-Töne"). */
    private fun tone(ok: Boolean) {
        if (!prefs.feedbackTones) return
        val gen = toneGenerator
            ?: runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_SYSTEM, TONE_VOLUME) }.getOrNull()
                ?.also { toneGenerator = it }
            ?: return
        gen.startTone(if (ok) android.media.ToneGenerator.TONE_PROP_ACK else android.media.ToneGenerator.TONE_PROP_NACK, TONE_MS)
    }

    /** Führt [block] aus und quittiert mit einem Ton, sofern er nicht „nicht möglich" gemeldet hat. */
    private inline fun withFeedback(block: () -> Unit) {
        actionFailed = false
        block()
        if (!actionFailed) tone(ok = true)
    }

    /** Banner „Name an/aus" für umschaltbare Aktionen. */
    private fun showToggle(@androidx.annotation.StringRes label: Int, on: Boolean) =
        showNotice(getString(if (on) R.string.notice_mode_on else R.string.notice_mode_off, getString(label)))

    // Einzelfinger-Begleiter (Spec 02 §3.1a): ein Finger verschiebt, zoomt oder dreht die Ansicht.
    private var singleTouchMode by mutableStateOf(SingleTouchMode.None)
    private var companionOffset by mutableStateOf<Offset?>(null)
    private val tapAssist = TapAssist()
    private var advancedOpen by mutableStateOf(false)
    private var shortcutsOpen by mutableStateOf(false)
    private var logOpen by mutableStateOf(false)

    private fun toggleSingleTouch(mode: SingleTouchMode, @androidx.annotation.StringRes label: Int) {
        singleTouchMode = if (singleTouchMode == mode) SingleTouchMode.None else mode
        showToggle(label, singleTouchMode == mode)
    }

    /** Werkzeug wählen, ohne bei schon gewähltem die Bibliothek zu öffnen (QuickMenu). */
    private fun chooseTool(tool: Tool) {
        if (tools.tool != tool || selecting || transformTool != null || adjustSettings != null) onToolTap(tool)
    }

    /** Tatsächliche Größe: 100 % um die Bildschirmmitte, Drehung bleibt. */
    private fun actualSize() {
        val base = viewport ?: fittedViewport() ?: return
        showView(base.transformed(surfaceWidth / 2f, surfaceHeight / 2f, 0f, 0f, 1f / base.scale, 0f))
        viewportHudToken++
    }

    /** Vorheriger Pinsel des aktuellen Werkzeugs (aus den zuletzt benutzten). */
    private fun previousBrush() {
        val lib = library ?: return notPossible()
        val tool = tools.tool.brushTool
        val current = lib.selectedBrush(tool).id
        val previous = lib.recent.firstOrNull { it != current && lib.brush(it) != null } ?: return notPossible()
        updateLibrary(lib.select(tool, previous))
    }

    /** Modify-Knopf □ getippt (Seitenleiste, Taste M bzw. Alt kurz gedrückt). */
    private fun modifyTap() {
        endContinueFill()
        when (gestureSettings.functionFor(GestureTrigger.ModifyTap)) {
            GestureFunction.Eyedropper -> eyedropperArmed = !eyedropperArmed
            GestureFunction.QuickMenu -> openQuickMenu(surfaceWidth / 2f, surfaceHeight / 2f, glide = false)
            GestureFunction.Fullscreen -> fullscreen = true
            GestureFunction.CopyPaste -> openCopyMenu()
            GestureFunction.QuickShape -> shapeLastStroke()
            else -> Unit
        }
    }

    private fun openOnly(panel: () -> Unit) {
        closePanels()
        panel()
    }

    /** Tastaturkürzel ausführen (R01 §5). */
    private fun runKey(cmd: KeyCommand) = withFeedback {
        when (cmd.action) {
            KeyAction.Settings, KeyAction.Actions -> if (actionsOpen) actionsOpen = false else openOnly { actionsOpen = true }
            KeyAction.Undo -> undo()
            KeyAction.Redo -> redo()
            KeyAction.Cut -> copyPaste(CopyPasteAction.Cut)
            KeyAction.Copy -> copyPaste(CopyPasteAction.Copy)
            KeyAction.Paste -> copyPaste(CopyPasteAction.Paste)
            KeyAction.CopyAll -> copyPaste(CopyPasteAction.CopyAll)
            KeyAction.Duplicate -> copyPaste(CopyPasteAction.Duplicate)
            KeyAction.Deselect -> selectionBarActions.clear()
            KeyAction.Clear -> clearActiveLayer()
            KeyAction.SwapColors -> updateColors(colors.swapPrevious())
            KeyAction.Paint -> onToolTap(Tool.Paint)
            KeyAction.Erase -> onToolTap(Tool.Erase)
            KeyAction.BrushSize -> tools = tools.withSize(tools.current.size + cmd.step)
            KeyAction.HueSaturationBrightness -> startAdjust(AdjustmentKind.HueSaturationBrightness, AdjustMode.Layer)
            KeyAction.ColorBalance -> startAdjust(AdjustmentKind.ColorBalance, AdjustMode.Layer)
            KeyAction.Select -> toggleSelecting()
            KeyAction.Transform -> if (transformTool != null) finishTransform() else startTransform()
            KeyAction.Layers -> if (layersOpen) layersOpen = false else openOnly { layersOpen = true }
            KeyAction.Colors -> if (colorOpen) colorOpen = false else openOnly { colorOpen = true }
            KeyAction.QuickMenu -> if (quickMenuAt != null) closeQuickMenu() else openQuickMenu(surfaceWidth / 2f, surfaceHeight / 2f, glide = false)
            KeyAction.Fullscreen -> fullscreen = !fullscreen
            KeyAction.DrawingGuide -> updateGuide(guide.copy(enabled = !guide.enabled))
            KeyAction.MirrorView -> toggleMirrorView()
            KeyAction.ValueView -> toggleValueView()
            KeyAction.TraceLayers -> toggleTrace()
            KeyAction.UprightView -> uprightView()
            // Gespiegelt gezeigt läuft die Leinwand andersherum: der Pfeil gilt für das, was zu sehen ist.
            KeyAction.Nudge -> transformTool?.apply { it.translated((if (viewAids.mirrored) -cmd.dx else cmd.dx).toFloat(), cmd.dy.toFloat()) }
            KeyAction.Modify -> Unit  // über Drücken und Loslassen, siehe onKeyDown/onKeyUp
        }
    }

    /** Ebene leeren (Drei-Finger-Reiben, QuickMenu); mit Auswahl nur darin. */
    private fun clearActiveLayer() {
        val doc = controller.document
        if (controller.clear(doc.paintTargetId)) {
            showNotice(getString(R.string.notice_layer_cleared, doc.activeLayer.name))
        } else {
            notPossible()
        }
    }

    /** Ebene (bzw. Auswahl) an der Leinwandmitte spiegeln: eine Transformation ohne Rahmen, ein Rückgängig-Schritt. */
    private fun flipLayer(horizontal: Boolean) {
        finishAdjust(apply = true)
        finishTransform()
        val doc = controller.document
        if (engine.isClosed || !controller.beginTransform()) {
            notPossible()
            return
        }
        val model = TransformModel.initial(CanvasRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat()))
        val flipped = if (horizontal) model.flippedHorizontally() else model.flippedVertically()
        // Ganzzahlige Spiegelung: nächster Nachbar trifft jedes Pixel genau.
        controller.updateTransform(flipped.mesh(app.atelier.core.document.Interpolation.Nearest))
        controller.endTransform(changed = true)
        showNotice(getString(R.string.notice_layer_flipped, doc.activeLayer.name))
    }

    private fun runQuickAction(action: QuickAction) = withFeedback {
        val center = quickMenuAt
        closeQuickMenu()
        val doc = controller.document
        val layer = doc.activeLayer
        when (action) {
            QuickAction.None -> Unit
            QuickAction.NewLayer -> controller.addLayer()
            QuickAction.DuplicateLayer -> controller.duplicate(layer.id)
            QuickAction.MergeDown -> if (!controller.mergeDown(layer.id)) notPossible()
            QuickAction.ClearLayer -> clearActiveLayer()
            QuickAction.FillLayer -> if (!controller.fill(doc.paintTargetId, colors.primary.argb)) notPossible()
            QuickAction.FlipHorizontal -> flipLayer(horizontal = true)
            QuickAction.FlipVertical -> flipLayer(horizontal = false)
            QuickAction.Copy -> copyPaste(CopyPasteAction.Copy)
            QuickAction.Cut -> copyPaste(CopyPasteAction.Cut)
            QuickAction.Paste -> copyPaste(CopyPasteAction.Paste)
            QuickAction.CopyAll -> copyPaste(CopyPasteAction.CopyAll)
            QuickAction.CopyPaste -> copyPaste(CopyPasteAction.Duplicate)
            QuickAction.AlphaLock -> if (layer.hasPixels) controller.setAlphaLock(layer.id, !layer.alphaLock) else notPossible()
            QuickAction.ClippingMask -> controller.setClipping(layer.id, !layer.clipping)
            QuickAction.HideLayer -> controller.setVisible(layer.id, !layer.visible)
            QuickAction.Select -> if (!selecting) toggleSelecting()
            QuickAction.InvertSelection -> selectionBarActions.invert()
            QuickAction.Deselect -> selectionBarActions.clear()
            QuickAction.Transform -> startTransform()
            QuickAction.Eyedropper -> eyedropperArmed = true
            QuickAction.Recolor -> startRecolor()
            QuickAction.Undo -> undo()
            QuickAction.Redo -> redo()
            QuickAction.Fullscreen -> fullscreen = !fullscreen
            QuickAction.CopyPasteMenu -> openCopyMenu()
            QuickAction.DrawingGuide -> {
                updateGuide(guide.copy(enabled = !guide.enabled))
                showToggle(R.string.quick_action_drawing_guide, guide.enabled)
            }
            QuickAction.AssistedDrawing -> {
                controller.setAssisted(layer.id, !layer.assisted)
                showToggle(R.string.quick_action_assisted, !layer.assisted)
            }
            QuickAction.QuickShapeToggle -> {
                val on = !gestureSettings.isBound(GestureFunction.QuickShape, GestureTrigger.DrawHold)
                updateGestures(gestureSettings.toggled(GestureFunction.QuickShape, GestureTrigger.DrawHold, on))
                showToggle(R.string.quick_action_quickshape, on)
            }
            QuickAction.ActualSize -> actualSize()
            QuickAction.FitScreen -> {
                fitCanvas()
                viewportHudToken++
            }
            QuickAction.Reference -> showReference(!referenceOpen)
            QuickAction.ProjectCanvas -> {
                updatePrefs(prefs.copy(projectCanvas = !prefs.projectCanvas))
                showToggle(R.string.prefs_project_canvas, prefs.projectCanvas)
            }
            QuickAction.DynamicBrushScaling -> {
                updatePrefs(prefs.copy(dynamicBrushScaling = !prefs.dynamicBrushScaling))
                showToggle(R.string.quick_action_dynamic_scaling, prefs.dynamicBrushScaling)
            }
            QuickAction.ValueView -> toggleValueView()
            QuickAction.TraceLayers -> toggleTrace()
            QuickAction.MirrorView -> toggleMirrorView()
            QuickAction.UprightView -> uprightView()
            QuickAction.LockRotation -> {
                updatePrefs(prefs.copy(lockRotation = !prefs.lockRotation))
                showToggle(R.string.view_lock_rotation, prefs.lockRotation)
            }
            QuickAction.LassoFill -> {
                updatePrefs(prefs.copy(lassoFill = !prefs.lassoFill))
                showToggle(R.string.quick_action_lasso_fill, prefs.lassoFill)
            }
            QuickAction.SingleFingerPan -> toggleSingleTouch(SingleTouchMode.Pan, R.string.quick_action_single_pan)
            QuickAction.SingleFingerZoom -> toggleSingleTouch(SingleTouchMode.Zoom, R.string.quick_action_single_zoom)
            QuickAction.Paint -> chooseTool(Tool.Paint)
            QuickAction.Erase -> chooseTool(Tool.Erase)
            QuickAction.Smudge -> chooseTool(Tool.Smudge)
            QuickAction.Liquify -> startAdjust(AdjustmentKind.Liquify, AdjustMode.Layer)
            QuickAction.Clone -> startAdjust(AdjustmentKind.Clone, AdjustMode.Layer)
            QuickAction.Adjustments -> adjustMenuOpen = true
            QuickAction.HueSaturationBrightness -> startAdjust(AdjustmentKind.HueSaturationBrightness, AdjustMode.Layer)
            QuickAction.ColorBalance -> startAdjust(AdjustmentKind.ColorBalance, AdjustMode.Layer)
            QuickAction.Curves -> startAdjust(AdjustmentKind.Curves, AdjustMode.Layer)
            QuickAction.GaussianBlur -> startAdjust(AdjustmentKind.GaussianBlur, AdjustMode.Layer)
            QuickAction.BrushLibrary -> openOnly { libraryOpen = true }
            QuickAction.PreviousBrush -> previousBrush()
            QuickAction.PreviousColor -> if (colors.previous == null) notPossible() else updateColors(colors.swapPrevious())
            QuickAction.ColorPanel -> openOnly { colorOpen = true }
            QuickAction.DeleteLayer -> if (!controller.delete(layer.id)) notPossible()
            QuickAction.SelectLayerContent -> controller.selectLayerContent(layer.id)
            QuickAction.LayerSelect -> {
                val at = center ?: Offset(surfaceWidth / 2f, surfaceHeight / 2f)
                val top = layerPickAt(at.x, at.y).candidates.firstOrNull()
                if (top == null) showNotice(getString(R.string.layer_select_none)) else controller.select(top)
            }
            QuickAction.Solo -> controller.toggleSolo(layer.id)
            QuickAction.LayersPanel -> openOnly { layersOpen = true }
            QuickAction.CutPaste -> copyPaste(CopyPasteAction.CutPaste)
            QuickAction.AddText -> addText()
            QuickAction.PageAssist -> setPageAssist(controller.document.pageAssist.not())
            QuickAction.AnimationAssist -> setAnimationAssist(controller.document.animationAssist.not())
            QuickAction.NextPage -> nextPage()
            QuickAction.PreviousPage -> previousPage()
            QuickAction.QuickShapeStroke -> shapeLastStroke()
            QuickAction.NextFrame -> nextFrame()
            QuickAction.PreviousFrame -> previousFrame()
            QuickAction.OnionSkin -> toggleOnionSkin()
            QuickAction.LayerOpacity -> openOnly { layerOpacityOpen = true }
        }
    }

    private fun toggleSelecting() {
        finishTransform()
        endContinueFill()
        selecting = !selecting
        selectionTool.reset()
        if (selecting) {
            layersOpen = false
            libraryOpen = false
            colorOpen = false
            actionsOpen = false
        }
    }

    private fun openCopyMenu() {
        closeQuickMenu()
        layersOpen = false
        libraryOpen = false
        colorOpen = false
        actionsOpen = false
        copyMenuOpen = true
    }

    private val clipboard: android.content.ClipboardManager
        get() = getSystemService(android.content.ClipboardManager::class.java)

    /** Kopieren-&-Einfügen-Menü (Spec 02 §6); Ausschneiden, Kopieren und Leeren gelten innerhalb der Auswahl. */
    private fun copyPaste(action: CopyPasteAction) {
        copyMenuOpen = false
        actionsOpen = false
        val doc = controller.document
        val pasted = getString(R.string.copy_pasted_layer)
        when (action) {
            CopyPasteAction.Duplicate -> if (!controller.copyPasteSelection(pasted)) notPossible()
            CopyPasteAction.CutPaste -> {
                val source = doc.activeLayer
                if (!controller.copyPasteSelection(pasted)) notPossible() else controller.clear(source.id)
            }
            CopyPasteAction.Paste -> paste()
            CopyPasteAction.Copy -> copy(all = false, cut = false)
            CopyPasteAction.Cut -> copy(all = false, cut = true)
            CopyPasteAction.CopyAll -> copy(all = true, cut = false)
        }
    }

    /**
     * Pixel der aktiven Ebene (bzw. mit [all] das fertige Bild) innerhalb der Auswahl kopieren: in voller Leinwandgröße
     * für Einfügen an derselben Stelle, zugeschnitten als PNG in die System-Zwischenablage. [cut] leert danach.
     */
    private fun copy(all: Boolean, cut: Boolean) {
        val doc = controller.document
        val layer = doc.activeLayer
        if (copying || engine.isClosed || (!all && !layer.hasPixels)) {
            if (!copying) notPossible()
            return
        }
        copying = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching<Pair<ByteArray, File?>?> {
                    val image = (if (all) engine.readImage() else engine.readLayer(layer.id)) ?: return@runCatching null
                    val mask = if (doc.selectionActive) engine.readSelection() else null
                    val pixels = CanvasClipboard.masked(image.rgba, mask)
                    val rect = CanvasClipboard.bounds(pixels, image.width, image.height) ?: return@runCatching ByteArray(0) to null
                    val png = ImageCodec.encode(
                        app.atelier.engine.CanvasImage(rect[2], rect[3], CanvasClipboard.crop(pixels, image.width, rect)),
                        ExportFormat.Png, 100,
                    )
                    val dir = File(cacheDir, CLIPBOARD_DIR).apply { mkdirs() }
                    // Neuer Name je Kopie: andere Apps sollen nicht ein altes Bild unter derselben Adresse sehen.
                    dir.listFiles()?.forEach { it.delete() }
                    val file = File(dir, "atelier-${System.currentTimeMillis()}.png").apply { writeBytes(png) }
                    pixels to file
                }.getOrNull()
            }
            copying = false
            val (pixels, file) = result ?: run {
                Toast.makeText(this@MainActivity, R.string.copy_error, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (file == null) {
                showNotice(getString(R.string.copy_nothing))
                return@launch
            }
            clipboardPixels = pixels
            clipboardSize = doc.width to doc.height
            val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, ImageShare.authority(this@MainActivity), file)
            clipboardUri = uri
            runCatching {
                clipboard.setPrimaryClip(android.content.ClipData.newUri(contentResolver, getString(R.string.copy_label), uri))
            }
            if (cut && !engine.isClosed) controller.clear(layer.id)
            showNotice(getString(R.string.copy_copied))
        }
    }

    /**
     * Einfügen als neue Ebene: eigene Kopie an derselben Stelle, solange die System-Zwischenablage noch sie hält;
     * sonst ein Bild aus der System-Zwischenablage (eingepasst wie „Datei einfügen"). Ist eine Maske aktiv, geht beides
     * als Helligkeit in die Maske (Spec 13 §5.1).
     */
    private fun paste() {
        val clip = runCatching { clipboard.primaryClip }.getOrNull()
        val uri = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        val doc = controller.document
        val own = clipboardPixels
        val mask = if (doc.maskSelected) doc.activeLayer.mask?.id else null
        if (mask != null && doc.isLockedEffectively(doc.activeLayerId)) return notPossible()
        if (own != null && (uri == null || uri == clipboardUri) && clipboardSize == (doc.width to doc.height)) {
            if (mask != null) {
                pasteIntoMask(mask, own)
                return
            }
            controller.insertImage(getString(R.string.copy_pasted_layer), own)
            return
        }
        val image = uri != null && clip!!.description.let { d -> (0 until d.mimeTypeCount).any { d.getMimeType(it).startsWith("image/") } }
        when {
            !image -> showNotice(getString(R.string.copy_paste_empty))
            mask != null -> importFiles(listOf(uri!!), { file, step -> insertImage(file, step, mask = mask) })
            else -> insertImages(listOf(uri!!))
        }
    }

    /** In die Maske einfügen; das Banner nennt Ziel und Wirkung. false, wenn es sie nicht mehr gibt oder sie gesperrt ist. */
    private fun pasteIntoMask(mask: LayerId, pixels: ByteArray): Boolean {
        val owner = controller.document.maskOwner(mask) ?: return false
        if (!controller.pasteIntoMask(mask, pixels)) return false
        showNotice(getString(R.string.copy_pasted_mask, owner.name))
        return true
    }

    // Referenzfenster (Spec 08 §5): Fenster, Live-Gesamtansicht, Referenzbild (bei der Leinwand gespeichert).
    private var referenceOpen by mutableStateOf(false)

    /** Druckvorschau einer CMYK-Leinwand (Spec 05 §4); gilt für die Sitzung, Standard an. */
    private var softProof by mutableStateOf(true)

    private fun applyColorProof(doc: Document) {
        engine.setColorProof(if (softProof) doc.colorProfile.proofModel else 0)
    }
    private var referenceWindow by mutableStateOf(ReferenceWindowState())
    private var referencePreview by mutableStateOf<ImageBitmap?>(null)
    private var referenceImage by mutableStateOf<ImageBitmap?>(null)
    private var referenceView by mutableStateOf(ReferenceView())
    private var cameraAllowed by mutableStateOf(false)

    // Gesichtsmalerei (R01 §10): Optionen für die Sitzung, Texturkoordinaten des Gesichtsnetzes für die Hilfslinien.
    private var faceOptions by mutableStateOf(app.atelier.reference.FacePaintOptions())
    private val faceUvStore by lazy { app.atelier.reference.FaceUvStore(java.io.File(filesDir, "face_uv.bin")) }
    private var faceUv by mutableStateOf<FloatArray?>(null)
    private var faceUvLoaded = false

    private fun loadFaceUv() {
        if (faceUvLoaded) return
        faceUvLoaded = true
        lifecycleScope.launch { faceUv = withContext(Dispatchers.IO) { faceUvStore.load() } }
    }

    private fun rememberFaceUv(uv: FloatArray) {
        if (faceUv != null && faceUv.contentEquals(uv)) return
        faceUv = uv
        lifecycleScope.launch(Dispatchers.IO) { faceUvStore.save(uv) }
    }

    /** Foto der Gesichtsmalerei (3-s-Timer) als PNG teilen. */
    private fun shareFacePhoto(photo: android.graphics.Bitmap) {
        work.start(getString(R.string.actions_busy)) { step ->
            val bytes = withContext(Dispatchers.Default) {
                java.io.ByteArrayOutputStream().also { photo.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            }
            photo.recycle()
            deliverExport(bytes, "png", "image/png", ExportTarget.Share, step)
        }
    }
    private val referenceFile: File? get() = document?.id?.let { File(canvasStore.directory(it), REFERENCE_FILE) }
    private val pickReferenceImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::importReferenceImage)
    }
    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraAllowed = granted
    }

    /**
     * Gesamtansicht für Referenzfenster und Projekt-Leinwand anfordern (eine Anforderung, die größere Seite gilt;
     * das Referenzfenster verkleinert beim Zeichnen).
     */
    private fun requestReferencePreview() {
        if (engine.isClosed) return
        val reference = when {
            !referenceOpen -> 0
            referenceWindow.mode == ReferenceMode.Canvas -> REFERENCE_PREVIEW_SIDE
            referenceWindow.mode == ReferenceMode.Face -> FACE_TEXTURE_SIDE  // Textur auf dem Gesicht
            else -> 0
        }
        val side = maxOf(reference, projectCanvas.previewSide)
        if (side > 0) engine.requestPreview(side)
    }

    // Projekt-Leinwand (Spec 08 §9): externes Display zeigt nur das Kunstwerk.
    // Neue Bilder nach jedem Schritt und jeder Änderung am Dokument, nicht während des Strichs: das Zurücklesen der
    // ganzen Leinwand auf dem Render-Thread verzögerte im Emulator die Eingabe sonst um ein Vielfaches.
    private val projectCanvas by lazy { ProjectCanvas(this) { active -> if (active) requestReferencePreview() } }

    // Drag & Drop aus anderen Apps auf die Leinwand (Spec 01 §5): Bild als Ebene, Schrift, Pinsel.
    private val canvasDropTarget = object : DragAndDropTarget {
        override fun onDrop(event: DragAndDropEvent): Boolean {
            val drag = event.toAndroidDragEvent()
            requestDragAndDropPermissions(drag)
            val clip = drag.clipData ?: return false
            val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
            if (uris.isEmpty()) return false
            val kinds = uris.associateWith { CanvasDrop.of(contentResolver.getType(it), ImageCodec.fileName(contentResolver, it)) }
            kinds.filterValues { it == CanvasDrop.Font }.keys.forEach(::importFont)
            val files = uris.filter { kinds[it] == CanvasDrop.Image || kinds[it] == CanvasDrop.Brush }
            val images = files.count { kinds[it] == CanvasDrop.Image }
            importFiles(files, { uri, step ->
                if (kinds[uri] == CanvasDrop.Image) insertImage(uri, step, limited = images > 1) else importBrushFile(uri, step)
            })
            val handled = kinds.values.any { it != CanvasDrop.None }
            if (!handled) showNotice(getString(R.string.drop_unsupported))
            return handled
        }
    }

    private fun showReference(open: Boolean) {
        referenceOpen = open
        if (open) {
            cameraAllowed = checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (referenceImage == null) loadReferenceImage()
            requestReferencePreview()
        }
    }

    /** Referenzbild der Leinwand laden (falls eins gespeichert ist). */
    private fun loadReferenceImage() {
        val file = referenceFile ?: return
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                if (file.isFile) runCatching { android.graphics.BitmapFactory.decodeFile(file.path) }.getOrNull() else null
            }
            if (bitmap != null) referenceImage = bitmap.asImageBitmap()
        }
    }

    /** Referenzbild wählen: verkleinert (lange Kante 2048) als PNG bei der Leinwand ablegen. */
    private fun importReferenceImage(uri: Uri) {
        val file = referenceFile ?: return
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try {
                    ImageCodec.decode(contentResolver, uri, REFERENCE_IMAGE_SIDE).also { b ->
                        file.parentFile?.mkdirs()
                        file.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    }
                } catch (e: IOException) {
                    null
                } catch (e: SecurityException) {
                    null
                }
            }
            if (bitmap == null) {
                Toast.makeText(this@MainActivity, R.string.reference_image_error, Toast.LENGTH_SHORT).show()
            } else {
                referenceImage = bitmap.asImageBitmap()
                referenceView = ReferenceView()
            }
        }
    }

    // Zeitraffer (Spec 08 §7)
    private var timelapse: TimelapseRecorder? = null
    private var timelapseState by mutableStateOf<TimelapseState?>(null)
    private var timelapseVideo by mutableStateOf<File?>(null)

    private fun refreshTimelapseState() {
        val rec = timelapse ?: return
        timelapseState = TimelapseState(rec.frames, rec.meta.enabled, rec.meta.quality)
    }

    /** Wiedergabe: laufendes Stück abschließen, alles zusammenfügen, im Vollbild abspielen. */
    private fun playTimelapse() {
        val rec = timelapse ?: return
        actionsOpen = false
        work.start(getString(R.string.timelapse_exporting)) { step ->
            rec.flush()
            val out = File(cacheDir, TIMELAPSE_PLAY_FILE)
            val ok = withContext(Dispatchers.IO) { orNull { TimelapseExporter.merge(rec.store, rec.meta, out, step) } } == true
            if (ok) timelapseVideo = out else Toast.makeText(this@MainActivity, R.string.timelapse_empty, Toast.LENGTH_SHORT).show()
        }
    }

    /** Export: volle Länge (zusammengefügt) oder 30 Sekunden (gleichmäßig gekürzt, neu kodiert), dann teilen oder in die Galerie. */
    private fun exportTimelapse(short: Boolean, target: ExportTarget) {
        val rec = timelapse ?: return
        actionsOpen = false
        work.start(getString(R.string.timelapse_exporting)) { step ->
            rec.flush()
            val name = canvasName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Atelier" }
            val out = File(ImageShare.emptyFolder(this@MainActivity), getString(R.string.timelapse_file_name, name))
            val make = if (target == ExportTarget.Gallery) step.part(0, 2) else step
            val ok = withContext(Dispatchers.IO) {
                orNull {
                    if (short) TimelapseExporter.short(rec.store, rec.meta, out, make) else TimelapseExporter.merge(rec.store, rec.meta, out, make)
                }
            } == true
            when {
                !ok -> Toast.makeText(this@MainActivity, R.string.timelapse_empty, Toast.LENGTH_SHORT).show()
                target == ExportTarget.Gallery -> try {
                    val saved = MediaSaver.inBackground(contentResolver) {
                        listOf(MediaSaver.saveFile(contentResolver, out, TIMELAPSE_MIME, step.part(1, 2)))
                    } != null
                    Toast.makeText(
                        this@MainActivity, if (saved) R.string.actions_saved_gallery else R.string.actions_export_error, Toast.LENGTH_SHORT,
                    ).show()
                } finally {
                    out.delete()
                }
                else -> startActivity(ImageShare.chooser(this@MainActivity, out, TIMELAPSE_MIME, getString(R.string.timelapse_share_title)))
            }
        }
    }

    // Textebenen (Spec 08 §4): Pixel entstehen aus dem Inhalt; gerendert wird im Hintergrund, je Ebene das Neueste.
    private val fontLibrary by lazy { FontLibrary(File(filesDir, FONT_DIR)) }
    private var fonts by mutableStateOf<List<FontLibrary.Font>>(emptyList())
    private var textEditing by mutableStateOf<LayerId?>(null)
    private var textEditor by mutableStateOf<TextEditorState?>(null)
    private val renderedText = HashMap<LayerId, Pair<TextContent, Int>>()
    private val textJobs = HashMap<LayerId, kotlinx.coroutines.Job>()

    /** Leinwand, zu der [renderedText] gehört; Ebenen verschiedener Leinwände haben dieselben Nummern. */
    private var renderedTextOf: DocumentId? = null

    /** Gespeicherte Bilder von Texten, deren Schrift fehlt, sobald jemand sie ändert; für Abbrechen und Rückgängig. */
    private val savedText = HashMap<LayerId, Pair<TextContent, ByteArray>>()
    private val pickFont = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::importFont) }

    /**
     * Pixel aller Textebenen nachziehen, deren Inhalt (oder die DPI) sich seit dem letzten Zeichnen geändert hat. Fehlt eine
     * Schrift, bleibt das gespeicherte Bild, bis jemand den Text ändert (Spec 13 §7.4).
     */
    private fun syncTextLayers(doc: Document) {
        if (renderedTextOf != doc.id) {
            renderedTextOf = doc.id
            renderedText.clear()
            savedText.clear()
        }
        val present = doc.layers.filter { it.isText }.associate { it.id to it.text!! }
        renderedText.keys.retainAll(present.keys)
        savedText.keys.retainAll(present.keys)
        for ((id, content) in present) {
            val key = content to canvasDpi
            val before = renderedText.put(id, key)
            if (before == key) continue
            textJobs[id]?.cancel()
            val saved = savedText[id]
            if (saved != null && saved.first == content) {
                engine.placeImage(id, saved.second)
                continue
            }
            if (saved == null && missingFonts(before?.first ?: content).isNotEmpty()) {
                if (before == null || before.first == content) continue
                engine.readLayer(id)?.let { savedText[id] = before.first to it.rgba }
            }
            val dpi = canvasDpi
            textJobs[id] = lifecycleScope.launch {
                val pixels = withContext(Dispatchers.Default) { TextRenderer.render(content, fontLibrary::typeface, dpi, doc.width, doc.height) }
                if (!engine.isClosed && controller.document.layer(id)?.text == content) engine.placeImage(id, pixels)
            }
        }
    }

    private fun missingFonts(content: TextContent): Set<String> =
        content.styles.mapTo(LinkedHashSet()) { it.font }.filterNotTo(LinkedHashSet(), fontLibrary::has)

    /** Aktionen › Hinzufügen › Text hinzufügen: Rahmen mit „Text" in der aktuellen Farbe, gleich im Editor. */
    private fun addText() {
        val doc = document ?: return
        finishAdjust(apply = true)
        finishTransform()
        val content = TextContent(text = getString(R.string.text_placeholder), color = colors.primary.argb)
        val box = TextRenderer.box(content, fontLibrary::typeface, canvasDpi)
        val placed = content.copy(x = (doc.width - box.width()) / 2f, y = (doc.height - box.height()) / 2f)
        controller.addText(placed, getString(R.string.text_placeholder))
        startTextEdit(controller.document.activeLayerId)
    }

    private fun startTextEdit(id: LayerId) {
        if (controller.document.layer(id)?.isText != true) return
        actionsOpen = false
        layersOpen = false
        libraryOpen = false
        colorOpen = false
        if (fonts.isEmpty()) fonts = fontLibrary.fonts()
        controller.beginTextEdit()
        textEditor = controller.document.layer(id)?.text?.let(::TextEditorState)
        textEditing = id
    }

    private fun endTextEdit(apply: Boolean) {
        if (textEditing == null) return
        textEditing = null
        textEditor = null
        controller.endTextEdit(apply)
    }

    private fun updateText(content: TextContent) {
        val id = textEditing ?: return
        controller.previewText(id, content, getString(R.string.text_placeholder))
    }

    /** Änderung aus dem Bedienfeld am neuesten Inhalt. */
    private fun editText(edit: TextEdit) {
        controller.document.layer(textEditing ?: return)?.text?.let { updateText(edit(it)) }
    }

    private fun importFont(uri: Uri) {
        lifecycleScope.launch {
            val font = withContext(Dispatchers.IO) {
                try {
                    val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "font"
                    val bytes = contentResolver.openInputStream(uri)?.use { readBounded(it, MAX_FONT_FILE) } ?: return@withContext null
                    fontLibrary.import(bytes, name)
                } catch (e: IOException) {
                    null
                } catch (e: SecurityException) {
                    null
                }
            }
            if (font == null) {
                Toast.makeText(this@MainActivity, R.string.text_font_error, Toast.LENGTH_SHORT).show()
                return@launch
            }
            fonts = fontLibrary.fonts()
            // Kam eine fehlende Schrift dazu, entstehen ihre Texte jetzt aus dem Inhalt.
            renderedText.entries.removeAll { (_, shown) -> shown.first.styles.any { it.font == font.id } }
            savedText.entries.removeAll { (_, saved) -> missingFonts(saved.first).isEmpty() }
            val id = textEditing
            val content = id?.let { controller.document.layer(it)?.text }
            if (content != null) textEditor?.restyle(content) { it.copy(font = font.id) }?.let(::editText)
            document?.let(::syncTextLayers)
            Toast.makeText(this@MainActivity, getString(R.string.text_font_imported, font.label), Toast.LENGTH_SHORT).show()
        }
    }
    private var guideEditing by mutableStateOf(false)

    /** Papier der Leinwand (Spec 13 §3.2). */
    private var paperOpen by mutableStateOf(false)

    /** Ansichtshilfen nur für den Bildschirm (Spec 13 §2.2); gelten, bis die Leinwand geschlossen wird. */
    private var viewAidsOpen by mutableStateOf(false)
    private var viewAids by mutableStateOf(ViewAidsState())

    private fun updateViewAids(next: ViewAidsState) {
        val mirror = next.mirrored != viewAids.mirrored
        viewAids = next
        if (mirror) {
            val v = viewport
            if (v != null) showView(v.flipped(surfaceWidth / 2f)) else fitCanvas()
            viewportHudToken++
        }
        applyViewAids()
    }

    private fun applyViewAids() {
        if (engine.isClosed) return
        engine.setViewAids(if (viewAids.values) prefs.valueContrast else 0f, prefs.smoothZoom)
        val trace = if (viewAids.trace) prefs.traceStrength else 0f
        if (trace != engine.traceStrength) {
            engine.traceStrength = trace
            engine.setDocument(controller.document)
        }
    }

    private fun toggleValueView() {
        updateViewAids(viewAids.copy(values = !viewAids.values))
        showToggle(R.string.view_values, viewAids.values)
    }

    private fun toggleTrace() {
        if (!viewAids.trace && !controller.document.canTrace) return showNotice(getString(R.string.view_trace_unavailable))
        updateViewAids(viewAids.copy(trace = !viewAids.trace))
        showToggle(R.string.view_trace, viewAids.trace)
    }

    private fun toggleMirrorView() {
        updateViewAids(viewAids.copy(mirrored = !viewAids.mirrored))
        showToggle(R.string.view_mirror, viewAids.mirrored)
    }

    /** „Aufrecht": Drehung um die Bildschirmmitte zurücknehmen. */
    private fun uprightView() {
        viewport?.let { showView(it.upright(surfaceWidth / 2f, surfaceHeight / 2f)) }
        viewportHudToken++
    }

    /** Panel „Füllen" (Spec 13 §4.1). */
    private var fillOptionsOpen by mutableStateOf(false)

    /** Zählt übernommene Füllungen; rechnet eine danach noch länger, erscheint „Abbrechen". */
    private var fillToken by mutableIntStateOf(0)
    private var fillBusy by mutableStateOf(false)
    private val pickPaperPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::paperFromPhoto)
    }

    /** Foto → nahtlose Kachel in der Bildablage, dann als Papier wählen. */
    private fun paperFromPhoto(uri: Uri) {
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) {
                try {
                    val bitmap = ImageCodec.decode(contentResolver, uri, PAPER_PHOTO_SIDE)
                    if (minOf(bitmap.width, bitmap.height) < PaperPhoto.MIN_SIDE) null
                    else brushImageStore.save(PaperPhoto.tile(bitmap.luminance(), bitmap.width, bitmap.height), shape = false)
                } catch (e: IOException) {
                    null
                } catch (e: SecurityException) {
                    null
                }
            }
            if (name == null) {
                Toast.makeText(this@MainActivity, R.string.paper_photo_error, Toast.LENGTH_SHORT).show()
                return@launch
            }
            customImageNames = (customImageNames + name).distinct().sorted()
            controller.setPaper(controller.document.paper?.copy(texture = name) ?: Paper(name))
        }
    }
    private var guideBeforeEdit: DrawingGuide? = null
    private var lastAssisted = false

    private fun updateGuide(next: DrawingGuide) {
        if (next == guide) return
        guide = next
        persistence.markChanged()
    }

    /** Zeichenhilfe bearbeiten: Ansicht auf das ganze Bild, Hilfe an, Editor unten. */
    private fun startGuideEdit() {
        finishAdjust(apply = true)
        finishTransform()
        actionsOpen = false
        layersOpen = false
        libraryOpen = false
        colorOpen = false
        guideBeforeEdit = guide
        updateGuide(guide.copy(enabled = true))
        guideEditing = true
        fitCanvas()
    }

    private fun endGuideEdit(apply: Boolean) {
        if (!apply) guideBeforeEdit?.let(::updateGuide)
        guideBeforeEdit = null
        guideEditing = false
    }
    private var colorOpen by mutableStateOf(false)

    /** Pipette (Spec 05 §2): Modify getippt (nächste Berührung) bzw. gehalten (jede Berührung). */
    private var eyedropperArmed by mutableStateOf(false)
    private var modifyHeld = false
    private lateinit var eyedropper: Eyedropper

    /** Gruppen und Filterebenen haben keine eigenen Pixel: ist eine aktiv, nimmt die Pipette immer das fertige Bild. */
    private fun eyedropperHasLayer() = controller.document.activeLayer.hasPixels

    /** ColorDrop (Spec 05 §3): Ziehen vom Farbknopf, danach „Füllung fortsetzen". */
    private lateinit var colorDrop: ColorDrop
    private var boxOrigin = Offset.Zero
    private var continueOffer by mutableStateOf(false)

    /** SwatchDrop (R03 §1.6): Palettenfeld auf die Leinwand ziehen; eigener Schwellwert. */
    private lateinit var swatchDrop: ColorDrop
    private var swatchArgb by mutableIntStateOf(0)
    /** Das Farbpanel ist während eines SwatchDrops aus ihm nur unsichtbar (sonst endet der Zug mit ihm). */
    private var colorPanelHidden by mutableStateOf(false)
    /** „Füllung fortsetzen": Farbe und Schwellwert der letzten Füllung (ColorDrop oder SwatchDrop). */
    private var continueArgb = 0
    private var continueThreshold = ColorDrop.DEFAULT_THRESHOLD

    /** Farb-Begleiter (R03 §1.1): Lage des schwebenden Farbpanels in der Leinwand-Box; null = keiner. */
    private var companionAt by mutableStateOf<Offset?>(null)

    /** Umfärben (R03 §1.9) über das QuickMenu. */
    private lateinit var recolor: Recolor

    // QuickShape (Spec 08 §2): Angebot „Form bearbeiten" nach dem Einrasten; gilt, bis sich die Historie ändert.
    private var shapeOffer by mutableStateOf<QuickShapeInfo?>(null)
    private var shapeOfferVersion = 0
    private var shapeEditing by mutableStateOf(false)

    /**
     * QuickShape auf den letzten Strich (Spec 08 §2): umwandeln; ist die Form schon angeboten, ihre perfekte Fassung.
     * In anderen Werkzeug-Modi gehört die Ebene gerade diesen.
     */
    private fun shapeLastStroke() {
        val offer = shapeOffer
        when {
            engine.isClosed -> Unit
            selecting || adjustSettings != null || transformTool != null || cropTool != null -> notPossible()
            offer == null -> engine.shapeLastStroke()
            offer.canPerfect -> engine.perfectShape(offer.record)
        }
    }

    private fun dismissShape() {
        shapeOffer = null
        shapeEditing = false
    }
    private var continueOfferToken by mutableIntStateOf(0)
    private var continueFill by mutableStateOf(false)
    private var barHeightPx = 0f
    private var sidebarOffset by mutableFloatStateOf(0f)

    /** Ansicht der Leinwand aus den Gesten; null = eingepasst (der Kern rechnet selbst). */
    private var viewport by mutableStateOf<CanvasViewport?>(null)
    private var viewportHudToken by mutableIntStateOf(0)
    private var viewportHudVisible by mutableStateOf(false)
    private var fullscreen by mutableStateOf(false)
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var holdJob: Job? = null

    /** Fingergesten (Spec 02 §2–3): Ansicht ändern, Rückgängig/Wiederholen, Vollbild. */
    private val gestures = object : GestureListener {
        override fun onTransform(focusX: Float, focusY: Float, panX: Float, panY: Float, scale: Float, rotation: Float) {
            if (is3DShown) {
                // Malt der Finger, drehen zwei Finger das Modell; sonst verschieben sie. Zusammenziehen zoomt.
                val h = surfaceHeight.toFloat()
                if (controller.document.scene3D?.fingerPainting == true) {
                    moveCamera3D { Orbit3D.transform(Orbit3D.orbit(it, panX, panY, h), 0f, 0f, scale, h) }
                } else {
                    moveCamera3D { Orbit3D.transform(it, panX, panY, scale, h) }
                }
                return
            }
            val base = viewport ?: fittedViewport() ?: return
            showView(base.transformed(focusX, focusY, panX, panY, scale, if (prefs.lockRotation) 0f else rotation))
        }

        override fun onTransformEnd(fit: Boolean) {
            if (is3DShown) {
                if (fit) moveCamera3D(Orbit3D::fit)
                commitCamera3D()
                return
            }
            if (fit && prefs.flickToFit) {
                fitCanvas()
            } else if (!prefs.lockRotation) {
                viewport?.let { showView(it.snapped(surfaceWidth / 2f, surfaceHeight / 2f)) }
            }
            viewportHudToken++
        }

        override fun onTap(fingers: Int) {
            val s = gestureSettings
            when (fingers) {
                2 -> if (s.fingerUndo) undo()
                3 -> if (s.fingerUndo) redo()
                4 -> if (s.isBound(GestureFunction.Fullscreen, GestureTrigger.FourFingerTap)) fullscreen = !fullscreen
            }
        }

        override fun onSwipeDown(fingers: Int) {
            if (fingers >= 3 && gestureSettings.isBound(GestureFunction.CopyPaste, GestureTrigger.ThreeFingerSwipe)) openCopyMenu()
        }

        override fun onScrub(fingers: Int) {
            if (fingers >= 3 && gestureSettings.isBound(GestureFunction.ClearLayer, GestureTrigger.ThreeFingerScrub)) clearActiveLayer()
        }

        override fun onHoldStart(fingers: Int) {
            if (!gestureSettings.fingerUndo) return
            val action: () -> Unit = when (fingers) {
                2 -> ::undo
                3 -> ::redo
                else -> return
            }
            action()
            holdJob?.cancel()
            holdJob = lifecycleScope.launch { repeatAccelerating(prefs.rapidUndoDelayMs.toLong(), action) }
        }

        override fun onHoldEnd() {
            holdJob?.cancel()
            holdJob = null
        }

        override fun onHoverSize(scale: Float) = hoverAdjusted(tools.withSizeScaled(scale))

        override fun onHoverOpacity(upPx: Float) =
            hoverAdjusted(tools.withOpacity(tools.current.opacity + upPx / (HOVER_OPACITY_RANGE.value * resources.displayMetrics.density)))

        private fun hoverAdjusted(next: ToolState) {
            tools = next
            brushCursorAt = hoverAt  // der Umriss bleibt unter dem Stift, nicht unter den Fingern
            showNotice(
                getString(R.string.hover_values, (next.current.size * 100).roundToInt(), (next.current.opacity * 100).roundToInt()),
            )
        }

        /** Drei Finger und dann ein Abbruch: vermutlich der Screenshot-Griff des Systems (Spec 13 §2.1). */
        override fun onSystemCancel(fingers: Int) {
            if (fingers < 3 || prefs.screenshotHintShown) return
            screenshotHintOpen = true
            updatePrefs(prefs.copy(screenshotHintShown = true))
        }
    }

    private fun fittedViewport(): CanvasViewport? {
        val doc = document ?: return null
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return null
        if (!prefs.fitWithinInterface || fullscreen) return CanvasViewport.fit(surfaceWidth, surfaceHeight, doc.width, doc.height, mirrored = viewAids.mirrored)
        // Erweiterte Einstellungen: zwischen oberer Leiste und Seitenleiste einpassen.
        val side = SIDEBAR_INSET.value * uiDensity
        return CanvasViewport.fit(
            surfaceWidth, surfaceHeight, doc.width, doc.height,
            left = safeEdges.left + if (prefs.rightHandedInterface) 0f else side,
            top = barHeightPx,
            right = safeEdges.right + if (prefs.rightHandedInterface) side else 0f,
            bottom = safeEdges.bottom,
            mirrored = viewAids.mirrored,
        )
    }

    /** Eingepasst, aber nicht so, wie der Kern es von selbst tut: er bekommt die errechnete Ansicht. */
    private val ownFit: Boolean get() = (prefs.fitWithinInterface && !fullscreen) || viewAids.mirrored

    /** Leinwand einpassen: ohne Ränder übernimmt das der Kern, mit Rändern oder gespiegelt bekommt er die errechnete Ansicht. */
    private fun fitCanvas() {
        viewport = null
        if (engine.isClosed) return
        val own = if (ownFit) fittedViewport() else null
        if (own != null) engine.setView(own.scale, own.rotation, own.originX, own.originY, own.mirrored) else engine.fitView()
    }

    // Erweiterte Einstellungen: Ansicht pro Leinwand merken (Zoom, Drehung, Lage).
    private val savedViews by lazy { getSharedPreferences(VIEWS_FILE, MODE_PRIVATE) }
    private var viewRestored = false
    private var prefsLoaded = false

    private fun storeView() {
        if (!::controller.isInitialized || openFailed) return
        val key = controller.document.id.value
        val v = viewport?.let { if (it.mirrored) it.flipped(surfaceWidth / 2f) else it }  // Spiegeln wird nicht gemerkt
        savedViews.edit().apply {
            if (prefs.rememberCanvasView && v != null) putString(key, "${v.scale},${v.rotation},${v.originX},${v.originY}") else remove(key)
        }.apply()
    }

    /** Einmal nach dem Öffnen, sobald Einstellungen und Oberflächengröße bekannt sind. */
    private fun restoreView() {
        if (viewRestored || !prefsLoaded || surfaceWidth <= 0 || engine.isClosed) return
        viewRestored = true
        if (!prefs.rememberCanvasView) return
        val parts = savedViews.getString(controller.document.id.value, null)?.split(',')?.mapNotNull { it.toFloatOrNull() } ?: return
        if (parts.size != 4 || parts[0] <= 0f || parts.any { !it.isFinite() }) return
        showView(CanvasViewport(parts[0].coerceIn(CanvasViewport.MIN_ZOOM, CanvasViewport.MAX_ZOOM), parts[1], parts[2], parts[3]))
    }

    private fun showView(next: CanvasViewport) {
        viewport = next
        viewportHudVisible = true
        if (!engine.isClosed) engine.setView(next.scale, next.rotation, next.originX, next.originY, next.mirrored)
    }

    private fun updateColors(next: ColorState) {
        if (prefs.colorDescription && next.primary.argb != colors.primary.argb) {
            // Erst wenn die Farbe einen Moment steht (Scheibe ziehen erzeugt viele Änderungen).
            colorNameJob?.cancel()
            colorNameJob = lifecycleScope.launch {
                delay(COLOR_NAME_DELAY_MS)
                showNotice(ColorNaming.describe(colors.primary.argb, ::getString) { a, b -> getString(R.string.color_name_format, a, b) })
            }
        }
        if (next != colors && ::persistence.isInitialized) persistence.markChanged()
        colors = next
        tools = tools.copy(colorArgb = next.primary.argb)
        if (::recolor.isInitialized) recolor.colorChanged()
    }

    /** Neue Bibliothek übernehmen: Seitenleiste angleichen und verzögert speichern. */
    private fun updateLibrary(next: BrushLibrary) {
        if (next === library) return
        library = next
        tools = tools.syncedWith(next)
        libraryDirty = true
        librarySave?.cancel()
        librarySave = lifecycleScope.launch {
            delay(LIBRARY_SAVE_DELAY_MS)
            val saved = withContext(Dispatchers.IO) { writeLibrary(next) }
            if (saved && next === library) libraryDirty = false
        }
    }

    /** false, wenn das Schreiben scheiterte; dann folgt der nächste Versuch mit der nächsten Änderung oder beim Verlassen. */
    private fun writeLibrary(snapshot: BrushLibrary): Boolean = try {
        libraryStore.save(snapshot)
        true
    } catch (e: IOException) {
        false
    }

    /** Farbknopf gezogen: Punkte kommen in Root-Koordinaten, die Leinwand liegt bei [boxOrigin]. */
    private fun onColorDrag(event: ColorDrag) {
        val now = android.os.SystemClock.uptimeMillis()
        when (event) {
            is ColorDrag.Start -> {
                endContinueFill()
                colorOpen = false
                colorDrop.start(event.position.x - boxOrigin.x, event.position.y - boxOrigin.y, now)
            }
            is ColorDrag.Move -> colorDrop.move(event.position.x - boxOrigin.x, event.position.y - boxOrigin.y, now)
            ColorDrag.End -> if (colorDrop.end(onCanvas = colorDrop.y > barHeightPx)) {
                offerContinue(colors.primary.argb, colorDrop.threshold)
                updatePrefs(prefs.copy(colorDropThreshold = colorDrop.threshold))
            }
            ColorDrag.Cancel -> colorDrop.cancel()
        }
    }

    /** Palettenfeld gezogen (SwatchDrop): wie ColorDrop, mit der Farbe des Felds und eigenem Schwellwert. */
    private fun onSwatchDrag(argb: Int, event: ColorDrag) {
        val now = android.os.SystemClock.uptimeMillis()
        when (event) {
            is ColorDrag.Start -> {
                endContinueFill()
                swatchArgb = argb
                if (colorOpen) colorPanelHidden = true
                swatchDrop.start(event.position.x - boxOrigin.x, event.position.y - boxOrigin.y, now)
            }
            is ColorDrag.Move -> swatchDrop.move(event.position.x - boxOrigin.x, event.position.y - boxOrigin.y, now)
            ColorDrag.End -> {
                if (swatchDrop.end(onCanvas = swatchDrop.y > barHeightPx)) {
                    offerContinue(swatchArgb, swatchDrop.threshold)
                    updatePrefs(prefs.copy(swatchDropThreshold = swatchDrop.threshold))
                }
                endSwatchDrag()
            }
            ColorDrag.Cancel -> {
                swatchDrop.cancel()
                endSwatchDrag()
            }
        }
    }

    private fun endSwatchDrag() {
        if (colorPanelHidden) {
            colorPanelHidden = false
            colorOpen = false
        }
    }

    private fun offerContinue(argb: Int, threshold: Float) {
        continueArgb = argb
        continueThreshold = threshold
        continueOffer = true
        continueOfferToken++
    }

    private fun commitFill() {
        controller.commitFill()
        fillToken++
    }

    private fun openFillOptions() {
        closePanels()
        endContinueFill()
        fillOptionsOpen = true
    }

    /** Umfärben beginnen: Fadenkreuz in der Mitte der Leinwand-Box. */
    private fun startRecolor() {
        endContinueFill()
        if (!controller.canPaint()) {
            notPossible()
            return
        }
        recolor.begin(surfaceWidth / 2f, surfaceHeight / 2f, prefs.recolorFlood)
        controller.beginModeGroup()
        layersOpen = false
        libraryOpen = false
        colorOpen = false
        actionsOpen = false
    }

    private fun finishRecolor() {
        if (!::recolor.isInitialized || !recolor.active) return
        recolor.finish()
        controller.endModeGroup()
        if (prefs.recolorFlood != recolor.flood) updatePrefs(prefs.copy(recolorFlood = recolor.flood))
    }

    private fun endContinueFill() {
        continueFill = false
        continueOffer = false
        finishRecolor()
    }

    /** Werkzeug antippen: wählt es; ist es schon aktiv, öffnet oder schließt es die Pinselbibliothek. */
    private fun onToolTap(tool: Tool) {
        endContinueFill()
        if (adjustSettings != null) {
            finishAdjust(apply = true)  // anderes Werkzeug = Anwenden (Spec 07 §1)
            if (tool == tools.tool) return
        }
        if (transformTool != null) {
            finishTransform()
            if (tool == tools.tool) return
        }
        if (selecting) {
            selecting = false  // zurück zum Malen; die Auswahl bleibt und begrenzt die Striche
            selectionTool.reset()
            if (tool == tools.tool) return
        }
        if (tool == tools.tool) {
            libraryOpen = !libraryOpen
            if (libraryOpen) {
                layersOpen = false
                actionsOpen = false
            }
        } else {
            tools = tools.select(tool)
        }
    }

    /** Halten auf Wischen oder Radieren: übernimmt den Malpinsel und wählt das Werkzeug. */
    private fun onToolHold(tool: Tool) {
        library?.let { updateLibrary(it.adoptPaintBrush(tool)) }
        tools = tools.select(tool)
    }

    /** Holt fertige Striche ab: je einer ein Rückgängig-Schritt. */
    private fun drainStrokes() = engine.drainStrokeEvents { record, layer ->
        controller.onStrokeCommitted(record, layer)
        // Verlauf: Farben, mit denen gemalt wurde (Spec 05 §1).
        if (tools.tool == Tool.Paint) updateColors(colors.used(colors.primary.argb))
    }

    private fun undo() {
        endTextEdit(apply = true)
        finishAdjust(apply = true)
        finishTransform()
        // Spur für die Undo-Messung (Spec 10 §2, :benchmark).
        android.os.Trace.beginSection(TRACE_UNDO)
        try {
            controller.undo()?.let { showBanner(it, undone = true) } ?: tone(ok = false)
        } finally {
            android.os.Trace.endSection()
        }
        if (::recolor.isInitialized) recolor.previewDropped()
    }

    private fun redo() {
        endTextEdit(apply = true)
        finishAdjust(apply = true)
        finishTransform()
        controller.redo()?.let { showBanner(it, undone = false) } ?: tone(ok = false)
        if (::recolor.isInitialized) recolor.previewDropped()
    }

    private val thumbnails = mutableStateMapOf<LayerId, ImageBitmap>()
    private val thumbnailVersions = mutableMapOf<LayerId, Long>()

    /** Holt neuere Vorschaubilder aus dem Native-Kern (der sie nach Änderungen auf dem Render-Thread rechnet). */
    private fun refreshThumbnails() {
        val doc = document ?: return
        if (engine.isClosed) return
        val ids = doc.pixelLayerIds.toSet()
        thumbnails.keys.retainAll(ids)
        thumbnailVersions.keys.retainAll(ids)
        for (id in ids) {
            val info = engine.thumbnail(id, thumbnailVersions[id] ?: 0L) ?: continue
            val bitmap = createBitmap(info.width, info.height)  // ARGB_8888
            engine.thumbnailBuffer.position(0).limit(info.width * info.height * 4)
            bitmap.copyPixelsFromBuffer(engine.thumbnailBuffer)  // RGBA8 premultiplied, wie Bitmap intern
            thumbnails[id] = bitmap.asImageBitmap()
            thumbnailVersions[id] = info.version
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Die Galerie übergibt die Leinwand; ohne Angabe (direkter Start, Tests) die zuletzt bearbeitete oder eine neue.
        canvasStore = CanvasStore(File(filesDir, CANVAS_DIR), BuildConfigInfo.versionName(this))
        val requested = intent.getStringExtra(EXTRA_CANVAS_ID)?.let { runCatching { DocumentId(it) }.getOrNull() }
        val loaded = if (requested != null) {
            try {
                canvasStore.open(requested)
            } catch (e: IOException) {
                Toast.makeText(this, R.string.gallery_error, Toast.LENGTH_SHORT).show()
                openFailed = true
                finish()
                null
            }
        } else {
            canvasStore.list().firstNotNullOfOrNull { info ->
                try {
                    canvasStore.open(info.id)
                } catch (e: IOException) {
                    null  // unlesbar oder aus einer neueren Version: unangetastet liegen lassen
                }
            }
        }
        val initial = loaded?.document ?: Document.create(DocumentId.random(), 2048, 2048, getString(R.string.layer_default_name, 1))
        engine = EngineFacade(initial.width, initial.height, initial.deepColor)
        EngineMemory.get(this).applyTo(engine)
        previewPace = PreviewPace(this) { if (!engine.isClosed) engine.setPreviewRate(it) }
        applyColorProof(initial)
        controller = CanvasController(
            initial,
            engine,
            layerName = { getString(R.string.layer_default_name, it) },
            groupName = { getString(R.string.layers_group_default) },
            onChange = {
                document = it
                persistence.markChanged()
                if (projectCanvas.active) requestReferencePreview()  // auch Sichtbarkeit, Deckkraft … ohne Schritt
            },
            onHistoryChange = {
                historyVersion++
                requestReferencePreview()
                // Zeitraffer: jede Änderung ein Bild (Anforderung ohne Warten, Rest im Hintergrund).
                timelapse?.onChange()
                persistence.markChanged()
            },
            onStep = ActivityLog::step,
            settle = {
                if (!engine.isClosed) {
                    engine.finishStrokes()
                    drainStrokes()
                }
            },
        )
        document = controller.document
        canvasName = loaded?.name.orEmpty()
        persistence = CanvasPersistence(
            canvasStore,
            exportTiles = { full ->
                engine.exportForSave(full, THUMBNAIL_SIDE)?.let { SaveData(it.tiles, it.thumbnail?.let(::encodeThumbnail)) }
            },
            io = Dispatchers.IO,
            created = loaded?.created ?: System.currentTimeMillis(),
            // Nach Zuschneiden, GPU-Ausfall oder Drehen läuft dieselbe Sitzung weiter: der frühere Stand bleibt.
            keepOpened = loaded != null && savedInstanceState == null && !intent.getBooleanExtra(EXTRA_CONTINUED, false),
        )
        ActivityLog.add(
            "Leinwand: ${initial.width} × ${initial.height}, ${initial.layers.size} Ebenen, ${if (initial.deepColor) 16 else 8} Bit",
        )
        canvasDpi = loaded?.dpi ?: CanvasTemplates.SCREEN_DPI
        timelapse = TimelapseRecorder(
            TimelapseStore(File(canvasStore.directory(initial.id), TIMELAPSE_DIR)),
            engine,
            initial.width,
            initial.height,
            onFramesChanged = { runOnUiThread(::refreshTimelapseState) },
        )
        refreshTimelapseState()
        savedSelections.clear()
        savedSelections += canvasStore.loadSelections(initial.id, initial.width * initial.height)
        if (loaded != null) {
            try {
                canvasStore.loadTiles(initial.id, engine::importTiles)
            } catch (e: IOException) {
                // Halb geladen: nichts davon speichern.
                Toast.makeText(this, R.string.gallery_error, Toast.LENGTH_SHORT).show()
                openFailed = true
                canvasReplaced = true
                finish()
            }
            if (savedInstanceState == null && intent.hasExtra(EXTRA_LOST_AT) && !openFailed) {
                val time = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(loaded.modified))
                showNotice(getString(R.string.gpu_recovered, time))
            }
            // 3D-Leinwand (Spec 08 §8): Netz dazu; fehlt es, bleibt die Leinwand flach.
            if (loaded.document.scene3D != null) {
                mesh3D = canvasStore.loadModel(loaded.document.id)?.takeIf { engine.setModel(it) }
            }
            loaded.colors?.let { colors = it.toColorState() }
            loaded.guide?.let { guide = it }
            lastAssisted = initial.layer(initial.activeLayerId)?.assisted == true
        } else {
            // Neue Leinwand: gleich anlegen, damit sie nach einem Neustart wieder da ist (nicht, wenn das Öffnen scheiterte).
            if (!openFailed) persistence.markChanged()
        }
        // Pinselbilder: die eingebauten einmal errechnen, eigene erst, wenn ein Pinsel sie braucht (Spec 13 §1.5).
        brushImageStore = BrushImageStore(File(filesDir, BRUSH_IMAGE_DIR))
        brushImages = BrushImages(lifecycleScope, brushImageStore)
        lifecycleScope.launch {
            val images = brushImages.builtIn()
            for ((id, image) in images) {
                if (!engine.isClosed) engine.defineBrushImage(id, image)
            }
            brushImageMap = images
        }
        lifecycleScope.launch { customImageNames = withContext(Dispatchers.IO) { brushImageStore.names() } }
        previews = BrushPreviews(lifecycleScope, brushImages::load)
        eyedropper = Eyedropper { x, y, layerOnly ->
            val p = if (engine.isClosed) null else flatPoint(x, y)
            if (p == null) 0L else engine.requestColorSample(p.x, p.y, layerOnly && eyedropperHasLayer(), EYEDROPPER_SAMPLE_SIZE)
        }
        tools = tools.copy(colorArgb = colors.primary.argb)
        colorDrop = ColorDrop(object : ColorDrop.Actions {
            override fun preview(x: Float, y: Float, threshold: Float) =
                !engine.isClosed && flatPoint(x, y)?.let { controller.previewFill(it.x, it.y, colors.primary.argb, threshold, options = prefs.fillOptions) } == true
            override fun commit() {
                commitFill()
                updateColors(colors.used(colors.primary.argb))
            }
            override fun cancel() = controller.cancelFill()
        })
        swatchDrop = ColorDrop(object : ColorDrop.Actions {
            override fun preview(x: Float, y: Float, threshold: Float) =
                !engine.isClosed && flatPoint(x, y)?.let { controller.previewFill(it.x, it.y, swatchArgb, threshold, options = prefs.fillOptions) } == true
            override fun commit() {
                commitFill()
                updateColors(colors.used(swatchArgb))
            }
            override fun cancel() = controller.cancelFill()
        })
        recolor = Recolor(object : Recolor.Actions {
            override fun preview(x: Float, y: Float, flood: Float) =
                !engine.isClosed && flatPoint(x, y)?.let { controller.previewFill(it.x, it.y, colors.primary.argb, flood, recolor = true) } == true
            override fun commit() {
                commitFill()
                updateColors(colors.used(colors.primary.argb))
            }
            override fun cancel() = controller.cancelFill()
        })
        interfaceStore = InterfaceStore(File(filesDir, SETTINGS_FILE))
        lifecycleScope.launch {
            prefs = withContext(Dispatchers.IO) { interfaceStore.load() }
            colorDrop.restore(prefs.colorDropThreshold)
            swatchDrop.restore(prefs.swatchDropThreshold)
            prefsLoaded = true
            applyPrefs()
        }
        gestureStore = GestureStore(File(filesDir, GESTURE_FILE))
        lifecycleScope.launch {
            gestureSettings = withContext(Dispatchers.IO) { gestureStore.load() }
            eyedropper.activeLayerOnly = gestureSettings.eyedropperLayerOnly
            applyGestureSettings()
        }
        paletteStore = PaletteStore(File(filesDir, PALETTE_FILE), getString(R.string.palette_starter))
        lifecycleScope.launch { palettes = withContext(Dispatchers.IO) { paletteStore.load() } }
        libraryStore = BrushLibraryStore(File(filesDir, LIBRARY_FILE))
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { libraryStore.load().withStarterNames(this@MainActivity) }
            library = loaded
            tools = tools.syncedWith(loaded)
        }
        val engineVersion = EngineFacade.engineVersion()
        // Diagnose-Overlay nur in debugfähigen Builds (Spec 10 §2, M0-QA-01).
        val showLatency = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        setContent {
            AtelierTheme(lightInterface = prefs.lightInterface, interfaceScale = prefs.interfaceScale) {
                // Bereich, den Kameraausschnitt und Systemleisten verdecken (Spec 13 §8.1): Bedienelemente halten immer
                // Abstand, die Leinwand nur mit „Rand frei halten".
                val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                val around = prefs.workspaceColor?.let { Color(it) } ?: MaterialTheme.colorScheme.background
                val behindBars = if (prefs.keepEdgesFree) around else Color(prefs.workspaceColor ?: DEFAULT_WORKSPACE)
                LaunchedEffect(behindBars) {
                    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = behindBars.luminance() > 0.5f
                        isAppearanceLightNavigationBars = isAppearanceLightStatusBars
                    }
                }
                // Vor allen anderen angemeldet: innere Ansichten kommen bei der Zurück-Geste zuerst dran.
                BackHandler(onBack = ::goBack)
                Scaffold(containerColor = around, contentColor = MaterialTheme.colorScheme.onBackground, contentWindowInsets = WindowInsets(0)) { padding ->
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .then(if (prefs.keepEdgesFree) Modifier.windowInsetsPadding(safe) else Modifier)
                            .onGloballyPositioned { boxOrigin = it.positionInRoot() }
                            .dragAndDropTarget(
                                shouldStartDragAndDrop = { event -> event.mimeTypes().any(CanvasDrop::accepts) },
                                target = canvasDropTarget,
                            ),
                    ) {
                        val edges = if (prefs.keepEdgesFree) {
                            androidx.compose.ui.geometry.Rect.Zero
                        } else {
                            val density = LocalDensity.current
                            val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
                            androidx.compose.ui.geometry.Rect(
                                safe.getLeft(density, direction).toFloat(), safe.getTop(density).toFloat(),
                                safe.getRight(density, direction).toFloat(), safe.getBottom(density).toFloat(),
                            )
                        }
                        androidx.compose.runtime.SideEffect { safeEdges = edges }
                        barHeightPx = edges.top + with(LocalDensity.current) { BAR_HEIGHT.toPx() }
                        val canvasDescription = stringResource(R.string.canvas_description)
                        // Leinwand-Oberfläche des Native-Kerns: zeichnet und nimmt Stift-/Touch-Eingabe an.
                        AndroidView(
                            modifier = Modifier.fillMaxSize().semantics { contentDescription = canvasDescription },
                            factory = { context ->
                                SurfaceView(context).apply {
                                    // Auf der View selbst: Bedienungshilfen sehen die Oberfläche, nicht die Compose-Hülle.
                                    contentDescription = canvasDescription
                                    holder.addCallback(EngineSurfaceCallback(engine))
                                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                        val changed = surfaceWidth != v.width || surfaceHeight != v.height
                                        surfaceWidth = v.width
                                        surfaceHeight = v.height
                                        if (changed) v.post {
                                            if (viewport == null && ownFit) fitCanvas()
                                            restoreView()
                                        }
                                    }
                                    val input = EngineInputListener(engine, gestures)
                                    inputListener = input
                                    applyGestureSettings()
                                    applyPrefs()
                                    setOnTouchListener(CanvasTouchListener(input))
                                    input.onInterrupted = { canceled ->
                                        ActivityLog.add(if (canceled) "Berührung vom System abgebrochen" else "Abheben fehlte, Strich beendet")
                                    }
                                    setOnHoverListener { v, event ->
                                        withStylusOffset(event) {
                                            if (isStylus(event.getToolType(0))) {
                                                stylusButtons.update(MotionEventSampler.buttonFlags(event.buttonState), event.eventTime)
                                            }
                                            trackCursor(event)
                                            input.onHover(v, event)
                                        }
                                    }
                                }
                            },
                        )
                        LaunchedEffect(Unit) {
                            while (true) {
                                refreshThumbnails()
                                delay(THUMBNAIL_POLL_MS)
                            }
                        }
                        // Übernommene Striche werden zu Rückgängig-Schritten; zeitnah abholen, damit ein Rückgängig
                        // direkt nach dem Absetzen den richtigen Schritt trifft.
                        LaunchedEffect(Unit) {
                            var tick = 0
                            while (true) {
                                if (!canvasReplaced && !isFinishing) {
                                    val loss = engine.sessionLoss
                                    if (loss != SessionLoss.None) recoverFromLoss(loss)
                                }
                                if (!engine.isClosed) {
                                    // Vor den Strichen abholen: der Strich zur Form ist dann sicher schon dabei.
                                    val shape = engine.takeShape(
                                        onUnrecognized = {
                                            tone(ok = false)
                                            showNotice(getString(R.string.quickshape_none))
                                        },
                                    )
                                    drainStrokes()
                                    if (shape != null) {
                                        if (shape.record != shapeOffer?.record) shapeEditing = false
                                        shapeOffer = shape
                                        shapeOfferVersion = historyVersion
                                        // Umwandeln und Bearbeiten ändern Pixel ohne Rückgängig-Schritt: trotzdem speichern.
                                        persistence.markChanged()
                                        requestReferencePreview()
                                    }
                                    engine.takeColorSample()?.let(eyedropper::onSample)
                                    if (referenceOpen || projectCanvas.active) {
                                        engine.takePreview()?.let { p ->
                                            val b = android.graphics.Bitmap.createBitmap(p.width, p.height, android.graphics.Bitmap.Config.ARGB_8888)
                                            b.copyPixelsFromBuffer(p.pixels)
                                            if (referenceOpen) referencePreview = b.asImageBitmap()
                                            if (projectCanvas.active) projectCanvas.show(b)
                                        }
                                    }
                                    colorDrop.poll(android.os.SystemClock.uptimeMillis(), colorDrop.y > barHeightPx)
                                    swatchDrop.poll(android.os.SystemClock.uptimeMillis(), swatchDrop.y > barHeightPx)
                                    if (++tick % BUDGET_CHECK_TICKS == 0) {
                                        controller.enforceBudget(engine.historyBytes(), HISTORY_BUDGET_BYTES)
                                    }
                                }
                                delay(STROKE_POLL_MS)
                            }
                        }
                        LaunchedEffect(viewportHudToken) {
                            if (viewportHudToken == 0) return@LaunchedEffect
                            delay(VIEWPORT_HUD_MS)
                            viewportHudVisible = false
                        }
                        LaunchedEffect(Unit) {
                            while (true) {
                                delay(AUTOSAVE_MS)
                                if (persistence.dirty) saveCanvas()
                                logFrames()
                            }
                        }
                        LaunchedEffect(fillToken) {
                            fillBusy = false
                            if (fillToken == 0) return@LaunchedEffect
                            delay(FILL_BUSY_AFTER_MS)
                            withContext(Dispatchers.Main.immediate) {
                                while (engine.fillCommitting()) {
                                    fillBusy = true
                                    delay(100)
                                }
                                fillBusy = false
                            }
                        }
                        LaunchedEffect(continueOfferToken) {
                            if (continueOffer) {
                                delay(CONTINUE_OFFER_MS)
                                continueOffer = false
                            }
                        }
                        LaunchedEffect(bannerToken) {
                            if (bannerStep != null || bannerMessage != null) {
                                // Ganze Sätze brauchen länger als ein Wort.
                                delay(if ((bannerMessage?.length ?: 0) > LONG_NOTICE) LONG_BANNER_MS else BANNER_MS)
                                bannerStep = null
                                bannerMessage = null
                            }
                        }
                        // Werkzeug, Pinsel, Größe, Deckkraft und Farbe gelten ab dem nächsten Strich. Beim Wischen ist die
                        // Deckkraft die Wischstärke, beim Radieren der Anteil, der entfernt wird. Die Slider-Werte
                        // merkt sich die Bibliothek beim Pinsel.
                        // Auf einer Maske wird in Graustufen gemalt (Spec 04 §4).
                        val maskPainting = document?.maskSelected == true
                        // Dynamisches Pinselskalieren (Spec 02 §4): die Größe folgt dem Zoom, in Schritten von 2 %.
                        val viewScale = (viewport ?: fittedViewport())?.scale ?: 1f
                        val scaleKey = if (prefs.dynamicBrushScaling) (viewScale * 50f).roundToInt() else 0
                        LaunchedEffect(tools, library, colors.secondary, maskPainting, prefs, scaleKey) {
                            val lib = library ?: return@LaunchedEffect
                            updateLibrary(lib.rememberAll(tools))
                            if (!engine.isClosed) {
                                val brush = lib.selectedBrush(tools.tool.brushTool)
                                if (brush.name != loggedBrush) {
                                    loggedBrush = brush.name
                                    ActivityLog.add("Pinsel: ${brush.name}")
                                }
                                // Die Slider bilden nur den Bereich des Pinsels ab (Spec 03 §3.11).
                                val diameter = strokeDiameter(
                                    ToolState.brushDiameter(brush.limits.size(tools.current.size)),
                                    (viewport ?: fittedViewport())?.scale ?: 1f,
                                    prefs.dynamicBrushScaling,
                                )
                                brushCanvasDiameter = diameter
                                defineImages(engine, brush, engineImages, brushImages::load)
                                if (engine.isClosed) return@LaunchedEffect
                                engine.setBrush(
                                    diameter,
                                    brush.limits.opacity(tools.current.opacity),
                                    if (maskPainting) CanvasController.maskGray(tools.colorArgb) else tools.colorArgb,
                                    style = brush.engineStyle().withGlobalSmoothing(prefs).withLasso(prefs),
                                    tool = tools.tool.brushTool,
                                    secondaryArgb = colors.secondary.argb,
                                    dual = brush.engineDual(),
                                )
                            }
                        }

                        // Linien der Zeichenhilfe liegen über der Leinwand, aber unter Leisten und Panels.
                        val overlayDoc = document
                        if (overlayDoc != null && (guide.enabled || guideEditing)) {
                            canvasMapping()?.let { m -> GuideOverlay(guide, overlayDoc.width, overlayDoc.height, m, guideEditing) }
                        }
                        val uv = faceUv
                        if (overlayDoc != null && uv != null && faceOptions.guides && referenceOpen && referenceWindow.mode == ReferenceMode.Face) {
                            canvasMapping()?.let { m ->
                                app.atelier.reference.FaceGuideOverlay(uv, overlayDoc.width, overlayDoc.height, m::toScreen)
                            }
                        }
                        if (prefs.brushCursor) {
                            BrushCursorOverlay(at = { brushCursorAt }, diameterPx = brushCanvasDiameter * viewScale)
                        }
                        historyVersion  // liest den Zähler: Pfeile nach jeder Änderung neu bewerten
                        if (!fullscreen) {
                            // Niedrige Fenster und große Oberfläche: kürzere Regler, und die Leiste bleibt unter der oberen.
                            val free = maxHeight - with(LocalDensity.current) { (edges.top + edges.bottom).toDp() }
                            val sliderLength = SidebarLayout.sliderLength(free - BAR_HEIGHT)
                            val sidebarHeight = SidebarLayout.height(sliderLength)
                            val belowBar = sidebarHeight > free - BAR_HEIGHT * 2
                            val sidebarRange = (((if (belowBar) free - BAR_HEIGHT else free) - sidebarHeight) / 2).coerceAtLeast(0.dp)
                            val sidebarLimit = with(LocalDensity.current) { sidebarRange.toPx() }
                            CanvasSidebar(
                                tools = tools,
                                onSize = { tools = tools.withSize(it) },
                                onOpacity = { tools = tools.withOpacity(it) },
                                onToggleSizeMark = { tools = tools.toggleSizeMark(it) },
                                onToggleOpacityMark = { tools = tools.toggleOpacityMark(it) },
                                canUndo = controller.canUndo,
                                canRedo = controller.canRedo,
                                onUndo = ::undo,
                                onRedo = ::redo,
                                offsetY = sidebarOffset,
                                onMove = { sidebarOffset = (sidebarOffset + it).coerceIn(-sidebarLimit, sidebarLimit) },
                                eyedropperArmed = eyedropperArmed,
                                onModifyTap = ::modifyTap,
                                onModifyHold = { modifyHeld = it },
                                modifier = Modifier.align(if (prefs.rightHandedInterface) Alignment.CenterEnd else Alignment.CenterStart)
                                    .windowInsetsPadding(safe)
                                    .padding(top = if (belowBar) BAR_HEIGHT else 0.dp)
                                    .retreating(barRetreat, RetreatBar.Side, { boxOrigin }, { sidebarOffset }),
                                onRight = prefs.rightHandedInterface,
                                repeatDelayMs = prefs.rapidUndoDelayMs.toLong(),
                                sliderLength = sliderLength,
                            )
                            CanvasTopBar(
                                tools = tools,
                                layersOpen = layersOpen,
                                onSelectTool = ::onToolTap,
                                adjustActive = adjustSettings != null || adjustMenuOpen,
                                onAdjust = {
                                    if (adjustSettings != null) finishAdjust(apply = true) else adjustMenuOpen = !adjustMenuOpen
                                },
                                adjustMenu = {
                                    AdjustMenu(
                                        expanded = adjustMenuOpen,
                                        onDismiss = { adjustMenuOpen = false },
                                        onSelect = ::startAdjust,
                                    )
                                },
                                transformActive = transformTool != null,
                                onTransform = { if (transformTool != null) finishTransform() else startTransform() },
                                selectionActive = selecting,
                                onSelection = ::toggleSelecting,
                                onToggleLayers = {
                                    endContinueFill()
                                    layersOpen = !layersOpen
                                    if (layersOpen) {
                                        libraryOpen = false
                                        colorOpen = false
                                        actionsOpen = false
                                    }
                                },
                                colorOpen = colorOpen,
                                onColorDrag = ::onColorDrag,
                                onGallery = ::closeToGallery,
                                actionsOpen = actionsOpen,
                                onActions = {
                                    endContinueFill()
                                    actionsOpen = !actionsOpen
                                    if (actionsOpen) {
                                        layersOpen = false
                                        libraryOpen = false
                                        colorOpen = false
                                    }
                                },
                                onColorTap = {
                                    // Beim Umfärben bleibt es aktiv: die Ersatzfarbe ist jederzeit änderbar (R03 §1.9).
                                    continueFill = false
                                    continueOffer = false
                                    colorOpen = !colorOpen
                                    if (colorOpen) {
                                        layersOpen = false
                                        libraryOpen = false
                                        actionsOpen = false
                                    }
                                },
                                onColorHold = { updateColors(colors.swapPrevious()) },
                                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe)
                                    .retreating(barRetreat, RetreatBar.Top, { boxOrigin }),
                                libraryOpen = libraryOpen,
                                onHoldTool = ::onToolHold,
                            )
                            val doc0 = document
                            val activeTransform = transformTool
                            val mapping = canvasMapping()
                            val activeAdjust = adjustSettings
                            if (activeAdjust != null) {
                                if (mapping != null) {
                                    val docSize = controller.document
                                    val focus = when {
                                        activeAdjust.kind == AdjustmentKind.PerspectiveBlur -> activeAdjust.focusOr(docSize.width, docSize.height)
                                        activeAdjust.kind == AdjustmentKind.ChromaticAberration && !activeAdjust.chromaDisplace ->
                                            activeAdjust.focusOr(docSize.width, docSize.height)
                                        else -> null
                                    }
                                    val source = if (activeAdjust.kind == AdjustmentKind.Clone) {
                                        activeAdjust.cloneSource ?: Offset(docSize.width / 2f, docSize.height / 2f)
                                    } else {
                                        null
                                    }
                                    AdjustOverlay(activeAdjust, focus?.let(mapping::toScreen), source?.let(mapping::toScreen))
                                }
                                AdjustPanel(
                                    settings = activeAdjust,
                                    onChange = ::updateAdjust,
                                    onReset = ::resetAdjust,
                                    onPreview = { original ->
                                        filterEditing?.let { controller.peekWithoutFilter(it, original) } ?: controller.previewAdjust(original)
                                    },
                                    modeChoice = filterEditing == null,
                                    onCancel = { finishAdjust(apply = false) },
                                    onApply = { finishAdjust(apply = true) },
                                    currentColor = tools.colorArgb,
                                    modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 16.dp),
                                )
                            }
                            val activeCrop = cropTool
                            if (activeCrop != null && mapping != null) {
                                CropOverlay(activeCrop, mapping)
                                CropPanel(
                                    tool = activeCrop,
                                    maxLayersFor = ::layerLimit,
                                    busy = cropBusy,
                                    onCancel = ::cancelCrop,
                                    onApply = ::applyCrop,
                                    modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 16.dp),
                                )
                            }
                            if (activeTransform != null && mapping != null && doc0 != null) {
                                TransformOverlay(activeTransform, mapping, doc0.width, doc0.height)
                                TransformBar(
                                    tool = activeTransform,
                                    interpolation = transformInterpolation,
                                    onInterpolation = { transformInterpolation = it },
                                    onFit = { activeTransform.apply { it.fittedTo(doc0.width, doc0.height) } },
                                    onReset = { activeTransform.apply { TransformModel.initial(it.source) } },
                                    modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 16.dp),
                                )
                            }
                            if (selecting) {
                                SelectionPreview(selectionTool)
                                SelectionBar(
                                    tool = selectionTool,
                                    actions = selectionBarActions,
                                    savedCount = savedSelections.size,
                                    colorFill = selectionColorFill,
                                    onColorFill = { selectionColorFill = it },
                                    hasSelection = document?.selectionActive == true,
                                    modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 16.dp),
                                )
                            }
                            if (actionsOpen) {
                                ActionsPanel(
                                    actions = canvasActions,
                                    busy = work.busy,
                                    guideEnabled = guide.enabled,
                                    timelapse = timelapseState,
                                    referenceOpen = referenceOpen,
                                    prefs = prefs,
                                    pageAssist = document?.pageAssist == true,
                                    animationAssist = document?.animationAssist == true,
                                    model3D = document?.scene3D?.takeIf { mesh3D != null }?.let {
                                        app.atelier.canvas.Model3DActionsState(view3D, it.fingerPainting)
                                    },
                                    color = document?.let { doc ->
                                        app.atelier.canvas.CanvasColorState(
                                            profile = doc.colorProfile,
                                            deepColor = engine.deepColor,
                                            deepUnavailable = doc.deepColor && !engine.deepColor,
                                            softProof = softProof,
                                        )
                                    } ?: app.atelier.canvas.CanvasColorState(),
                                    paperVisible = document?.let { it.background.visible && (it.paper?.visibility ?: 0f) > 0f } == true,
                                    modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 8.dp, start = 72.dp),
                                )
                            }
                            if (colorOpen) {
                                ColorPanel(
                                    colors = colors,
                                    onChange = ::updateColors,
                                    palettes = palettes,
                                    onPalettesChange = ::updatePalettes,
                                    paletteActions = paletteActions,
                                    onSwatchDrag = ::onSwatchDrag,
                                    onDetach = { rootTopLeft ->
                                        colorOpen = false
                                        companionAt = rootTopLeft - boxOrigin
                                    },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd).windowInsetsPadding(safe)
                                        .padding(top = BAR_HEIGHT + 8.dp, end = 12.dp)
                                        .alpha(if (colorPanelHidden) 0f else 1f),
                                )
                            }
                            val lib = library
                            if (libraryOpen && lib != null) {
                                val previewArgb = MaterialTheme.colorScheme.onSurface.toArgb()
                                BrushLibraryPanel(
                                    library = lib,
                                    tool = tools.tool.brushTool,
                                    preview = { previews.get(it, previewArgb) },
                                    onSelect = { id -> updateLibrary(lib.select(tools.tool.brushTool, id)) },
                                    onChange = ::updateLibrary,
                                    modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 8.dp, end = 12.dp),
                                    onOpenStudio = { id ->
                                        libraryOpen = false
                                        studioBrushId = id
                                    },
                                    onShareBrush = ::shareBrush,
                                    onShareSet = ::shareBrushSet,
                                    onImport = { pickBrushFile.launch(arrayOf("*/*")) },
                                    onNewBrush = { setId ->
                                        val name = getString(R.string.brushes_new_brush_name)
                                        lib.addBrush(setId, name, System.currentTimeMillis())?.let { (next, id) ->
                                            updateLibrary(next.select(tools.tool.brushTool, id))
                                            libraryOpen = false
                                            studioBrushId = id
                                        }
                                    },
                                )
                            }
                            val doc = document
                            if (layersOpen && doc != null) {
                                LayerPanel(
                                    document = doc,
                                    thumbnails = thumbnails,
                                    actions = layerActions,
                                    fillColor = colors.primary.argb,
                                    modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 8.dp, end = 12.dp),
                                )
                            }
                        } else {
                            FullscreenExitButton(
                                onClick = { fullscreen = false },
                                modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(safe).padding(12.dp),
                            )
                        }
                        if (colorDrop.dragging) {
                            val density = LocalDensity.current
                            val half = with(density) { (DROP_SIZE / 2).toPx() }
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset((colorDrop.x - half).roundToInt(), (colorDrop.y - half).roundToInt()) }
                                    .size(DROP_SIZE)
                                    .clip(CircleShape)
                                    .background(Color(colors.primary.argb))
                                    .border(2.dp, Color.White, CircleShape)
                                    .testTag("colordrop-dot"),
                            )
                        }
                        if (colorDrop.adjusting) {
                            ThresholdBar(
                                colorDrop.threshold,
                                Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 12.dp),
                            )
                        }
                        val companion = companionAt
                        if (companion != null && !fullscreen) {
                            ColorPanel(
                                colors = colors,
                                onChange = ::updateColors,
                                palettes = palettes,
                                onPalettesChange = ::updatePalettes,
                                paletteActions = paletteActions,
                                onSwatchDrag = ::onSwatchDrag,
                                floating = true,
                                onMoveBy = { d ->
                                    val at = (companionAt ?: Offset.Zero) + d
                                    companionAt = Offset(at.x.coerceAtLeast(edges.left), at.y.coerceAtLeast(edges.top))
                                },
                                onClose = { companionAt = null },
                                modifier = Modifier.offset { IntOffset(maxOf(companion.x, edges.left).roundToInt(), maxOf(companion.y, edges.top).roundToInt()) },
                            )
                        }
                        if (swatchDrop.dragging) {
                            val density = LocalDensity.current
                            val half = with(density) { (DROP_SIZE / 2).toPx() }
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset((swatchDrop.x - half).roundToInt(), (swatchDrop.y - half).roundToInt()) }
                                    .size(DROP_SIZE)
                                    .clip(CircleShape)
                                    .background(Color(swatchArgb))
                                    .border(2.dp, Color.White, CircleShape)
                                    .testTag("swatchdrop-dot"),
                            )
                        }
                        if (swatchDrop.adjusting) {
                            ThresholdBar(
                                swatchDrop.threshold,
                                Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 12.dp),
                            )
                        }
                        if (recolor.active) {
                            val density = LocalDensity.current
                            val half = with(density) { (RETICLE_SIZE / 2).toPx() }
                            RecolorReticle(
                                colors.primary.argb,
                                Modifier.offset { IntOffset((recolor.x - half).roundToInt(), (recolor.y - half).roundToInt()) },
                            )
                            RecolorBar(
                                flood = recolor.flood,
                                onFlood = recolor::changeFlood,
                                onDone = ::finishRecolor,
                                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 24.dp),
                            )
                        }
                        val guideDoc = document
                        val activeAssisted = guideDoc?.layer(guideDoc.activeLayerId)?.assisted == true
                        // Der Kern braucht Hilfe und Assistenz der aktiven Ebene für Striche (Ausrichten, Symmetrie).
                        LaunchedEffect(guide, activeAssisted, guideDoc?.width, guideDoc?.height) {
                            if (guideDoc != null && !engine.isClosed) {
                                engine.setGuide(guide, activeAssisted, guideDoc.width, guideDoc.height)
                            }
                        }
                        // Papier (Spec 13 §3.2), auch nach Rückgängig und Laden: erst das Bild, dann die Einstellungen.
                        val paper = guideDoc?.paper
                        LaunchedEffect(paper) {
                            if (paper != null && BrushTextures.isCustom(paper.texture) && paper.texture !in engineImages) {
                                val image = brushImages.load(paper.texture)
                                withContext(Dispatchers.Main.immediate) {
                                    if (image != null && !engine.isClosed) {
                                        engine.defineBrushImage(BrushImageIds.idOf(paper.texture), image)
                                        engineImages += paper.texture
                                    }
                                }
                            }
                            // Der Kern gehört zum Hauptthread, auch nach dem Nachladen.
                            withContext(Dispatchers.Main.immediate) {
                                if (!engine.isClosed) engine.showPaper(paper)
                            }
                        }
                        // Textebenen: Pixel aus dem Inhalt (auch nach Rückgängig, Wiederholen und Laden).
                        LaunchedEffect(guideDoc) { guideDoc?.let(::syncTextLayers) }
                        val editingId = textEditing
                        val editingText = editingId?.let { guideDoc?.layer(it)?.text }
                        if (editingId != null && editingText == null) LaunchedEffect(editingId) { endTextEdit(apply = true) }
                        val editor = textEditor
                        if (editingText != null && editor != null) {
                            canvasMapping()?.let { m ->
                                val box = remember(editingText, canvasDpi, fonts) { TextRenderer.box(editingText, fontLibrary::typeface, canvasDpi) }
                                val handle = TextRenderer.wrapHandle(box, editingText.vertical)
                                TextBoxOverlay(
                                    listOf(
                                        Offset(box.left, box.top), Offset(box.right, box.top), Offset(box.right, box.bottom), Offset(box.left, box.bottom),
                                    ).map(m::toScreen),
                                    m.toScreen(Offset(handle.x, handle.y)),
                                )
                            }
                            TextEditorPanel(
                                state = editor,
                                content = editingText,
                                fonts = fonts,
                                typefaceOf = fontLibrary::typeface,
                                onEdit = ::editText,
                                missing = remember(editingText, fonts) { missingFonts(editingText) },
                                onImportFont = { pickFont.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream")) },
                                color = colors.primary.argb,
                                onCancel = { endTextEdit(apply = false) },
                                onDone = { endTextEdit(apply = true) },
                                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 8.dp),
                            )
                        }
                        // Ebenenoption „Zeichenhilfe" eingeschaltet: die letzte Hilfe der Leinwand kommt wieder.
                        LaunchedEffect(activeAssisted) {
                            if (activeAssisted && !lastAssisted && !guide.enabled) updateGuide(guide.copy(enabled = true))
                            lastAssisted = activeAssisted
                        }
                        if (guideEditing && guideDoc != null) {
                            GuideEditorPanel(
                                guide = guide,
                                assisted = activeAssisted,
                                onChange = ::updateGuide,
                                onAssisted = { controller.setAssisted(guideDoc.activeLayerId, it) },
                                onCancel = { endGuideEdit(apply = false) },
                                onDone = { endGuideEdit(apply = true) },
                                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 16.dp),
                            )
                        }
                        // 3D-Malen (Spec 08 §8): Szene an den Kern; Werkzeuge mit Rahmen und Griffen arbeiten flach.
                        val scene3D = guideDoc?.scene3D
                        LaunchedEffect(scene3D, mesh3D, view3D, selectedPart, partHighlight, camera3D) {
                            pushScene3D()
                            applyGestureSettings()
                        }
                        val flatTool = adjustSettings != null || transformTool != null || cropTool != null || selecting ||
                            textEditing != null || guideEditing
                        LaunchedEffect(flatTool) {
                            if (flatTool && is3DShown) {
                                view3D = false
                                view3DBeforeTool = true
                                showNotice(getString(R.string.model3d_flat_for_tool))
                            } else if (!flatTool && view3DBeforeTool) {
                                view3D = true
                                view3DBeforeTool = false
                            }
                        }
                        if (lightStudioOpen && scene3D != null && mesh3D != null) {
                            LightStudioPanel(
                                scene = scene3D,
                                onChange = controller::setScene3D,
                                onDone = { lightStudioOpen = false },
                                modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 8.dp, end = 72.dp),
                            )
                        }
                        // Andere Werkzeug-Modi beenden das Angebot (sie ändern die Ebene unabhängig davon).
                        LaunchedEffect(adjustSettings != null, transformTool != null, cropTool != null, selecting) {
                            dismissShape()
                        }
                        // Rückgängig, Wiederholen oder jede andere Änderung beenden das Angebot.
                        LaunchedEffect(historyVersion) {
                            if (shapeOffer != null && historyVersion != shapeOfferVersion) dismissShape()
                        }
                        shapeOffer?.let { shape ->
                            if (shapeEditing) {
                                canvasMapping()?.let { m ->
                                    QuickShapeHandles(shape.handles.map { m.toScreen(Offset(it.x, it.y)) })
                                }
                            }
                            QuickShapeBanner(
                                shape = shape,
                                editing = shapeEditing,
                                onEdit = { shapeEditing = true },
                                onPerfect = { if (!engine.isClosed) engine.perfectShape(shape.record) },
                                onDone = ::dismissShape,
                                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 12.dp),
                            )
                        }
                        if (fillBusy) {
                            FillBusyBanner(
                                onCancel = {
                                    if (!engine.isClosed) controller.abortFill()
                                    fillBusy = false
                                },
                                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 12.dp),
                            )
                        }
                        if (continueOffer || continueFill) {
                            ContinueFillBanner(
                                active = continueFill,
                                onContinue = {
                                    continueFill = true
                                    continueOffer = false
                                },
                                onEnd = ::endContinueFill,
                                onOptions = ::openFillOptions,
                                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 24.dp),
                            )
                        }
                        if (eyedropper.active) {
                            val density = LocalDensity.current
                            val half = with(density) { (LOUPE_SIZE / 2).toPx() }
                            val lift = with(density) { LOUPE_LIFT.toPx() }
                            EyedropperLoupe(
                                sampled = eyedropper.sampled,
                                current = colors.primary.argb,
                                modifier = Modifier.offset {
                                    IntOffset((eyedropper.x - half).roundToInt(), (eyedropper.y - half - lift).roundToInt())
                                },
                            )
                            CanvasHud(
                                stringResource(
                                    if (eyedropper.activeLayerOnly && document?.activeLayer?.hasPixels == true) R.string.color_eyedropper_layer else R.string.color_eyedropper_canvas,
                                ),
                                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 16.dp),
                            )
                        }
                        val view = viewport
                        if (viewportHudVisible && view != null) {
                            ViewportHud(
                                view,
                                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 64.dp),
                            )
                        }
                        bannerStep?.let { (step, undone) ->
                            HistoryBanner(
                                text = historyBannerText(step.label, undone),
                                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 16.dp),
                            )
                        }
                        bannerMessage?.let {
                            HistoryBanner(text = it, modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 16.dp))
                        }
                        if (showLatency) {
                            LatencyOverlay(
                                engineVersion = engineVersion,
                                stats = { if (engine.isClosed) null else engine.latencyStats() },
                                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(safe).padding(12.dp),
                            )
                        }
                        if (referenceOpen) {
                            LaunchedEffect(referenceWindow.mode) { requestReferencePreview() }
                            Box(Modifier.fillMaxSize().windowInsetsPadding(safe)) {
                                ReferenceWindow(
                                    state = referenceWindow,
                                    onState = { referenceWindow = it },
                                    canvasPreview = referencePreview,
                                    image = referenceImage,
                                    imageView = referenceView,
                                    onImageView = { referenceView = it },
                                    onPickImage = {
                                        pickReferenceImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                    onPickColor = { argb -> updateColors(colors.pick(Hsb.of(argb, colors.primary.h))) },
                                    onClose = { referenceOpen = false },
                                    face = {
                                        LaunchedEffect(Unit) { loadFaceUv() }
                                        app.atelier.reference.FacePaint(
                                            hasPermission = cameraAllowed,
                                            onRequestPermission = { requestCamera.launch(android.Manifest.permission.CAMERA) },
                                            canvas = referencePreview,
                                            background = document?.background?.color ?: 0xFF202020.toInt(),
                                            options = faceOptions,
                                            onOptions = { faceOptions = it },
                                            fullscreen = referenceWindow.fullscreen,
                                            onFullscreen = { referenceWindow = referenceWindow.copy(fullscreen = it) },
                                            guidesKnown = faceUv != null,
                                            onUv = ::rememberFaceUv,
                                            onPhoto = ::shareFacePhoto,
                                        )
                                    },
                                )
                            }
                        }
                        if (layerOpacityOpen) {
                            document?.activeLayer?.let { active ->
                                LayerOpacityBar(
                                    layer = active,
                                    onOpacity = { controller.setOpacity(active.id, it) },
                                    onDone = { layerOpacityOpen = false },
                                    modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 12.dp),
                                )
                            }
                        }
                        if (copyMenuOpen) {
                            CopyPasteMenu(
                                canPaste = true,
                                onAction = ::copyPaste,
                                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 8.dp),
                            )
                        }
                        quickMenuAt?.let { at ->
                            val s = gestureSettings
                            QuickMenu(
                                set = s.quickMenu,
                                setNames = s.quickMenus.map { it.name },
                                center = at,
                                width = surfaceWidth.toFloat(),
                                height = surfaceHeight.toFloat(),
                                highlighted = quickMenuHighlight,
                                onAction = ::runQuickAction,
                                onAssign = { slot, action ->
                                    updateGestures(s.withQuickMenu(s.activeQuickMenu.coerceIn(0, s.quickMenus.lastIndex), s.quickMenu.withSlot(slot, action)))
                                },
                                onSwitchSet = { updateGestures(s.copy(activeQuickMenu = it)) },
                                onNewSet = { updateGestures(s.addQuickMenu(getString(R.string.quickmenu_set_name, s.quickMenus.size + 1))) },
                                onDismiss = ::closeQuickMenu,
                                activeSet = s.activeQuickMenu.coerceIn(0, s.quickMenus.lastIndex),
                                onRenameSet = { i, name -> updateGestures(s.renameQuickMenu(i, name)) },
                                onDeleteSet = { updateGestures(s.deleteQuickMenu(it)) },
                            )
                        }
                        layerPick?.let { state ->
                            LayerPickOverlay(state, controller.document) { id ->
                                layerPick = null
                                controller.select(id)
                            }
                        }
                        // Mitgenommene Ebenen (Spec 04 Ergänzungen): in einer anderen Leinwand als flaches Bild ablegen.
                        LayerCarry.current?.let { load ->
                            CarryBar(
                                load = load,
                                dropLabel = R.string.carry_drop_canvas,
                                onDrop = if (load.source != document?.id) ::dropCarried else null,
                                onDiscard = LayerCarry::clear,
                                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 24.dp),
                            )
                        }
                        if (gestureSettingsOpen) {
                            GestureSettingsPanel(
                                settings = gestureSettings,
                                onChange = ::updateGestures,
                                onClose = { gestureSettingsOpen = false },
                                onScreenshotHint = { screenshotHintOpen = true },
                                modifier = Modifier.align(Alignment.Center).windowInsetsPadding(safe),
                            )
                        }
                        if (advancedOpen) {
                            AdvancedSettingsPanel(
                                settings = prefs,
                                onChange = ::updatePrefs,
                                onClose = { advancedOpen = false },
                                modifier = Modifier.align(Alignment.Center).windowInsetsPadding(safe),
                            )
                        }
                        if (shortcutsOpen) {
                            ShortcutOverview(onClose = { shortcutsOpen = false }, modifier = Modifier.align(Alignment.Center).windowInsetsPadding(safe))
                        }
                        if (logOpen) {
                            var text by remember { mutableStateOf<String?>(null) }
                            LaunchedEffect(Unit) {
                                logFrames()
                                ActivityLog.flush()
                                text = withContext(Dispatchers.IO) { ActivityLog.read() }
                            }
                            LogPanel(
                                text = text,
                                onShare = { text?.let(::shareLog) },
                                onClear = {
                                    ActivityLog.clear()
                                    text = ""
                                },
                                onClose = { logOpen = false },
                                modifier = Modifier.align(Alignment.Center).windowInsetsPadding(safe),
                            )
                        }
                        if (screenshotHintOpen) {
                            AlertDialog(
                                onDismissRequest = { screenshotHintOpen = false },
                                title = { Text(stringResource(R.string.screenshot_hint_title)) },
                                text = { Text(stringResource(R.string.screenshot_hint_text)) },
                                confirmButton = {
                                    TextButton(
                                        onClick = {
                                            screenshotHintOpen = false
                                            runCatching { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
                                        },
                                        modifier = Modifier.testTag("screenshot-hint-settings"),
                                    ) { Text(stringResource(R.string.screenshot_hint_settings)) }
                                },
                                dismissButton = {
                                    TextButton(onClick = { screenshotHintOpen = false }, modifier = Modifier.testTag("screenshot-hint-close")) {
                                        Text(stringResource(R.string.screenshot_hint_close))
                                    }
                                },
                            )
                        }
                        if (leaveUnsaved) {
                            AlertDialog(
                                onDismissRequest = { leaveUnsaved = false },
                                title = { Text(stringResource(R.string.save_leave_title)) },
                                text = { Text(stringResource(R.string.save_leave_text)) },
                                confirmButton = {
                                    TextButton(onClick = { leaveUnsaved = false }, modifier = Modifier.testTag("save-stay")) {
                                        Text(stringResource(R.string.save_leave_stay))
                                    }
                                },
                                dismissButton = {
                                    TextButton(
                                        onClick = {
                                            leaveUnsaved = false
                                            canvasReplaced = true  // nicht noch einmal speichern
                                            finish()
                                        },
                                        modifier = Modifier.testTag("save-discard"),
                                    ) { Text(stringResource(R.string.save_leave_discard), color = MaterialTheme.colorScheme.error) }
                                },
                            )
                        }
                        // Leinwand neu einpassen, wenn sich die Ränder ändern (Vollbild, Seitenleiste, Einstellung).
                        LaunchedEffect(fullscreen, prefs.fitWithinInterface, prefs.rightHandedInterface, prefs.interfaceScale, edges) {
                            if (viewport == null) fitCanvas()
                        }
                        // Untere Leisten (Anpassen, Auswahl, Transformieren …) haben unten Vorrang.
                        val bottomBarOpen = adjustSettings != null || cropTool != null || transformTool != null || selecting ||
                            recolor.active || guideEditing || continueOffer || continueFill || LayerCarry.current != null
                        // Zeitleiste des Seitenassistenten (Spec 08 §11).
                        val pageDoc = document
                        val pageAssistShown = pageDoc != null && pageDoc.pageAssist && !fullscreen && !bottomBarOpen
                        // Zeitleiste des Animationsassistenten (Spec 08 §6), mit Einstellungen darüber.
                        val animationShown = pageDoc != null && pageDoc.animationAssist && !fullscreen && !bottomBarOpen
                        val pageBarShown = pageAssistShown || animationShown
                        if (!pageBarShown) LaunchedEffect(Unit) { barRetreat.remove(RetreatBar.Bottom) }
                        if (animationShown && pageDoc != null) {
                            AnimationAssistBar(
                                document = pageDoc,
                                thumbnails = ::pageThumbnail,
                                actions = animationActions,
                                canDelete = controller::canDelete,
                                playing = animationFrame,
                                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe)
                                    .padding(start = 80.dp, end = 80.dp, bottom = 12.dp)
                                    .retreating(barRetreat, RetreatBar.Bottom, { boxOrigin }),
                            )
                            if (animationSettingsOpen) {
                                AnimationSettingsPanel(
                                    settings = pageDoc.animation,
                                    onChange = controller::setAnimationSettings,
                                    modifier = Modifier.align(Alignment.BottomStart).windowInsetsPadding(safe)
                                        .padding(start = 80.dp, bottom = 12.dp + PAGE_BAR_HEIGHT),
                                )
                            }
                        }
                        if (animationExportOpen) {
                            AnimationExportDialog(
                                formats = androidx.compose.runtime.remember { VideoEncoders.available() },
                                initialFps = pageDoc?.animation?.fps ?: app.atelier.core.document.AnimationSettings.DEFAULT_FPS,
                                summary = ::animationSummary,
                                busy = work.busy,
                                onShare = { exportAnimation(it, ExportTarget.Share) },
                                onSave = { exportAnimation(it, ExportTarget.SaveAs) },
                                onGallery = { exportAnimation(it, ExportTarget.Gallery) },
                                onDismiss = { animationExportOpen = false },
                            )
                        }
                        if (pageAssistShown && pageDoc != null) {
                            PageAssistBar(
                                document = pageDoc,
                                thumbnails = ::pageThumbnail,
                                actions = pageActions,
                                canDelete = controller::canDelete,
                                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe)
                                    .padding(start = 80.dp, end = 80.dp, bottom = 12.dp)
                                    .retreating(barRetreat, RetreatBar.Bottom, { boxOrigin }),
                            )
                        }
                        // Bei offenen Panels und unteren Leisten ausgeblendet, damit der Begleiter keine Bedienelemente
                        // verdeckt.
                        val panelOpen = actionsOpen || layersOpen || libraryOpen || colorOpen ||
                            paperOpen || viewAidsOpen || fillOptionsOpen || pressureOpen || interfaceOpen || advancedOpen || shortcutsOpen || logOpen || bottomBarOpen
                        if (prefs.singleTouchCompanion && !panelOpen) {
                            val density = LocalDensity.current
                            val at = companionOffset
                                ?: prefs.companionX?.let { x -> prefs.companionY?.let { y -> Offset(x, y) } }
                                ?: with(density) { Offset(surfaceWidth / 2f - COMPANION_HALF_WIDTH.toPx(), surfaceHeight - edges.bottom - COMPANION_BOTTOM.toPx()) }
                            // Über der Zeitleiste des Seitenassistenten bleiben.
                            val shown = if (!pageBarShown) at else {
                                at.copy(y = minOf(at.y, surfaceHeight - edges.bottom - with(density) { (COMPANION_BOTTOM + PAGE_BAR_HEIGHT).toPx() }))
                            }
                            SingleTouchCompanion(
                                mode = singleTouchMode,
                                canUndo = controller.canUndo,
                                canRedo = controller.canRedo,
                                onUndo = ::undo,
                                onRedo = ::redo,
                                onMode = { singleTouchMode = it },
                                onFit = {
                                    fitCanvas()
                                    viewportHudToken++
                                },
                                onMoveBy = { d ->
                                    val p = (companionOffset?.let { if (pageBarShown) shown else it } ?: shown) + d
                                    companionOffset = Offset(
                                        p.x.coerceIn(edges.left, maxOf(edges.left, surfaceWidth - edges.right - with(density) { COMPANION_GRIP.toPx() })),
                                        p.y.coerceIn(edges.top, maxOf(edges.top, surfaceHeight - edges.bottom - with(density) { COMPANION_GRIP.toPx() })),
                                    )
                                },
                                onMoved = { companionOffset?.let { updatePrefs(prefs.copy(companionX = it.x, companionY = it.y)) } },
                                modifier = Modifier.offset { IntOffset(shown.x.roundToInt(), shown.y.roundToInt()) },
                            )
                        }
                        if (fillOptionsOpen) {
                            FillOptionsPanel(
                                settings = prefs,
                                hasReference = guideDoc?.layers?.any { it.reference } == true,
                                onChange = ::updatePrefs,
                                onClose = { fillOptionsOpen = false },
                                modifier = Modifier.align(Alignment.Center).windowInsetsPadding(safe),
                            )
                        }
                        if (viewAidsOpen && guideDoc != null) {
                            ViewAidsPanel(
                                state = viewAids,
                                settings = prefs,
                                canTrace = guideDoc.canTrace,
                                flat = !is3DShown,
                                onState = ::updateViewAids,
                                onSettings = ::updatePrefs,
                                onUpright = ::uprightView,
                                onClose = { viewAidsOpen = false },
                                modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 8.dp, start = 72.dp, bottom = 8.dp),
                            )
                        }
                        if (paperOpen && guideDoc != null) {
                            PaperPanel(
                                paper = guideDoc.paper,
                                background = guideDoc.background,
                                currentArgb = colors.primary.argb,
                                thumbnail = brushThumbnails::get,
                                onPaper = controller::setPaper,
                                onColor = controller::setBackgroundColor,
                                onPhoto = { pickPaperPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                onClose = { paperOpen = false },
                                modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(safe).padding(top = BAR_HEIGHT + 8.dp, start = 72.dp, bottom = 8.dp),
                                custom = customImageNames,
                            )
                        }
                        if (pressureOpen) {
                            PressurePanel(
                                settings = prefs,
                                onChange = ::updatePrefs,
                                onCalibrate = { calibrationOpen = true },
                                onClose = { pressureOpen = false },
                                stylus = stylusId,
                                modifier = Modifier.align(Alignment.Center).windowInsetsPadding(safe),
                            )
                        }
                        if (interfaceOpen) {
                            InterfacePanel(
                                settings = prefs,
                                onChange = ::updatePrefs,
                                currentArgb = colors.primary.argb,
                                onClose = { interfaceOpen = false },
                                modifier = Modifier.align(Alignment.Center).windowInsetsPadding(safe),
                            )
                        }
                        if (calibrationOpen) {
                            CalibrationDialog(
                                onFinish = { curve ->
                                    updatePrefs(prefs.copy(pressureCurve = curve.points(), calibrated = true))
                                    calibrationOpen = false
                                },
                                onSkip = {
                                    updatePrefs(prefs.copy(calibrated = true))
                                    calibrationOpen = false
                                },
                            )
                        }
                        // Zeitraffer-Wiedergabe im Vollbild (Spec 08 §7); Zurück schließt sie.
                        timelapseVideo?.let { video ->
                            BackHandler { timelapseVideo = null }
                            Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(safe)) {
                                TimelapsePlayer(video, onClose = { timelapseVideo = null })
                            }
                        }
                        // Pinselstudio als Vollbild über allem (Spec 03 §3); Zurück verwirft wie „Abbrechen".
                        val studioLib = library
                        val studioBrush = studioBrushId?.let { studioLib?.brush(it) }
                        if (studioLib != null && studioBrush != null) {
                            BackHandler { studioBrushId = null }
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(safe)) {
                                BrushStudio(
                                    initial = studioBrush,
                                    original = studioLib.original(studioBrush.id),
                                    colorArgb = tools.colorArgb,
                                    images = brushImageMap,
                                    secondaryArgb = colors.secondary.argb,
                                    customImages = customImageNames,
                                    thumbnail = brushThumbnails::get,
                                    loadImage = brushImages::load,
                                    onDone = { edited ->
                                        library?.let { updateLibrary(it.update(edited)) }
                                        studioBrushId = null
                                    },
                                    onCancel = { studioBrushId = null },
                                )
                            }
                        }
                        WorkCard(work, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe).padding(bottom = 24.dp))
                        if (importIssues.isNotEmpty()) ImportReportDialog(importIssues) { importIssues = emptyList() }
                    }
                }
            }
        }
    }

    // --- Pinseldateien (Spec 09 §4) ---

    /** Bild zu einem Namen: eingebaut oder eigen; null, wenn unbekannt. */
    private fun brushImage(name: String): BrushImage? =
        (if (BrushTextures.isCustom(name)) brushImageStore.load(name) else brushImageMap?.get(BrushImageIds.idOf(name))) ?: BrushTextures.generate(name)

    /** Vorschau des Pinsels als PNG (dunkler Strich auf transparentem Grund). */
    private suspend fun brushPreviewPng(brush: Brush, argb: Int): ByteArray? {
        val bitmap = previews.render(brush, argb)?.asAndroidBitmap() ?: return null
        return java.io.ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun shareBrush(id: String) {
        val brush = library?.brush(id) ?: return
        shareBrushFile("${BrushArchive.fileStem(brush.name)}.${BrushArchive.BRUSH_EXTENSION}") { _ ->
            val preview = brushPreviewPng(brush, PREVIEW_ARGB)
            withContext(Dispatchers.Default) { BrushArchive.writeBrush(brush, ::brushImage, preview) }
        }
    }

    private fun shareBrushSet(setId: String) {
        val lib = library ?: return
        val set = lib.set(setId) ?: return
        val brushes = set.brushIds.mapNotNull(lib::brush)
        if (brushes.isEmpty()) return
        shareBrushFile("${BrushArchive.fileStem(set.name)}.${BrushArchive.SET_EXTENSION}") { step ->
            val pngs = brushes.withIndex().associate { (i, brush) ->
                step.at(i.toFloat() / brushes.size)
                brush.id to brushPreviewPng(brush, PREVIEW_ARGB)
            }
            withContext(Dispatchers.Default) { BrushArchive.writeSet(set.name, brushes, ::brushImage) { pngs[it.id] } }
        }
    }

    private fun shareBrushFile(name: String, write: suspend (WorkStep) -> ByteArray) {
        work.start(getString(R.string.brushes_exporting)) { step ->
            val bytes = orNull { write(step.part(0, 2)) }
            if (bytes == null) Toast.makeText(this@MainActivity, R.string.brushes_export_failed, Toast.LENGTH_SHORT).show()
            else shareFiles(listOf(name to bytes), BRUSH_MIME, getString(R.string.brushes_share_title), step.part(1, 2))
        }
    }

    /** Pinseldateien importieren; die Bibliothek ändert sich je Datei, sobald sie ganz gelesen ist. */
    private fun importBrushFiles(uris: List<Uri>) {
        var count = 0
        importFiles(uris, { uri, step -> count += importBrushFile(uri, step) }) {
            if (count > 0) Toast.makeText(this, resources.getQuantityString(R.plurals.brushes_imported, count, count), Toast.LENGTH_SHORT).show()
        }
    }

    /** Eine Pinseldatei; liefert die Zahl der Pinsel. Scheitert sie oder wird abgebrochen, bleiben auch keine Bilder zurück. */
    private suspend fun importBrushFile(uri: Uri, step: WorkStep): Int {
        val before = withContext(Dispatchers.IO) { brushImageStore.names() }.toSet()
        var done = false
        try {
            val (setName, brushes) = withContext(Dispatchers.IO) {
                val bytes = readFile(contentResolver, uri, MAX_BRUSH_FILE_BYTES.toLong(), step)
                val contents = BrushArchive.read(bytes, ImageCodec.displayName(contentResolver, uri))
                val builtIn = { name: String -> if (BrushTextures.isBuiltIn(name)) brushImage(name) else null }
                contents.setName to contents.brushes.mapIndexed { i, entry ->
                    step.at(0.3f + 0.7f * i / contents.brushes.size)
                    BrushArchive.resolve(entry, builtIn, brushImageStore::save)
                }
            }
            val lib = library ?: throw ImportException(ImportProblem.Failed)
            lib.importBrushes(setName, brushes, importedName = getString(R.string.brushes_imported_set))?.let { (next, _) -> updateLibrary(next) }
            done = true
            val images = brushes.flatMap { it.imageNames }.filter(BrushTextures::isCustom)
            if (images.isNotEmpty()) customImageNames = (customImageNames + images).distinct().sorted()
            return brushes.size
        } finally {
            if (!done) withContext(NonCancellable + Dispatchers.IO) { (brushImageStore.names() - before).forEach(brushImageStore::delete) }
        }
    }

    /**
     * Ein Tipp auf die Leinwand schließt offene Panels (Spec 02 §8) und malt dabei nicht; die übrige Eingabe geht
     * an den Native-Kern.
     */
    private inner class CanvasTouchListener(private val input: EngineInputListener) : View.OnTouchListener {
        private var swallowGesture = false
        private var closingPanel = false
        private var picking = false
        private var filling = false
        private var recoloring = false
        private var holdView: View? = null
        private var downX = 0f
        private var downY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var downTime = 0L

        /** Finger ruhig gehalten: der begonnene Strich wird verworfen und die Pipette übernimmt (Spec 05 §2). */
        private val hold = Runnable {
            // Erst nach der Eingabe des nächsten Frames entscheiden: hängt der Main-Thread, könnten noch Bewegungen
            // in der Warteschlange liegen, die das Halten aufheben (sonst würde ein laufender Strich verworfen).
            holdView?.postOnAnimation(confirmHold)
        }

        private val confirmHold = Runnable {
            if (holdView == null) return@Runnable
            holdView = null
            input.takeOver()
            if (holdFunction == GestureFunction.QuickMenu) {
                openQuickMenu(lastX, lastY, glide = true)
                return@Runnable
            }
            if (holdFunction == GestureFunction.LayerSelect) {
                layerPicking = true
                layerPick = layerPickAt(lastX, lastY)
                return@Runnable
            }
            picking = true
            eyedropper.start(lastX, lastY)
        }

        // Striche sind keine Klicks (siehe EngineInputListener).
        /**
         * Anpassung (Spec 07 §1): im Modus Ebene ändert waagerechtes Wischen den Hauptwert (Bewegungsunschärfe: Richtung
         * und Länge aus dem Wischen), im Stift-Modus malt der Finger bzw. Stift die Wirkung auf.
         */
        private fun adjustTouch(event: MotionEvent): Boolean {
            val settings = adjustSettings ?: return true
            val p = Offset(event.getX(0), event.getY(0))
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                closingPanel = closeByTouch()
            }
            if (closingPanel || event.pointerCount > 1) return true
            if (adjustMarkerTouch(event, settings, p)) return true
            if (settings.kind == AdjustmentKind.Liquify) {
                // Verflüssigen: jeder Punkt geht an das Verschiebungsfeld, leere Punkte beenden den Strich.
                val mapping = canvasMapping() ?: return true
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        val c = mapping.toCanvas(p)
                        controller.paintAdjust(floatArrayOf(c.x, c.y), settings.liquifyRadius(longSide()), 1f)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> controller.paintAdjust(FloatArray(0), 0f, 1f)
                }
                return true
            }
            if (settings.mode == AdjustMode.Pen) {
                val mapping = canvasMapping() ?: return true
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        val c = mapping.toCanvas(p)
                        if (settings.kind == AdjustmentKind.Clone && settings.cloneOffset == null) {
                            // Erster Strich nach dem Setzen der Quelle: Versatz Quelle − Ziel festhalten.
                            val doc = controller.document
                            val source = settings.cloneSource ?: Offset(doc.width / 2f, doc.height / 2f)
                            updateAdjust(settings.copy(cloneOffset = source - c))
                        }
                        val last = adjustLastPoint ?: c
                        adjustLastPoint = c
                        controller.paintAdjust(floatArrayOf(last.x, last.y, c.x, c.y), tools.brushDiameter / 2f, tools.current.opacity)
                        adjustPainted = true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> adjustLastPoint = null
                }
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    adjustDragStart = p
                    adjustDragValue = settings.mainValue
                }
                MotionEvent.ACTION_MOVE -> {
                    val d = p - adjustDragStart
                    if (settings.kind == AdjustmentKind.MotionBlur) {
                        val mapping = canvasMapping()
                        if (d.getDistance() > 8f && mapping != null) {
                            // Richtung auf der Leinwand: die Ansicht kann gedreht oder gespiegelt sein.
                            val along = mapping.toCanvas(p) - mapping.toCanvas(adjustDragStart)
                            updateAdjust(settings.copy(angle = kotlin.math.atan2(along.y, along.x), amount = (d.getDistance() / (surfaceWidth * 0.5f)).coerceIn(0f, 1f)))
                        }
                    } else if (settings.kind != AdjustmentKind.Curves) {
                        val range = 1f - settings.mainMin
                        updateAdjust(settings.withMainValue(adjustDragValue + d.x / (surfaceWidth * 0.6f) * range))
                    }
                }
            }
            return true
        }

        /**
         * Markierungen ziehen: Punkt der perspektivischen Unschärfe bzw. Aberration, Quelle des Klonens. Eine neue Quelle
         * nach dem Malen wendet das bisher Geklonte an und beginnt einen neuen Schritt.
         */
        private fun adjustMarkerTouch(event: MotionEvent, settings: AdjustSettings, p: Offset): Boolean {
            val mapping = canvasMapping() ?: return false
            val doc = controller.document
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val grab = ADJUST_MARKER_RADIUS.value * uiDensity * 1.5f
                    val focusKind = settings.kind == AdjustmentKind.PerspectiveBlur ||
                        (settings.kind == AdjustmentKind.ChromaticAberration && !settings.chromaDisplace)
                    adjustMarkerDrag = when {
                        focusKind && (mapping.toScreen(settings.focusOr(doc.width, doc.height)) - p).getDistance() < grab -> 1
                        settings.kind == AdjustmentKind.Clone &&
                            (mapping.toScreen(settings.cloneSource ?: Offset(doc.width / 2f, doc.height / 2f)) - p).getDistance() < grab -> 2
                        else -> 0
                    }
                    if (adjustMarkerDrag == 2 && adjustPainted) {
                        controller.endAdjust(apply = true)
                        if (!controller.beginAdjust(pen = true)) {
                            adjustSettings = null
                            adjustMarkerDrag = 0
                            return true
                        }
                        adjustPainted = false
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val c = mapping.toCanvas(p)
                    val clamped = Offset(c.x.coerceIn(0f, doc.width.toFloat()), c.y.coerceIn(0f, doc.height.toFloat()))
                    when (adjustMarkerDrag) {
                        1 -> updateAdjust(settings.copy(focus = clamped))
                        2 -> updateAdjust(settings.copy(cloneSource = clamped, cloneOffset = null))
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dragging = adjustMarkerDrag != 0
                    adjustMarkerDrag = 0
                    return dragging
                }
            }
            return adjustMarkerDrag != 0
        }

        /** Zuschneiden (Spec 06 §4): Rahmen ziehen und verschieben. */
        private fun cropTouch(event: MotionEvent): Boolean {
            val tool = cropTool ?: return true
            val mapping = canvasMapping() ?: return true
            if (cropBusy) return true
            val p = Offset(event.getX(0), event.getY(0))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> tool.onDown(p, mapping)
                MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) tool.onMove(p, mapping)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tool.onUp()
            }
            return true
        }

        /** Transformieren (Spec 06 §2.3): Griffe, Verschieben, Nudge und zwei Finger für Größe und Drehung. */
        private fun transformTouch(event: MotionEvent): Boolean {
            val tool = transformTool ?: return true
            val mapping = canvasMapping() ?: return true
            fun at(i: Int) = Offset(event.getX(i), event.getY(i))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    closingPanel = closeByTouch()
                    if (!closingPanel) tool.onDown(at(0), mapping)
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> if (!closingPanel) {
                    if (event.pointerCount >= 2) tool.onPinch(at(0), at(1), mapping) else tool.onMove(at(0), mapping)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!closingPanel) tool.onUp(at(0), mapping)
            }
            return true
        }

        /** Auswahl-Werkzeug (Spec 06 §1): die Leinwand nimmt Formen statt Striche an. */
        private fun selectionTouch(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    closingPanel = closeByTouch()
                    if (!closingPanel) selectionTool.onDown(event.x, event.y)
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (!closingPanel) selectionTool.onSecondPointer()
                MotionEvent.ACTION_MOVE -> if (!closingPanel) selectionTool.onMove(event.getX(0), event.getY(0))
                MotionEvent.ACTION_UP -> if (!closingPanel) selectionTool.onUp(event.x, event.y)
                MotionEvent.ACTION_CANCEL -> if (!closingPanel) selectionTool.onCancel()
            }
            return true
        }

        private var textTouch: TextBoxTouch? = null

        /** Text bearbeiten (Spec 08 §4): Rahmen verschieben, Griff = Umbruchlänge, daneben tippen = Fertig. */
        private fun textEditTouch(view: View, event: MotionEvent): Boolean {
            val id = textEditing ?: return true
            val content = controller.document.layer(id)?.text ?: return true
            val mapping = canvasMapping() ?: return true
            val touch = textTouch ?: TextBoxTouch(TEXT_HANDLE_GRAB.value * view.resources.displayMetrics.density)
                .also { textTouch = it }
            val p = Offset(event.getX(0), event.getY(0))
            val c = mapping.toCanvas(p)
            fun apply(result: TextBoxTouch.Result?) {
                when (result) {
                    is TextBoxTouch.Result.Change -> updateText(result.content)
                    TextBoxTouch.Result.Finish -> endTextEdit(apply = true)
                    null -> Unit
                }
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val box = TextRenderer.box(content, fontLibrary::typeface, canvasDpi)
                    val handle = TextRenderer.wrapHandle(box, content.vertical).let { mapping.toScreen(Offset(it.x, it.y)) }
                    apply(touch.down(p, c, androidx.compose.ui.geometry.Rect(box.left, box.top, box.right, box.bottom), handle))
                }
                MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) apply(touch.move(c, content))
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touch.up()
            }
            return true
        }

        private var guideTouch: GuideEditTouch? = null

        /** Zeichenhilfe bearbeiten (Spec 08 §1): Knoten ziehen und antippen, Fluchtpunkte setzen. */
        private fun guideEditTouch(view: View, event: MotionEvent): Boolean {
            val doc = document ?: return true
            val mapping = canvasMapping() ?: return true
            val density = view.resources.displayMetrics.density
            val touch = guideTouch ?: GuideEditTouch(
                grabPx = GUIDE_GRAB.value * density,
                rotatePx = GUIDE_ROTATE_HANDLE.value * density,
                slopPx = android.view.ViewConfiguration.get(view.context).scaledTouchSlop.toFloat(),
            ).also { guideTouch = it }
            val p = Offset(event.getX(0), event.getY(0))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> touch.down(p, guide, doc.width, doc.height, mapping)
                MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) {
                    touch.move(p, guide, doc.width, doc.height, mapping)?.let(::updateGuide)
                }
                MotionEvent.ACTION_UP -> touch.up(p, guide, mapping)?.let(::updateGuide)
                MotionEvent.ACTION_CANCEL -> touch.up(p, guide, mapping)
            }
            return true
        }

        private var shapeTouch: ShapeEditTouch? = null
        private var shapeTouchFinished = false

        /** Form bearbeiten (Spec 08 §2): Griffe ziehen, in der Form ziehen skaliert, daneben tippen beendet. */
        private fun shapeEditTouch(view: View, event: MotionEvent): Boolean {
            val shape = shapeOffer ?: return true
            val mapping = canvasMapping() ?: return true
            val touch = shapeTouch ?: ShapeEditTouch(SHAPE_HANDLE_GRAB.value * view.resources.displayMetrics.density)
                .also { shapeTouch = it }
            val p = Offset(event.getX(0), event.getY(0))
            fun apply(edit: ShapeEditTouch.Edit?) {
                when (edit) {
                    is ShapeEditTouch.Edit.MoveHandle -> {
                        val c = mapping.toCanvas(edit.screen)
                        if (!engine.isClosed) engine.moveShapeHandle(shape.record, edit.index, c.x, c.y)
                    }
                    is ShapeEditTouch.Edit.Scale -> if (!engine.isClosed) engine.scaleShape(shape.record, edit.factor)
                    ShapeEditTouch.Edit.Finish -> {
                        dismissShape()
                        shapeTouchFinished = true
                    }
                    null -> Unit
                }
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    shapeTouchFinished = false
                    apply(touch.down(p, shape.handles.map { mapping.toScreen(Offset(it.x, it.y)) }))
                }
                MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) apply(touch.move(p))
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touch.up()
            }
            return true
        }

        /** Halten löst diese Funktion aus (Pipette, QuickMenu oder Ebenenauswahl), gemerkt beim Aufsetzen. */
        private var holdFunction: GestureFunction? = null

        /** Ebenenauswahl läuft: Bewegen hebt die Ebenen unter dem Finger hervor, Loslassen wählt. */
        private var layerPicking = false

        private fun layerPickTouch(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> layerPick = layerPickAt(event.x, event.y)
                MotionEvent.ACTION_UP -> {
                    layerPicking = false
                    finishLayerPick(event.x, event.y)
                }
                MotionEvent.ACTION_CANCEL -> {
                    layerPicking = false
                    layerPick = null
                }
            }
            return true
        }

        /** QuickMenu per Halten geöffnet: der Finger wählt ein Feld, Loslassen führt es aus (Spec 02 §5). */
        private fun glide(event: MotionEvent): Boolean {
            val center = quickMenuAt ?: return true
            val dead = QUICK_MENU_RADIUS.value * uiDensity * 0.45f
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> quickMenuHighlight = QuickMenuMath.slotAt(center, Offset(event.x, event.y), dead)
                MotionEvent.ACTION_UP -> {
                    quickMenuGlide = false
                    val slot = QuickMenuMath.slotAt(center, Offset(event.x, event.y), dead)
                    // Ohne Feld bleibt das Menü zum Antippen offen.
                    if (slot != null) runQuickAction(gestureSettings.quickMenu.slots[slot]) else quickMenuHighlight = null
                }
                MotionEvent.ACTION_CANCEL -> {
                    quickMenuGlide = false
                    quickMenuHighlight = null
                }
            }
            return true
        }

        @SuppressLint("ClickableViewAccessibility")
        private var viewDrag: Offset? = null

        override fun onTouch(view: View, event: MotionEvent): Boolean = withStylusOffset(event) { touch(view, event) }

        private fun touch(view: View, event: MotionEvent): Boolean {
            // Wiedergabe des Animationsassistenten: Tippen auf die Leinwand hält an; die Berührung malt nicht.
            if (event.actionMasked == MotionEvent.ACTION_DOWN) swallowGesture = animationJob != null
            if (swallowGesture) {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) stopAnimation()
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) swallowGesture = false
                return true
            }
            // Tipp-Assistenz (R01 §3): nur die erste Berührung zählt.
            if (!prefs.tapAssist) return handle(view, event)
            val single = tapAssist.filter(event) ?: return true
            return try {
                handle(view, single)
            } finally {
                if (single !== event) single.recycle()
            }
        }

        /** Einzelfinger-Begleiter: der Finger ändert die Ansicht statt zu malen. */
        private fun viewDragTouch(event: MotionEvent, from: Offset): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val to = Offset(event.x, event.y)
                    val base = viewport ?: fittedViewport()
                    if (base != null) showView(SingleTouchView.drag(base, singleTouchMode, surfaceWidth / 2f, surfaceHeight / 2f, from, to))
                    viewDrag = to
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    viewDrag = null
                    if (singleTouchMode == SingleTouchMode.Rotate) viewport?.let { showView(it.snapped(surfaceWidth / 2f, surfaceHeight / 2f)) }
                    viewportHudToken++
                }
            }
            return true
        }

        private fun handle(view: View, event: MotionEvent): Boolean {
            if (quickMenuAt != null && quickMenuGlide) return glide(event)
            // Nach einem Stiftstrich greift der Finger nach einer Leiste, die noch weg ist: sie kommt sofort, statt dass er malt.
            if (event.actionMasked == MotionEvent.ACTION_DOWN && lastStrokeStylus && !isStylus(event.getToolType(0)) &&
                inputListener?.isStroking != true && barRetreat.hiddenAt(Offset(event.x, event.y))
            ) {
                showBars()
                shapeTouchFinished = true
                return true
            }
            if (layerPicking) return layerPickTouch(event)
            if (adjustSettings != null) return adjustTouch(event)
            if (cropTool != null) return cropTouch(event)
            if (transformTool != null) return transformTouch(event)
            if (selecting) return selectionTouch(event)
            if (textEditing != null) return textEditTouch(view, event)
            if (guideEditing) return guideEditTouch(view, event)
            if (shapeEditing) return shapeEditTouch(view, event)
            // Das Tippen, das das Bearbeiten beendet hat, malt bis zum Abheben nicht.
            if (shapeTouchFinished) {
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    shapeTouchFinished = false
                }
                return true
            }
            // QuickShape über Stifttaste oder □ + Berühren: wirkt auf den letzten Strich, die Berührung selbst malt nicht.
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !touchCloses() &&
                downTrigger(isStylus(event.getToolType(0)), event.buttonState)?.let(gestureSettings::functionFor) == GestureFunction.QuickShape
            ) {
                shapeLastStroke()
                shapeTouchFinished = true
                return true
            }
            // Seitentaste mit sofortiger Wirkung: die Berührung selbst malt nicht (beim Schweben gedrückt zählt sie nur einmal).
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !touchCloses() && isStylus(event.getToolType(0)) &&
                downTrigger(true, event.buttonState)?.let(gestureSettings::functionFor)?.onPress == true
            ) {
                stylusButtons.update(MotionEventSampler.buttonFlags(event.buttonState), event.eventTime)
                shapeTouchFinished = true
                return true
            }
            // Weitermalen verwirft das Angebot „Form bearbeiten".
            if (event.actionMasked == MotionEvent.ACTION_DOWN && shapeOffer != null) dismissShape()
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                closingPanel = closeByTouch()
                val stylus = isStylus(event.getToolType(0))
                val pressed = downTrigger(stylus, event.buttonState)?.let(gestureSettings::functionFor)
                if (!closingPanel && pressed == GestureFunction.QuickMenu) {
                    openQuickMenu(event.x, event.y, glide = true)
                    return true
                }
                if (!closingPanel && pressed == GestureFunction.LayerSelect) {
                    layerPicking = true
                    layerPick = layerPickAt(event.x, event.y)
                    return true
                }
                if (!closingPanel && singleTouchMode != SingleTouchMode.None) {
                    viewDrag = Offset(event.x, event.y)
                    return true
                }
                viewDrag = null
                if (!closingPanel && recolor.active && event.pointerCount == 1) {
                    recoloring = true
                    recolor.down(event.x, event.y)
                    return true
                }
                recoloring = false
                if (!closingPanel && continueFill) {
                    filling = true
                    downX = event.x
                    downY = event.y
                    return true
                }
                filling = false
                if (!closingPanel && (eyedropperArmed || pressed == GestureFunction.Eyedropper)) {
                    picking = true
                    eyedropper.start(event.x, event.y)
                    return true
                }
                picking = false
                holdFunction = gestureSettings.functionFor(GestureTrigger.TouchHold)
                    ?.takeIf { it == GestureFunction.Eyedropper || it == GestureFunction.QuickMenu || it == GestureFunction.LayerSelect }
                val holdFn = holdFunction
                if (!closingPanel && holdFn != null && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
                    holdView = view
                    downX = event.x
                    downY = event.y
                    lastX = event.x
                    lastY = event.y
                    downTime = event.downTime
                    view.postDelayed(hold, gestureSettings.delayMs(holdFn).toLong())
                }
            }
            if (closingPanel) return true
            viewDrag?.let { return viewDragTouch(event, it) }
            if (recoloring) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE -> recolor.move(event.x, event.y)
                    MotionEvent.ACTION_UP -> {
                        recolor.up()
                        recoloring = false
                    }
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> recoloring = false
                }
                return true
            }
            if (filling) {
                // Füllung fortsetzen: jeder Tipp füllt mit derselben Farbe und demselben Schwellwert.
                if (event.actionMasked == MotionEvent.ACTION_UP &&
                    kotlin.math.hypot(event.x - downX, event.y - downY) <
                    android.view.ViewConfiguration.get(view.context).scaledTouchSlop &&
                    controller.previewFill(event.x, event.y, continueArgb, continueThreshold, options = prefs.fillOptions)
                ) {
                    commitFill()
                    updateColors(colors.used(continueArgb))
                }
                return true
            }
            if (picking) return pick(event)
            if (is3DShown) orbitTouch(view, event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) holdView = null
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    lastX = event.x
                    lastY = event.y
                    val slop = android.view.ViewConfiguration.get(view.context).scaledTouchSlop
                    if (kotlin.math.hypot(event.x - downX, event.y - downY) > slop) {
                        view.removeCallbacks(hold)
                        holdView = null
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(hold)
                    holdView = null
                }
            }
            trackCursor(event)
            // Kalibrierungsassistent nach dem ersten Stiftstrich, solange er weder abgeschlossen noch übersprungen ist.
            if (event.actionMasked == MotionEvent.ACTION_UP && isStylus(event.getToolType(0)) && !prefs.calibrated &&
                !calibrationOffered
            ) {
                calibrationOffered = true
                calibrationOpen = true
            }
            return input.onTouch(view, event).also {
                retreatBars(event, android.view.ViewConfiguration.get(view.context).scaledTouchSlop)
            }
        }

        private var orbitPointer = -1
        private var orbitStart = Offset.Zero
        private var orbitLast = Offset.Zero
        private var orbitDownTime = 0L
        private var orbitMoved = false

        /**
         * 3D-Ansicht ohne Malen mit dem Finger (Spec 08 §8): ein Finger dreht das Modell, Tippen wählt einen Teil. Zwei
         * Finger übernimmt die Gestenerkennung (Verschieben, Zoomen, Rückgängig); die Events gehen weiter an sie.
         */
        private fun orbitTouch(view: View, event: MotionEvent) {
            if (controller.document.scene3D?.fingerPainting != false) return
            val p = Offset(event.getX(0), event.getY(0))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
                    orbitPointer = event.getPointerId(0)
                    orbitStart = p
                    orbitLast = p
                    orbitDownTime = event.eventTime
                    orbitMoved = false
                } else {
                    orbitPointer = -1
                }
                MotionEvent.ACTION_MOVE -> if (orbitPointer >= 0 && event.pointerCount == 1) {
                    val slop = android.view.ViewConfiguration.get(view.context).scaledTouchSlop
                    if (!orbitMoved && (p - orbitStart).getDistance() > slop) orbitMoved = true
                    if (orbitMoved) {
                        val d = p - orbitLast
                        moveCamera3D { Orbit3D.orbit(it, d.x, d.y, surfaceHeight.toFloat()) }
                    }
                    orbitLast = p
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (orbitMoved) commitCamera3D()
                    orbitPointer = -1
                }
                MotionEvent.ACTION_UP -> {
                    if (orbitPointer >= 0) {
                        if (orbitMoved) commitCamera3D()
                        else if (event.eventTime - orbitDownTime < TAP_SELECT_MS) selectPartAt(p.x, p.y)
                    }
                    orbitPointer = -1
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (orbitMoved) commitCamera3D()
                    orbitPointer = -1
                }
            }
        }

        private fun pick(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> eyedropper.move(event.x, event.y)
                MotionEvent.ACTION_POINTER_DOWN -> eyedropper.toggleSource()  // zweiter Finger: Ebene ↔ Gesamtbild
                MotionEvent.ACTION_UP -> {
                    eyedropper.finish()?.let { updateColors(colors.pick(Hsb.of(it, colors.primary.h))) }
                    picking = false
                    if (!modifyHeld) eyedropperArmed = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    eyedropper.cancel()
                    picking = false
                }
            }
            return true
        }
    }

    private fun showBanner(step: HistoryStep, undone: Boolean) {
        if (!prefs.undoHints) return
        bannerStep = step to undone
        bannerToken++
    }

    companion object {
        /** Vorschaubilder entstehen nach Strichen; viermal pro Sekunde nachsehen reicht. */
        const val THUMBNAIL_POLL_MS = 250L

        /** Strich-Ereignisse etwa jeden Frame abholen. */
        const val STROKE_POLL_MS = 16L

        /** Speicherbudget prüfen etwa einmal pro Sekunde. */
        const val BUDGET_CHECK_TICKS = 60

        /** Undo-Snapshots im Native-Kern (Spec 10 §3: Speicherbudget; Auslagerung auf Disk folgt). */
        const val HISTORY_BUDGET_BYTES = 256L * 1024 * 1024


        /** Weg für die volle Deckkraft beim Ziehen mit zwei Fingern neben dem schwebenden Stift. */
        val HOVER_OPACITY_RANGE = 240.dp

        /** Pipette mittelt über 1 × 1 Pixel (Spec 05 §2: Standard). */
        const val EYEDROPPER_SAMPLE_SIZE = 1

        /** Lupe: Größe und Abstand über dem Finger, damit er sie nicht verdeckt. */
        val LOUPE_SIZE = 110.dp
        val LOUPE_LIFT = 90.dp

        /** Rechnet eine Füllung länger als das, lässt sie sich abbrechen. */
        private const val FILL_BUSY_AFTER_MS = 400L

        /** ColorDrop: Größe des gezogenen Farbtropfens; so lange bleibt „Füllung fortsetzen" stehen. */
        val DROP_SIZE = 34.dp
        const val CONTINUE_OFFER_MS = 4000L

        /** Leinwände im App-Speicher (Spec 09 §1); Autosave-Abstand; Warten auf ein laufendes Speichern beim Beenden. */
        const val CANVAS_DIR = "canvases"

        /** App-Einstellungen (Spec 02 §4). */
        const val SETTINGS_FILE = "einstellungen.json"

        /** Gemerkte Ansichten pro Leinwand (Erweiterte Einstellungen). */
        const val VIEWS_FILE = "ansichten"

        /** Breite der Seitenleiste beim Einpassen zwischen den Leisten. */
        val SIDEBAR_INSET = 64.dp

        /** Einzelfinger-Begleiter: Standardlage (halbe Breite, Abstand von unten) und kleinste sichtbare Fläche. */
        val COMPANION_HALF_WIDTH = 230.dp
        val COMPANION_BOTTOM = 96.dp

        /** Platz, den die Zeitleiste des Seitenassistenten unten braucht. */
        val PAGE_BAR_HEIGHT = 110.dp
        val COMPANION_GRIP = 48.dp

        /** Feedback-Töne: Lautstärke 0..100 und Dauer. */
        const val TONE_VOLUME = 60
        const val TONE_MS = 120

        /** Farbbeschreibung erst, wenn die Farbe so lange steht. */
        const val COLOR_NAME_DELAY_MS = 600L

        /** Modify-Taste kürzer gedrückt gilt als Tippen auf □. */
        const val MODIFY_TAP_MS = 300L

        /** Kürzel, die beim Halten der Taste wiederholen. */
        val REPEATING_KEYS = setOf(KeyAction.Undo, KeyAction.Redo, KeyAction.BrushSize, KeyAction.Nudge)
        /** Kennung der zu öffnenden Leinwand (aus der Galerie). */
        const val EXTRA_CANVAS_ID = "app.atelier.CANVAS_ID"

        /** Neu geöffnet innerhalb derselben Sitzung (Zuschneiden, GPU-Ausfall): kein neuer früherer Stand. */
        private const val EXTRA_CONTINUED = "app.atelier.CONTINUED"

        /** Neu geöffnet nach einem Ausfall der GPU: wann er war (elapsedRealtime); so bald danach gilt er als wiederholt. */
        private const val EXTRA_LOST_AT = "app.atelier.LOST_AT"
        private const val LOSS_REPEAT_MS = 60_000L
        const val TRACE_UNDO = "atelier.undo"

        /** Mitgenommene Ebenen (LayerCarry) unter cacheDir. */
        private const val CARRY_DIR = "carry"


        /** Höchstens so viele Seiten eines TIFF oder PDF werden Ebenen. */
        const val MAX_IMPORT_PAGES = 50

        const val ZIP_MIME = "application/zip"

        /** Blinken des gewählten Teils (3D-Malen). */
        const val HIGHLIGHT_BLINK_MS = 160L

        /** Kürzer gehalten gilt eine Berührung in der 3D-Ansicht als Tippen (Teil wählen). */
        const val TAP_SELECT_MS = 350L
        /** Vorschaubild der Galerie: lange Kante in Pixeln (Spec 01 §7). */
        const val THUMBNAIL_SIDE = 512

        /** Weiche Kante bei 100 %: Radius als Anteil der langen Leinwandkante. */
        const val FEATHER_MAX = 0.05f

        /** Zuschneiden: Abstand unter der oberen Leiste und Platz für das Bedienfeld (dp). */
        const val CROP_MARGIN_DP = 24f
        const val CROP_PANEL_DP = 300f
        const val THUMBNAIL_QUALITY = 85
        const val AUTOSAVE_MS = 30_000L
        const val SAVE_ON_EXIT_MS = 5_000L

        /** Pinselbibliothek im App-Speicher. */
        const val LIBRARY_FILE = "pinsel/bibliothek.json"
        const val PALETTE_FILE = "paletten.json"

        /** Gestensteuerung und QuickMenu-Sets (Spec 02 §3.1, §5), app-weit. */
        const val GESTURE_FILE = "gesten.json"

        /** PNG der letzten Kopie für die System-Zwischenablage (im Cache). */
        const val CLIPBOARD_DIR = "clipboard"
        const val FONT_DIR = "fonts"
        const val REFERENCE_FILE = "reference.png"
        const val REFERENCE_IMAGE_SIDE = 2048
        const val REFERENCE_PREVIEW_SIDE = 640
        const val FACE_TEXTURE_SIDE = 1024
        const val TIMELAPSE_DIR = "timelapse"
        private const val TIMELAPSE_MIME = "video/mp4"
        const val TIMELAPSE_PLAY_FILE = "timelapse_play.mp4"
        const val MAX_FONT_FILE = 64 * 1024 * 1024
        const val MAX_PALETTE_FILE = 4 * 1024 * 1024
        /** Lange Kante, auf die Fotos für die Farbextraktion verkleinert werden. */
        const val PALETTE_IMAGE_SIDE = 400

        /** Größte Kante beim Laden eines Papierfotos; die Kachel ist höchstens [PaperPhoto.SIDE] groß. */
        const val PAPER_PHOTO_SIDE = 1600
        const val BRUSH_IMAGE_DIR = AtelierApplication.BRUSH_IMAGE_DIR
        private const val BRUSH_MIME = "application/octet-stream"
        /** Bildauswahl im Studio: Kante der Vorschau und wie viele davon im Speicher bleiben. */
        private const val BRUSH_THUMBNAIL_SIDE = 160
        private const val THUMBNAILS_KEPT = 300
        private const val MAX_BRUSH_FILE_BYTES = 128 shl 20

        /** Strichfarbe der Vorschau in Pinseldateien. */
        private const val PREVIEW_ARGB = 0xFF14141A.toInt()

        /** Änderungen an der Bibliothek gesammelt speichern. */
        const val LIBRARY_SAVE_DELAY_MS = 500L

        /** Anzeigedauer des Banners (Spec 02 §7). */
        const val BANNER_MS = 1200L
        const val LONG_NOTICE = 60
        const val LONG_BANNER_MS = 5000L

        /** Zoom und Winkel bleiben nach einer Geste so lange eingeblendet. */
        const val VIEWPORT_HUD_MS = 1000L

        /** Höhe der oberen Leiste; Panels und Banner beginnen darunter. */
        val BAR_HEIGHT = 52.dp
    }

    /** Vorschaubild (RGBA8 premultiplied wie Bitmap intern) als WebP für die Galerie. */
    private fun encodeThumbnail(thumbnail: app.atelier.engine.Thumbnail): ByteArray? =
        OffscreenCanvas.encodeThumbnail(thumbnail, THUMBNAIL_QUALITY)

    override fun onPause() {
        super.onPause()
        finishRecolor()  // eine stehende Umfärben-Vorschau übernehmen, bevor gespeichert wird
        if (persistence.dirty) saveCanvas()
        storeView()
        logFrames()
        ActivityLog.flush()
    }

    private var keyModifyDown = 0L

    /** Beim Transformieren verschieben die Pfeiltasten; sonst nähme die Oberfläche sie vorher für den Fokus. */
    @SuppressLint("RestrictedApi") // Öffentlich in Activity; nur die Zwischenklasse von androidx trägt den Vermerk.
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN && transformTool != null && textEditing == null && !engine.isClosed) {
            val cmd = KeyboardShortcuts.command(event.keyCode, event.isCtrlPressed, event.isShiftPressed, event.isAltPressed, transforming = true)
            if (cmd?.action == KeyAction.Nudge) {
                runKey(cmd)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * Tastaturkürzel (R01 §5); im Kopieren-&-Einfügen-Menü wählen die Zifferntasten 1–6 den Eintrag. Beim Bearbeiten
     * von Text bleiben die Tasten beim Textfeld.
     */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (copyMenuOpen && keyCode in android.view.KeyEvent.KEYCODE_1..android.view.KeyEvent.KEYCODE_6) {
            copyPaste(CopyPasteAction.entries[keyCode - android.view.KeyEvent.KEYCODE_1])
            return true
        }
        if (textEditing == null && !engine.isClosed && event.repeatCount == 0) {
            // Manche Stifte melden ihre Seitentasten als Tastendruck.
            val button = when (keyCode) {
                android.view.KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY -> InputFlags.STYLUS_PRIMARY
                android.view.KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY -> InputFlags.STYLUS_SECONDARY
                else -> 0
            }
            if (button != 0) {
                stylusButtons.press(button, event.eventTime)
                return true
            }
        }
        if (textEditing == null && !engine.isClosed) {
            val cmd = KeyboardShortcuts.command(keyCode, event.isCtrlPressed, event.isShiftPressed, event.isAltPressed, transformTool != null)
            if (cmd != null) {
                if (cmd.action == KeyAction.Modify) {
                    if (event.repeatCount == 0) {
                        keyModifyDown = event.eventTime
                        modifyHeld = true
                    }
                } else if (event.repeatCount == 0 || cmd.action in REPEATING_KEYS) {
                    runKey(cmd)
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyModifyDown != 0L && (keyCode == android.view.KeyEvent.KEYCODE_M || keyCode == android.view.KeyEvent.KEYCODE_ALT_LEFT ||
                keyCode == android.view.KeyEvent.KEYCODE_ALT_RIGHT)
        ) {
            modifyHeld = false
            // Kurz gedrückt wie □ getippt.
            if (event.eventTime - keyModifyDown < MODIFY_TAP_MS) modifyTap()
            keyModifyDown = 0L
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    /** Übersicht für das System (Meta halten bzw. Meta + /). */
    override fun onProvideKeyboardShortcuts(data: MutableList<android.view.KeyboardShortcutGroup>, menu: android.view.Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        KeyboardShortcuts.overview.forEach { (group, entries) ->
            data += android.view.KeyboardShortcutGroup(
                getString(group),
                entries.map { android.view.KeyboardShortcutInfo(getString(it.label), it.keyCode, it.modifiers) },
            )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::engine.isInitialized) return
        // Neuere Systeme melden nur noch „nicht mehr sichtbar“ und „im Hintergrund“ (beide darüber).
        @Suppress("DEPRECATION")
        when {
            level >= TRIM_MEMORY_RUNNING_CRITICAL -> engine.trimMemory(critical = true)
            level >= TRIM_MEMORY_RUNNING_LOW -> engine.trimMemory(critical = false)
        }
    }

    override fun onStart() {
        super.onStart()
        projectCanvas.start()
        if (::previewPace.isInitialized) previewPace.start()
    }

    override fun onStop() {
        super.onStop()
        projectCanvas.stop()
        if (::previewPace.isInitialized) previewPace.stop()
        // Startbildschirm-Widget: nach dem letzten Speichern das neue Vorschaubild zeigen.
        app.atelier.widget.RecentArtworkWidget.refresh(applicationContext, saveJob)
        // Das laufende Zeitraffer-Stück abschließen: wird die App beendet, bleibt es sonst unbrauchbar.
        timelapse?.let { rec -> lifecycleScope.launch { rec.flush() } }
        // Beim Verlassen nichts Ungespeichertes zurücklassen (kleine Datei, einmaliges Schreiben).
        val lib = library
        if (libraryDirty && lib != null) {
            librarySave?.cancel()
            if (writeLibrary(lib)) libraryDirty = false
        }
    }

    override fun onDestroy() {
        previews.close()
        toneGenerator?.release()
        toneGenerator = null
        if (isFinishing && !canvasReplaced && engine.sessionLoss == SessionLoss.None) EngineMemory.get(this).onCleanSession()
        // Ein laufendes Speichern braucht die Engine noch: sie wird erst danach geschlossen. Nicht blockierend warten –
        // das Speichern setzt nach dem Schreiben auf dem Main-Thread fort und käme sonst nie an (ANR beim Zurück).
        val job = saveJob
        val rec = timelapse
        timelapse = null
        if ((job == null || job.isCompleted) && rec == null) {
            engine.close()
        } else {
            saveScope.launch {
                rec?.close()  // braucht die Engine für die letzten Bilder
                job?.join()
                engine.close()
            }
        }
        super.onDestroy()
    }
}

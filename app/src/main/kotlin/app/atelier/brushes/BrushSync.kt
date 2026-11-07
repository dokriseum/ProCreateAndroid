package app.atelier.brushes

import app.atelier.canvas.Tool
import app.atelier.canvas.ToolState
import app.atelier.core.brushes.BrushLibrary
import app.atelier.engine.BrushTool

// Abgleich zwischen Seitenleiste (ToolState) und Pinselbibliothek: Größe, Deckkraft und Marken gehören zum
// gewählten Pinsel des jeweiligen Werkzeugs (R02 §1).

/** Slider-Werte aller Werkzeuge aus der Bibliothek: je Werkzeug die des dort gewählten Pinsels. */
fun ToolState.syncedWith(library: BrushLibrary): ToolState =
    copy(values = Tool.entries.associateWith { library.values(library.selectedBrush(it.brushTool).id, it.brushTool) })

/** Speichert die Slider-Werte aller Werkzeuge beim jeweils gewählten Pinsel; unverändert = dieselbe Bibliothek. */
fun BrushLibrary.rememberAll(tools: ToolState): BrushLibrary =
    Tool.entries.fold(this) { library, tool ->
        library.remember(library.selectedBrush(tool.brushTool).id, tool.brushTool, tools.values.getValue(tool))
    }

/** Halten auf Wischen/Radieren (R02 §1): das Werkzeug übernimmt den aktuellen Malpinsel. */
fun BrushLibrary.adoptPaintBrush(tool: Tool): BrushLibrary =
    if (tool == Tool.Paint) this else select(tool.brushTool, selectedBrush(BrushTool.Paint).id)

#pragma once

// Zuschneiden und Größe ändern (Spec 06 §4): alle Tiles der Ebenen in eine neue Leinwandgröße umrechnen. Reine
// CPU-Arbeit auf den gespeicherten Tiles (Spec 09 §1), unabhängig vom Renderer.

#include <cstdint>
#include <vector>

#include "atelier/rhi/rhi.h"
#include "atelier/tile_codec.h"
#include "atelier/types.h"

namespace atelier {

struct CanvasResize {
    SurfaceSize from;
    SurfaceSize to;
    /// Neuer Leinwandpunkt (Pixelmitte) → alter Leinwandpunkt.
    rhi::Transform2D toOld;
    int32_t interpolation = 1;  ///< 0 nächster Nachbar, 1 bilinear, 2 bikubisch
};

/// Rechnet die Tiles (Raster der alten Größe) in das Raster der neuen Größe um; leere Tiles fehlen im Ergebnis.
/// Beschädigte Tiles bleiben transparent.
std::vector<TileData> resizeTiles(const std::vector<TileData>& tiles, const CanvasResize& resize);

}  // namespace atelier

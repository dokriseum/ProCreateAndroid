#pragma once

// Strichvorschau für die Pinselbibliothek (Spec 03 §1): ein Probestrich auf transparentem Grund.

#include <cstdint>
#include <map>
#include <vector>

#include "atelier/brush.h"
#include "atelier/rhi/rhi.h"
#include "atelier/types.h"

namespace atelier {

/// Zeichnet eine liegende S-Kurve, deren Druck von leicht über voll wieder zu leicht verläuft, mit brush
/// (immer als Malen) auf eine transparente Fläche der Größe size. images: Form- und Körnungsbilder, auf die
/// brush.shape und brush.grain verweisen. Ergebnis: RGBA8 premultiplied, Zeile 0 oben; leer bei Fehler.
/// Deterministisch: gleicher Pinsel, gleiches Bild.
std::vector<uint8_t> renderBrushPreview(rhi::Device& device, const BrushParams& brush,
                                        const std::map<int32_t, BrushImage>& images, SurfaceSize size);

/// Punkt i von count auf dem Probestrich: x, y in Pixeln und Druck.
struct PreviewPoint {
    float x;
    float y;
    float pressure;
};
PreviewPoint previewPoint(int i, int count, SurfaceSize size);

}  // namespace atelier

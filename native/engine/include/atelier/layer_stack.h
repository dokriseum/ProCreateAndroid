#pragma once

// Ebenenstapel, wie ihn das Dokumentmodell in Kotlin vorgibt (Architektur §5, Spec 04).
// Kotlin hält die Metadaten; der Native-Kern gleicht seine Tile-Ebenen über die LayerId damit ab.

#include <cstdint>
#include <vector>

#include "atelier/blend.h"
#include "atelier/rhi/rhi.h"

namespace atelier {

struct LayerDesc {
    int64_t id = 0;
    bool visible = true;
    float opacity = 1.0f;  ///< 0..1
    BlendMode blendMode = BlendMode::Normal;

    bool operator==(const LayerDesc&) const = default;
};

struct LayerStack {
    std::vector<LayerDesc> layers;  ///< von unten nach oben, mindestens eine Ebene
    int64_t activeId = 0;
    rhi::Color background{1.0f, 1.0f, 1.0f, 1.0f};  ///< Hintergrundfarbe, nicht premultiplied
    bool backgroundVisible = true;                  ///< aus: Transparenz (Schachbrett)

    /// Eine weiße Leinwand mit einer leeren Ebene – der Zustand vor dem ersten Abgleich.
    static LayerStack initial() { return {{{1, true, 1.0f, BlendMode::Normal}}, 1, {1.0f, 1.0f, 1.0f, 1.0f}, true}; }
};

}  // namespace atelier

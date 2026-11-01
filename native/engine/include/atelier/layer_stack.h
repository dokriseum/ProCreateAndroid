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
    bool locked = false;  ///< gesperrt: nimmt keine Striche an

    bool operator==(const LayerDesc&) const = default;
};

struct LayerStack {
    std::vector<LayerDesc> layers;  ///< von unten nach oben, mindestens eine Ebene
    int64_t activeId = 0;
    rhi::Color background{1.0f, 1.0f, 1.0f, 1.0f};  ///< Hintergrundfarbe, nicht premultiplied
    bool backgroundVisible = true;                  ///< aus: Transparenz (Schachbrett)

    /// Eine weiße Leinwand mit einer leeren Ebene – der Zustand vor dem ersten Abgleich.
    static LayerStack initial() { return {{{1, true, 1.0f, BlendMode::Normal, false}}, 1, {1.0f, 1.0f, 1.0f, 1.0f}, true}; }
};

/// Änderung am Dokument, vom Main-Thread in Reihenfolge an den Render-Thread übergeben. Pixel-Operationen
/// beziehen sich auf den Stapel, wie er beim Ausführen gilt: z. B. erst MergeLayers, dann SyncLayers ohne die
/// zusammengeführten Ebenen.
struct DocumentCommand {
    enum class Type {
        SyncLayers,   ///< stack übernehmen (Architektur §5)
        CopyLayer,    ///< Pixel von sources[0] nach target (beide müssen existieren, z. B. für Duplizieren)
        MergeLayers,  ///< sources (unten nach oben) mit ihren Füllmethoden nach target zusammensetzen
        ClearLayer,   ///< alle Pixel von target entfernen
    };
    Type type = Type::SyncLayers;
    LayerStack stack;
    std::vector<int64_t> sources;
    int64_t target = 0;

    static DocumentCommand sync(LayerStack s) { return {Type::SyncLayers, std::move(s), {}, 0}; }
    static DocumentCommand copy(int64_t from, int64_t to) { return {Type::CopyLayer, {}, {from}, to}; }
    static DocumentCommand merge(std::vector<int64_t> from, int64_t to) {
        return {Type::MergeLayers, {}, std::move(from), to};
    }
    static DocumentCommand clear(int64_t layer) { return {Type::ClearLayer, {}, {}, layer}; }
};

}  // namespace atelier

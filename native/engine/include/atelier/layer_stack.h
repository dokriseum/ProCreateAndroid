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
        SwapPixels,   ///< Pixel-Eintrag record mit dem aktuellen Inhalt tauschen (Rückgängig = Wiederholen)
        RetainHistory,  ///< nur noch sources (Ebenen) und records erreichbar halten, den Rest freigeben
    };
    Type type = Type::SyncLayers;
    LayerStack stack;
    std::vector<int64_t> sources;
    int64_t target = 0;
    /// Pixel-Eintrag, unter dem MergeLayers/ClearLayer den vorigen Inhalt sichern (0 = nicht sichern).
    uint64_t record = 0;
    std::vector<uint64_t> records;  ///< nur RetainHistory

    static DocumentCommand sync(LayerStack s) { return {Type::SyncLayers, std::move(s), {}, 0, 0, {}}; }
    static DocumentCommand copy(int64_t from, int64_t to) { return {Type::CopyLayer, {}, {from}, to, 0, {}}; }
    static DocumentCommand merge(std::vector<int64_t> from, int64_t to, uint64_t record = 0) {
        return {Type::MergeLayers, {}, std::move(from), to, record, {}};
    }
    static DocumentCommand clear(int64_t layer, uint64_t record = 0) {
        return {Type::ClearLayer, {}, {}, layer, record, {}};
    }
    static DocumentCommand swap(uint64_t record) { return {Type::SwapPixels, {}, {}, 0, record, {}}; }
    static DocumentCommand retain(std::vector<int64_t> layers, std::vector<uint64_t> records) {
        return {Type::RetainHistory, {}, std::move(layers), 0, 0, std::move(records)};
    }
};

}  // namespace atelier

#pragma once

// Tile-System (Architektur §4.3–4.4): Leinwand in 256²-Tiles, Pixel in einem GPU-Atlas aus Seiten.
// Reine Buchführung ohne GPU-Aufrufe; der Renderer legt die Seiten-Texturen an und zeichnet.

#include <array>
#include <cstdint>
#include <vector>

#include "atelier/blend.h"
#include "atelier/rhi/rhi.h"
#include "atelier/types.h"

namespace atelier {

/// Zerlegung der Leinwand in Tiles. Randtiles werden auf die Leinwand zugeschnitten.
class TileGrid {
public:
    static constexpr int32_t kTileSize = 256;

    explicit TileGrid(SurfaceSize canvas);

    SurfaceSize canvasSize() const { return canvas_; }
    int32_t columns() const { return columns_; }
    int32_t rows() const { return rows_; }
    size_t tileCount() const { return static_cast<size_t>(columns_) * static_cast<size_t>(rows_); }

    /// Fläche des Tiles in Leinwandpixeln, auf die Leinwand zugeschnitten.
    rhi::Rect tileRect(size_t tile) const;

    /// Alle Tiles, die das Rechteck (Leinwandpixel) berühren, zeilenweise aufsteigend.
    std::vector<size_t> tilesIn(const rhi::Rect& rect) const;

private:
    SurfaceSize canvas_;
    int32_t columns_;
    int32_t rows_;
};

/// Platz für ein Tile in einer Atlasseite.
struct TileSlot {
    int32_t page = -1;
    int32_t index = 0;  ///< Platz innerhalb der Seite, zeilenweise

    bool valid() const { return page >= 0; }
    bool operator==(const TileSlot&) const = default;
};

/// Verwaltet Plätze in Atlasseiten (je 2048² mit 8 × 8 Tiles). Freigegebene Plätze werden wiederverwendet,
/// neue Seiten nur angelegt, wenn alle voll sind. 2048 ist die von GLES 3 garantierte Texturgröße.
class TileAtlas {
public:
    static constexpr int32_t kPageSize = 2048;
    static constexpr int32_t kSlotsPerRow = kPageSize / TileGrid::kTileSize;
    static constexpr int32_t kSlotsPerPage = kSlotsPerRow * kSlotsPerRow;

    TileSlot allocate();
    void release(TileSlot slot);

    int32_t pageCount() const { return pageCount_; }
    size_t usedSlots() const { return used_; }

    /// Lage des Platzes in seiner Seite (Pixel, Ursprung oben links).
    static rhi::Rect slotRect(TileSlot slot);

private:
    std::vector<TileSlot> free_;
    int32_t pageCount_ = 0;
    size_t used_ = 0;
};

/// Art einer Ebene (Spec 04 §2). Gruppen haben keine Pixel; eine Maske gehört zu ihrer Eigentümerin (parent).
enum class LayerKind : int32_t { Raster = 0, Group = 1, Mask = 2 };

/// Dünn besetzte Zuordnung Tile → Atlasplatz für eine Ebene (oder einen Komposit-Cache).
/// Tiles ohne Platz sind vollständig transparent.
class TileLayer {
public:
    explicit TileLayer(size_t tileCount) : slots_(tileCount) {}

    size_t tileCount() const { return slots_.size(); }
    TileSlot slot(size_t tile) const { return slots_[tile]; }
    bool has(size_t tile) const { return slots_[tile].valid(); }
    void set(size_t tile, TileSlot slot) { slots_[tile] = slot; }

    /// Entfernt die Zuordnung und gibt den Platz zurück (ungültig, wenn keiner belegt war).
    TileSlot take(size_t tile);

    std::vector<size_t> allocatedTiles() const;
    size_t allocatedCount() const;

    int64_t id = 0;        ///< LayerId aus dem Dokumentmodell
    bool visible = true;
    float opacity = 1.0f;  ///< 0..1
    BlendMode blendMode = BlendMode::Normal;
    bool locked = false;
    LayerKind kind = LayerKind::Raster;
    int64_t parent = 0;        ///< Gruppe (0 = oberste Ebene) bzw. bei Masken die Eigentümerin
    bool alphaLock = false;    ///< nur Pixel mit Deckung bemalbar, Deckung bleibt
    bool clipping = false;     ///< auf die Deckung der Rasterebene darunter beschnitten
    bool reference = false;    ///< Referenz für ColorDrop auf anderen Ebenen
    bool passThrough = false;  ///< Gruppe: Durchreichen statt isoliert zusammensetzen
    bool docVisible = true;    ///< Sichtbarkeit laut Dokument (ohne Solo); visible ist die angezeigte
    bool privateLayer = false; ///< fehlt im Vorschaubild und im Zeitraffer
    float docOpacity = 1.0f;   ///< Deckkraft laut Dokument; opacity ist die angezeigte (Zwiebelhaut)
    bool tinted = false;       ///< nur Anzeige: Farbe durch tint ersetzen (Zwiebelhaut)
    std::array<float, 3> tint{0.0f, 0.0f, 0.0f};

private:
    std::vector<TileSlot> slots_;
};

}  // namespace atelier

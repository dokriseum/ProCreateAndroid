#pragma once

// Tile-System (Architektur §4.3–4.4): Leinwand in 256²-Tiles, Pixel in einem GPU-Atlas aus Seiten.
// Reine Buchführung ohne GPU-Aufrufe; der Renderer legt die Seiten-Texturen an und zeichnet.

#include <array>
#include <cstdint>
#include <memory>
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

    /// true, wenn der nächste Platz eine neue Seite braucht.
    bool full() const { return free_.empty(); }
    /// Belegte Plätze einer Seite.
    int32_t usedOnPage(int32_t page) const { return usedOnPage_[static_cast<size_t>(page)]; }
    /// Nimmt eine leere Seite aus dem Umlauf (ihre Textur wird freigegeben); allocate legt sie bei Bedarf neu an.
    void retire(int32_t page);
    bool retired(int32_t page) const { return retired_[static_cast<size_t>(page)]; }

    int32_t pageCount() const { return pageCount_; }
    size_t usedSlots() const { return used_; }

    /// Lage des Platzes in seiner Seite (Pixel, Ursprung oben links).
    static rhi::Rect slotRect(TileSlot slot);

private:
    std::vector<TileSlot> free_;
    std::vector<int32_t> usedOnPage_;
    std::vector<bool> retired_;
    int32_t pageCount_ = 0;
    size_t used_ = 0;
};

/// Art einer Ebene (Spec 04 §2). Gruppen haben keine Pixel; eine Maske gehört zu ihrer Eigentümerin (parent). Eine
/// Filterebene (Spec 13 §5.2) hat statt Pixeln eine Anpassung, durch die sie alles darunter zeigt.
enum class LayerKind : int32_t { Raster = 0, Group = 1, Mask = 2, Filter = 3 };

struct AdjustParams;

/// Dünn besetzte Zuordnung Tile → Inhalt für eine Ebene (oder einen Komposit-Cache). Ein Tile hat einen Atlasplatz
/// (resident), eine komprimierte Kopie in der Ablage (stored, siehe TileStore) oder beides; dann sind beide gleich.
/// Tiles ohne beides sind vollständig transparent.
class TileLayer {
public:
    explicit TileLayer(size_t tileCount) : slots_(tileCount), stored_(tileCount, 0), used_(tileCount, 0) {}

    size_t tileCount() const { return slots_.size(); }
    TileSlot slot(size_t tile) const { return slots_[tile]; }
    bool has(size_t tile) const { return slots_[tile].valid() || stored_[tile] != 0; }
    bool resident(size_t tile) const { return slots_[tile].valid(); }
    void set(size_t tile, TileSlot slot) { slots_[tile] = slot; }

    /// Entfernt den Atlasplatz und gibt ihn zurück (ungültig, wenn keiner belegt war).
    TileSlot take(size_t tile);

    /// Kennung der Kopie in der Ablage, 0 = keine. Wer das Tile beschreibt, muss sie vorher verwerfen.
    int64_t stored(size_t tile) const { return stored_[tile]; }
    void setStored(size_t tile, int64_t id) { stored_[tile] = id; }

    /// Zuletzt gebraucht (Zähler des Renderers), für die Auswahl beim Auslagern.
    uint64_t lastUse(size_t tile) const { return used_[tile]; }
    void touch(size_t tile, uint64_t clock) const { used_[tile] = clock; }
    /// Der Inhalt liegt jetzt (auch) im Atlas; ändert das Dargestellte nicht, daher auch für konstante Ebenen.
    void load(size_t tile, TileSlot slot) const { slots_[tile] = slot; }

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
    bool faded = false;        ///< nur Anzeige: opacity durch Durchpausen gesenkt
    bool tinted = false;       ///< nur Anzeige: Farbe durch tint ersetzen (Zwiebelhaut)
    std::array<float, 3> tint{0.0f, 0.0f, 0.0f};
    std::shared_ptr<const AdjustParams> filter;  ///< nur Filterebenen; ohne (unbekannter Filter) wirkungslos

private:
    mutable std::vector<TileSlot> slots_;
    std::vector<int64_t> stored_;
    mutable std::vector<uint64_t> used_;
};

}  // namespace atelier

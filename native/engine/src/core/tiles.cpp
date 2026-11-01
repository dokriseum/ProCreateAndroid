#include "atelier/tiles.h"

#include <algorithm>
#include <cmath>

namespace atelier {

namespace {

int32_t tilesFor(int32_t pixels) {
    return std::max(1, (pixels + TileGrid::kTileSize - 1) / TileGrid::kTileSize);
}

}  // namespace

TileGrid::TileGrid(SurfaceSize canvas)
    : canvas_(canvas), columns_(tilesFor(canvas.width)), rows_(tilesFor(canvas.height)) {}

rhi::Rect TileGrid::tileRect(size_t tile) const {
    const int32_t col = static_cast<int32_t>(tile % static_cast<size_t>(columns_));
    const int32_t row = static_cast<int32_t>(tile / static_cast<size_t>(columns_));
    const int32_t x = col * kTileSize;
    const int32_t y = row * kTileSize;
    const int32_t w = std::min(kTileSize, canvas_.width - x);
    const int32_t h = std::min(kTileSize, canvas_.height - y);
    return {static_cast<float>(x), static_cast<float>(y), static_cast<float>(w), static_cast<float>(h)};
}

std::vector<size_t> TileGrid::tilesIn(const rhi::Rect& rect) const {
    std::vector<size_t> tiles;
    if (rect.isEmpty()) {
        return tiles;
    }
    // Halboffene Intervalle: ein Rechteck, das genau an einer Tile-Grenze endet, berührt das nächste nicht.
    const auto first = [](float v) { return static_cast<int32_t>(std::floor(v / kTileSize)); };
    const auto last = [](float v) { return static_cast<int32_t>(std::ceil(v / kTileSize)) - 1; };
    const int32_t c0 = std::max(0, first(rect.x));
    const int32_t r0 = std::max(0, first(rect.y));
    const int32_t c1 = std::min(columns_ - 1, last(rect.x + rect.width));
    const int32_t r1 = std::min(rows_ - 1, last(rect.y + rect.height));
    for (int32_t r = r0; r <= r1; ++r) {
        for (int32_t c = c0; c <= c1; ++c) {
            tiles.push_back(static_cast<size_t>(r) * static_cast<size_t>(columns_) + static_cast<size_t>(c));
        }
    }
    return tiles;
}

TileSlot TileAtlas::allocate() {
    if (free_.empty()) {
        // Neue Seite; Plätze absteigend ablegen, damit sie in aufsteigender Reihenfolge vergeben werden.
        for (int32_t i = kSlotsPerPage - 1; i >= 0; --i) {
            free_.push_back({pageCount_, i});
        }
        ++pageCount_;
    }
    const TileSlot slot = free_.back();
    free_.pop_back();
    ++used_;
    return slot;
}

void TileAtlas::release(TileSlot slot) {
    if (!slot.valid()) {
        return;
    }
    free_.push_back(slot);
    --used_;
}

rhi::Rect TileAtlas::slotRect(TileSlot slot) {
    const int32_t col = slot.index % kSlotsPerRow;
    const int32_t row = slot.index / kSlotsPerRow;
    const auto size = static_cast<float>(TileGrid::kTileSize);
    return {static_cast<float>(col) * size, static_cast<float>(row) * size, size, size};
}

TileSlot TileLayer::take(size_t tile) {
    const TileSlot slot = slots_[tile];
    slots_[tile] = {};
    return slot;
}

std::vector<size_t> TileLayer::allocatedTiles() const {
    std::vector<size_t> tiles;
    for (size_t i = 0; i < slots_.size(); ++i) {
        if (slots_[i].valid()) tiles.push_back(i);
    }
    return tiles;
}

size_t TileLayer::allocatedCount() const {
    return static_cast<size_t>(std::count_if(slots_.begin(), slots_.end(), [](const TileSlot& s) { return s.valid(); }));
}

}  // namespace atelier

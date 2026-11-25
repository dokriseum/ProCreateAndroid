// Zuschneiden und Größe ändern (Spec 06 §4) auf gespeicherten Tiles.

#include <gtest/gtest.h>

#include <vector>

#include "atelier/canvas_resize.h"
#include "atelier/tiles.h"

using atelier::CanvasResize;
using atelier::SurfaceSize;
using atelier::TileData;

namespace {

/// 300 × 300-Leinwand (2 × 2 Tiles) mit einem deckenden roten Quadrat bei (100..140, 100..140) in Ebene 7.
std::vector<TileData> square() {
    const atelier::TileGrid grid(SurfaceSize{300, 300});
    std::vector<TileData> out;
    for (size_t t = 0; t < grid.tileCount(); ++t) {
        const auto r = grid.tileRect(t);
        const auto w = static_cast<int32_t>(r.width), h = static_cast<int32_t>(r.height);
        std::vector<uint8_t> rgba(static_cast<size_t>(w * h * 4), 0);
        bool any = false;
        for (int32_t y = 0; y < h; ++y) {
            for (int32_t x = 0; x < w; ++x) {
                const float cx = r.x + static_cast<float>(x), cy = r.y + static_cast<float>(y);
                if (cx >= 100 && cx < 140 && cy >= 100 && cy < 140) {
                    uint8_t* p = rgba.data() + (y * w + x) * 4;
                    p[0] = 255;
                    p[3] = 255;
                    any = true;
                }
            }
        }
        if (any) out.push_back({7, static_cast<int32_t>(t), atelier::encodeTile(rgba.data(), w, h)});
    }
    return out;
}

/// Pixel (x, y) der Ebene 7 aus Tiles einer Leinwand der Größe size.
std::vector<uint8_t> pixel(const std::vector<TileData>& tiles, SurfaceSize size, int x, int y) {
    const atelier::TileGrid grid(size);
    for (const TileData& t : tiles) {
        const auto r = grid.tileRect(static_cast<size_t>(t.tile));
        if (x < r.x || y < r.y || x >= r.x + r.width || y >= r.y + r.height) continue;
        std::vector<uint8_t> rgba;
        const auto w = static_cast<int32_t>(r.width);
        if (!atelier::decodeTile(t.data, w, static_cast<int32_t>(r.height), rgba)) return {};
        const size_t i = (static_cast<size_t>(y - static_cast<int>(r.y)) * static_cast<size_t>(w) +
                          static_cast<size_t>(x - static_cast<int>(r.x))) * 4;
        return {rgba[i], rgba[i + 1], rgba[i + 2], rgba[i + 3]};
    }
    return {0, 0, 0, 0};
}

}  // namespace

TEST(CanvasResize, ZuschneidenVerschiebtOhneUnschaerfe) {
    // Ausschnitt ab (80, 90), 100 × 60: das Quadrat liegt danach bei (20..60, 10..50).
    CanvasResize resize;
    resize.from = {300, 300};
    resize.to = {100, 60};
    resize.toOld = {1, 0, 0, 1, 80, 90};
    resize.interpolation = 1;
    const auto out = resizeTiles(square(), resize);
    EXPECT_EQ(pixel(out, resize.to, 20, 10), (std::vector<uint8_t>{255, 0, 0, 255}));
    EXPECT_EQ(pixel(out, resize.to, 59, 49), (std::vector<uint8_t>{255, 0, 0, 255}));
    EXPECT_EQ(pixel(out, resize.to, 60, 49)[3], 0);
    EXPECT_EQ(pixel(out, resize.to, 19, 10)[3], 0);
    EXPECT_EQ(out.size(), 1u) << "nur ein Tile hat Inhalt";
}

TEST(CanvasResize, ErweiternLaesstNeueFlaecheLeer) {
    CanvasResize resize;
    resize.from = {300, 300};
    resize.to = {600, 300};
    resize.toOld = {1, 0, 0, 1, -300, 0};  // alte Leinwand rechts
    resize.interpolation = 0;
    const auto out = resizeTiles(square(), resize);
    EXPECT_EQ(pixel(out, resize.to, 420, 120)[3], 255);
    EXPECT_EQ(pixel(out, resize.to, 120, 120)[3], 0);
}

TEST(CanvasResize, NeuBerechnenSkaliertDenInhalt) {
    // Halbe Größe: das Quadrat wird 20 × 20 bei (50..70).
    CanvasResize resize;
    resize.from = {300, 300};
    resize.to = {150, 150};
    resize.toOld = {2, 0, 0, 2, 0, 0};
    resize.interpolation = 1;
    const auto out = resizeTiles(square(), resize);
    EXPECT_EQ(pixel(out, resize.to, 60, 60)[3], 255);
    EXPECT_EQ(pixel(out, resize.to, 45, 60)[3], 0);
    EXPECT_EQ(pixel(out, resize.to, 75, 60)[3], 0);
}

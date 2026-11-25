#include "atelier/canvas_resize.h"

#include <algorithm>
#include <map>

#include "atelier/sampling.h"
#include "atelier/tiles.h"

namespace atelier {

std::vector<TileData> resizeTiles(const std::vector<TileData>& tiles, const CanvasResize& resize) {
    std::vector<TileData> out;
    if (resize.from.isEmpty() || resize.to.isEmpty()) return out;
    const TileGrid oldGrid(resize.from);
    const TileGrid newGrid(resize.to);
    // Je Ebene: altes Bild zusammensetzen, dann jedes neue Tile abtasten.
    std::map<int64_t, std::vector<const TileData*>> byLayer;
    for (const TileData& t : tiles) byLayer[t.layer].push_back(&t);
    const auto oldWidth = static_cast<size_t>(resize.from.width);
    std::vector<uint8_t> canvas;
    std::vector<uint8_t> rgba;
    for (const auto& [layer, list] : byLayer) {
        canvas.assign(oldWidth * static_cast<size_t>(resize.from.height) * 4, 0);
        for (const TileData* t : list) {
            if (t->tile < 0 || static_cast<size_t>(t->tile) >= oldGrid.tileCount() || t->data.empty()) continue;
            const rhi::Rect r = oldGrid.tileRect(static_cast<size_t>(t->tile));
            const auto w = static_cast<int32_t>(r.width), h = static_cast<int32_t>(r.height);
            if (!decodeTile(t->data, w, h, rgba)) continue;
            for (int32_t y = 0; y < h; ++y) {
                std::copy_n(rgba.begin() + static_cast<std::ptrdiff_t>(y) * w * 4, static_cast<size_t>(w) * 4,
                            canvas.begin() + static_cast<std::ptrdiff_t>(((static_cast<size_t>(r.y) + y) * oldWidth +
                                                                          static_cast<size_t>(r.x)) * 4));
            }
        }
        const Sampler sampler{canvas.data(), nullptr, resize.from.width, resize.from.height};
        float sample[4];
        for (size_t tile = 0; tile < newGrid.tileCount(); ++tile) {
            const rhi::Rect r = newGrid.tileRect(tile);
            const auto w = static_cast<size_t>(r.width), h = static_cast<size_t>(r.height);
            rgba.assign(w * h * 4, 0);
            bool any = false;
            for (size_t y = 0; y < h; ++y) {
                for (size_t x = 0; x < w; ++x) {
                    const float px = r.x + static_cast<float>(x) + 0.5f;
                    const float py = r.y + static_cast<float>(y) + 0.5f;
                    sampler.sample(resize.toOld.mapX(px, py), resize.toOld.mapY(px, py), resize.interpolation, sample);
                    uint8_t* d = rgba.data() + (y * w + x) * 4;
                    for (int c = 0; c < 4; ++c) d[c] = static_cast<uint8_t>(std::lround(std::clamp(sample[c], 0.0f, 255.0f)));
                    any = any || d[3] != 0;
                }
            }
            if (!any) continue;
            out.push_back({layer, static_cast<int32_t>(tile), encodeTile(rgba.data(), static_cast<int32_t>(w), static_cast<int32_t>(h))});
        }
    }
    return out;
}

}  // namespace atelier

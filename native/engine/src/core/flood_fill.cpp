#include "atelier/flood_fill.h"

#include <algorithm>
#include <cmath>
#include <utility>

namespace atelier {

float pixelDistance(const uint8_t* a, const uint8_t* b) {
    float sum = 0.0f;
    for (int c = 0; c < 4; ++c) {
        const float d = static_cast<float>(a[c]) - static_cast<float>(b[c]);
        sum += d * d;
    }
    return std::sqrt(sum) / (2.0f * 255.0f);  // größter Abstand: alle vier Kanäle 0 ↔ 255
}

FillMask floodFill(const uint8_t* rgba, int32_t width, int32_t height, int32_t x, int32_t y, float threshold) {
    FillMask mask;
    if (rgba == nullptr || x < 0 || y < 0 || x >= width || y >= height) return mask;
    mask.width = width;
    mask.height = height;
    mask.cells.assign(static_cast<size_t>(width) * static_cast<size_t>(height), 0);
    const float limit = std::clamp(threshold, 0.0f, kMaxFillThreshold);
    uint8_t seed[4];
    std::copy_n(rgba + (static_cast<size_t>(y) * width + x) * 4, 4, seed);
    const auto accepts = [&](int32_t px, int32_t py) {
        const size_t i = static_cast<size_t>(py) * width + px;
        return mask.cells[i] == 0 && pixelDistance(rgba + i * 4, seed) <= limit;
    };

    // Scanline: Spannen einer Zeile füllen und die Nachbarzeilen als neue Startpunkte vormerken.
    std::vector<std::pair<int32_t, int32_t>> stack{{x, y}};
    while (!stack.empty()) {
        auto [sx, sy] = stack.back();
        stack.pop_back();
        if (!accepts(sx, sy)) continue;
        int32_t l = sx;
        int32_t r = sx;
        while (l > 0 && accepts(l - 1, sy)) --l;
        while (r < width - 1 && accepts(r + 1, sy)) ++r;
        uint8_t* row = &mask.cells[static_cast<size_t>(sy) * width];
        std::fill(row + l, row + r + 1, FillMask::kArea);
        for (int32_t ny : {sy - 1, sy + 1}) {
            if (ny < 0 || ny >= height) continue;
            bool inSpan = false;
            for (int32_t px = l; px <= r; ++px) {
                const bool ok = accepts(px, ny);
                if (ok && !inSpan) stack.emplace_back(px, ny);
                inSpan = ok;
            }
        }
    }

    // Saum: unberührte Nachbarn (8er) der Fläche.
    mask.left = width;
    mask.top = height;
    mask.right = 0;
    mask.bottom = 0;
    for (int32_t py = 0; py < height; ++py) {
        for (int32_t px = 0; px < width; ++px) {
            if (mask.cells[static_cast<size_t>(py) * width + px] != FillMask::kArea) continue;
            for (int32_t dy = -1; dy <= 1; ++dy) {
                for (int32_t dx = -1; dx <= 1; ++dx) {
                    const int32_t nx = px + dx;
                    const int32_t ny = py + dy;
                    if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                    uint8_t& cell = mask.cells[static_cast<size_t>(ny) * width + nx];
                    if (cell == 0) cell = FillMask::kEdge;
                }
            }
            mask.left = std::min(mask.left, std::max(0, px - 1));
            mask.top = std::min(mask.top, std::max(0, py - 1));
            mask.right = std::max(mask.right, std::min(width, px + 2));
            mask.bottom = std::max(mask.bottom, std::min(height, py + 2));
        }
    }
    if (mask.right <= mask.left) mask.left = mask.top = mask.right = mask.bottom = 0;
    return mask;
}

namespace {

/// Farbabstand ohne Deckung: beide Pixel entmultipliziert, euklidisch in RGB, 0 … 1.
float colorDistance(const uint8_t* a, const uint8_t* b) {
    float sum = 0.0f;
    for (int c = 0; c < 3; ++c) {
        const float va = static_cast<float>(a[c]) * 255.0f / static_cast<float>(a[3]);
        const float vb = static_cast<float>(b[c]) * 255.0f / static_cast<float>(b[3]);
        const float d = va - vb;
        sum += d * d;
    }
    return std::sqrt(sum) / (std::sqrt(3.0f) * 255.0f);
}

}  // namespace

FillMask recolorMask(const uint8_t* rgba, int32_t width, int32_t height, int32_t x, int32_t y, float threshold) {
    FillMask mask;
    if (rgba == nullptr || x < 0 || y < 0 || x >= width || y >= height) return mask;
    const size_t start = static_cast<size_t>(y) * width + x;
    if (rgba[start * 4 + 3] == 0) return mask;
    mask.width = width;
    mask.height = height;
    mask.cells.assign(static_cast<size_t>(width) * static_cast<size_t>(height), 0);
    const float limit = std::clamp(threshold, 0.0f, kMaxFillThreshold);
    uint8_t seed[4];
    std::copy_n(rgba + start * 4, 4, seed);
    const auto accepts = [&](int32_t px, int32_t py) {
        const size_t i = static_cast<size_t>(py) * width + px;
        return mask.cells[i] == 0 && rgba[i * 4 + 3] != 0 && colorDistance(rgba + i * 4, seed) <= limit;
    };
    mask.left = width;
    mask.top = height;
    mask.right = 0;
    mask.bottom = 0;
    std::vector<std::pair<int32_t, int32_t>> stack{{x, y}};
    while (!stack.empty()) {
        auto [sx, sy] = stack.back();
        stack.pop_back();
        if (!accepts(sx, sy)) continue;
        int32_t l = sx;
        int32_t r = sx;
        while (l > 0 && accepts(l - 1, sy)) --l;
        while (r < width - 1 && accepts(r + 1, sy)) ++r;
        uint8_t* row = &mask.cells[static_cast<size_t>(sy) * width];
        std::fill(row + l, row + r + 1, FillMask::kArea);
        mask.left = std::min(mask.left, l);
        mask.right = std::max(mask.right, r + 1);
        mask.top = std::min(mask.top, sy);
        mask.bottom = std::max(mask.bottom, sy + 1);
        for (int32_t ny : {sy - 1, sy + 1}) {
            if (ny < 0 || ny >= height) continue;
            bool inSpan = false;
            for (int32_t px = l; px <= r; ++px) {
                const bool ok = accepts(px, ny);
                if (ok && !inSpan) stack.emplace_back(px, ny);
                inSpan = ok;
            }
        }
    }
    if (mask.right <= mask.left) mask.left = mask.top = mask.right = mask.bottom = 0;
    return mask;
}

void applyRecolor(uint8_t* rgba, const FillMask& mask, const uint8_t rgb[3]) {
    if (mask.empty()) return;
    for (int32_t py = mask.top; py < mask.bottom; ++py) {
        for (int32_t px = mask.left; px < mask.right; ++px) {
            const size_t i = static_cast<size_t>(py) * mask.width + px;
            if (mask.cells[i] != FillMask::kArea) continue;
            uint8_t* p = rgba + i * 4;
            for (int c = 0; c < 3; ++c) p[c] = static_cast<uint8_t>((rgb[c] * p[3] + 127) / 255);
        }
    }
}

void applyFill(uint8_t* rgba, const FillMask& mask, const uint8_t color[4]) {
    if (mask.empty()) return;
    for (int32_t py = mask.top; py < mask.bottom; ++py) {
        for (int32_t px = mask.left; px < mask.right; ++px) {
            const size_t i = static_cast<size_t>(py) * mask.width + px;
            uint8_t* p = rgba + i * 4;
            if (mask.cells[i] == FillMask::kArea) {
                std::copy_n(color, 4, p);
            } else if (mask.cells[i] == FillMask::kEdge) {
                // Hinter das Vorhandene: p + Farbe · (1 − Deckung von p).
                const int keep = 255 - p[3];
                for (int c = 0; c < 4; ++c) p[c] = static_cast<uint8_t>(p[c] + (color[c] * keep + 127) / 255);
            }
        }
    }
}

}  // namespace atelier

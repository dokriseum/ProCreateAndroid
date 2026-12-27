#include "atelier/paper.h"

#include <algorithm>
#include <array>
#include <cmath>

namespace atelier {

namespace {

/// Weichste und härteste Breite des Übergangs um die Schwelle (Anteil der vollen Höhe).
constexpr float kSoftEdge = 0.5f;
constexpr float kHardEdge = 0.03f;

/// Anteile, mit denen Quellpixel in Zielpixel einer Zeile eingehen (Zeilen und Spalten getrennt).
struct Weights {
    std::vector<int32_t> first;  // je Zielpixel: Beginn in index/weight
    std::vector<int32_t> index;
    std::vector<float> weight;
};

Weights weightsFor(int32_t source, int32_t target) {
    Weights w;
    const float step = static_cast<float>(source) / static_cast<float>(target);
    // Verkleinern mittelt über alle Quellpixel, Vergrößern mischt die beiden nächsten.
    const float reach = std::max(step, 1.0f);
    for (int32_t i = 0; i < target; ++i) {
        w.first.push_back(static_cast<int32_t>(w.index.size()));
        const float center = (static_cast<float>(i) + 0.5f) * step - 0.5f;
        float sum = 0.0f;
        const size_t begin = w.weight.size();
        for (auto s = static_cast<int32_t>(std::floor(center - reach)); s <= static_cast<int32_t>(std::ceil(center + reach)); ++s) {
            const float weight = 1.0f - std::abs(static_cast<float>(s) - center) / reach;
            if (weight <= 0.0f) continue;
            w.index.push_back(((s % source) + source) % source);
            w.weight.push_back(weight);
            sum += weight;
        }
        for (size_t k = begin; k < w.weight.size(); ++k) w.weight[k] /= sum;
    }
    w.first.push_back(static_cast<int32_t>(w.index.size()));
    return w;
}

int32_t tileSide(int32_t source, float scale) {
    const float side = std::round(static_cast<float>(source) * std::max(scale, 0.0f));
    return static_cast<int32_t>(std::clamp(side, 1.0f, static_cast<float>(kMaxPaperTile)));
}

}  // namespace

BrushImage scalePaper(const BrushImage& image, float scale) {
    if (!image.valid()) return {};
    BrushImage out;
    out.width = tileSide(image.width, scale);
    out.height = tileSide(image.height, scale);
    if (out.width == image.width && out.height == image.height) return image;

    const auto width = static_cast<size_t>(out.width);
    const Weights across = weightsFor(image.width, out.width);
    const Weights down = weightsFor(image.height, out.height);
    std::vector<float> rows(width * static_cast<size_t>(image.height));
    for (size_t y = 0; y < static_cast<size_t>(image.height); ++y) {
        const uint8_t* source = image.gray.data() + y * static_cast<size_t>(image.width);
        for (size_t x = 0; x < width; ++x) {
            float sum = 0.0f;
            for (auto k = static_cast<size_t>(across.first[x]); k < static_cast<size_t>(across.first[x + 1]); ++k) {
                sum += across.weight[k] * static_cast<float>(source[across.index[k]]);
            }
            rows[y * width + x] = sum;
        }
    }
    out.gray.resize(width * static_cast<size_t>(out.height));
    std::vector<float> line(width);
    for (size_t y = 0; y < static_cast<size_t>(out.height); ++y) {
        std::fill(line.begin(), line.end(), 0.0f);
        for (auto k = static_cast<size_t>(down.first[y]); k < static_cast<size_t>(down.first[y + 1]); ++k) {
            const float* source = rows.data() + static_cast<size_t>(down.index[k]) * width;
            for (size_t x = 0; x < width; ++x) line[x] += down.weight[k] * source[x];
        }
        for (size_t x = 0; x < width; ++x) {
            out.gray[y * width + x] = static_cast<uint8_t>(std::clamp(std::lround(line[x]), 0L, 255L));
        }
    }
    return out;
}

BrushImage paperLimit(const BrushImage& heights, float strength, float tooth) {
    if (!heights.valid()) return {};
    double sum = 0.0;
    for (uint8_t v : heights.gray) sum += v;
    const float middle = static_cast<float>(sum / static_cast<double>(heights.gray.size()) / 255.0);
    const float amount = std::clamp(strength, 0.0f, 1.0f);
    const float hard = std::clamp(tooth, 0.0f, 1.0f);
    const float edge = kSoftEdge + (kHardEdge - kSoftEdge) * hard;
    std::array<uint8_t, 256> table{};
    for (size_t v = 0; v < table.size(); ++v) {
        const float height = static_cast<float>(v) / 255.0f;
        const float t = std::clamp((height - (middle - edge)) / (2.0f * edge), 0.0f, 1.0f);
        const float stepped = t * t * (3.0f - 2.0f * t);
        const float taken = height + (stepped - height) * std::min(1.0f, hard * 2.0f);
        table[v] = static_cast<uint8_t>(std::lround((1.0f - amount * (1.0f - taken)) * 255.0f));
    }
    BrushImage out = heights;
    for (uint8_t& v : out.gray) v = table[v];
    return out;
}

}  // namespace atelier

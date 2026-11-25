#pragma once

// Abtasten eines RGBA8-Bilds (premultiplied, Zeile 0 oben) an Gleitkomma-Koordinaten: Transformieren (Spec 06 §2) und
// Zuschneiden/Größe ändern (Spec 06 §4) rechnen damit vom Original.

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace atelier {

/// Probe des Originals (RGBA8 premultiplied, ganze Leinwand) an (x, y) in Leinwandpixeln, abgeschwächt mit der Auswahl
/// sel (leer = alles). Außerhalb transparent. interpolation: 0 nächster Nachbar, 1 bilinear, 2 bikubisch.
struct Sampler {
    const uint8_t* rgba;
    const uint8_t* sel;
    int32_t width;
    int32_t height;

    void texel(int32_t x, int32_t y, float* out) const {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            out[0] = out[1] = out[2] = out[3] = 0.0f;
            return;
        }
        const size_t i = static_cast<size_t>(y) * static_cast<size_t>(width) + static_cast<size_t>(x);
        const float s = sel != nullptr ? static_cast<float>(sel[i]) / 255.0f : 1.0f;
        for (int c = 0; c < 4; ++c) out[c] = static_cast<float>(rgba[i * 4 + c]) * s;
    }

    void sample(float x, float y, int interpolation, float* out) const {
        out[0] = out[1] = out[2] = out[3] = 0.0f;
        if (interpolation == 0) {
            texel(static_cast<int32_t>(std::floor(x)), static_cast<int32_t>(std::floor(y)), out);
            return;
        }
        const float fx = x - 0.5f, fy = y - 0.5f;
        const auto x0 = static_cast<int32_t>(std::floor(fx));
        const auto y0 = static_cast<int32_t>(std::floor(fy));
        const float tx = fx - static_cast<float>(x0), ty = fy - static_cast<float>(y0);
        float t[4];
        if (interpolation == 1) {
            const float w[4] = {(1 - tx) * (1 - ty), tx * (1 - ty), (1 - tx) * ty, tx * ty};
            const int32_t dx[4] = {0, 1, 0, 1}, dy[4] = {0, 0, 1, 1};
            for (int k = 0; k < 4; ++k) {
                if (w[k] == 0.0f) continue;
                texel(x0 + dx[k], y0 + dy[k], t);
                for (int c = 0; c < 4; ++c) out[c] += t[c] * w[k];
            }
            return;
        }
        // Bikubisch (Catmull-Rom), danach auf gültiges premultiplied begrenzen.
        const auto cubic = [](float v) {
            const float a = std::abs(v);
            if (a < 1) return 1.5f * a * a * a - 2.5f * a * a + 1;
            if (a < 2) return -0.5f * a * a * a + 2.5f * a * a - 4 * a + 2;
            return 0.0f;
        };
        for (int j = -1; j <= 2; ++j) {
            const float wy = cubic(static_cast<float>(j) - ty);
            for (int i = -1; i <= 2; ++i) {
                const float w = cubic(static_cast<float>(i) - tx) * wy;
                if (w == 0.0f) continue;
                texel(x0 + i, y0 + j, t);
                for (int c = 0; c < 4; ++c) out[c] += t[c] * w;
            }
        }
        out[3] = std::clamp(out[3], 0.0f, 255.0f);
        for (int c = 0; c < 3; ++c) out[c] = std::clamp(out[c], 0.0f, out[3]);
    }
};

}  // namespace atelier

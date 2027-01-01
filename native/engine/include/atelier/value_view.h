#pragma once

// Werteansicht (Spec 13 §2.2): Farben als Helligkeitsstufen nach Leuchtdichte. Dieselbe Rechnung steht in
// shaders/quad.glsl (uValue).

#include <algorithm>

#include "atelier/color_proof.h"
#include "atelier/rhi/rhi.h"

namespace atelier {

/// Graustufe 0..1 (sRGB-kodiert) einer nicht premultiplizierten sRGB-Farbe; contrast spreizt um das mittlere Grau.
inline float valueOf(const rhi::Color& color, float contrast) {
    const auto linear = [](float v) { return srgbToLinear(std::clamp(v, 0.0f, 1.0f)); };
    const float y = 0.2126f * linear(color.r) + 0.7152f * linear(color.g) + 0.0722f * linear(color.b);
    return std::clamp((linearToSrgb(y) - 0.5f) * contrast + 0.5f, 0.0f, 1.0f);
}

}  // namespace atelier

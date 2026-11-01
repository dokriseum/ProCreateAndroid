#include "atelier/blend.h"

#include <algorithm>
#include <cmath>

namespace atelier {

namespace {

using Rgb = std::array<float, 3>;

// --- Separierbare Mischfunktionen pro Kanal (cb: Hintergrund, cs: Quelle) ---

float colorBurn(float cb, float cs) {
    if (cb >= 1.0f) return 1.0f;
    if (cs <= 0.0f) return 0.0f;
    return 1.0f - std::min(1.0f, (1.0f - cb) / cs);
}

float colorDodge(float cb, float cs) {
    if (cb <= 0.0f) return 0.0f;
    if (cs >= 1.0f) return 1.0f;
    return std::min(1.0f, cb / (1.0f - cs));
}

float screen(float cb, float cs) { return cb + cs - cb * cs; }

float hardLight(float cb, float cs) {
    return cs <= 0.5f ? cb * 2.0f * cs : screen(cb, 2.0f * cs - 1.0f);
}

float softLight(float cb, float cs) {
    if (cs <= 0.5f) {
        return cb - (1.0f - 2.0f * cs) * cb * (1.0f - cb);
    }
    const float d = cb <= 0.25f ? ((16.0f * cb - 12.0f) * cb + 4.0f) * cb : std::sqrt(cb);
    return cb + (2.0f * cs - 1.0f) * (d - cb);
}

float vividLight(float cb, float cs) {
    return cs <= 0.5f ? colorBurn(cb, 2.0f * cs) : colorDodge(cb, 2.0f * (cs - 0.5f));
}

float pinLight(float cb, float cs) {
    return cs <= 0.5f ? std::min(cb, 2.0f * cs) : std::max(cb, 2.0f * cs - 1.0f);
}

float divide(float cb, float cs) {
    if (cs <= 0.0f) return cb <= 0.0f ? 0.0f : 1.0f;
    return std::min(1.0f, cb / cs);
}

float separable(BlendMode mode, float cb, float cs) {
    switch (mode) {
        case BlendMode::Normal: return cs;
        case BlendMode::Multiply: return cb * cs;
        case BlendMode::Darken:
        case BlendMode::Shade: return std::min(cb, cs);
        case BlendMode::ColorBurn: return colorBurn(cb, cs);
        case BlendMode::LinearBurn: return std::max(0.0f, cb + cs - 1.0f);
        case BlendMode::Lighten: return std::max(cb, cs);
        case BlendMode::Screen: return screen(cb, cs);
        case BlendMode::ColorDodge: return colorDodge(cb, cs);
        case BlendMode::LinearDodge: return std::min(1.0f, cb + cs);
        case BlendMode::Overlay: return hardLight(cs, cb);  // Hartes Licht mit vertauschten Rollen
        case BlendMode::SoftLight: return softLight(cb, cs);
        case BlendMode::HardLight: return hardLight(cb, cs);
        case BlendMode::VividLight: return vividLight(cb, cs);
        case BlendMode::LinearLight: return std::clamp(cb + 2.0f * cs - 1.0f, 0.0f, 1.0f);
        case BlendMode::PinLight: return pinLight(cb, cs);
        case BlendMode::HardMix: return cb + cs >= 1.0f ? 1.0f : 0.0f;
        case BlendMode::Difference: return std::fabs(cb - cs);
        case BlendMode::Exclusion: return cb + cs - 2.0f * cb * cs;
        case BlendMode::Subtract: return std::max(0.0f, cb - cs);
        case BlendMode::Divide: return divide(cb, cs);
        default: return cs;
    }
}

// --- Nicht separierbare Hilfsfunktionen (W3C §10.2) ---

float lum(const Rgb& c) { return 0.3f * c[0] + 0.59f * c[1] + 0.11f * c[2]; }

// W3C setzt l > n bzw. x > l voraus; bei fast gleichen Kanälen würde 0/0 entstehen. Dann ist die Farbe grau:
// alle Kanäle auf l (gilt identisch im Shader).
Rgb clipColor(Rgb c) {
    const float l = lum(c);
    const float n = std::min({c[0], c[1], c[2]});
    const float x = std::max({c[0], c[1], c[2]});
    for (float& v : c) {
        if (n < 0.0f) v = l - n > 1e-6f ? l + (v - l) * l / (l - n) : l;
        if (x > 1.0f) v = x - l > 1e-6f ? l + (v - l) * (1.0f - l) / (x - l) : l;
    }
    return c;
}

Rgb setLum(const Rgb& c, float l) {
    const float d = l - lum(c);
    return clipColor({c[0] + d, c[1] + d, c[2] + d});
}

float sat(const Rgb& c) { return std::max({c[0], c[1], c[2]}) - std::min({c[0], c[1], c[2]}); }

Rgb setSat(const Rgb& c, float s) {
    // Größten Kanal auf s, kleinsten auf 0, mittleren proportional; gleiche Kanäle bleiben gleich.
    const float mx = std::max({c[0], c[1], c[2]});
    const float mn = std::min({c[0], c[1], c[2]});
    Rgb out{0.0f, 0.0f, 0.0f};
    if (mx > mn) {
        for (int i = 0; i < 3; ++i) out[i] = (c[i] - mn) * s / (mx - mn);
    }
    return out;
}

}  // namespace

Rgb blendColors(BlendMode mode, Rgb cb, Rgb cs) {
    switch (mode) {
        case BlendMode::DarkerColor: return lum(cs) < lum(cb) ? cs : cb;
        case BlendMode::LighterColor: return lum(cs) > lum(cb) ? cs : cb;
        case BlendMode::Hue: return setLum(setSat(cs, sat(cb)), lum(cb));
        case BlendMode::Saturation: return setLum(setSat(cb, sat(cs)), lum(cb));
        case BlendMode::Color: return setLum(cs, lum(cb));
        case BlendMode::Luminosity: return setLum(cb, lum(cs));
        default: return {separable(mode, cb[0], cs[0]), separable(mode, cb[1], cs[1]), separable(mode, cb[2], cs[2])};
    }
}

Rgba composite(BlendMode mode, Rgba source, Rgba backdrop, float opacity) {
    const float o = std::clamp(opacity, 0.0f, 1.0f);
    const Rgba s{source.r * o, source.g * o, source.b * o, source.a * o};
    const float as = s.a;
    const float ab = backdrop.a;
    // Nicht premultiplizierte Farben für die Mischfunktion; ohne Deckung ist die Farbe beliebig (hier schwarz).
    const auto unpremultiply = [](const Rgba& c) {
        return c.a > 0.0f ? Rgb{c.r / c.a, c.g / c.a, c.b / c.a} : Rgb{0.0f, 0.0f, 0.0f};
    };
    // Die Mischfunktion zählt nur, wo Quelle und Hintergrund beide decken; sonst nicht auswerten
    // (vermeidet, dass ein undefiniertes Ergebnis über 0 · NaN durchschlägt).
    const Rgb mixed = as > 0.0f && ab > 0.0f ? blendColors(mode, unpremultiply(backdrop), unpremultiply(s))
                                             : Rgb{0.0f, 0.0f, 0.0f};
    Rgba out;
    out.r = s.r * (1.0f - ab) + backdrop.r * (1.0f - as) + as * ab * mixed[0];
    out.g = s.g * (1.0f - ab) + backdrop.g * (1.0f - as) + as * ab * mixed[1];
    out.b = s.b * (1.0f - ab) + backdrop.b * (1.0f - as) + as * ab * mixed[2];
    out.a = as + ab * (1.0f - as);
    return out;
}

std::array<uint8_t, 4> composite8(BlendMode mode, std::array<uint8_t, 4> source, std::array<uint8_t, 4> backdrop,
                                  float opacity) {
    const auto toFloat = [](const std::array<uint8_t, 4>& p) {
        return Rgba{p[0] / 255.0f, p[1] / 255.0f, p[2] / 255.0f, p[3] / 255.0f};
    };
    const Rgba c = composite(mode, toFloat(source), toFloat(backdrop), opacity);
    const auto toByte = [](float v) { return static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, 1.0f) * 255.0f)); };
    return {toByte(c.r), toByte(c.g), toByte(c.b), toByte(c.a)};
}

const char* blendModeId(BlendMode mode) {
    static constexpr const char* kIds[kBlendModeCount] = {
        "normal",       "multiply",   "darken",      "shade",      "color-burn",   "linear-burn",  "darker-color",
        "lighten",      "screen",     "color-dodge", "linear-dodge", "lighter-color", "overlay",   "soft-light",
        "hard-light",   "vivid-light", "linear-light", "pin-light", "hard-mix",     "difference",   "exclusion",
        "subtract",     "divide",     "hue",         "saturation", "color",        "luminosity",
    };
    const auto index = static_cast<int32_t>(mode);
    return index >= 0 && index < kBlendModeCount ? kIds[index] : "unknown";
}

}  // namespace atelier

#include "atelier/adjust.h"

#include <algorithm>
#include <array>
#include <cmath>

namespace atelier {

namespace {

constexpr float kPi = 3.14159265358979f;

struct Area {
    int32_t x0, y0, x1, y1;  ///< halboffen
};

Area clip(const rhi::Rect& r, int32_t w, int32_t h) {
    Area a{static_cast<int32_t>(std::floor(r.x)), static_cast<int32_t>(std::floor(r.y)),
           static_cast<int32_t>(std::ceil(r.x + r.width)), static_cast<int32_t>(std::ceil(r.y + r.height))};
    a.x0 = std::clamp(a.x0, 0, w);
    a.x1 = std::clamp(a.x1, 0, w);
    a.y0 = std::clamp(a.y0, 0, h);
    a.y1 = std::clamp(a.y1, 0, h);
    return a;
}

uint8_t to8(float v) { return static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, 1.0f) * 255.0f)); }

float lum(float r, float g, float b) { return 0.3f * r + 0.59f * g + 0.11f * b; }

/// Farbfunktion je Pixel (nicht premultiplied, 0…1); Alpha bleibt.
template <typename F>
void perPixel(const std::vector<uint8_t>& src, std::vector<uint8_t>& dst, int32_t w, const Area& a, F f) {
    for (int32_t y = a.y0; y < a.y1; ++y) {
        for (int32_t x = a.x0; x < a.x1; ++x) {
            const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
            const uint8_t alpha = src[i + 3];
            if (alpha == 0) {
                for (int c = 0; c < 4; ++c) dst[i + c] = 0;
                continue;
            }
            const float al = alpha / 255.0f;
            float c[3] = {src[i] / 255.0f / al, src[i + 1] / 255.0f / al, src[i + 2] / 255.0f / al};
            for (float& v : c) v = std::clamp(v, 0.0f, 1.0f);
            f(c, x, y);
            for (int k = 0; k < 3; ++k) dst[i + k] = to8(std::clamp(c[k], 0.0f, 1.0f) * al);
            dst[i + 3] = alpha;
        }
    }
}

void rgbToHsv(const float* c, float& h, float& s, float& v) {
    const float mx = std::max({c[0], c[1], c[2]});
    const float mn = std::min({c[0], c[1], c[2]});
    v = mx;
    const float d = mx - mn;
    s = mx > 0.0f ? d / mx : 0.0f;
    if (d <= 0.0f) {
        h = 0.0f;
        return;
    }
    if (mx == c[0]) h = std::fmod((c[1] - c[2]) / d + 6.0f, 6.0f);
    else if (mx == c[1]) h = (c[2] - c[0]) / d + 2.0f;
    else h = (c[0] - c[1]) / d + 4.0f;
    h *= 60.0f;
}

void hsvToRgb(float h, float s, float v, float* c) {
    h = std::fmod(std::fmod(h, 360.0f) + 360.0f, 360.0f) / 60.0f;
    const int i = static_cast<int>(h) % 6;
    const float f = h - std::floor(h);
    const float p = v * (1 - s), q = v * (1 - s * f), t = v * (1 - s * (1 - f));
    const float table[6][3] = {{v, t, p}, {q, v, p}, {p, v, t}, {p, q, v}, {t, p, v}, {v, p, q}};
    for (int k = 0; k < 3; ++k) c[k] = table[i][k];
}

float sampleLut(const std::vector<float>& lut, size_t offset, size_t stride, float x) {
    const float pos = std::clamp(x, 0.0f, 1.0f) * 255.0f;
    const auto i = static_cast<size_t>(pos);
    const size_t j = std::min<size_t>(i + 1, 255);
    const float t = pos - static_cast<float>(i);
    return lut[offset + i * stride] * (1 - t) + lut[offset + j * stride] * t;
}

/// Kastenweichzeichner in eine Richtung auf Gleitkomma-RGBA (premultiplied), Radius r, im Ausschnitt [lo, hi).
void boxPass(std::vector<float>& data, int32_t w, int32_t h, int32_t r, bool horizontal, const Area& a) {
    std::vector<float> line;
    const int32_t count = horizontal ? a.y1 - a.y0 : a.x1 - a.x0;
    const int32_t length = horizontal ? w : h;
    line.resize(static_cast<size_t>(length) * 4);
    for (int32_t k = 0; k < count; ++k) {
        const int32_t fixed = (horizontal ? a.y0 : a.x0) + k;
        const auto at = [&](int32_t p) -> size_t {
            return horizontal ? (static_cast<size_t>(fixed) * static_cast<size_t>(w) + static_cast<size_t>(p)) * 4
                              : (static_cast<size_t>(p) * static_cast<size_t>(w) + static_cast<size_t>(fixed)) * 4;
        };
        for (int32_t p = 0; p < length; ++p) std::copy_n(data.begin() + static_cast<std::ptrdiff_t>(at(p)), 4, line.begin() + p * 4);
        float sum[4] = {0, 0, 0, 0};
        // Außerhalb der Leinwand transparent.
        for (int32_t p = -r; p <= r; ++p) {
            if (p < 0 || p >= length) continue;
            for (int c = 0; c < 4; ++c) sum[c] += line[static_cast<size_t>(p) * 4 + c];
        }
        const float scale = 1.0f / static_cast<float>(2 * r + 1);
        const int32_t lo = horizontal ? a.x0 : a.y0;
        const int32_t hi = horizontal ? a.x1 : a.y1;
        // Laufende Summe über die ganze Linie, geschrieben wird nur der Ausschnitt.
        for (int32_t p = 0; p < length; ++p) {
            if (p >= lo && p < hi) {
                for (int c = 0; c < 4; ++c) data[at(p) + c] = sum[c] * scale;
            }
            const int32_t add = p + r + 1, sub = p - r;
            for (int c = 0; c < 4; ++c) {
                if (add < length) sum[c] += line[static_cast<size_t>(add) * 4 + c];
                if (sub >= 0) sum[c] -= line[static_cast<size_t>(sub) * 4 + c];
            }
        }
    }
}

/// Gauß genähert durch drei Kastenpässe je Richtung; Ergebnis als Gleitkomma (premultiplied, 0…255).
std::vector<float> gaussian(const std::vector<uint8_t>& src, int32_t w, int32_t h, float radius, const Area& a) {
    std::vector<float> data(src.begin(), src.end());
    const int32_t r = std::max(1, static_cast<int32_t>(std::lround(radius / 1.73f)));
    // Zeilen über die ganze Höhe des Ausschnitts plus Reichweite, damit die Spalten richtige Werte lesen.
    const Area rows{a.x0, std::max(0, a.y0 - 3 * r), a.x1, std::min(h, a.y1 + 3 * r)};
    const Area wide{std::max(0, a.x0 - 3 * r), rows.y0, std::min(w, a.x1 + 3 * r), rows.y1};
    for (int n = 0; n < 3; ++n) boxPass(data, w, h, r, true, wide);
    for (int n = 0; n < 3; ++n) boxPass(data, w, h, r, false, wide);
    return data;
}

// Gradient Noise (Perlin) mit festen Gradienten aus einem Hash.
float fade(float t) { return t * t * t * (t * (t * 6 - 15) + 10); }

uint32_t hash(int32_t x, int32_t y, uint32_t seed) {
    uint32_t h = static_cast<uint32_t>(x) * 374761393u + static_cast<uint32_t>(y) * 668265263u + seed * 2246822519u;
    h = (h ^ (h >> 13)) * 1274126177u;
    return h ^ (h >> 16);
}

float gradient(int32_t ix, int32_t iy, float dx, float dy, uint32_t seed) {
    const float angle = static_cast<float>(hash(ix, iy, seed) & 0xFFFF) / 65536.0f * 2 * kPi;
    return std::cos(angle) * dx + std::sin(angle) * dy;
}

float perlin(float x, float y, uint32_t seed) {
    const auto x0 = static_cast<int32_t>(std::floor(x));
    const auto y0 = static_cast<int32_t>(std::floor(y));
    const float fx = x - static_cast<float>(x0), fy = y - static_cast<float>(y0);
    const float u = fade(fx), v = fade(fy);
    const float n00 = gradient(x0, y0, fx, fy, seed);
    const float n10 = gradient(x0 + 1, y0, fx - 1, fy, seed);
    const float n01 = gradient(x0, y0 + 1, fx, fy - 1, seed);
    const float n11 = gradient(x0 + 1, y0 + 1, fx - 1, fy - 1, seed);
    const float nx0 = n00 + (n10 - n00) * u;
    const float nx1 = n01 + (n11 - n01) * u;
    return nx0 + (nx1 - nx0) * v;  // etwa −0,7…0,7
}

float overlay(float base, float blend) {
    return base < 0.5f ? 2 * base * blend : 1 - 2 * (1 - base) * (1 - blend);
}

}  // namespace

float adjustReach(const AdjustParams& p) {
    switch (p.kind) {
        case AdjustKind::GaussianBlur: return std::max(0.0f, p.v[0]) * 1.8f + 2.0f;
        case AdjustKind::MotionBlur: return std::max(0.0f, p.v[0]) + 2.0f;
        case AdjustKind::Sharpen: return 4.0f;
        default: return 0.0f;
    }
}

void applyAdjustment(const std::vector<uint8_t>& src, std::vector<uint8_t>& dst, int32_t w, int32_t h,
                     const rhi::Rect& area, const AdjustParams& p) {
    const Area a = clip(area, w, h);
    if (a.x1 <= a.x0 || a.y1 <= a.y0) return;
    switch (p.kind) {
        case AdjustKind::HueSaturationBrightness: {
            const float hue = p.v[0], sat = std::clamp(p.v[1], -1.0f, 1.0f), bright = std::clamp(p.v[2], -1.0f, 1.0f);
            perPixel(src, dst, w, a, [&](float* c, int32_t, int32_t) {
                float hh, s, v;
                rgbToHsv(c, hh, s, v);
                hh += hue;
                s = std::clamp(sat >= 0 ? s + (1 - s) * sat * s : s * (1 + sat), 0.0f, 1.0f);
                v = std::clamp(bright >= 0 ? v + (1 - v) * bright : v * (1 + bright), 0.0f, 1.0f);
                hsvToRgb(hh, s, v, c);
            });
            break;
        }
        case AdjustKind::ColorBalance: {
            perPixel(src, dst, w, a, [&](float* c, int32_t, int32_t) {
                const float l = lum(c[0], c[1], c[2]);
                // Gewichte: Tiefen dunkel, Mitten in der Mitte, Lichter hell; zusammen höchstens 1.
                const float wShadow = std::clamp(1 - l * 2.5f, 0.0f, 1.0f);
                const float wHigh = std::clamp((l - 0.6f) * 2.5f, 0.0f, 1.0f);
                const float wMid = std::clamp(1 - std::abs(l - 0.5f) * 3.0f, 0.0f, 1.0f);
                for (int k = 0; k < 3; ++k) {
                    const float shift = (p.v[k] * wShadow + p.v[3 + k] * wMid + p.v[6 + k] * wHigh) * 0.5f;
                    // Positive Werte zum jeweiligen Kanal (Rot, Grün, Blau), die anderen beiden etwas zurück.
                    c[k] += shift;
                    c[(k + 1) % 3] -= shift * 0.5f;
                    c[(k + 2) % 3] -= shift * 0.5f;
                }
            });
            break;
        }
        case AdjustKind::Curves: {
            if (p.lut.size() != 4 * 256) {
                perPixel(src, dst, w, a, [](float*, int32_t, int32_t) {});
                break;
            }
            perPixel(src, dst, w, a, [&](float* c, int32_t, int32_t) {
                for (int k = 0; k < 3; ++k) {
                    c[k] = sampleLut(p.lut, static_cast<size_t>(k + 1) * 256, 1, sampleLut(p.lut, 0, 1, c[k]));
                }
            });
            break;
        }
        case AdjustKind::GradientMap: {
            if (p.lut.size() != 256 * 3) {
                perPixel(src, dst, w, a, [](float*, int32_t, int32_t) {});
                break;
            }
            const float strength = std::clamp(p.v[0], 0.0f, 1.0f);
            perPixel(src, dst, w, a, [&](float* c, int32_t, int32_t) {
                const float l = lum(c[0], c[1], c[2]);
                for (int k = 0; k < 3; ++k) c[k] += (sampleLut(p.lut, static_cast<size_t>(k), 3, l) - c[k]) * strength;
            });
            break;
        }
        case AdjustKind::GaussianBlur: {
            if (p.v[0] < 0.5f) {
                for (int32_t y = a.y0; y < a.y1; ++y) {
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(a.x0)) * 4;
                    std::copy_n(src.begin() + static_cast<std::ptrdiff_t>(i), static_cast<size_t>(a.x1 - a.x0) * 4,
                                dst.begin() + static_cast<std::ptrdiff_t>(i));
                }
                break;
            }
            const std::vector<float> blurred = gaussian(src, w, h, p.v[0], a);
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    for (int c = 0; c < 4; ++c) dst[i + c] = static_cast<uint8_t>(std::lround(std::clamp(blurred[i + c], 0.0f, 255.0f)));
                }
            }
            break;
        }
        case AdjustKind::MotionBlur: {
            const float length = std::max(0.0f, p.v[0]);
            const float dx = std::cos(p.v[1]), dy = std::sin(p.v[1]);
            const int samples = std::clamp(static_cast<int>(length / 2.0f) + 1, 1, 48);
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    float sum[4] = {0, 0, 0, 0};
                    for (int s = 0; s < samples; ++s) {
                        const float t = samples == 1 ? 0.0f : (static_cast<float>(s) / static_cast<float>(samples - 1) - 0.5f) * length;
                        const auto sx = static_cast<int32_t>(std::lround(static_cast<float>(x) + dx * t));
                        const auto sy = static_cast<int32_t>(std::lround(static_cast<float>(y) + dy * t));
                        if (sx < 0 || sy < 0 || sx >= w || sy >= h) continue;
                        const size_t j = (static_cast<size_t>(sy) * static_cast<size_t>(w) + static_cast<size_t>(sx)) * 4;
                        for (int c = 0; c < 4; ++c) sum[c] += src[j + c];
                    }
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    for (int c = 0; c < 4; ++c) dst[i + c] = static_cast<uint8_t>(std::lround(sum[c] / static_cast<float>(samples)));
                }
            }
            break;
        }
        case AdjustKind::Sharpen: {
            const float amount = std::clamp(p.v[0], 0.0f, 1.0f) * 2.0f;
            const std::vector<float> blurred = gaussian(src, w, h, 2.0f, a);
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    const float alpha = src[i + 3];
                    dst[i + 3] = src[i + 3];
                    for (int c = 0; c < 3; ++c) {
                        const float v = src[i + c] + (src[i + c] - blurred[i + c]) * amount;
                        dst[i + c] = static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, alpha)));
                    }
                }
            }
            break;
        }
        case AdjustKind::Noise: {
            const float amount = std::clamp(p.v[0], 0.0f, 1.0f);
            const float scale = std::max(1.0f, p.v[1]);
            const int octaves = std::clamp(static_cast<int>(std::lround(p.v[2])), 1, 8);
            const float turbulence = std::clamp(p.v[3], 0.0f, 1.0f);
            const int type = static_cast<int>(std::lround(p.v[4]));
            const bool overlayMode = p.v[5] > 0.5f;
            const auto seed = static_cast<uint32_t>(p.v[6]);
            perPixel(src, dst, w, a, [&](float* c, int32_t x, int32_t y) {
                float n = 0, amp = 1, freq = 1 / scale, total = 0;
                for (int o = 0; o < octaves; ++o) {
                    float v = perlin(static_cast<float>(x) * freq, static_cast<float>(y) * freq, seed + static_cast<uint32_t>(o));
                    if (type == 1) v = std::abs(v) * 2 - 0.7f;                // Wogen
                    else if (type == 2) v = 0.7f - std::abs(v) * 2;           // Kämme
                    n += v * amp;
                    total += amp;
                    amp *= 0.5f + 0.4f * turbulence;
                    freq *= 2;
                }
                const float value = std::clamp(n / total / 1.4f + 0.5f, 0.0f, 1.0f);
                for (int k = 0; k < 3; ++k) {
                    const float target = overlayMode ? overlay(c[k], value) : value;
                    c[k] += (target - c[k]) * amount;
                }
            });
            break;
        }
    }
}

}  // namespace atelier

#include "atelier/adjust.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <limits>

#include "atelier/half.h"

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

/// Kanalwert einer 8-Bit- bzw. 16-Bit-Leinwand (Halbfloat) in der gemeinsamen Skala 0…255.
inline float load(uint8_t v) { return static_cast<float>(v); }
inline float load(uint16_t v) { return halfToFloat(v) * 255.0f; }

/// Gegenstück zu load: begrenzt auf 0…255 und rundet auf die Tiefe der Leinwand.
template <typename P>
P store(float v);
template <>
inline uint8_t store<uint8_t>(float v) { return static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, 255.0f))); }
template <>
inline uint16_t store<uint16_t>(float v) { return floatToHalf(std::clamp(v, 0.0f, 255.0f) / 255.0f); }

float lum(float r, float g, float b) { return 0.3f * r + 0.59f * g + 0.11f * b; }

/// Ausschnitt unverändert übernehmen.
template <typename P>
void copyArea(const std::vector<P>& src, std::vector<P>& dst, int32_t w, const Area& a) {
    for (int32_t y = a.y0; y < a.y1; ++y) {
        const auto i = static_cast<std::ptrdiff_t>((static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(a.x0)) * 4);
        std::copy_n(src.begin() + i, static_cast<size_t>(a.x1 - a.x0) * 4, dst.begin() + i);
    }
}

/// Farbfunktion je Pixel (nicht premultiplied, 0…1); Alpha bleibt.
template <typename P, typename F>
void perPixel(const std::vector<P>& src, std::vector<P>& dst, int32_t w, const Area& a, F f) {
    for (int32_t y = a.y0; y < a.y1; ++y) {
        for (int32_t x = a.x0; x < a.x1; ++x) {
            const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
            const float alpha = load(src[i + 3]);
            if (alpha <= 0) {
                for (int c = 0; c < 4; ++c) dst[i + c] = 0;
                continue;
            }
            const float al = alpha / 255.0f;
            float c[3] = {load(src[i]) / 255.0f / al, load(src[i + 1]) / 255.0f / al, load(src[i + 2]) / 255.0f / al};
            for (float& v : c) v = std::clamp(v, 0.0f, 1.0f);
            f(c, x, y);
            for (int k = 0; k < 3; ++k) dst[i + k] = store<P>((std::clamp(c[k], 0.0f, 1.0f) * al) * 255.0f);
            dst[i + 3] = src[i + 3];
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
template <typename P>
std::vector<float> gaussian(const std::vector<P>& src, int32_t w, int32_t h, float radius, const Area& a) {
    std::vector<float> data(src.size());
    std::transform(src.begin(), src.end(), data.begin(), [](P v) { return load(v); });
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

/// Bilineare Probe (premultiplied, 0…255) eines RGBA-Bilds; außerhalb transparent.
template <typename P>
struct Bilinear {
    const std::vector<P>& img;
    int32_t w, h;
    void at(float x, float y, float* out) const {
        const float fx = x - 0.5f, fy = y - 0.5f;
        const auto x0 = static_cast<int32_t>(std::floor(fx)), y0 = static_cast<int32_t>(std::floor(fy));
        const float tx = fx - static_cast<float>(x0), ty = fy - static_cast<float>(y0);
        out[0] = out[1] = out[2] = out[3] = 0;
        const float wt[4] = {(1 - tx) * (1 - ty), tx * (1 - ty), (1 - tx) * ty, tx * ty};
        const int32_t ox[4] = {0, 1, 0, 1}, oy[4] = {0, 0, 1, 1};
        for (int k = 0; k < 4; ++k) {
            const int32_t sx = x0 + ox[k], sy = y0 + oy[k];
            if (sx < 0 || sy < 0 || sx >= w || sy >= h || wt[k] == 0) continue;
            const size_t i = (static_cast<size_t>(sy) * static_cast<size_t>(w) + static_cast<size_t>(sx)) * 4;
            for (int c = 0; c < 4; ++c) out[c] += load(img[i + c]) * wt[k];
        }
    }
};

/// Zu jedem Pixel des Ausschnitts der Abstand (Pixel) zum nächsten Pixel mit seed und dessen Index im Ausschnitt
/// (−1 = keines), exakt euklidisch: erst je Spalte, dann je Zeile die untere Hülle der Parabeln.
struct Nearest {
    std::vector<float> distance;
    std::vector<int32_t> index;
};

Nearest nearestSeed(const std::vector<uint8_t>& seed, int32_t w, int32_t h) {
    const size_t count = static_cast<size_t>(w) * static_cast<size_t>(h);
    Nearest out{std::vector<float>(count, std::numeric_limits<float>::infinity()), std::vector<int32_t>(count, -1)};
    // Spalten: Zeile des nächsten Seeds (in index zwischengespeichert).
    for (int32_t x = 0; x < w; ++x) {
        const auto at = [&](int32_t y) { return static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x); };
        int32_t last = -1;
        for (int32_t y = 0; y < h; ++y) {
            if (seed[at(y)] != 0) last = y;
            out.index[at(y)] = last;
        }
        last = -1;
        for (int32_t y = h - 1; y >= 0; --y) {
            if (seed[at(y)] != 0) last = y;
            int32_t& best = out.index[at(y)];
            if (last >= 0 && (best < 0 || last - y < y - best)) best = last;
        }
    }
    std::vector<int32_t> rows(static_cast<size_t>(w)), sites(static_cast<size_t>(w));
    std::vector<double> starts(static_cast<size_t>(w) + 1);
    for (int32_t y = 0; y < h; ++y) {
        const size_t line = static_cast<size_t>(y) * static_cast<size_t>(w);
        std::copy_n(out.index.begin() + static_cast<std::ptrdiff_t>(line), w, rows.begin());
        const auto height = [&](int32_t x) {
            const double d = rows[static_cast<size_t>(x)] - y;
            return d * d + static_cast<double>(x) * x;
        };
        int32_t n = 0;
        for (int32_t x = 0; x < w; ++x) {
            if (rows[static_cast<size_t>(x)] < 0) continue;
            double start = -1;
            while (n > 0) {
                const int32_t previous = sites[static_cast<size_t>(n - 1)];
                start = (height(x) - height(previous)) / (2.0 * (x - previous));
                if (start > starts[static_cast<size_t>(n - 1)]) break;
                --n;
                start = -1;
            }
            sites[static_cast<size_t>(n)] = x;
            starts[static_cast<size_t>(n)] = start;
            ++n;
        }
        if (n == 0) continue;
        int32_t k = 0;
        for (int32_t x = 0; x < w; ++x) {
            while (k + 1 < n && starts[static_cast<size_t>(k + 1)] <= x) ++k;
            const int32_t sx = sites[static_cast<size_t>(k)], sy = rows[static_cast<size_t>(sx)];
            out.distance[line + static_cast<size_t>(x)] = std::hypot(static_cast<float>(x - sx), static_cast<float>(y - sy));
            out.index[line + static_cast<size_t>(x)] = sy * w + sx;
        }
    }
    return out;
}

/// Ab dieser Deckung gehört ein Pixel für die Kontur zum Inhalt.
constexpr float kOutlineEdge = 0.1f;

/// Kontur um den Ebeneninhalt: Abstand zur Kante (geglättete Kantenpixel zählen anteilig), außen hinter dem Inhalt,
/// innen darauf (nur wo Inhalt ist).
template <typename P>
void outline(const std::vector<P>& src, std::vector<P>& dst, int32_t w, int32_t h, const Area& a, const AdjustParams& p) {
    const auto pixel = [&](int32_t x, int32_t y) {
        return (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
    };
    const float width = std::max(0.0f, p.v[0]);
    const int position = static_cast<int>(std::lround(p.v[4]));  // 0 außen, 1 mittig, 2 innen
    const float outside = position == 0 ? width : position == 1 ? width * 0.5f : 0.0f;
    const float inside = position == 2 ? width : position == 1 ? width * 0.5f : 0.0f;
    const auto margin = static_cast<int32_t>(std::ceil(width)) + 2;
    const Area b{std::max(0, a.x0 - margin), std::max(0, a.y0 - margin), std::min(w, a.x1 + margin), std::min(h, a.y1 + margin)};
    const int32_t bw = b.x1 - b.x0, bh = b.y1 - b.y0;
    const auto local = [&](int32_t x, int32_t y) {
        return static_cast<size_t>(y - b.y0) * static_cast<size_t>(bw) + static_cast<size_t>(x - b.x0);
    };
    std::vector<uint8_t> solid(static_cast<size_t>(bw) * static_cast<size_t>(bh));
    for (int32_t y = b.y0; y < b.y1; ++y) {
        for (int32_t x = b.x0; x < b.x1; ++x) solid[local(x, y)] = load(src[pixel(x, y) + 3]) >= kOutlineEdge * 255.0f ? 1 : 0;
    }
    const auto solidAt = [&](int32_t x, int32_t y) {  // der Leinwandrand ist keine Kante
        return x < b.x0 || y < b.y0 || x >= b.x1 || y >= b.y1 || solid[local(x, y)] != 0;
    };
    Nearest content, empty;
    if (outside > 0) content = nearestSeed(solid, bw, bh);
    if (inside > 0) {
        std::vector<uint8_t> hollow(solid.size());
        std::transform(solid.begin(), solid.end(), hollow.begin(), [](uint8_t v) { return static_cast<uint8_t>(v == 0 ? 1 : 0); });
        empty = nearestSeed(hollow, bw, bh);
    }
    for (int32_t y = a.y0; y < a.y1; ++y) {
        for (int32_t x = a.x0; x < a.x1; ++x) {
            const size_t i = pixel(x, y), l = local(x, y);
            const float alpha = load(src[i + 3]) / 255.0f;
            const bool isSolid = solid[l] != 0;
            const bool edge = isSolid && !(solidAt(x - 1, y) && solidAt(x + 1, y) && solidAt(x, y - 1) && solidAt(x, y + 1));
            float out[4];
            for (int c = 0; c < 4; ++c) out[c] = load(src[i + c]) / 255.0f;
            if (inside > 0 && alpha > 0) {
                const float depth = !isSolid || edge ? alpha - 0.5f : empty.distance[l] - 0.5f;  // Abstand nach innen
                const float cover = std::clamp(inside - depth + 0.5f, 0.0f, 1.0f);
                for (int c = 0; c < 3; ++c) out[c] += (p.v[1 + c] * alpha - out[c]) * cover;
            }
            if (outside > 0 && (!isSolid || edge)) {
                float distance;
                if (edge) {
                    distance = 0.5f - alpha;
                } else {
                    const int32_t q = content.index[l];
                    distance = std::numeric_limits<float>::infinity();
                    if (q >= 0) distance = content.distance[l] + 0.5f - load(src[pixel(b.x0 + q % bw, b.y0 + q / bw) + 3]) / 255.0f;
                }
                const float cover = std::clamp(outside - distance + 0.5f, 0.0f, 1.0f) * (1 - alpha);
                for (int c = 0; c < 3; ++c) out[c] += p.v[1 + c] * cover;
                out[3] += cover;
            }
            for (int c = 0; c < 4; ++c) dst[i + c] = store<P>(out[c] * 255.0f);
        }
    }
}

float overlay(float base, float blend) {
    return base < 0.5f ? 2 * base * blend : 1 - 2 * (1 - base) * (1 - blend);
}

}  // namespace

bool adjustCoversCanvas(const AdjustParams& p) {
    switch (p.kind) {
        case AdjustKind::PerspectiveBlur:
        case AdjustKind::Glitch:
        case AdjustKind::ChromaticAberration:
        case AdjustKind::Clone:
            return true;
        default:
            return false;
    }
}

bool filterSupported(const AdjustParams& p) {
    switch (p.kind) {
        case AdjustKind::HueSaturationBrightness:
        case AdjustKind::ColorBalance: return true;
        case AdjustKind::Curves: return p.lut.size() == 4 * kFilterTexels;
        case AdjustKind::GradientMap: return p.lut.size() == 3 * kFilterTexels;
        default: return false;
    }
}

std::vector<uint16_t> filterTexels(const AdjustParams& p) {
    std::vector<uint16_t> out(static_cast<size_t>(kFilterTexels) * 2 * 4, 0);
    if (!filterSupported(p)) return out;
    const size_t channels = p.kind == AdjustKind::Curves ? 4 : p.kind == AdjustKind::GradientMap ? 3 : 0;
    for (size_t i = 0; i < kFilterTexels; ++i) {
        for (size_t c = 0; c < channels; ++c) {
            out[i * 4 + c] = floatToHalf(p.lut[p.kind == AdjustKind::Curves ? c * kFilterTexels + i : i * 3 + c]);
        }
    }
    for (size_t i = 0; i < 12; ++i) {
        const bool hue = p.kind == AdjustKind::HueSaturationBrightness && i == 0;
        out[static_cast<size_t>(kFilterTexels) * 4 + i] = floatToHalf(hue ? p.v[i] / 180.0f : p.v[i]);
    }
    return out;
}

float adjustReach(const AdjustParams& p) {
    switch (p.kind) {
        case AdjustKind::Bloom: return std::max(0.0f, p.v[1]) * 1.8f + 2.0f;
        case AdjustKind::Halftone: return std::max(2.0f, p.v[1]);
        case AdjustKind::GaussianBlur: return std::max(0.0f, p.v[0]) * 1.8f + 2.0f;
        case AdjustKind::MotionBlur: return std::max(0.0f, p.v[0]) + 2.0f;
        case AdjustKind::Sharpen: return 4.0f;
        case AdjustKind::Outline: return p.v[4] > 1.5f ? 0.0f : std::max(0.0f, p.v[0]) + 2.0f;
        case AdjustKind::Pixelate: return std::max(0.0f, p.v[0]);
        default: return 0.0f;
    }
}

template <typename P>
void applyAdjustmentTo(const std::vector<P>& src, std::vector<P>& dst, int32_t w, int32_t h, const rhi::Rect& area,
                       const AdjustParams& p) {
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
                copyArea(src, dst, w, a);
                break;
            }
            const std::vector<float> blurred = gaussian(src, w, h, p.v[0], a);
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    for (int c = 0; c < 4; ++c) dst[i + c] = store<P>(std::clamp(blurred[i + c], 0.0f, 255.0f));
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
                        for (int c = 0; c < 4; ++c) sum[c] += load(src[j + c]);
                    }
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    for (int c = 0; c < 4; ++c) dst[i + c] = store<P>(sum[c] / static_cast<float>(samples));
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
                    const float alpha = load(src[i + 3]);
                    dst[i + 3] = src[i + 3];
                    for (int c = 0; c < 3; ++c) {
                        const float v = load(src[i + c]) + (load(src[i + c]) - blurred[i + c]) * amount;
                        dst[i + c] = store<P>(std::clamp(v, 0.0f, alpha));
                    }
                }
            }
            break;
        }
        case AdjustKind::PerspectiveBlur: {
            // Positionell: Zoom-Unschärfe zum Punkt (cx, cy); richtungsabhängig: einseitig entlang der Richtung.
            const float amount = std::clamp(p.v[0], 0.0f, 1.0f);
            const float cx = p.v[1], cy = p.v[2];
            const bool directional = p.v[3] > 0.5f;
            const float dx = std::cos(p.v[4]), dy = std::sin(p.v[4]);
            const float diagonal = std::hypot(static_cast<float>(w), static_cast<float>(h));
            constexpr int kSamples = 24;
            float t[4];
            const Bilinear<P> sampler{src, w, h};
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    float sum[4] = {0, 0, 0, 0};
                    const float px = static_cast<float>(x) + 0.5f, py = static_cast<float>(y) + 0.5f;
                    for (int s = 0; s < kSamples; ++s) {
                        const float f = static_cast<float>(s) / static_cast<float>(kSamples - 1);
                        float sx, sy;
                        if (directional) {
                            sx = px - dx * f * amount * diagonal * 0.15f;
                            sy = py - dy * f * amount * diagonal * 0.15f;
                        } else {
                            const float k = f * amount * 0.25f;
                            sx = px + (cx - px) * k;
                            sy = py + (cy - py) * k;
                        }
                        sampler.at(sx, sy, t);
                        for (int c = 0; c < 4; ++c) sum[c] += t[c];
                    }
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    for (int c = 0; c < 4; ++c) dst[i + c] = store<P>(std::clamp(sum[c] / kSamples, 0.0f, 255.0f));
                }
            }
            break;
        }
        case AdjustKind::Bloom: {
            // Helles über dem Übergang weichzeichnen und per „Negativ multiplizieren" darüberlegen.
            const float threshold = std::clamp(p.v[0], 0.0f, 0.99f);
            const float size = std::max(1.0f, p.v[1]);
            const float burn = std::clamp(p.v[2], 0.0f, 1.0f);
            const float amount = std::clamp(p.v[3], 0.0f, 1.0f);
            const Area wide{std::max(0, a.x0 - static_cast<int32_t>(size * 2)), std::max(0, a.y0 - static_cast<int32_t>(size * 2)),
                            std::min(w, a.x1 + static_cast<int32_t>(size * 2)), std::min(h, a.y1 + static_cast<int32_t>(size * 2))};
            std::vector<P> bright(src.size(), 0);
            for (int32_t y = wide.y0; y < wide.y1; ++y) {
                for (int32_t x = wide.x0; x < wide.x1; ++x) {
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    const float l = lum(load(src[i]), load(src[i + 1]), load(src[i + 2])) / 255.0f;
                    const float k = std::clamp((l - threshold) / (1 - threshold), 0.0f, 1.0f);
                    for (int c = 0; c < 4; ++c) bright[i + c] = store<P>(load(src[i + c]) * k);
                }
            }
            const std::vector<float> glow = gaussian(bright, w, h, size, a);
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    const float gain = amount * (1.0f + burn * 2.0f);
                    float out[4];
                    for (int c = 0; c < 4; ++c) {
                        const float base = load(src[i + c]) / 255.0f;
                        const float add = std::clamp(glow[i + c] / 255.0f * gain, 0.0f, 1.0f);
                        out[c] = base + add - base * add;  // Screen auf premultiplied Werten
                    }
                    for (int c = 0; c < 3; ++c) out[c] = std::min(out[c], out[3]);
                    for (int c = 0; c < 4; ++c) dst[i + c] = store<P>((out[c]) * 255.0f);
                }
            }
            break;
        }
        case AdjustKind::Glitch: {
            const int mode = static_cast<int>(std::lround(p.v[0]));
            const float amount = std::clamp(p.v[1], 0.0f, 1.0f);
            const auto block = std::max(2, static_cast<int32_t>(std::lround(p.v[2])));
            const float zoom = std::max(0.1f, p.v[3]);
            const auto seed = static_cast<uint32_t>(p.v[4]);
            const float maxShift = amount * static_cast<float>(w) * 0.08f;
            const Bilinear<P> sampler{src, w, h};
            float t[4];
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    float sx = static_cast<float>(x) + 0.5f, sy = static_cast<float>(y) + 0.5f;
                    float split = 0;
                    const auto by = static_cast<int32_t>(static_cast<float>(y) / (static_cast<float>(block) * zoom));
                    const auto bx = static_cast<int32_t>(static_cast<float>(x) / (static_cast<float>(block) * zoom * 4));
                    const float r1 = static_cast<float>(hash(bx, by, seed) & 0xFFFF) / 65535.0f;
                    const float r2 = static_cast<float>(hash(by, bx, seed + 7) & 0xFFFF) / 65535.0f;
                    if (mode == 0) {  // Artefakt: einzelne Blöcke versetzt, mit Kanalversatz
                        if (r1 > 1.0f - amount * 0.6f) {
                            sx += (r2 - 0.5f) * 2 * maxShift;
                            split = maxShift * 0.2f;
                        }
                    } else if (mode == 1) {  // Welle: Zeilen sinusförmig verschoben
                        sx += std::sin(static_cast<float>(y) / (static_cast<float>(block) * zoom) * 2 * kPi / 8) * maxShift * 0.5f;
                    } else if (mode == 2) {  // Signal: Zeilenstreifen verschoben, Kanäle auseinander
                        const float row = static_cast<float>(hash(0, by, seed) & 0xFFFF) / 65535.0f;
                        if (row > 1.0f - amount) sx += (row - 0.5f) * maxShift;
                        split = maxShift * 0.1f * amount;
                    } else {  // Divergieren: Rot und Blau auseinander
                        split = maxShift * 0.5f;
                    }
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    float out[4];
                    sampler.at(sx, sy, t);
                    for (int c = 0; c < 4; ++c) out[c] = t[c];
                    if (split != 0) {
                        sampler.at(sx - split, sy, t);
                        out[0] = t[0];
                        out[3] = std::max(out[3], t[3]);
                        sampler.at(sx + split, sy, t);
                        out[2] = t[2];
                        out[3] = std::max(out[3], t[3]);
                    }
                    for (int c = 0; c < 3; ++c) out[c] = std::min(out[c], out[3]);
                    for (int c = 0; c < 4; ++c) dst[i + c] = store<P>(std::clamp(out[c], 0.0f, 255.0f));
                }
            }
            break;
        }
        case AdjustKind::Halftone: {
            // Rasterpunkte: Größe nach Dunkelheit der Zellmitte. Vollfarbe = Punkte in der Zellfarbe (45°),
            // Zeitung = schwarze Punkte (45°), Bildschirmdruck = Cyan/Magenta/Gelb mit 15°/75°/0°.
            const int mode = static_cast<int>(std::lround(p.v[0]));
            if (p.v[1] < 2.0f) break;  // Menge 0: unverändert
            const float cell = p.v[1];
            const Bilinear<P> sampler{src, w, h};
            const auto dot = [&](float x, float y, float angle, float darkness, float& coverage) {
                const float cs = std::cos(angle), sn = std::sin(angle);
                const float u = (x * cs + y * sn) / cell, v = (-x * sn + y * cs) / cell;
                const float fu = u - std::floor(u) - 0.5f, fv = v - std::floor(v) - 0.5f;
                const float radius = std::sqrt(std::clamp(darkness, 0.0f, 1.0f)) * 0.7071f;
                const float d = std::hypot(fu, fv);
                coverage = radius > 0 ? std::clamp((radius - d) * cell + 0.5f, 0.0f, 1.0f) : 0.0f;  // 1 px geglättet
                // Zellmitte zurück in Bildkoordinaten (für die Farbe der Zelle).
                const float cu = (std::floor(u) + 0.5f) * cell, cv = (std::floor(v) + 0.5f) * cell;
                return std::array<float, 2>{cu * cs - cv * sn, cu * sn + cv * cs};
            };
            float t[4];
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    const float px = static_cast<float>(x) + 0.5f, py = static_cast<float>(y) + 0.5f;
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    float out[4] = {0, 0, 0, 0};
                    if (mode == 2) {
                        // Cyan, Magenta, Gelb je mit eigenem Winkel; subtraktiv auf Weiß.
                        const float angles[3] = {15 * kPi / 180, 75 * kPi / 180, 0};
                        float ink[3] = {1, 1, 1};
                        float alpha = 0;
                        for (int k = 0; k < 3; ++k) {
                            float coverage = 0;
                            float probe = 0;
                            const auto center = dot(px, py, angles[k], 0.0f, coverage);
                            sampler.at(center[0], center[1], t);
                            alpha = std::max(alpha, t[3]);
                            probe = t[3] > 0 ? 1.0f - t[k] / t[3] : 0.0f;  // Anteil dieser Druckfarbe
                            dot(px, py, angles[k], probe, coverage);
                            ink[k] = 1.0f - coverage;
                        }
                        sampler.at(px, py, t);
                        const float al = t[3] / 255.0f;
                        for (int k = 0; k < 3; ++k) out[k] = ink[k] * al * 255.0f;
                        out[3] = t[3];
                    } else {
                        float coverage = 0;
                        const auto center = dot(px, py, 45 * kPi / 180, 0.0f, coverage);
                        sampler.at(center[0], center[1], t);
                        const float al = t[3] / 255.0f;
                        const float darkness = al > 0 ? 1.0f - lum(t[0], t[1], t[2]) / t[3] : 0.0f;
                        dot(px, py, 45 * kPi / 180, mode == 1 ? darkness * al : std::max(darkness, 0.25f) * (al > 0 ? 1.0f : 0.0f), coverage);
                        if (mode == 1) {
                            out[3] = coverage * 255.0f;  // schwarze Punkte
                        } else {
                            for (int c = 0; c < 4; ++c) out[c] = al > 0 ? t[c] / al * coverage : 0.0f;
                            out[3] = coverage * 255.0f;
                        }
                    }
                    for (int c = 0; c < 4; ++c) dst[i + c] = store<P>(std::clamp(out[c], 0.0f, 255.0f));
                }
            }
            break;
        }
        case AdjustKind::ChromaticAberration: {
            // Perspektivisch: Rot und Blau vom Fokuspunkt weg bzw. hin skaliert, mit Abfall; Verschieben: entlang der Richtung.
            const bool displace = p.v[0] > 0.5f;
            const float amount = std::max(0.0f, p.v[1]);
            const float cx = p.v[2], cy = p.v[3];
            const float falloff = std::clamp(p.v[4], 0.0f, 1.0f);
            const float opacity = 1.0f - std::clamp(p.v[5], 0.0f, 1.0f);
            const float dx = std::cos(p.v[6]), dy = std::sin(p.v[6]);
            const float maxDist = std::hypot(static_cast<float>(w), static_cast<float>(h)) * 0.5f;
            const Bilinear<P> sampler{src, w, h};
            float t[4];
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    const float px = static_cast<float>(x) + 0.5f, py = static_cast<float>(y) + 0.5f;
                    float ox, oy;
                    if (displace) {
                        ox = dx * amount;
                        oy = dy * amount;
                    } else {
                        const float rx = px - cx, ry = py - cy;
                        const float dist = std::hypot(rx, ry);
                        const float k = dist > 1e-3f ? std::pow(std::min(1.0f, dist / maxDist), 1.0f + falloff * 2) * amount / dist : 0.0f;
                        ox = rx * k;
                        oy = ry * k;
                    }
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    float out[4] = {load(src[i]), load(src[i + 1]), load(src[i + 2]), load(src[i + 3])};
                    sampler.at(px - ox, py - oy, t);
                    const float red = t[0], ra = t[3];
                    sampler.at(px + ox, py + oy, t);
                    const float blue = t[2], ba = t[3];
                    out[0] += (red - out[0]) * opacity;
                    out[2] += (blue - out[2]) * opacity;
                    out[3] = std::max(out[3], std::max(ra, ba) * opacity);
                    for (int c = 0; c < 3; ++c) out[c] = std::min(out[c], out[3]);
                    for (int c = 0; c < 4; ++c) dst[i + c] = store<P>(std::clamp(out[c], 0.0f, 255.0f));
                }
            }
            break;
        }
        case AdjustKind::Clone: {
            // Klonen: das Original um (v[0], v[1]) versetzt; aufgetragen wird es im Stift-Modus.
            const Bilinear<P> sampler{src, w, h};
            float t[4];
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    sampler.at(static_cast<float>(x) + 0.5f + p.v[0], static_cast<float>(y) + 0.5f + p.v[1], t);
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    for (int c = 0; c < 4; ++c) dst[i + c] = store<P>(std::clamp(t[c], 0.0f, 255.0f));
                }
            }
            break;
        }
        case AdjustKind::Posterize: {
            const float levels = std::round(p.v[0]);
            if (levels < 2) {  // unverändert
                copyArea(src, dst, w, a);
                break;
            }
            perPixel(src, dst, w, a, [&](float* c, int32_t, int32_t) {
                for (int k = 0; k < 3; ++k) c[k] = std::min(std::floor(c[k] * levels), levels - 1) / (levels - 1);
            });
            break;
        }
        case AdjustKind::BlackWhite: {
            // Grauwert aus dem kleinsten Kanal plus den bunten Anteilen: die Grundfarbe (Rot, Grün, Blau) und die
            // Mischfarbe (Gelb, Cyan, Magenta) des Pixels zählen mit ihrem Gewicht.
            const float strength = std::clamp(p.v[0], 0.0f, 1.0f);
            const float primary[3] = {p.v[1], p.v[3], p.v[5]};
            const float secondary[3] = {p.v[4], p.v[6], p.v[2]};  // ohne Rot: Cyan, ohne Grün: Magenta, ohne Blau: Gelb
            perPixel(src, dst, w, a, [&](float* c, int32_t, int32_t) {
                const int hi = c[0] >= c[1] ? (c[0] >= c[2] ? 0 : 2) : (c[1] >= c[2] ? 1 : 2);
                int lo = hi == 0 ? 1 : 0;
                for (int k = 0; k < 3; ++k) {
                    if (k != hi && c[k] < c[lo]) lo = k;
                }
                const int mid = 3 - hi - lo;
                const float gray = std::clamp(c[lo] + (c[hi] - c[mid]) * primary[hi] + (c[mid] - c[lo]) * secondary[lo], 0.0f, 1.0f);
                for (int k = 0; k < 3; ++k) c[k] += (gray - c[k]) * strength;
            });
            break;
        }
        case AdjustKind::Temperature: {
            // Kanalverstärkung wie beim Weißabgleich, danach auf die alte Helligkeit zurück.
            const float warm = std::clamp(p.v[0], -1.0f, 1.0f), tint = std::clamp(p.v[1], -1.0f, 1.0f);
            const float gain[3] = {std::exp2(0.45f * warm + 0.15f * tint), std::exp2(-0.3f * tint), std::exp2(-0.45f * warm + 0.15f * tint)};
            perPixel(src, dst, w, a, [&](float* c, int32_t, int32_t) {
                const float before = lum(c[0], c[1], c[2]);
                for (int k = 0; k < 3; ++k) c[k] *= gain[k];
                const float after = lum(c[0], c[1], c[2]);
                if (after > 0) {
                    for (int k = 0; k < 3; ++k) c[k] *= before / after;
                }
            });
            break;
        }
        case AdjustKind::Vibrance: {
            // Dynamik: blasse Farben stärker als satte, Hauttöne geschont; nie über den Rand des Farbraums.
            const float vibrance = std::clamp(p.v[0], -1.0f, 1.0f), saturation = std::clamp(p.v[1], -1.0f, 1.0f);
            perPixel(src, dst, w, a, [&](float* c, int32_t, int32_t) {
                float hue, s, v;
                rgbToHsv(c, hue, s, v);
                const float skin = std::clamp(1 - std::abs(hue - 28.0f) / 25.0f, 0.0f, 1.0f);
                float factor = vibrance >= 0 ? 1 + vibrance * 1.5f * (1 - s) * (1 - 0.6f * skin) : 1 + vibrance * (1 - 0.5f * s);
                factor *= 1 + saturation;
                const float l = lum(c[0], c[1], c[2]);
                for (int k = 0; k < 3 && factor > 1; ++k) {
                    const float d = c[k] - l;
                    if (d > 1e-5f) factor = std::min(factor, std::max(1.0f, (1 - l) / d));
                    if (d < -1e-5f) factor = std::min(factor, std::max(1.0f, -l / d));
                }
                for (int k = 0; k < 3; ++k) c[k] = l + (c[k] - l) * factor;
            });
            break;
        }
        case AdjustKind::Outline:
            if (p.v[0] <= 0) copyArea(src, dst, w, a);
            else outline(src, dst, w, h, a, p);
            break;
        case AdjustKind::LineArt: {
            // Papier (hell) wird durchsichtig, Linien (dunkel) bleiben. Mit eigener Farbe zählt nur die Deckung; sonst wird
            // das Papierweiß aus der Farbe herausgerechnet, damit Kanten ohne hellen Saum stehen.
            const float white = 1.0f - 0.8f * std::clamp(p.v[0], 0.0f, 1.0f);
            const float black = white * 0.95f * std::clamp(p.v[1], 0.0f, 1.0f);
            const bool single = p.v[2] > 0.5f;
            for (int32_t y = a.y0; y < a.y1; ++y) {
                for (int32_t x = a.x0; x < a.x1; ++x) {
                    const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                    const float alpha = load(src[i + 3]);
                    if (alpha <= 0) {
                        for (int c = 0; c < 4; ++c) dst[i + c] = 0;
                        continue;
                    }
                    float c[3];
                    for (int k = 0; k < 3; ++k) c[k] = std::min(load(src[i + k]) / alpha, 1.0f);
                    const float ink = std::clamp((white - lum(c[0], c[1], c[2])) / (white - black), 0.0f, 1.0f);
                    for (int k = 0; k < 3; ++k) {
                        const float paint = single ? p.v[3 + k] * ink : std::clamp(c[k] - (1 - ink), 0.0f, ink);
                        dst[i + k] = store<P>(paint * alpha);
                    }
                    dst[i + 3] = store<P>(ink * alpha);
                }
            }
            break;
        }
        case AdjustKind::Pixelate: {
            const auto cell = static_cast<int32_t>(std::lround(p.v[0]));
            if (cell < 2) {
                copyArea(src, dst, w, a);
                break;
            }
            // Raster ab der linken oberen Ecke der Leinwand; jede Zelle bekommt ihren Mittelwert (auch der Deckung).
            for (int32_t cy = a.y0 / cell * cell; cy < a.y1; cy += cell) {
                for (int32_t cx = a.x0 / cell * cell; cx < a.x1; cx += cell) {
                    const int32_t ex = std::min(w, cx + cell), ey = std::min(h, cy + cell);
                    double sum[4] = {0, 0, 0, 0};
                    for (int32_t y = cy; y < ey; ++y) {
                        for (int32_t x = cx; x < ex; ++x) {
                            const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                            for (int c = 0; c < 4; ++c) sum[c] += load(src[i + c]);
                        }
                    }
                    P mean[4];
                    const double count = static_cast<double>(ex - cx) * (ey - cy);
                    for (int c = 0; c < 4; ++c) mean[c] = store<P>(static_cast<float>(sum[c] / count));
                    for (int32_t y = std::max(cy, a.y0); y < std::min(ey, a.y1); ++y) {
                        for (int32_t x = std::max(cx, a.x0); x < std::min(ex, a.x1); ++x) {
                            const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
                            std::copy_n(mean, 4, dst.begin() + static_cast<std::ptrdiff_t>(i));
                        }
                    }
                }
            }
            break;
        }
        case AdjustKind::Liquify:
            break;  // rechnet der Renderer mit seinem Verschiebungsfeld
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

void applyAdjustment(const std::vector<uint8_t>& src, std::vector<uint8_t>& dst, int32_t width, int32_t height,
                     const rhi::Rect& area, const AdjustParams& params) {
    applyAdjustmentTo(src, dst, width, height, area, params);
}

void applyAdjustment(const std::vector<uint16_t>& src, std::vector<uint16_t>& dst, int32_t width, int32_t height,
                     const rhi::Rect& area, const AdjustParams& params) {
    applyAdjustmentTo(src, dst, width, height, area, params);
}

}  // namespace atelier

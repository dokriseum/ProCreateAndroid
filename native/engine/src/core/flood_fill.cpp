#include "atelier/flood_fill.h"

#include <algorithm>
#include <cmath>
#include <system_error>
#include <thread>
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

namespace {

bool cancelled(const FillRequest& q) { return q.cancel != nullptr && q.cancel->load(std::memory_order_relaxed); }

/// Teilt [0, count) in zusammenhängende Stücke und rechnet sie gleichzeitig: body(von, bis). Kleine Bilder und Geräte
/// mit einem Kern rechnen ohne weitere Threads.
template <typename Body>
void inParallel(const FillRequest& q, int32_t count, const Body& body) {
    constexpr int64_t kPixelsPerThread = 1 << 19;
    const int64_t pixels = static_cast<int64_t>(q.width) * q.height;
    const auto cores = static_cast<int64_t>(std::thread::hardware_concurrency());
    // Ein Kern bleibt für das Zeichnen frei.
    const auto parts = static_cast<int32_t>(std::clamp<int64_t>(std::min(pixels / kPixelsPerThread, cores - 1), 1, 4));
    std::vector<std::thread> threads;
    int32_t from = 0;
    for (int32_t p = 1; p < parts; ++p) {
        const auto to = static_cast<int32_t>(static_cast<int64_t>(count) * p / parts);
        try {
            threads.emplace_back([&body, from, to] { body(from, to); });
        } catch (const std::system_error&) {
            break;  // kein weiterer Thread zu haben: der Rest rechnet hier
        }
        from = to;
    }
    body(from, count);
    for (std::thread& t : threads) t.join();
}

/// 1 für Pixel, die höchstens threshold vom Startpixel abweichen. Ohne Verzweigung, damit es in einem Zug rechnet.
void markOpen(const FillRequest& q, const FillSeed& seed, std::vector<uint8_t>& open) {
    const auto width = static_cast<size_t>(q.width);
    const float limit = std::clamp(q.threshold, 0.0f, kMaxFillThreshold) * 2.0f * 255.0f;
    const auto most = static_cast<int32_t>(limit * limit + 1e-3f);  // wie pixelDistance, ohne Wurzel
    const uint8_t* s = q.rgba + (static_cast<size_t>(seed.y) * width + static_cast<size_t>(seed.x)) * 4;
    const int32_t s0 = s[0], s1 = s[1], s2 = s[2], s3 = s[3];
    open.resize(width * static_cast<size_t>(q.height));
    inParallel(q, q.height, [&](int32_t y0, int32_t y1) {
        for (int32_t y = y0; y < y1 && !cancelled(q); ++y) {
            const uint8_t* in = q.rgba + static_cast<size_t>(y) * width * 4;
            uint8_t* out = open.data() + static_cast<size_t>(y) * width;
            for (size_t x = 0; x < width; ++x) {
                const int32_t d0 = in[x * 4] - s0, d1 = in[x * 4 + 1] - s1, d2 = in[x * 4 + 2] - s2, d3 = in[x * 4 + 3] - s3;
                out[x] = d0 * d0 + d1 * d1 + d2 * d2 + d3 * d3 <= most ? 1 : 0;
            }
        }
    });
}

struct Bounds {
    int32_t left, top, right = 0, bottom = 0;
    void add(int32_t l, int32_t r, int32_t y) {
        left = std::min(left, l);
        right = std::max(right, r + 1);
        top = std::min(top, y);
        bottom = std::max(bottom, y + 1);
    }
};

/// Scanline (4er-Nachbarschaft): macht im zusammenhängenden Gebiet um start aus from den Wert to.
void floodSpans(const FillRequest& q, std::vector<uint8_t>& map, FillSeed start, uint8_t from, uint8_t to, Bounds& bounds) {
    const auto width = static_cast<size_t>(q.width);
    std::vector<FillSeed> stack{start};
    size_t steps = 0;
    while (!stack.empty()) {
        if ((++steps & 0x3FF) == 0 && cancelled(q)) return;
        const FillSeed p = stack.back();
        stack.pop_back();
        uint8_t* row = map.data() + static_cast<size_t>(p.y) * width;
        if (row[p.x] != from) continue;
        int32_t l = p.x;
        int32_t r = p.x;
        while (l > 0 && row[l - 1] == from) --l;
        while (r < q.width - 1 && row[r + 1] == from) ++r;
        std::fill(row + l, row + r + 1, to);
        bounds.add(l, r, p.y);
        for (int32_t ny : {p.y - 1, p.y + 1}) {
            if (ny < 0 || ny >= q.height) continue;
            const uint8_t* next = map.data() + static_cast<size_t>(ny) * width;
            bool inSpan = false;
            for (int32_t x = l; x <= r; ++x) {
                const bool ok = next[x] == from;
                if (ok && !inSpan) stack.push_back({x, ny});
                inSpan = ok;
            }
        }
    }
}

constexpr uint8_t kOther = 1;  ///< weit genug von jeder Linie, aber (noch) nicht von der Füllung erreicht
constexpr uint8_t kMine = 2;   ///< gehört zur Füllung

/// Senkrechter Abstand zur nächsten Linie, höchstens cap. Der Bildrand zählt als Linie: so schließen sich auch
/// Öffnungen zwischen einem Linienende und dem Rand.
void columnDistance(const FillRequest& q, const std::vector<uint8_t>& open, int32_t cap, std::vector<uint8_t>& out) {
    const auto width = static_cast<size_t>(q.width);
    out.resize(open.size());
    // Spalten sind unabhängig voneinander: jeder Thread nimmt einen Streifen.
    inParallel(q, q.width, [&](int32_t from, int32_t to) {
        const auto x0 = static_cast<size_t>(from), x1 = static_cast<size_t>(to);
        std::copy(open.begin() + from, open.begin() + to, out.begin() + from);
        for (int32_t y = 1; y < q.height && !cancelled(q); ++y) {
            const uint8_t* o = open.data() + static_cast<size_t>(y) * width;
            uint8_t* row = out.data() + static_cast<size_t>(y) * width;
            const uint8_t* above = row - width;
            for (size_t x = x0; x < x1; ++x) {
                const auto d = static_cast<uint8_t>(std::min<int32_t>(above[x] + 1, cap));
                row[x] = o[x] != 0 ? d : 0;
            }
        }
        uint8_t* last = out.data() + static_cast<size_t>(q.height - 1) * width;
        for (size_t x = x0; x < x1; ++x) last[x] = std::min<uint8_t>(last[x], 1);
        for (int32_t y = q.height - 2; y >= 0 && !cancelled(q); --y) {
            uint8_t* row = out.data() + static_cast<size_t>(y) * width;
            const uint8_t* below = row + width;
            for (size_t x = x0; x < x1; ++x) row[x] = std::min(row[x], static_cast<uint8_t>(below[x] + 1));
        }
    });
}

/// kOther, wo der Abstand zur nächsten Linie größer als radius ist, sonst 0.
void markFar(const FillRequest& q, const std::vector<uint8_t>& column, float radius, std::vector<uint8_t>& far) {
    const auto reach = static_cast<int32_t>(radius);
    std::vector<uint8_t> least(static_cast<size_t>(reach) + 1);  // so weit muss die Linie senkrecht mehr als weg sein
    for (int32_t d = 0; d <= reach; ++d) {
        least[static_cast<size_t>(d)] = static_cast<uint8_t>(std::sqrt(std::max(0.0f, radius * radius - static_cast<float>(d * d))));
    }
    const auto width = static_cast<size_t>(q.width);
    far.assign(column.size(), kOther);
    inParallel(q, q.height, [&](int32_t y0, int32_t y1) {
        for (int32_t y = y0; y < y1 && !cancelled(q); ++y) {
            const uint8_t* v = column.data() + static_cast<size_t>(y) * width;
            uint8_t* out = far.data() + static_cast<size_t>(y) * width;
            const size_t rim = std::min(static_cast<size_t>(reach), width);
            std::fill(out, out + rim, 0);
            std::fill(out + width - rim, out + width, 0);
            for (int32_t d = 0; d <= reach && d < q.width; ++d) {
                const uint8_t need = least[static_cast<size_t>(d)];
                const auto shift = static_cast<size_t>(d);
                for (size_t x = 0; x + shift < width; ++x) out[x] &= static_cast<uint8_t>(v[x + shift] > need ? 1 : 0);
                for (size_t x = shift; x < width; ++x) out[x] &= static_cast<uint8_t>(v[x - shift] > need ? 1 : 0);
            }
        }
    });
}

/// Nächster Punkt mit kOther, von seed aus über offene Pixel in höchstens steps Schritten; sonst x = -1.
FillSeed nearestFar(const FillRequest& q, const std::vector<uint8_t>& open, const std::vector<uint8_t>& far,
                    FillSeed seed, int32_t steps) {
    const int32_t side = 2 * steps + 1;
    std::vector<uint8_t> seen(static_cast<size_t>(side) * static_cast<size_t>(side), 0);
    std::vector<FillSeed> queue{seed};
    seen[static_cast<size_t>(steps * side + steps)] = 1;
    for (size_t i = 0; i < queue.size(); ++i) {
        const FillSeed p = queue[i];
        if (far[static_cast<size_t>(p.y) * static_cast<size_t>(q.width) + static_cast<size_t>(p.x)] == kOther) return p;
        const FillSeed around[4] = {{p.x - 1, p.y}, {p.x + 1, p.y}, {p.x, p.y - 1}, {p.x, p.y + 1}};
        for (const FillSeed& n : around) {
            const int32_t lx = n.x - seed.x + steps, ly = n.y - seed.y + steps;
            if (n.x < 0 || n.y < 0 || n.x >= q.width || n.y >= q.height || lx < 0 || ly < 0 || lx >= side || ly >= side) continue;
            uint8_t& mark = seen[static_cast<size_t>(ly * side + lx)];
            if (mark != 0 || open[static_cast<size_t>(n.y) * static_cast<size_t>(q.width) + static_cast<size_t>(n.x)] == 0) continue;
            mark = 1;
            queue.push_back(n);
        }
    }
    return {-1, -1};
}

/// Lässt die Füllung (kMine) und die Gebiete jenseits der Lücken (kOther) gleich schnell über offene Pixel wachsen.
void growBack(const FillRequest& q, const std::vector<uint8_t>& open, std::vector<uint8_t>& map, int32_t steps, Bounds& bounds) {
    const auto width = static_cast<size_t>(q.width);
    const int32_t reach = 2 * steps;  // weiter weg kann nichts mehr auf die Füllung treffen
    const int32_t x0 = std::max(0, bounds.left - reach), x1 = std::min(q.width, bounds.right + reach);
    const int32_t y0 = std::max(0, bounds.top - reach), y1 = std::min(q.height, bounds.bottom + reach);
    std::vector<FillSeed> fronts[2];  // 0 = jenseits, 1 = Füllung; bei Gleichstand gewinnt jenseits
    const auto eachFree = [&](FillSeed p, auto&& visit) {
        const size_t i = static_cast<size_t>(p.y) * width + static_cast<size_t>(p.x);
        if (p.x > 0 && map[i - 1] == 0 && open[i - 1] != 0) visit(FillSeed{p.x - 1, p.y}, i - 1);
        if (p.x < q.width - 1 && map[i + 1] == 0 && open[i + 1] != 0) visit(FillSeed{p.x + 1, p.y}, i + 1);
        if (p.y > 0 && map[i - width] == 0 && open[i - width] != 0) visit(FillSeed{p.x, p.y - 1}, i - width);
        if (p.y < q.height - 1 && map[i + width] == 0 && open[i + width] != 0) visit(FillSeed{p.x, p.y + 1}, i + width);
    };
    for (int32_t y = y0; y < y1; ++y) {
        if (cancelled(q)) return;
        const uint8_t* row = map.data() + static_cast<size_t>(y) * width;
        for (int32_t x = x0; x < x1; ++x) {
            if (row[x] == 0) continue;
            bool edge = false;
            eachFree({x, y}, [&](FillSeed, size_t) { edge = true; });
            if (edge) fronts[row[x] == kMine ? 1 : 0].push_back({x, y});
        }
    }
    std::vector<FillSeed> next;
    for (int32_t step = 0; step < steps && !fronts[1].empty(); ++step) {
        if (cancelled(q)) return;
        for (int side = 0; side < 2; ++side) {
            const uint8_t label = side == 1 ? kMine : kOther;
            next.clear();
            for (const FillSeed& p : fronts[side]) {
                eachFree(p, [&](FillSeed n, size_t i) {
                    map[i] = label;
                    if (side == 1) bounds.add(n.x, n.x, n.y);
                    next.push_back(n);
                });
            }
            fronts[side].swap(next);
        }
    }
}

/// Saum: unberührte Nachbarn (8er) der Fläche; erweitert bounds um ihn.
void addEdge(FillMask& mask, const Bounds& area) {
    mask.left = std::max(0, area.left - 1);
    mask.top = std::max(0, area.top - 1);
    mask.right = std::min(mask.width, area.right + 1);
    mask.bottom = std::min(mask.height, area.bottom + 1);
    const auto width = static_cast<size_t>(mask.width);
    std::vector<uint8_t> near(width + 2);
    for (int32_t y = mask.top; y < mask.bottom; ++y) {
        uint8_t* row = mask.cells.data() + static_cast<size_t>(y) * width;
        const uint8_t* above = y > 0 ? row - width : row;
        const uint8_t* below = y < mask.height - 1 ? row + width : row;
        for (size_t x = 0; x < width; ++x) near[x + 1] = static_cast<uint8_t>((above[x] | row[x] | below[x]) & FillMask::kArea);
        for (size_t x = 0; x < width; ++x) {
            const bool touches = (near[x] | near[x + 1] | near[x + 2]) != 0;
            row[x] = (row[x] & FillMask::kArea) != 0 ? FillMask::kArea : touches ? FillMask::kEdge : 0;
        }
    }
}

}  // namespace

FillMask floodFill(const FillRequest& q) {
    FillMask mask;
    if (q.rgba == nullptr || q.width <= 0 || q.height <= 0) return mask;
    const size_t count = static_cast<size_t>(q.width) * static_cast<size_t>(q.height);
    Bounds bounds{q.width, q.height};
    std::vector<uint8_t> open, column, map;
    for (const FillSeed& seed : q.seeds) {
        if (seed.x < 0 || seed.y < 0 || seed.x >= q.width || seed.y >= q.height) continue;
        mask.width = q.width;
        mask.height = q.height;
        if (mask.cells.empty()) mask.cells.assign(count, 0);
        // Schon in der Fläche eines anderen Startpunkts (z. B. Tropfen auf der Symmetrieachse).
        if (mask.cells[static_cast<size_t>(seed.y) * static_cast<size_t>(q.width) + static_cast<size_t>(seed.x)] != 0) continue;
        markOpen(q, seed, open);
        const int32_t gap = std::clamp(q.gap, 0, kMaxFillGap);
        FillSeed start{-1, -1};
        if (gap > 0) columnDistance(q, open, gap / 2 + 2, column);
        for (int32_t g = gap; g > 0 && start.x < 0 && !cancelled(q); g /= 2) {
            // Halbe Lücke plus ein halber Pixel: gemessen wird von Pixelmitte zu Pixelmitte.
            const float radius = static_cast<float>(g) * 0.5f + 0.5f;
            markFar(q, column, radius, map);
            const auto reach = static_cast<int32_t>(radius);
            start = nearestFar(q, open, map, seed, 3 * reach + 3);
            if (start.x < 0) continue;
            floodSpans(q, map, start, kOther, kMine, bounds);
            growBack(q, open, map, 4 * reach + 4, bounds);  // reicht auch in spitze Ecken
            for (size_t i = 0; i < count; ++i) mask.cells[i] |= static_cast<uint8_t>(map[i] & FillMask::kArea);
        }
        if (start.x < 0) {
            floodSpans(q, open, seed, 1, FillMask::kArea, bounds);
            for (size_t i = 0; i < count; ++i) mask.cells[i] |= static_cast<uint8_t>(open[i] & FillMask::kArea);
        }
        if (cancelled(q)) return {};
    }
    if (bounds.right > bounds.left) addEdge(mask, bounds);
    return mask;
}

FillMask floodFill(const uint8_t* rgba, int32_t width, int32_t height, int32_t x, int32_t y, float threshold) {
    return floodFill(FillRequest{rgba, width, height, {{x, y}}, threshold, 0, nullptr});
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

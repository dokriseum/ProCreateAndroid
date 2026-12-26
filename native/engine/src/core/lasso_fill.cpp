#include "atelier/lasso_fill.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <utility>

namespace atelier {

namespace {

/// Weiter weg liegt kein sinnvoller Punkt; hält y · kUnit in 32 Bit.
constexpr float kLimit = 1.0e6f;

/// Abrunden auch für negative Zahlen.
int32_t floorDiv(int32_t a, int32_t b) { return a >= 0 ? a / b : -((-a + b - 1) / b); }

/// Fläche links von t neben einer Kante, die über die Höhe dy von x0 nach x1 läuft (x0 ≤ x1): ∫ max(0, t − X) dy.
double areaLeftOf(double t, double x0, double x1, double dy) {
    if (t <= x0) return 0.0;
    if (t >= x1) return dy * (t - (x0 + x1) * 0.5);
    return dy * (t - x0) * (t - x0) / (2.0 * (x1 - x0));
}

}  // namespace

void LassoFill::begin(SurfaceSize canvas, std::vector<SymmetryCopy> copies, float originX, float originY) {
    end();
    canvas_ = canvas;
    columns_ = (canvas.width + kCell - 1) / kCell;
    rows_ = (canvas.height + kCell - 1) / kCell;
    copies_ = std::move(copies);
    originX_ = originX;
    originY_ = originY;
    const size_t cells = static_cast<size_t>(columns_) * static_cast<size_t>(rows_);
    fields_.resize(copies_.size() + 1);
    for (Field& field : fields_) field.cells.resize(cells);
    dirty_.assign(cells, false);
    row_.assign(static_cast<size_t>(canvas.width) + 1, 0);
}

void LassoFill::end() {
    fields_.clear();
    copies_.clear();
    dirty_.clear();
    dirtyList_.clear();
    started_ = false;
    touched_ = 0;
}

LassoFill::Vertex LassoFill::vertexOf(float x, float y) {
    return {std::clamp(x, -kLimit, kLimit),
            static_cast<int32_t>(std::lround(static_cast<double>(std::clamp(y, -kLimit, kLimit)) * kUnit))};
}

LassoFill::Vertex LassoFill::mapped(ShapePoint point, size_t field) const {
    if (field == 0) return vertexOf(point.x, point.y);
    const SymmetryCopy& c = copies_[field - 1];
    const float x = point.x - originX_, y = point.y - originY_;
    return vertexOf(originX_ + c.a * x + c.c * y, originY_ + c.b * x + c.d * y);
}

void LassoFill::add(ShapePoint point) {
    if (fields_.empty() || !std::isfinite(point.x) || !std::isfinite(point.y)) return;
    for (size_t i = 0; i < fields_.size(); ++i) {
        Field& field = fields_[i];
        const Vertex v = mapped(point, i);
        if (!started_) {
            field.start = v;
        } else {
            triangle(field, field.start, field.last, v);
        }
        field.last = v;
    }
    if (!started_) first_ = point;
    previous_ = point;
    started_ = true;
}

double LassoFill::cost(const std::vector<ShapePoint>& points) const {
    double sum = 0.0;
    ShapePoint start = first_, last = previous_;
    bool started = started_;
    for (const ShapePoint& p : points) {
        if (started) {
            const double ax = last.x - start.x, ay = last.y - start.y;
            const double bx = p.x - start.x, by = p.y - start.y;
            // Fläche des Dreiecks, dazu sein Rand: auch ein dünner Streifen fasst jede Zelle entlang der Sehne an.
            sum += std::abs(ax * by - ay * bx) * 0.5 + std::hypot(bx, by) * kCell * 0.25;
        } else {
            start = p;
            started = true;
        }
        last = p;
    }
    return std::isfinite(sum) ? sum * static_cast<double>(std::max<size_t>(fields_.size(), 1)) : 0.0;
}

void LassoFill::edgeRow(const Vertex& a, const Vertex& b, int32_t row, int32_t left, int32_t right) {
    // Immer von oben nach unten gerechnet: dieselbe Kante ergibt in beiden Richtungen dieselben Beträge.
    const bool down = a.y < b.y;
    const Vertex& top = down ? a : b;
    const Vertex& bottom = down ? b : a;
    const int32_t y0 = std::max(top.y, row * kUnit);
    const int32_t y1 = std::min(bottom.y, (row + 1) * kUnit);
    if (y1 <= y0) return;
    const double slope = (bottom.x - top.x) / static_cast<double>(bottom.y - top.y);
    double x0 = top.x + slope * static_cast<double>(y0 - top.y);
    double x1 = top.x + slope * static_cast<double>(y1 - top.y);
    if (x0 > x1) std::swap(x0, x1);
    const int32_t sign = down ? 1 : -1;
    const int32_t dy = y1 - y0;
    const auto column = [&](double x) {
        return static_cast<int32_t>(std::clamp(x, static_cast<double>(left), static_cast<double>(right)));
    };
    const int32_t from = column(std::floor(x0));
    const int32_t to = column(std::ceil(x1));
    int32_t previous = 0;
    double before = areaLeftOf(from, x0, x1, dy);
    for (int32_t x = from; x < to; ++x) {
        const double after = areaLeftOf(x + 1, x0, x1, dy);
        const auto value = static_cast<int32_t>(std::lround(after - before));
        row_[static_cast<size_t>(x)] += sign * (value - previous);
        previous = value;
        before = after;
    }
    row_[static_cast<size_t>(to)] += sign * (dy - previous);
}

void LassoFill::triangle(Field& field, const Vertex& a, const Vertex& b, const Vertex& c) {
    const int32_t top = std::min({a.y, b.y, c.y});
    const int32_t bottom = std::max({a.y, b.y, c.y});
    if (top == bottom) return;
    const int32_t firstRow = std::max(floorDiv(top, kUnit), 0);
    const int32_t lastRow = std::min(floorDiv(bottom - 1, kUnit), canvas_.height - 1);
    const Vertex* edges[3][2] = {{&a, &b}, {&b, &c}, {&c, &a}};
    for (int32_t row = firstRow; row <= lastRow; ++row) {
        // Spanne der Zeile: von der linken bis zur rechten Kante.
        double minX = canvas_.width, maxX = 0.0;
        for (const auto& edge : edges) {
            const Vertex& p = edge[0]->y < edge[1]->y ? *edge[0] : *edge[1];
            const Vertex& q = edge[0]->y < edge[1]->y ? *edge[1] : *edge[0];
            const int32_t y0 = std::max(p.y, row * kUnit), y1 = std::min(q.y, (row + 1) * kUnit);
            if (y1 <= y0) continue;
            const double slope = (q.x - p.x) / static_cast<double>(q.y - p.y);
            const double x0 = p.x + slope * static_cast<double>(y0 - p.y);
            const double x1 = p.x + slope * static_cast<double>(y1 - p.y);
            minX = std::min({minX, x0, x1});
            maxX = std::max({maxX, x0, x1});
        }
        const auto left = static_cast<int32_t>(std::clamp(std::floor(minX), 0.0, static_cast<double>(canvas_.width)));
        const auto right = static_cast<int32_t>(std::clamp(std::ceil(maxX), 0.0, static_cast<double>(canvas_.width)));
        if (right <= left) continue;
        for (const auto& edge : edges) edgeRow(*edge[0], *edge[1], row, left, right);
        const size_t cellRow = static_cast<size_t>(row / kCell) * static_cast<size_t>(columns_);
        const size_t offsetRow = static_cast<size_t>(row % kCell) * kCell;
        int32_t value = 0;
        for (int32_t x = left; x < right;) {
            const int32_t column = x / kCell;
            const int32_t stop = std::min(right, (column + 1) * kCell);
            const size_t index = cellRow + static_cast<size_t>(column);
            Cell* cell = field.cells[index].get();
            bool changed = false;
            for (; x < stop; ++x) {
                value += row_[static_cast<size_t>(x)];
                row_[static_cast<size_t>(x)] = 0;
                if (value == 0) continue;
                if (cell == nullptr) {
                    field.cells[index] = std::make_unique<Cell>();
                    cell = field.cells[index].get();
                    cell->fill(0);
                }
                int16_t& stored = (*cell)[offsetRow + static_cast<size_t>(x % kCell)];
                stored = static_cast<int16_t>(stored + value);
                changed = true;
            }
            if (changed && !dirty_[index]) {
                dirty_[index] = true;
                dirtyList_.push_back(index);
            }
        }
        row_[static_cast<size_t>(right)] = 0;
        touched_ += static_cast<uint64_t>(right - left);
    }
}

int32_t LassoFill::unitCoverage(size_t cell, size_t offset) const {
    int32_t sum = 0;
    for (const Field& field : fields_) {
        const Cell* values = field.cells[cell].get();
        if (values != nullptr) sum += std::min(std::abs(static_cast<int32_t>((*values)[offset])), kUnit);
    }
    return std::min(sum, kUnit);
}

uint8_t LassoFill::coverage(int32_t x, int32_t y) const {
    if (fields_.empty() || x < 0 || y < 0 || x >= canvas_.width || y >= canvas_.height) return 0;
    const size_t cell = static_cast<size_t>(y / kCell) * static_cast<size_t>(columns_) + static_cast<size_t>(x / kCell);
    const int32_t value = unitCoverage(cell, static_cast<size_t>(y % kCell) * kCell + static_cast<size_t>(x % kCell));
    return static_cast<uint8_t>((value * 255 + kUnit / 2) / kUnit);
}

void LassoFill::coverage(int32_t x, int32_t y, int32_t width, int32_t height, std::vector<uint8_t>& out) const {
    out.resize(static_cast<size_t>(width) * static_cast<size_t>(height));
    size_t i = 0;
    for (int32_t row = y; row < y + height; ++row) {
        for (int32_t column = x; column < x + width; ++column) out[i++] = coverage(column, row);
    }
}

bool LassoFill::touches(const rhi::Rect& rect) const {
    if (fields_.empty()) return false;
    const auto left = std::max(static_cast<int32_t>(rect.x), 0);
    const auto top = std::max(static_cast<int32_t>(rect.y), 0);
    const auto right = std::min(static_cast<int32_t>(rect.x + rect.width), canvas_.width);
    const auto bottom = std::min(static_cast<int32_t>(rect.y + rect.height), canvas_.height);
    for (int32_t cy = top / kCell; cy * kCell < bottom; ++cy) {
        for (int32_t cx = left / kCell; cx * kCell < right; ++cx) {
            const size_t cell = static_cast<size_t>(cy) * static_cast<size_t>(columns_) + static_cast<size_t>(cx);
            for (const Field& field : fields_) {
                const Cell* values = field.cells[cell].get();
                if (values == nullptr) continue;
                for (int32_t y = std::max(top, cy * kCell); y < std::min(bottom, (cy + 1) * kCell); ++y) {
                    for (int32_t x = std::max(left, cx * kCell); x < std::min(right, (cx + 1) * kCell); ++x) {
                        if ((*values)[static_cast<size_t>(y % kCell) * kCell + static_cast<size_t>(x % kCell)] != 0) return true;
                    }
                }
            }
        }
    }
    return false;
}

std::vector<rhi::Rect> LassoFill::takeDirty() {
    std::sort(dirtyList_.begin(), dirtyList_.end());
    std::vector<rhi::Rect> out;
    for (size_t i = 0; i < dirtyList_.size();) {
        const size_t first = dirtyList_[i];
        const size_t row = first / static_cast<size_t>(columns_);
        size_t last = first;
        while (++i < dirtyList_.size() && dirtyList_[i] == last + 1 && dirtyList_[i] / static_cast<size_t>(columns_) == row) {
            last = dirtyList_[i];
        }
        const auto x = static_cast<int32_t>(first % static_cast<size_t>(columns_)) * kCell;
        const auto y = static_cast<int32_t>(row) * kCell;
        const int32_t right = std::min(x + static_cast<int32_t>(last - first + 1) * kCell, canvas_.width);
        const int32_t bottom = std::min(y + kCell, canvas_.height);
        out.push_back({static_cast<float>(x), static_cast<float>(y), static_cast<float>(right - x),
                       static_cast<float>(bottom - y)});
    }
    for (size_t cell : dirtyList_) dirty_[cell] = false;
    dirtyList_.clear();
    return out;
}

}  // namespace atelier

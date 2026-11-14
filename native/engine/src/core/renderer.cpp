#include "atelier/renderer.h"

#include "atelier/flood_fill.h"
#include "atelier/tile_codec.h"

#include <algorithm>
#include <cmath>
#include <chrono>

namespace atelier {

namespace {

constexpr rhi::Color kTransparent{0.0f, 0.0f, 0.0f, 0.0f};
/// Pinselcursor beim Hover (Spec 03 §7): halbtransparente Scheibe in Pinselgröße.
constexpr rhi::Color kHoverColor{0.5f, 0.5f, 0.5f, 1.0f};
constexpr float kHoverOpacity = 0.35f;
constexpr float kHoverHardness = 0.9f;
/// Zuschlag um Dabs: 1 px Kantenglättung im Shader plus Rundung.
constexpr float kDabPadding = 2.0f;
/// Schwere Lasur: Faktor auf den Abstand der Pinselfarbe zum Grau.
constexpr float kHeavySaturation = 1.33f;
/// Zuschlag auf dem Bildschirm für die lineare Filterung beim Skalieren der Leinwand.
constexpr float kScreenPadding = 2.0f;

/// Schachbrett bei ausgeblendetem Hintergrund (Transparenz): Kantenlänge eines Felds in Leinwandpixeln.
constexpr float kCheckerCell = 32.0f;

constexpr rhi::TextureDesc kPageDesc{TileAtlas::kPageSize, TileAtlas::kPageSize, rhi::TextureFormat::RGBA8,
                                     rhi::TextureFilter::Linear, /* renderTarget = */ true};
constexpr rhi::TextureDesc kScratchDesc{TileGrid::kTileSize, TileGrid::kTileSize, rhi::TextureFormat::RGBA8,
                                        rhi::TextureFilter::Nearest, /* renderTarget = */ true};
constexpr size_t kPageBytes = static_cast<size_t>(TileAtlas::kPageSize) * TileAtlas::kPageSize * 4;

rhi::Rect inflate(const rhi::Rect& r, float by) {
    if (r.isEmpty()) return r;
    return {r.x - by, r.y - by, r.width + 2 * by, r.height + 2 * by};
}

bool intersects(const rhi::Rect& a, const rhi::Rect& b) {
    return !a.isEmpty() && !b.isEmpty() && a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height &&
           b.y < a.y + a.height;
}

int64_t nowMillis() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

rhi::Color premultiplied(const rhi::Color& c) { return {c.r * c.a, c.g * c.a, c.b * c.a, c.a}; }

rhi::Texture* pageOf(std::vector<std::unique_ptr<rhi::Texture>>& pages, TileSlot slot) {
    return slot.valid() && static_cast<size_t>(slot.page) < pages.size() ? pages[static_cast<size_t>(slot.page)].get()
                                                                         : nullptr;
}

}  // namespace

Renderer::Renderer(SurfaceSize canvasSize)
    : grid_(canvasSize),
      below_(grid_.tileCount()),
      above_(grid_.tileCount()),
      final_(grid_.tileCount()),
      belowDirty_(grid_.tileCount(), true),
      aboveDirty_(grid_.tileCount(), true),
      finalDirty_(grid_.tileCount(), true) {
    syncLayers(LayerStack::initial());
}

}  // namespace atelier

namespace atelier::rhi {

Rect Transform2D::mapBounds(const Rect& r) const {
    const float xs[4] = {mapX(r.x, r.y), mapX(r.x + r.width, r.y), mapX(r.x, r.y + r.height),
                         mapX(r.x + r.width, r.y + r.height)};
    const float ys[4] = {mapY(r.x, r.y), mapY(r.x + r.width, r.y), mapY(r.x, r.y + r.height),
                         mapY(r.x + r.width, r.y + r.height)};
    const auto [minX, maxX] = std::minmax_element(std::begin(xs), std::end(xs));
    const auto [minY, maxY] = std::minmax_element(std::begin(ys), std::end(ys));
    return {*minX, *minY, *maxX - *minX, *maxY - *minY};
}

}  // namespace atelier::rhi

namespace atelier {

rhi::Rect Renderer::dabBounds(const rhi::DabInstance& dab, bool shaped) {
    constexpr float kSqrt2 = 1.41421356f;
    const float extent = dab.radius * (shaped ? kSqrt2 : 1.0f) + kDabPadding;
    return {dab.x - extent, dab.y - extent, 2 * extent, 2 * extent};
}

rhi::Rect Renderer::toScreen(const rhi::Rect& canvas, const CanvasLayout& layout) {
    if (canvas.isEmpty()) return canvas;
    return inflate(layout.transform().mapBounds(canvas), kScreenPadding);
}

rhi::Transform2D CanvasLayout::transform() const {
    const float c = std::cos(rotation) * scale;
    const float s = std::sin(rotation) * scale;
    return {c, s, -s, c, originX, originY};
}

rhi::Transform2D CanvasLayout::inverse() const {
    const float c = std::cos(rotation) / scale;
    const float s = std::sin(rotation) / scale;
    // Zeilen der inversen Drehung (c, s; −s, c), dann der Ursprung zurückverschoben.
    return {c, -s, s, c, -(c * originX + s * originY), -(-s * originX + c * originY)};
}

StrokePoint CanvasLayout::toCanvas(float screenX, float screenY, float pressure) const {
    const float dx = screenX - originX;
    const float dy = screenY - originY;
    const float c = std::cos(rotation);
    const float s = std::sin(rotation);
    return {(c * dx + s * dy) / scale, (-s * dx + c * dy) / scale, pressure};
}

rhi::Rect Renderer::slotRegion(TileSlot slot, size_t tile) const {
    const rhi::Rect slotRect = TileAtlas::slotRect(slot);
    const rhi::Rect tileRect = grid_.tileRect(tile);
    return {slotRect.x, slotRect.y, tileRect.width, tileRect.height};
}

rhi::Rect Renderer::scratchRect(size_t tile) const {
    const rhi::Rect r = grid_.tileRect(tile);
    return {0.0f, 0.0f, r.width, r.height};
}

void Renderer::init(rhi::Device& device) {
    const SurfaceSize canvas = canvasSize();
    // Gleitkomma, damit additive Lasuren mit wenig Fluss nicht in 8-Bit-Stufen zerfallen (Architektur §4.4);
    // ohne Unterstützung genügt RGBA8.
    strokeTexture_ = device.createTexture({canvas.width, canvas.height, rhi::TextureFormat::RGBA16F,
                                           rhi::TextureFilter::Linear, /* renderTarget = */ true},
                                          nullptr);
    if (!strokeTexture_) {
        strokeTexture_ = device.createTexture({canvas.width, canvas.height, rhi::TextureFormat::RGBA8,
                                               rhi::TextureFilter::Linear, /* renderTarget = */ true},
                                              nullptr);  // wird zu Strichbeginn geleert
    }
    strokeVisible_ = false;
    const uint8_t checker[16] = {0xFF, 0xFF, 0xFF, 0xFF, 0xD9, 0xD9, 0xD9, 0xFF,
                                 0xD9, 0xD9, 0xD9, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF};
    checkerTexture_ = device.createTexture(
        {2, 2, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest, /* renderTarget = */ false, /* repeat = */ true},
        checker);
    scratch_[0] = device.createTexture(kScratchDesc, nullptr);
    scratch_[1] = device.createTexture(kScratchDesc, nullptr);
    thumbnailTexture_ = device.createTexture({kThumbnailSize, kThumbnailSize, rhi::TextureFormat::RGBA8,
                                              rhi::TextureFilter::Linear, /* renderTarget = */ true},
                                             nullptr);
    for (const auto& layer : layers_) thumbnailsDirty_.insert(layer.id);

    // Ebenen-Seiten mit gesichertem Inhalt wiederherstellen; ohne Sicherung ist der Inhalt verloren und wird geleert.
    layerPages_.clear();
    pagesToClear_.clear();
    for (int32_t p = 0; p < layerAtlas_.pageCount(); ++p) {
        const auto index = static_cast<size_t>(p);
        const bool saved = index < savedPages_.size() && savedPages_[index].size() == kPageBytes;
        layerPages_.push_back(device.createTexture(kPageDesc, saved ? savedPages_[index].data() : nullptr));
        if (!saved) pagesToClear_.push_back(index);
    }
    savedPages_.clear();
    savedPages_.shrink_to_fit();

    // Caches werden nicht gesichert, sondern aus den Ebenen neu aufgebaut.
    cachePages_.clear();
    cacheAtlas_ = TileAtlas();
    below_ = TileLayer(grid_.tileCount());
    above_ = TileLayer(grid_.tileCount());
    final_ = TileLayer(grid_.tileCount());
    markAll(belowDirty_);
    markAll(aboveDirty_);
    markAll(finalDirty_);
    fullRedraw_ = true;
}

void Renderer::release(rhi::Device* device) {
    // Ein direkt malender Strich steht schon in der Ebene: mit Gerät als eigener Schritt übernehmen, sonst bleibt er
    // ohne Rückgängig-Schritt (seine Snapshots gehen mit dem Gerät verloren).
    if (!directSnapshots_.empty()) {
        if (device != nullptr) {
            commitDirect();
        } else {
            for (auto& [tile, snapshot] : directSnapshots_) releaseGpuSnapshot(snapshot);
            directSnapshots_.clear();
        }
    }
    // Undo-Kopien auf der GPU gingen mit dem Gerät verloren: vorher zurücklesen (einmaliges Warten beim App-Wechsel).
    if (device != nullptr) {
        spillSnapshots(*device, SIZE_MAX);
    } else if (gpuSnapshots_ > 0) {
        std::set<uint64_t> all, lost;
        records_.forEach([&](uint64_t id, TileSnapshot& t) {
            all.insert(id);
            if (t.onGpu()) lost.insert(id);
            return true;
        });
        for (uint64_t id : lost) all.erase(id);
        records_.retainOnly(all);  // ohne Gerät nicht zu retten: betroffene Einträge verwerfen
        gpuSnapshots_ = 0;
    }
    undoPages_.clear();
    undoAtlas_ = TileAtlas();
    if (device != nullptr && pagesToClear_.empty()) {
        savedPages_.assign(layerPages_.size(), {});
        for (size_t p = 0; p < layerPages_.size(); ++p) {
            if (!layerPages_[p]) continue;
            savedPages_[p].resize(kPageBytes);
            if (!device->readTexture(*layerPages_[p], savedPages_[p].data())) {
                savedPages_[p].clear();
            }
        }
    }
    checkerTexture_.reset();
    for (auto& [id, entry] : brushImages_) {
        entry.shape.reset();  // die Bilder bleiben auf der CPU
        entry.grain.reset();
    }
    strokeTexture_.reset();
    smudgeTexture_.reset();
    smudgePrev_.reset();
    scratch_[0].reset();
    scratch_[1].reset();
    thumbnailTexture_.reset();
    layerPages_.clear();
    cachePages_.clear();

    // Ohne Strich-Puffer kann ein laufender Strich nicht fortgesetzt werden.
    stroke_.end();
    secondaryStroke_.end();
    dualPrimary_.reset();
    dualSecondary_.reset();
    strokePointer_ = -1;
    strokeVisible_ = false;
    dabs_.clear();
    ops_.clear();
    predictionDabs_.clear();
    dirtyCanvas_ = {};
    strokeBounds_ = {};
    fullRedraw_ = true;
}

CanvasLayout Renderer::fitCanvas(SurfaceSize canvas, SurfaceSize surface) {
    const float availableW = std::max(1.0f, static_cast<float>(surface.width) - 2.0f * kCanvasMargin);
    const float availableH = std::max(1.0f, static_cast<float>(surface.height) - 2.0f * kCanvasMargin);
    const float scale = std::min(availableW / static_cast<float>(canvas.width),
                                 availableH / static_cast<float>(canvas.height));
    const float w = static_cast<float>(canvas.width) * scale;
    const float h = static_cast<float>(canvas.height) * scale;
    const float x = (static_cast<float>(surface.width) - w) * 0.5f;
    const float y = (static_cast<float>(surface.height) - h) * 0.5f;
    return {{x, y, w, h}, scale, 0.0f, x, y};
}

CanvasLayout Renderer::layoutOf(SurfaceSize canvas, const ViewTransform& view) {
    CanvasLayout layout{{}, std::max(view.scale, 1e-4f), view.rotation, view.originX, view.originY};
    layout.screenRect = layout.transform().mapBounds(
        {0.0f, 0.0f, static_cast<float>(canvas.width), static_cast<float>(canvas.height)});
    return layout;
}

CanvasLayout Renderer::layoutFor(SurfaceSize surface) const {
    return view_ ? layoutOf(canvasSize(), *view_) : fitCanvas(canvasSize(), surface);
}

void Renderer::setView(const ViewTransform* view) {
    if (view != nullptr) {
        view_ = *view;
    } else {
        view_.reset();
    }
    fullRedraw_ = true;
}

// --- Ebenen --------------------------------------------------------------------

void Renderer::markAll(Flags& flags) { std::fill(flags.begin(), flags.end(), true); }

void Renderer::markTiles(Flags& flags, const rhi::Rect& canvasRect) {
    for (size_t tile : grid_.tilesIn(canvasRect)) flags[tile] = true;
}

void Renderer::markLayerTiles(Flags& flags, size_t layer) {
    for (size_t tile : layers_[layer].allocatedTiles()) flags[tile] = true;
}

size_t Renderer::layerIndex(int64_t id) const {
    for (size_t i = 0; i < layers_.size(); ++i) {
        if (layers_[i].id == id) return i;
    }
    return layers_.size();
}

void Renderer::cancelStroke() {
    if (!stroke_.active()) return;
    stroke_.end();
    secondaryStroke_.end();
    strokePointer_ = -1;
    predictionDabs_.clear();
    ops_.push_back({OpType::CancelStroke});
}

void Renderer::syncLayers(const LayerStack& stack) {
    if (stack.layers.empty()) return;

    if (stack.background != background_ || stack.backgroundVisible != backgroundVisible_) {
        background_ = stack.background;
        backgroundVisible_ = stack.backgroundVisible;
        markAll(belowDirty_);  // der Hintergrund ist der Ausgangspunkt jedes Tiles unten
        markAll(finalDirty_);
        fullRedraw_ = true;
    }

    const int64_t oldActiveId = layers_.empty() ? 0 : layers_[active_].id;
    const bool oldAboveNormal = layers_.empty() || aboveAllNormal();
    std::vector<int64_t> oldOrder;
    for (const auto& layer : layers_) oldOrder.push_back(layer.id);

    // Neue Reihenfolge aus den vorhandenen Ebenen (per Id) und neuen, leeren aufbauen.
    std::vector<TileLayer> next;
    std::vector<bool> taken(layers_.size(), false);
    std::vector<size_t> changed;  // Ebenen (neuer Index), deren Sichtbarkeit, Deckkraft oder Füllmethode sich änderte
    for (const LayerDesc& desc : stack.layers) {
        const size_t old = layerIndex(desc.id);
        if (old < layers_.size() && !taken[old]) {
            taken[old] = true;
            next.push_back(std::move(layers_[old]));
            const TileLayer& l = next.back();
            if (l.visible != desc.visible || l.opacity != desc.opacity || l.blendMode != desc.blendMode) {
                changed.push_back(next.size() - 1);
            }
        } else if (auto revived = removed_.find(desc.id); revived != removed_.end()) {
            // Rückgängig/Wiederholen bringt eine entfernte Ebene samt Pixeln zurück (Ids werden nie neu vergeben).
            next.push_back(std::move(revived->second));
            removed_.erase(revived);
            thumbnailsDirty_.insert(desc.id);
        } else {
            next.emplace_back(grid_.tileCount());
            next.back().id = desc.id;
            thumbnailsDirty_.insert(desc.id);  // leeres Vorschaubild
        }
        next.back().locked = desc.locked;
        next.back().visible = desc.visible;
        next.back().opacity = std::clamp(desc.opacity, 0.0f, 1.0f);
        next.back().blendMode = desc.blendMode;
    }
    // Entfernte Ebenen behalten ihre Pixel, bis die Historie sie nicht mehr braucht (retainHistory).
    for (size_t i = 0; i < layers_.size(); ++i) {
        if (taken[i]) continue;
        removed_.insert_or_assign(layers_[i].id, std::move(layers_[i]));
    }

    layers_ = std::move(next);
    active_ = layerIndex(stack.activeId);
    if (active_ >= layers_.size()) active_ = layers_.size() - 1;

    std::vector<int64_t> newOrder;
    for (const auto& layer : layers_) newOrder.push_back(layer.id);
    if (newOrder != oldOrder || layers_[active_].id != oldActiveId) {
        cancelStroke();  // der Strich gehört zu einer Ebene, die nicht mehr aktiv oder nicht mehr da ist
        markAll(belowDirty_);
        markAll(aboveDirty_);
        markAll(finalDirty_);
        fullRedraw_ = true;
        return;
    }
    if (aboveAllNormal() != oldAboveNormal) {
        // Der Cache oben wird nutzbar oder unbrauchbar: oben und fertig ganz neu.
        markAll(aboveDirty_);
        markAll(finalDirty_);
    }
    // Tile-genau: nur die belegten Tiles geänderter Ebenen im zuständigen Cache und im fertigen Bild.
    for (size_t index : changed) {
        if (index < active_) markLayerTiles(belowDirty_, index);
        if (index > active_) markLayerTiles(aboveDirty_, index);
        markLayerTiles(finalDirty_, index);
        fullRedraw_ = true;
    }
}

// --- Eingabe -------------------------------------------------------------------

void Renderer::appendDabs(size_t firstNewDab, OpType type) {
    const size_t added = dabs_.size() - firstNewDab;
    if (added == 0) {
        return;
    }
    if (!ops_.empty() && ops_.back().type == type && ops_.back().first + ops_.back().count == firstNewDab) {
        ops_.back().count += added;
    } else {
        ops_.push_back({type, firstNewDab, added});
    }
}

void Renderer::applyInput(const InputSample* samples, size_t count, SurfaceSize surface) {
    if (count > 0) lastInputMillis_ = nowMillis();
    const CanvasLayout layout = layoutFor(surface);
    for (size_t i = 0; i < count; ++i) {
        const InputSample& s = samples[i];
        StrokePoint point = layout.toCanvas(s.x, s.y, s.pressure);
        point.azimuth = s.orientation - layout.rotation;  // Azimut relativ zur gedrehten Leinwand
        point.tilt = s.tilt;
        point.roll = s.barrelRoll;
        const bool owner = stroke_.active() && s.pointerId == strokePointer_;

        // Vorhersage (Spec 10 §3): verlängert den Strich nur zur Anzeige, bis das nächste echte Sample sie ersetzt.
        if ((s.flags & InputFlags::Predicted) != 0) {
            if (owner && s.phase == InputPhase::Move) updatePreview(&point, s.timestampNanos);
            continue;
        }
        if (s.phase == InputPhase::Down) predictionDabs_.clear();

        size_t before = dabs_.size();
        // Dual Brush (§3.14): der zweite Teil folgt denselben Punkten; seine Dabs bekommen eigene Ops.
        const auto secondary = [&](auto&& step) {
            if (!secondaryStroke_.active()) return;
            appendDabs(before);
            const size_t mid = dabs_.size();
            step();
            appendDabs(mid, OpType::SecondaryDabs);
            before = dabs_.size();
        };
        switch (s.phase) {
            case InputPhase::Down:
                // Ein weiterer Finger während eines Strichs malt nicht mit (Gesten folgen in M1-IN-02);
                // auf eine ausgeblendete Ebene wird nicht gemalt.
                if (stroke_.active() || !layers_[active_].visible || layers_[active_].locked) break;
            {
                strokePointer_ = s.pointerId;
                BrushParams brush = brush_;
                if (s.tool == ToolType::Eraser) brush.tool = BrushTool::Erase;  // Stift-Rückseite radiert (Spec 02 §3)
                stroke_.setBrush(brush);
                ops_.push_back({OpType::BeginStroke, 0, 0, brush});
                strokeSeed_ = ++strokeCount_;
                filter_.setParams(brush_.smoothing);
                filtered_.clear();
                filter_.begin(point, s.timestampNanos, filtered_);
                stroke_.begin(filtered_.front(), dabs_, strokeSeed_, s.tool == ToolType::Finger);
                if (brush.dual()) {
                    appendDabs(before);
                    const size_t mid = dabs_.size();
                    secondaryStroke_.setBrush(secondaryFor(brush));
                    secondaryStroke_.begin(filtered_.front(), dabs_, strokeSeed_ * 0x9E3779B97F4A7C15ull + 1,
                                           s.tool == ToolType::Finger);
                    appendDabs(mid, OpType::SecondaryDabs);
                    before = dabs_.size();
                }
                updatePreview(nullptr, s.timestampNanos);
                hover_.visible = false;
                break;
            }
            case InputPhase::Move:
                if (!owner) break;
                filtered_.clear();
                filter_.add(point, s.timestampNanos, filtered_);
                for (const StrokePoint& p : filtered_) stroke_.moveTo(p, dabs_);
                secondary([&] { for (const StrokePoint& p : filtered_) secondaryStroke_.moveTo(p, dabs_); });
                updatePreview(nullptr, s.timestampNanos);
                break;
            case InputPhase::Up: {
                if (!owner) break;
                // Viele Geräte melden beim Abheben Druck 0; das würde das Strichende zu einer Spitze verjüngen.
                // Verjüngung ist ein eigener Pinselparameter (§3.3), daher hier der letzte Druck. Der Filter holt den
                // Strich bis zum Endpunkt auf, dann kommt das zurückgehaltene Ende mit Verjüngung.
                filtered_.clear();
                StrokePoint end = point;
                end.pressure = stroke_.lastPoint().pressure;
                filter_.finish(end, filtered_);
                for (const StrokePoint& p : filtered_) stroke_.moveTo(p, dabs_);
                stroke_.finish(dabs_);
                secondary([&] {
                    for (const StrokePoint& p : filtered_) secondaryStroke_.moveTo(p, dabs_);
                    secondaryStroke_.finish(dabs_);
                });
                predictionDabs_.clear();
                appendDabs(before);
                strokePointer_ = -1;
                ops_.push_back({OpType::CommitStroke});
                continue;
            }
            case InputPhase::Cancel:
                if (!owner) break;
                predictionDabs_.clear();
                stroke_.end();
                secondaryStroke_.end();
                strokePointer_ = -1;
                ops_.push_back({OpType::CancelStroke});
                break;
            case InputPhase::Hover:
                hover_ = {true, s.x, s.y};
                break;
            case InputPhase::HoverExit:
                hover_.visible = false;
                break;
        }
        appendDabs(before);
    }
}

void Renderer::updatePreview(const StrokePoint* predicted, int64_t timestampNanos) {
    predictionDabs_.clear();
    // Radieren und Wischen hängen am Ebeneninhalt; eine Vorschau in Pinselfarbe wäre falsch.
    if (!stroke_.active() || stroke_.brush().tool != BrushTool::Paint) return;
    // Kopien von Filter und Builder führen Abstand und Zufall nahtlos fort, ohne den echten Strich zu verändern.
    StrokeFilter filter = filter_;
    StrokeBuilder preview = stroke_;
    std::vector<StrokePoint> tail;
    if (predicted != nullptr) filter.add(*predicted, timestampNanos, tail);
    filter.previewTail(tail);
    for (const StrokePoint& p : tail) preview.moveTo(p, predictionDabs_);
    preview.flushPreview(predictionDabs_);
}

// --- GPU-Arbeit: Strich ---------------------------------------------------------

TileSlot Renderer::allocateSlot(rhi::Device& device, TileAtlas& atlas, Pages& pages) {
    const TileSlot slot = atlas.allocate();
    while (pages.size() <= static_cast<size_t>(slot.page)) {
        pages.push_back(device.createTexture(kPageDesc, nullptr));
    }
    // Ein neuer oder wiederverwendeter Platz enthält Altlasten: vor der Nutzung leeren.
    const rhi::Rect rect = TileAtlas::slotRect(slot);
    device.setRenderTarget(pages[static_cast<size_t>(slot.page)].get());
    device.setScissor(&rect);
    device.clear(kTransparent);
    device.setScissor(nullptr);
    return slot;
}

void Renderer::commitStroke(rhi::Device& device) {
    if (drawnBrush_.tool == BrushTool::Erase) {
        commitErase(device);
        return;
    }
    // Nur die Tiles unter dem Strich werden angelegt und beschrieben; der Rest der Ebene bleibt unberührt.
    TileLayer& layer = layers_[active_];
    const std::vector<size_t> touched = grid_.tilesIn(strokeBounds_);
    std::vector<TileSnapshot> before;
    before.reserve(touched.size());
    for (size_t tile : touched) before.push_back(snapshotTile(device, layer, tile));
    for (size_t tile : touched) {
        if (!layer.has(tile)) {
            layer.set(tile, allocateSlot(device, layerAtlas_, layerPages_));
        }
        markUnsaved(layer.id, tile);
        rhi::Texture* target = pageOf(layerPages_, layer.slot(tile));
        if (target == nullptr) continue;
        device.setRenderTarget(target);
        device.drawTexturedQuad(*strokeTexture_, slotRegion(layer.slot(tile), tile), grid_.tileRect(tile),
                                drawnBrush_.opacity);
    }
    markTiles(finalDirty_, strokeBounds_);  // jetzt ohne Strich-Puffer, dafür mit der beschriebenen Ebene
    thumbnailsDirty_.insert(layer.id);
    if (!touched.empty()) {
        const uint64_t record = nextStrokeRecord_++;
        records_.put(record, std::move(before));
        if (strokeSink_) strokeSink_(record, layer.id);
    }
}

void Renderer::commitErase(rhi::Device& device) {
    // Nur belegte Tiles verlieren Deckung; leere bleiben leer und brauchen keinen Rückgängig-Eintrag.
    TileLayer& layer = layers_[active_];
    std::vector<TileSnapshot> before;
    for (size_t tile : grid_.tilesIn(strokeBounds_)) {
        if (!layer.has(tile)) continue;
        before.push_back(snapshotTile(device, layer, tile));
        device.setRenderTarget(scratch_[0].get());
        device.drawComposite(scratchRect(tile), layerInput(layer, layerPages_, tile), {},
                             {strokeTexture_.get(), grid_.tileRect(tile), drawnBrush_.opacity, /* erase = */ true},
                             BlendMode::Normal, 1.0f);
        storeScratchInLayer(device, layer, tile, 0);
    }
    markTiles(finalDirty_, strokeBounds_);
    thumbnailsDirty_.insert(layer.id);
    if (!before.empty()) {
        const uint64_t record = nextStrokeRecord_++;
        records_.put(record, std::move(before));
        if (strokeSink_) strokeSink_(record, layer.id);
    }
}

void Renderer::executeOps(rhi::Device& device) {
    for (size_t page : pagesToClear_) {
        if (page < layerPages_.size() && layerPages_[page]) {
            device.setRenderTarget(layerPages_[page].get());
            device.clear(kTransparent);
        }
    }
    pagesToClear_.clear();

    for (const Op& op : ops_) {
        const BrushParams& brush = drawnBrush_;
        switch (op.type) {
            case OpType::BeginStroke:
                drawnBrush_ = op.brush;
                strokeBounds_ = {};
                dual_ = op.brush.dual();
                if (dual_) {
                    // Beide Teile sammeln in eigenen Puffern; Mischungen und Nassmischung malen hier mit Puffer.
                    const rhi::TextureDesc desc = strokeTexture_->desc();
                    if (!dualPrimary_ || !(dualPrimary_->desc() == desc)) dualPrimary_ = device.createTexture(desc, nullptr);
                    if (!dualSecondary_ || !(dualSecondary_->desc() == desc)) dualSecondary_ = device.createTexture(desc, nullptr);
                    dual_ = dualPrimary_ && dualSecondary_;
                    for (rhi::Texture* t : {dualPrimary_.get(), dualSecondary_.get()}) {
                        if (t == nullptr) continue;
                        device.setRenderTarget(t);
                        device.clear(kTransparent);
                    }
                }
                // Mischungen und Wischen malen ohne Strich-Puffer direkt auf die Ebene. Nassmischung sammelt im
                // Strich-Puffer und nimmt Farbe aus der unveränderten Ebene mit.
                direct_ = !dual_ && !op.brush.wetPaint() &&
                          (paintsDirectly(op.brush.renderMode) || op.brush.tool == BrushTool::Smudge);
                smudgePrev_.reset();
                if (direct_) {
                    directLayer_ = layers_[active_].id;
                    directSnapshots_.clear();
                    strokeVisible_ = false;
                    break;
                }
                device.setRenderTarget(strokeTexture_.get());
                device.clear(kTransparent);
                strokeVisible_ = true;
                break;
            case OpType::SecondaryDabs: {
                if (!dual_) break;
                const BrushParams part = secondaryFor(brush);
                const rhi::DabStyle style = dabStyle(device, part);
                if (part.renderMode == RenderMode::HeavyGlaze) {
                    for (size_t i = op.first; i < op.first + op.count; ++i) saturateTint(dabs_[i]);
                }
                device.setRenderTarget(dualSecondary_.get());
                device.drawDabs(dabs_.data() + op.first, op.count, style);
                rhi::Rect bounds;
                for (size_t i = op.first; i < op.first + op.count; ++i) {
                    bounds = rhi::unite(bounds, dabBounds(dabs_[i], style.shape != nullptr));
                }
                combineDual(device, bounds);
                dirtyCanvas_ = rhi::unite(dirtyCanvas_, bounds);
                strokeBounds_ = rhi::unite(strokeBounds_, bounds);
                break;
            }
            case OpType::Dabs: {
                const rhi::DabStyle style = dabStyle(device, brush);
                if (brush.tool == BrushTool::Paint && brush.renderMode == RenderMode::HeavyGlaze) {
                    // Eigene Dab-Farben (Farbdynamik) so sättigen wie die Pinselfarbe in dabStyle.
                    for (size_t i = op.first; i < op.first + op.count; ++i) saturateTint(dabs_[i]);
                }
                if (dual_) {
                    device.setRenderTarget(dualPrimary_.get());
                    device.drawDabs(dabs_.data() + op.first, op.count, style);
                    rhi::Rect bounds;
                    for (size_t i = op.first; i < op.first + op.count; ++i) {
                        bounds = rhi::unite(bounds, dabBounds(dabs_[i], style.shape != nullptr));
                    }
                    combineDual(device, bounds);
                } else if (brush.wetPaint()) {
                    drawWet(device, op.first, op.count, style);
                } else if (brush.tool == BrushTool::Smudge) {
                    drawSmudge(device, op.first, op.count, style);
                } else if (direct_) {
                    drawDirect(device, op.first, op.count, style);
                } else {
                    device.setRenderTarget(strokeTexture_.get());
                    device.drawDabs(dabs_.data() + op.first, op.count, style);
                }
                for (size_t i = op.first; i < op.first + op.count; ++i) {
                    const rhi::Rect bounds = dabBounds(dabs_[i], style.shape != nullptr);
                    dirtyCanvas_ = rhi::unite(dirtyCanvas_, bounds);
                    strokeBounds_ = rhi::unite(strokeBounds_, bounds);
                }
                break;
            }
            case OpType::CommitStroke:
                if (direct_) {
                    commitDirect();
                    break;
                }
                commitStroke(device);
                strokeVisible_ = false;
                dirtyCanvas_ = rhi::unite(dirtyCanvas_, strokeBounds_);
                break;
            case OpType::CancelStroke:
                if (direct_) {
                    cancelDirect(device);
                    break;
                }
                strokeVisible_ = false;
                markTiles(finalDirty_, strokeBounds_);  // der verworfene Strich muss aus dem Bild verschwinden
                dirtyCanvas_ = rhi::unite(dirtyCanvas_, strokeBounds_);
                break;
        }
    }
    ops_.clear();
    dabs_.clear();
    device.setRenderTarget(nullptr);
}

void Renderer::drawDirect(rhi::Device& device, size_t first, size_t count, const rhi::DabStyle& style) {
    size_t index = 0;
    TileLayer* layer = findLayer(directLayer_, index);
    if (layer == nullptr) return;
    const bool shaped = style.shape != nullptr;
    std::map<size_t, std::vector<size_t>> byTile;
    for (size_t i = first; i < first + count; ++i) {
        for (size_t tile : grid_.tilesIn(dabBounds(dabs_[i], shaped))) byTile[tile].push_back(i);
    }
    const bool erase = style.accumulate == rhi::DabAccumulate::Erase;
    for (const auto& [tile, dabs] : byTile) {
        if (erase && !layer->has(tile)) continue;  // nichts zu radieren
        if (directSnapshots_.find(tile) == directSnapshots_.end()) {
            directSnapshots_.emplace(tile, snapshotTile(device, *layer, tile));
        }
        if (!layer->has(tile)) layer->set(tile, allocateSlot(device, layerAtlas_, layerPages_));
        rhi::Texture* page = pageOf(layerPages_, layer->slot(tile));
        if (page == nullptr) continue;
        // Leinwand- in Atlaspixel verschieben; der Scissor schützt die Nachbarplätze der Seite.
        const rhi::Rect region = slotRegion(layer->slot(tile), tile);
        const rhi::Rect tileRect = grid_.tileRect(tile);
        const float dx = region.x - tileRect.x;
        const float dy = region.y - tileRect.y;
        tileDabs_.clear();
        for (size_t i : dabs) {
            rhi::DabInstance dab = dabs_[i];
            dab.x += dx;
            dab.y += dy;
            dab.opacity *= drawnBrush_.opacity;  // ohne Strich-Puffer wirkt die Strich-Deckkraft pro Dab
            tileDabs_.push_back(dab);
        }
        rhi::DabStyle tileStyle = style;
        tileStyle.toCanvas = {1.0f, 0.0f, 0.0f, 1.0f, -dx, -dy};
        device.setRenderTarget(page);
        device.setScissor(&region);
        device.drawDabs(tileDabs_.data(), tileDabs_.size(), tileStyle);
        device.setScissor(nullptr);
        markLayerChanged(index, tile);
    }
    thumbnailsDirty_.insert(directLayer_);
}

void Renderer::pickUp(rhi::Device& device, const TileLayer& layer, const rhi::Rect& source) {
    device.setRenderTarget(smudgeTexture_.get());
    const rhi::Rect used{0.0f, 0.0f, source.width, source.height};
    device.setScissor(&used);
    device.clear(kTransparent);
    device.setScissor(nullptr);
    // „Über" auf transparent = Kopie; außerhalb der Leinwand und in leeren Tiles bleibt es durchsichtig.
    for (size_t tile : grid_.tilesIn(source)) {
        rhi::Texture* page = layer.has(tile) ? pageOf(layerPages_, layer.slot(tile)) : nullptr;
        if (page == nullptr) continue;
        const rhi::Rect tileRect = grid_.tileRect(tile);
        const float left = std::max(source.x, tileRect.x);
        const float top = std::max(source.y, tileRect.y);
        const float right = std::min(source.x + source.width, tileRect.x + tileRect.width);
        const float bottom = std::min(source.y + source.height, tileRect.y + tileRect.height);
        if (right <= left || bottom <= top) continue;
        const rhi::Rect region = slotRegion(layer.slot(tile), tile);
        device.drawTexturedQuad(*page, {left - source.x, top - source.y, right - left, bottom - top},
                                {region.x + left - tileRect.x, region.y + top - tileRect.y, right - left, bottom - top});
    }
}

bool Renderer::smudgeSource(rhi::Device& device, const rhi::DabInstance& dab, const rhi::DabInstance& prev, bool shaped,
                            rhi::Rect& source) {
    const SurfaceSize canvas = canvasSize();
    const rhi::Rect bounds = dabBounds(dab, shaped);
    if (bounds.x >= static_cast<float>(canvas.width) || bounds.y >= static_cast<float>(canvas.height) ||
        bounds.x + bounds.width <= 0.0f || bounds.y + bounds.height <= 0.0f) {
        return false;
    }
    const float shiftX = dab.x - prev.x;
    const float shiftY = dab.y - prev.y;
    // Quelle: was unter dem Dab liegt, um die Verschiebung zurückversetzt; ganze Pixel plus einer für die Filterung.
    const float left = std::floor(bounds.x - shiftX) - 1.0f;
    const float top = std::floor(bounds.y - shiftY) - 1.0f;
    source = {left, top, std::ceil(bounds.x + bounds.width - shiftX) + 1.0f - left,
              std::ceil(bounds.y + bounds.height - shiftY) + 1.0f - top};
    const auto needed = static_cast<int32_t>(std::max(source.width, source.height));
    if (smudgeTextureSize() < needed) {
        int32_t size = TileGrid::kTileSize;
        while (size < needed) size *= 2;
        smudgeTexture_ = device.createTexture(
            {size, size, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear, /* renderTarget = */ true}, nullptr);
        if (!smudgeTexture_) return false;
    }
    return true;
}

void Renderer::drawWet(rhi::Device& device, size_t first, size_t count, const rhi::DabStyle& style) {
    // Nassmischung (Spec 03 §3.7): jeder Dab mischt seine Farbe mit dem, was unter dem vorigen Dab in der Ebene
    // liegt (DabInstance::mix), und landet im Strich-Puffer. Die Ebene ändert sich erst beim Absetzen; so zieht der
    // Pinsel vorhandene Farbe mit, ohne von seiner eigenen frischen Farbe überdeckt zu werden.
    const TileLayer& layer = layers_[active_];
    const bool shaped = style.shape != nullptr;
    for (size_t i = first; i < first + count; ++i) {
        const rhi::DabInstance dab = dabs_[i];
        const rhi::DabInstance prev = smudgePrev_.value_or(dab);
        smudgePrev_ = dab;
        rhi::Rect source;
        if (!smudgeSource(device, dab, prev, shaped, source)) continue;
        pickUp(device, layer, source);
        rhi::DabStyle wetStyle = style;
        wetStyle.smudge = smudgeTexture_.get();
        wetStyle.toSmudge = {1.0f, 0.0f, 0.0f, 1.0f, -(dab.x - prev.x) - source.x, -(dab.y - prev.y) - source.y};
        device.setRenderTarget(strokeTexture_.get());
        device.drawDabs(&dab, 1, wetStyle);
    }
}

void Renderer::drawSmudge(rhi::Device& device, size_t first, size_t count, const rhi::DabStyle& style) {
    size_t index = 0;
    TileLayer* layer = findLayer(directLayer_, index);
    if (layer == nullptr) return;
    const bool shaped = style.shape != nullptr;
    for (size_t i = first; i < first + count; ++i) {
        const rhi::DabInstance dab = dabs_[i];
        const std::optional<rhi::DabInstance> prev = smudgePrev_;
        smudgePrev_ = dab;
        if (!prev) continue;  // erster Dab: noch nichts mitzunehmen
        const rhi::Rect bounds = dabBounds(dab, shaped);
        const float shiftX = dab.x - prev->x;
        const float shiftY = dab.y - prev->y;
        rhi::Rect source;
        if (!smudgeSource(device, dab, *prev, shaped, source)) continue;
        pickUp(device, *layer, source);

        for (size_t tile : grid_.tilesIn(bounds)) {
            if (directSnapshots_.find(tile) == directSnapshots_.end()) {
                directSnapshots_.emplace(tile, snapshotTile(device, *layer, tile));
            }
            if (!layer->has(tile)) layer->set(tile, allocateSlot(device, layerAtlas_, layerPages_));
            rhi::Texture* page = pageOf(layerPages_, layer->slot(tile));
            if (page == nullptr) continue;
            const rhi::Rect region = slotRegion(layer->slot(tile), tile);
            const rhi::Rect tileRect = grid_.tileRect(tile);
            const float dx = region.x - tileRect.x;
            const float dy = region.y - tileRect.y;
            rhi::DabInstance tileDab = dab;
            tileDab.x += dx;
            tileDab.y += dy;
            tileDab.opacity *= drawnBrush_.opacity;  // Wischstärke
            rhi::DabStyle tileStyle = style;
            tileStyle.toCanvas = {1.0f, 0.0f, 0.0f, 1.0f, -dx, -dy};
            tileStyle.smudge = smudgeTexture_.get();
            // Atlas- → Leinwandpixel → um die Verschiebung zurück → Lage in der Wisch-Textur.
            tileStyle.toSmudge = {1.0f, 0.0f, 0.0f, 1.0f, -dx - shiftX - source.x, -dy - shiftY - source.y};
            device.setRenderTarget(page);
            device.setScissor(&region);
            device.drawDabs(&tileDab, 1, tileStyle);
            device.setScissor(nullptr);
            markLayerChanged(index, tile);
        }
    }
    thumbnailsDirty_.insert(directLayer_);
}

void Renderer::commitDirect() {
    if (directSnapshots_.empty()) return;
    std::vector<TileSnapshot> before;
    before.reserve(directSnapshots_.size());
    for (auto& [tile, snapshot] : directSnapshots_) before.push_back(std::move(snapshot));
    directSnapshots_.clear();
    const uint64_t record = nextStrokeRecord_++;
    records_.put(record, std::move(before));
    if (strokeSink_) strokeSink_(record, directLayer_);
}

void Renderer::cancelDirect(rhi::Device& device) {
    size_t index = 0;
    TileLayer* layer = findLayer(directLayer_, index);
    for (auto& [tile, snapshot] : directSnapshots_) {
        if (layer != nullptr) {
            restoreTile(device, *layer, tile, snapshot);
            markLayerChanged(index, tile);
        }
        releaseGpuSnapshot(snapshot);
    }
    directSnapshots_.clear();
    thumbnailsDirty_.insert(directLayer_);
}

// --- GPU-Arbeit: Zusammensetzen --------------------------------------------------

bool Renderer::contributes(const TileLayer& layer, size_t tile) const {
    return layer.visible && layer.opacity > 0.0f && layer.has(tile);
}

bool Renderer::aboveAllNormal() const {
    for (size_t l = active_ + 1; l < layers_.size(); ++l) {
        if (layers_[l].visible && layers_[l].opacity > 0.0f && layers_[l].blendMode != BlendMode::Normal) return false;
    }
    return true;
}

rhi::CompositeInput Renderer::layerInput(const TileLayer& layer, Pages& pages, size_t tile) {
    rhi::Texture* page = layer.has(tile) ? pageOf(pages, layer.slot(tile)) : nullptr;
    return page != nullptr ? rhi::CompositeInput{page, slotRegion(layer.slot(tile), tile)} : rhi::CompositeInput{};
}

void Renderer::composeLayers(rhi::Device& device, size_t tile, size_t first, size_t end, int& current) {
    const rhi::Rect area = scratchRect(tile);
    for (size_t l = first; l < end; ++l) {
        const TileLayer& layer = layers_[l];
        if (!contributes(layer, tile)) continue;
        const int next = 1 - current;
        device.setRenderTarget(scratch_[next].get());
        device.drawComposite(area, layerInput(layer, layerPages_, tile), {scratch_[current].get(), area}, {},
                             layer.blendMode, layer.opacity);
        current = next;
    }
}

void Renderer::composeIndices(rhi::Device& device, size_t tile, const std::vector<size_t>& indices, int& current,
                              bool includeHidden) {
    const rhi::Rect area = scratchRect(tile);
    for (size_t l : indices) {
        const TileLayer& layer = layers_[l];
        const bool shown = includeHidden ? layer.opacity > 0.0f && layer.has(tile) : contributes(layer, tile);
        if (!shown) continue;
        const int next = 1 - current;
        device.setRenderTarget(scratch_[next].get());
        device.drawComposite(area, layerInput(layer, layerPages_, tile), {scratch_[current].get(), area}, {},
                             layer.blendMode, layer.opacity);
        current = next;
    }
}

void Renderer::storeScratchInLayer(rhi::Device& device, TileLayer& layer, size_t tile, int current) {
    markUnsaved(layer.id, tile);
    if (!layer.has(tile)) {
        layer.set(tile, allocateSlot(device, layerAtlas_, layerPages_));
    }
    device.setRenderTarget(pageOf(layerPages_, layer.slot(tile)));
    device.drawComposite(slotRegion(layer.slot(tile), tile), {scratch_[current].get(), scratchRect(tile)}, {}, {},
                         BlendMode::Normal, 1.0f);
}

void Renderer::storeScratch(rhi::Device& device, TileLayer& cache, size_t tile, int current, bool hasContent) {
    if (!hasContent) {
        cacheAtlas_.release(cache.take(tile));
        return;
    }
    if (!cache.has(tile)) {
        cache.set(tile, allocateSlot(device, cacheAtlas_, cachePages_));
    }
    device.setRenderTarget(pageOf(cachePages_, cache.slot(tile)));
    // Normal über transparent ersetzend geschrieben = Kopie.
    device.drawComposite(slotRegion(cache.slot(tile), tile), {scratch_[current].get(), scratchRect(tile)}, {}, {},
                         BlendMode::Normal, 1.0f);
}

void Renderer::rebuildBelow(rhi::Device& device, size_t tile) {
    bool hasContent = backgroundVisible_;
    for (size_t l = 0; l < active_ && !hasContent; ++l) hasContent = contributes(layers_[l], tile);
    if (!hasContent && !below_.has(tile)) return;  // war und bleibt leer

    int current = 0;
    device.setRenderTarget(scratch_[current].get());
    device.clear(backgroundVisible_ ? premultiplied(background_) : kTransparent);
    composeLayers(device, tile, 0, active_, current);
    storeScratch(device, below_, tile, current, hasContent);
    ++cacheTilesRebuilt_;
}

void Renderer::rebuildAbove(rhi::Device& device, size_t tile) {
    bool hasContent = false;
    if (aboveAllNormal()) {
        for (size_t l = active_ + 1; l < layers_.size() && !hasContent; ++l) hasContent = contributes(layers_[l], tile);
    }
    if (!hasContent && !above_.has(tile)) return;

    int current = 0;
    device.setRenderTarget(scratch_[current].get());
    device.clear(kTransparent);
    if (hasContent) composeLayers(device, tile, active_ + 1, layers_.size(), current);
    storeScratch(device, above_, tile, current, hasContent);
    ++cacheTilesRebuilt_;
}

void Renderer::composeFinal(rhi::Device& device, size_t tile) {
    const TileLayer& active = layers_[active_];
    const bool activeShown = active.visible && active.opacity > 0.0f;
    const bool withStroke = activeShown && strokeVisible_ && intersects(grid_.tileRect(tile), strokeBounds_);
    const bool normalAbove = aboveAllNormal();
    bool aboveContent = normalAbove ? above_.has(tile) : false;
    if (!normalAbove) {
        for (size_t l = active_ + 1; l < layers_.size() && !aboveContent; ++l) aboveContent = contributes(layers_[l], tile);
    }
    const bool hasContent = below_.has(tile) || (activeShown && active.has(tile)) || withStroke || aboveContent;
    if (!hasContent && !final_.has(tile)) return;

    const rhi::Rect area = scratchRect(tile);
    int current = 0;
    // Aktive Ebene (mit Strich darüber) per Füllmethode auf den Cache unten.
    device.setRenderTarget(scratch_[current].get());
    const rhi::CompositeInput stroke =
        withStroke ? rhi::CompositeInput{strokeTexture_.get(), grid_.tileRect(tile), drawnBrush_.opacity,
                                         drawnBrush_.tool == BrushTool::Erase}
                   : rhi::CompositeInput{};
    device.drawComposite(area, activeShown ? layerInput(active, layerPages_, tile) : rhi::CompositeInput{},
                         layerInput(below_, cachePages_, tile), stroke, active.blendMode, active.opacity);
    // Darüber: zusammengefasster Cache, solange alle Ebenen oben „Normal" sind, sonst Ebene für Ebene.
    if (normalAbove) {
        if (above_.has(tile)) {
            const int next = 1 - current;
            device.setRenderTarget(scratch_[next].get());
            device.drawComposite(area, layerInput(above_, cachePages_, tile), {scratch_[current].get(), area}, {},
                                 BlendMode::Normal, 1.0f);
            current = next;
        }
    } else {
        composeLayers(device, tile, active_ + 1, layers_.size(), current);
    }
    storeScratch(device, final_, tile, current, hasContent);
    ++finalTilesComposed_;
}

void Renderer::compose(rhi::Device& device) {
    // Während eines Strichs: Tiles unter neuen Dabs live mit Strich-Puffer neu zusammensetzen.
    if (strokeVisible_) markTiles(finalDirty_, dirtyCanvas_);
    for (size_t tile = 0; tile < grid_.tileCount(); ++tile) {
        if (belowDirty_[tile]) {
            rebuildBelow(device, tile);
            belowDirty_[tile] = false;
            finalDirty_[tile] = true;
        }
        if (aboveDirty_[tile]) {
            rebuildAbove(device, tile);
            aboveDirty_[tile] = false;
            finalDirty_[tile] = true;
        }
        if (finalDirty_[tile]) {
            composeFinal(device, tile);
            finalDirty_[tile] = false;
        }
    }
    device.setRenderTarget(nullptr);
}

// --- Dokument-Befehle -----------------------------------------------------------

bool Renderer::needsDevice(const DocumentCommand& command) const {
    switch (command.type) {
        case DocumentCommand::Type::CopyLayer:
        case DocumentCommand::Type::MergeLayers:
        case DocumentCommand::Type::SwapPixels:
        case DocumentCommand::Type::FillPreview:
        case DocumentCommand::Type::FillCancel:
        case DocumentCommand::Type::ImportTiles:
        case DocumentCommand::Type::PlaceImage:
            return true;
        case DocumentCommand::Type::ClearLayer:
            return command.record != 0;  // Sichern liest die Tiles zurück
        default:
            return false;
    }
}

void Renderer::submit(DocumentCommand command, rhi::Device* device) {
    const bool gpuReady = device != nullptr && strokeTexture_ != nullptr;
    if (pendingCommands_.empty() && (!needsDevice(command) || gpuReady)) {
        execute(command, device);
    } else {
        pendingCommands_.push_back(std::move(command));
    }
}

void Renderer::flushCommands(rhi::Device& device) {
    while (!pendingCommands_.empty()) {
        execute(pendingCommands_.front(), &device);
        pendingCommands_.pop_front();
    }
}

void Renderer::execute(const DocumentCommand& command, rhi::Device* device) {
    switch (command.type) {
        case DocumentCommand::Type::SyncLayers:
            syncLayers(command.stack);
            break;
        case DocumentCommand::Type::CopyLayer:
            if (device != nullptr && !command.sources.empty()) copyLayer(*device, command.sources[0], command.target);
            break;
        case DocumentCommand::Type::MergeLayers:
            if (device != nullptr) mergeLayers(*device, command.sources, command.target, command.record);
            break;
        case DocumentCommand::Type::ClearLayer:
            clearLayer(device, command.target, command.record);
            break;
        case DocumentCommand::Type::SwapPixels:
            if (device != nullptr) swapRecord(*device, command.record);
            break;
        case DocumentCommand::Type::RetainHistory:
            retainHistory(command.sources, command.records);
            break;
        case DocumentCommand::Type::FillPreview:
            if (device != nullptr) fillPreview(*device, command);
            break;
        case DocumentCommand::Type::FillCommit:
            fillCommit(command.record);
            break;
        case DocumentCommand::Type::FillCancel:
            if (device != nullptr) fillCancel(*device);
            break;
        case DocumentCommand::Type::ImportTiles:
            if (device != nullptr && command.tiles) importTiles(*device, *command.tiles);
            break;
        case DocumentCommand::Type::PlaceImage:
            if (device != nullptr && command.pixels) placeImage(*device, command.target, *command.pixels);
            break;
    }
}

void Renderer::copyLayer(rhi::Device& device, int64_t from, int64_t to) {
    const size_t src = layerIndex(from);
    const size_t dst = layerIndex(to);
    if (src >= layers_.size() || dst >= layers_.size() || src == dst) return;
    clearLayer(&device, to, 0);
    for (size_t tile : layers_[src].allocatedTiles()) {
        // Über ein Zwischenziel: Quelle und Ziel können auf derselben Atlasseite liegen.
        device.setRenderTarget(scratch_[0].get());
        device.drawComposite(scratchRect(tile), layerInput(layers_[src], layerPages_, tile), {}, {}, BlendMode::Normal,
                             1.0f);
        storeScratchInLayer(device, layers_[dst], tile, 0);
        finalDirty_[tile] = true;
        if (dst < active_) belowDirty_[tile] = true;
        if (dst > active_) aboveDirty_[tile] = true;
    }
    thumbnailsDirty_.insert(to);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::mergeLayers(rhi::Device& device, const std::vector<int64_t>& sources, int64_t target, uint64_t record) {
    const size_t dst = layerIndex(target);
    if (dst >= layers_.size()) return;
    std::vector<size_t> indices;
    std::set<size_t> tiles;
    for (int64_t id : sources) {
        const size_t index = layerIndex(id);
        if (index >= layers_.size()) continue;
        indices.push_back(index);
        for (size_t tile : layers_[index].allocatedTiles()) tiles.insert(tile);
    }
    // Vorigen Inhalt des Ziels sichern; die oberen Ebenen bewahrt der Abgleich danach ohnehin auf.
    if (record != 0) {
        std::vector<TileSnapshot> before;
        for (size_t tile : tiles) before.push_back(snapshotTile(device, layers_[dst], tile));
        records_.put(record, std::move(before));
    }
    // Isoliert zusammensetzen (auf transparentem Grund) und als neuen Inhalt des Ziels speichern; die Eigenschaften
    // der Ebenen sind damit eingebacken (Spec 04 §6).
    for (size_t tile : tiles) {
        int current = 0;
        device.setRenderTarget(scratch_[current].get());
        device.clear(kTransparent);
        composeIndices(device, tile, indices, current, /* includeHidden = */ true);
        storeScratchInLayer(device, layers_[dst], tile, current);
        finalDirty_[tile] = true;
        belowDirty_[tile] = true;
        aboveDirty_[tile] = true;
    }
    thumbnailsDirty_.insert(target);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::clearLayer(rhi::Device* device, int64_t layer, uint64_t record) {
    const size_t index = layerIndex(layer);
    if (index >= layers_.size()) return;
    if (record != 0 && device != nullptr) {
        std::vector<TileSnapshot> before;
        for (size_t tile : layers_[index].allocatedTiles()) before.push_back(snapshotTile(*device, layers_[index], tile));
        records_.put(record, std::move(before));
    }
    for (size_t tile : layers_[index].allocatedTiles()) {
        markUnsaved(layer, tile);
        layerAtlas_.release(layers_[index].take(tile));
        finalDirty_[tile] = true;
        if (index < active_) belowDirty_[tile] = true;
        if (index > active_) aboveDirty_[tile] = true;
    }
    thumbnailsDirty_.insert(layer);
    fullRedraw_ = true;
}

// --- ColorDrop (Spec 05 §3) -----------------------------------------------------

void Renderer::writeCanvasTile(rhi::Device& device, size_t index, size_t tile, const std::vector<uint8_t>& canvas) {
    TileLayer& layer = layers_[index];
    const rhi::Rect rect = grid_.tileRect(tile);
    const auto w = static_cast<size_t>(rect.width);
    const auto h = static_cast<size_t>(rect.height);
    const auto stride = static_cast<size_t>(canvasSize().width) * 4;
    tilePixels_.resize(w * h * 4);
    bool any = false;
    for (size_t y = 0; y < h; ++y) {
        const uint8_t* src = canvas.data() + (static_cast<size_t>(rect.y) + y) * stride + static_cast<size_t>(rect.x) * 4;
        std::copy_n(src, w * 4, tilePixels_.begin() + static_cast<std::ptrdiff_t>(y * w * 4));
        for (size_t x = 0; x < w && !any; ++x) any = src[x * 4 + 3] != 0;
    }
    if (!any) {
        if (layer.has(tile)) layerAtlas_.release(layer.take(tile));
    } else {
        if (!layer.has(tile)) layer.set(tile, allocateSlot(device, layerAtlas_, layerPages_));
        device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), tilePixels_.data());
    }
    markLayerChanged(index, tile);
}

void Renderer::fillPreview(rhi::Device& device, const DocumentCommand& command) {
    const size_t index = layerIndex(command.target);
    if (index >= layers_.size() || layers_[index].locked || !layers_[index].visible) return;
    if (fill_ && fill_->layer != command.target) fillCancel(device);
    const SurfaceSize canvas = canvasSize();
    const auto stride = static_cast<size_t>(canvas.width) * 4;
    if (!fill_) {
        // Inhalt davor einmal zurücklesen: jede weitere Vorschau rechnet von hier aus neu.
        FillState state;
        state.layer = command.target;
        state.base.assign(stride * static_cast<size_t>(canvas.height), 0);
        state.baseEmpty.assign(grid_.tileCount(), true);
        TileLayer& layer = layers_[index];
        for (size_t tile : layer.allocatedTiles()) {
            const rhi::Rect rect = grid_.tileRect(tile);
            const auto w = static_cast<size_t>(rect.width);
            tilePixels_.resize(w * static_cast<size_t>(rect.height) * 4);
            if (!device.readRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile),
                                   tilePixels_.data())) {
                continue;
            }
            state.baseEmpty[tile] = false;
            for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
                std::copy_n(tilePixels_.begin() + static_cast<std::ptrdiff_t>(y * w * 4), w * 4,
                            state.base.begin() +
                                static_cast<std::ptrdiff_t>((static_cast<size_t>(rect.y) + y) * stride +
                                                            static_cast<size_t>(rect.x) * 4));
            }
        }
        fill_ = std::move(state);
    }
    // Oberflächen- → Leinwandpunkt wie bei der Eingabe: mit der zuletzt gemeldeten Oberflächengröße.
    const rhi::Transform2D toCanvas = layoutFor(lastSurface_.isEmpty() ? canvas : lastSurface_).inverse();
    const auto cx = static_cast<int32_t>(std::floor(toCanvas.mapX(command.x, command.y)));
    const auto cy = static_cast<int32_t>(std::floor(toCanvas.mapY(command.x, command.y)));
    std::vector<uint8_t> result = fill_->base;
    const FillMask mask = floodFill(fill_->base.data(), canvas.width, canvas.height, cx, cy, command.threshold);
    const rhi::Color c = command.color;
    const auto to8 = [](float v) { return static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, 1.0f) * 255.0f)); };
    const float a = std::clamp(c.a, 0.0f, 1.0f);
    const uint8_t color[4] = {to8(c.r * a), to8(c.g * a), to8(c.b * a), to8(a)};
    applyFill(result.data(), mask, color);

    std::set<size_t> changed;
    if (!mask.empty()) {
        const rhi::Rect area{static_cast<float>(mask.left), static_cast<float>(mask.top),
                             static_cast<float>(mask.right - mask.left), static_cast<float>(mask.bottom - mask.top)};
        for (size_t tile : grid_.tilesIn(area)) changed.insert(tile);
    }
    // Tiles der vorigen Vorschau, die jetzt nicht mehr betroffen sind, kehren zum Inhalt davor zurück.
    for (size_t tile : fill_->written) {
        if (changed.count(tile) == 0) writeCanvasTile(device, index, tile, fill_->base);
    }
    for (size_t tile : changed) writeCanvasTile(device, index, tile, result);
    fill_->written.insert(changed.begin(), changed.end());
    thumbnailsDirty_.insert(command.target);
    device.setRenderTarget(nullptr);
}

void Renderer::fillCommit(uint64_t record) {
    if (!fill_) return;
    // Rückgängig: der Inhalt davor der beschriebenen Tiles, komprimiert wie zurückgelesene Strich-Snapshots.
    std::vector<TileSnapshot> before;
    const auto stride = static_cast<size_t>(canvasSize().width) * 4;
    for (size_t tile : fill_->written) {
        TileSnapshot snapshot;
        snapshot.layerId = fill_->layer;
        snapshot.tile = tile;
        snapshot.empty = fill_->baseEmpty[tile];
        if (!snapshot.empty) {
            const rhi::Rect rect = grid_.tileRect(tile);
            const auto w = static_cast<size_t>(rect.width);
            std::vector<uint8_t> pixels(w * static_cast<size_t>(rect.height) * 4);
            for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
                std::copy_n(fill_->base.begin() + static_cast<std::ptrdiff_t>((static_cast<size_t>(rect.y) + y) * stride +
                                                                             static_cast<size_t>(rect.x) * 4),
                            w * 4, pixels.begin() + static_cast<std::ptrdiff_t>(y * w * 4));
            }
            snapshot.data = PixelRecords::compress(pixels.data(), pixels.size());
        }
        before.push_back(std::move(snapshot));
    }
    if (record != 0) records_.put(record, std::move(before));
    fill_.reset();
}

void Renderer::fillCancel(rhi::Device& device) {
    if (!fill_) return;
    const size_t index = layerIndex(fill_->layer);
    if (index < layers_.size()) {
        for (size_t tile : fill_->written) writeCanvasTile(device, index, tile, fill_->base);
        thumbnailsDirty_.insert(fill_->layer);
    }
    fill_.reset();
    device.setRenderTarget(nullptr);
}

// --- Speichern und Laden (Spec 09 §1) ---------------------------------------------

std::vector<TileData> Renderer::exportTiles(rhi::Device* device, const std::vector<int64_t>& fullLayers) {
    // Ausstehende Befehle und abgesetzte Striche erst in die Ebenen schreiben (sonst erst im nächsten Frame).
    if (device != nullptr && strokeTexture_) {
        flushCommands(*device);
        executeOps(*device);
    }
    std::vector<TileData> out;
    const SurfaceSize canvas = canvasSize();
    for (const TileLayer& layer : layers_) {
        const bool full = std::find(fullLayers.begin(), fullLayers.end(), layer.id) != fullLayers.end();
        std::set<size_t>& pending = unsaved_[layer.id];
        std::set<size_t> tiles = pending;
        if (full) {
            for (size_t tile : layer.allocatedTiles()) tiles.insert(tile);
        }
        std::set<size_t> failed;
        for (size_t tile : tiles) {
            TileData data;
            data.layer = layer.id;
            data.tile = static_cast<int32_t>(tile);
            if (layer.has(tile)) {
                const rhi::Rect region = slotRegion(layer.slot(tile), tile);
                const auto w = static_cast<size_t>(region.width);
                const auto h = static_cast<size_t>(region.height);
                tilePixels_.resize(w * h * 4);
                bool ok = false;
                if (device != nullptr && static_cast<size_t>(layer.slot(tile).page) < layerPages_.size() &&
                    layerPages_[static_cast<size_t>(layer.slot(tile).page)]) {
                    ok = device->readRegion(*pageOf(layerPages_, layer.slot(tile)), region, tilePixels_.data());
                } else if (static_cast<size_t>(layer.slot(tile).page) < savedPages_.size() &&
                           savedPages_[static_cast<size_t>(layer.slot(tile).page)].size() == kPageBytes) {
                    // Ohne Gerät: aus der beim Freigeben gesicherten Atlasseite.
                    const std::vector<uint8_t>& page = savedPages_[static_cast<size_t>(layer.slot(tile).page)];
                    const size_t stride = static_cast<size_t>(TileAtlas::kPageSize) * 4;
                    for (size_t y = 0; y < h; ++y) {
                        std::copy_n(page.begin() + static_cast<std::ptrdiff_t>((static_cast<size_t>(region.y) + y) * stride +
                                                                             static_cast<size_t>(region.x) * 4),
                                    w * 4, tilePixels_.begin() + static_cast<std::ptrdiff_t>(y * w * 4));
                    }
                    ok = true;
                }
                if (!ok) {
                    failed.insert(tile);
                    continue;
                }
                data.data = encodeTile(tilePixels_.data(), static_cast<int32_t>(w), static_cast<int32_t>(h));
            }
            out.push_back(std::move(data));
        }
        pending = std::move(failed);
    }
    if (device != nullptr) device->setRenderTarget(nullptr);
    (void)canvas;
    return out;
}

std::vector<uint8_t> Renderer::readThumbnail(rhi::Device& device, int32_t maxSide, int32_t& width, int32_t& height) {
    const SurfaceSize canvas = canvasSize();
    const float scale = std::min(1.0f, static_cast<float>(maxSide) / static_cast<float>(std::max(canvas.width, canvas.height)));
    width = std::max(1, static_cast<int32_t>(std::lround(static_cast<float>(canvas.width) * scale)));
    height = std::max(1, static_cast<int32_t>(std::lround(static_cast<float>(canvas.height) * scale)));
    const std::vector<uint8_t> full = readCanvas(device);
    std::vector<uint8_t> out(static_cast<size_t>(width) * static_cast<size_t>(height) * 4);
    // Flächenmittel: jedes Zielpixel mittelt die Quellpixel, die es überdeckt.
    for (int32_t y = 0; y < height; ++y) {
        const int32_t y0 = y * canvas.height / height;
        const int32_t y1 = std::max(y0 + 1, (y + 1) * canvas.height / height);
        for (int32_t x = 0; x < width; ++x) {
            const int32_t x0 = x * canvas.width / width;
            const int32_t x1 = std::max(x0 + 1, (x + 1) * canvas.width / width);
            uint32_t sum[4] = {0, 0, 0, 0};
            for (int32_t sy = y0; sy < y1; ++sy) {
                const uint8_t* row = &full[(static_cast<size_t>(sy) * static_cast<size_t>(canvas.width) + static_cast<size_t>(x0)) * 4];
                for (int32_t sx = x0; sx < x1; ++sx, row += 4) {
                    for (int c = 0; c < 4; ++c) sum[c] += row[c];
                }
            }
            const auto n = static_cast<uint32_t>((x1 - x0) * (y1 - y0));
            uint8_t* p = &out[(static_cast<size_t>(y) * static_cast<size_t>(width) + static_cast<size_t>(x)) * 4];
            for (int c = 0; c < 4; ++c) p[c] = static_cast<uint8_t>((sum[c] + n / 2) / n);
        }
    }
    return out;
}

size_t Renderer::unsavedTileCount() const {
    size_t n = 0;
    for (const auto& [layer, tiles] : unsaved_) {
        if (layerIndex(layer) < layers_.size()) n += tiles.size();
    }
    return n;
}

void Renderer::importTiles(rhi::Device& device, const std::vector<TileData>& tiles) {
    std::vector<uint8_t> rgba;
    for (const TileData& data : tiles) {
        const size_t index = layerIndex(data.layer);
        const auto tile = static_cast<size_t>(data.tile);
        if (index >= layers_.size() || data.tile < 0 || tile >= grid_.tileCount()) continue;
        TileLayer& layer = layers_[index];
        const rhi::Rect rect = grid_.tileRect(tile);
        if (data.data.empty() ||
            !decodeTile(data.data, static_cast<int32_t>(rect.width), static_cast<int32_t>(rect.height), rgba)) {
            continue;
        }
        if (!layer.has(tile)) layer.set(tile, allocateSlot(device, layerAtlas_, layerPages_));
        device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), rgba.data());
        markLayerChanged(index, tile);
        unsaved_[layer.id].erase(tile);  // steht genau so in der Datei
        thumbnailsDirty_.insert(layer.id);
    }
    device.setRenderTarget(nullptr);
}

void Renderer::placeImage(rhi::Device& device, int64_t layer, const std::vector<uint8_t>& canvasPixels) {
    const size_t index = layerIndex(layer);
    const SurfaceSize canvas = canvasSize();
    if (index >= layers_.size() ||
        canvasPixels.size() != static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height) * 4) {
        return;
    }
    const auto stride = static_cast<size_t>(canvas.width) * 4;
    for (size_t tile = 0; tile < grid_.tileCount(); ++tile) {
        if (!layers_[index].has(tile)) {
            // Nur Tiles anfassen, in denen das Bild etwas zeigt: die Ebene bleibt sparsam belegt.
            const rhi::Rect rect = grid_.tileRect(tile);
            bool any = false;
            for (size_t y = 0; y < static_cast<size_t>(rect.height) && !any; ++y) {
                const uint8_t* row = canvasPixels.data() + (static_cast<size_t>(rect.y) + y) * stride +
                                     static_cast<size_t>(rect.x) * 4;
                for (size_t x = 0; x < static_cast<size_t>(rect.width) && !any; ++x) any = row[x * 4 + 3] != 0;
            }
            if (!any) continue;
        }
        writeCanvasTile(device, index, tile, canvasPixels);
    }
    device.setRenderTarget(nullptr);
    thumbnailsDirty_.insert(layer);
}

// --- Rückgängig/Wiederholen -------------------------------------------------------

TileLayer* Renderer::findLayer(int64_t id, size_t& index) {
    index = layerIndex(id);
    if (index < layers_.size()) return &layers_[index];
    auto it = removed_.find(id);
    return it == removed_.end() ? nullptr : &it->second;
}

TileSnapshot Renderer::snapshotTile(rhi::Device& device, TileLayer& layer, size_t tile) {
    TileSnapshot snapshot;
    snapshot.layerId = layer.id;
    snapshot.tile = tile;
    rhi::Texture* page = layer.has(tile) ? pageOf(layerPages_, layer.slot(tile)) : nullptr;
    if (page == nullptr) return snapshot;  // leer
    // Nur auf der GPU kopieren: kein Warten auf die GPU beim Absetzen. Zurückgelesen wird später (spillSnapshots).
    const TileSlot slot = allocateSlot(device, undoAtlas_, undoPages_);
    device.setRenderTarget(pageOf(undoPages_, slot));
    device.drawComposite(slotRegion(slot, tile), {page, slotRegion(layer.slot(tile), tile)}, {}, {}, BlendMode::Normal,
                         1.0f);
    snapshot.empty = false;
    snapshot.gpuPage = slot.page;
    snapshot.gpuIndex = slot.index;
    ++gpuSnapshots_;
    return snapshot;
}

void Renderer::releaseGpuSnapshot(TileSnapshot& snapshot) {
    if (!snapshot.onGpu()) return;
    undoAtlas_.release({snapshot.gpuPage, snapshot.gpuIndex});
    snapshot.gpuPage = -1;
    --gpuSnapshots_;
}

bool Renderer::idleForSpill() const {
    return !stroke_.active() && nowMillis() - lastInputMillis_ >= kSpillIdleMillis;
}

size_t Renderer::spillSnapshots(rhi::Device& device, size_t maxTiles) {
    size_t done = 0;
    records_.forEach([&](uint64_t, TileSnapshot& t) {
        if (done >= maxTiles) return false;
        if (!t.onGpu()) return true;
        const TileSlot slot{t.gpuPage, t.gpuIndex};
        const rhi::Rect region = slotRegion(slot, t.tile);
        tilePixels_.resize(static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * 4);
        if (device.readRegion(*pageOf(undoPages_, slot), region, tilePixels_.data())) {
            t.data = PixelRecords::compress(tilePixels_.data(), tilePixels_.size());
        }
        releaseGpuSnapshot(t);
        ++done;
        return true;
    });
    return gpuSnapshots_;
}

void Renderer::restoreTile(rhi::Device& device, TileLayer& layer, size_t tile, const TileSnapshot& snapshot) {
    markUnsaved(layer.id, tile);
    if (snapshot.empty) {
        layerAtlas_.release(layer.take(tile));
        return;
    }
    if (!layer.has(tile)) layer.set(tile, allocateSlot(device, layerAtlas_, layerPages_));
    const rhi::Rect region = slotRegion(layer.slot(tile), tile);
    if (snapshot.onGpu()) {
        const TileSlot slot{snapshot.gpuPage, snapshot.gpuIndex};
        device.setRenderTarget(pageOf(layerPages_, layer.slot(tile)));
        device.drawComposite(region, {pageOf(undoPages_, slot), slotRegion(slot, tile)}, {}, {}, BlendMode::Normal, 1.0f);
        return;
    }
    tilePixels_.resize(static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * 4);
    if (PixelRecords::decompress(snapshot.data, tilePixels_.data(), tilePixels_.size())) {
        device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), region, tilePixels_.data());
    }
}

void Renderer::markLayerChanged(size_t index, size_t tile) {
    if (index >= layers_.size()) return;  // entfernte Ebene: nicht sichtbar
    markUnsaved(layers_[index].id, tile);
    finalDirty_[tile] = true;
    if (index < active_) belowDirty_[tile] = true;
    if (index > active_) aboveDirty_[tile] = true;
    dirtyCanvas_ = rhi::unite(dirtyCanvas_, grid_.tileRect(tile));
}

void Renderer::swapRecord(rhi::Device& device, uint64_t record) {
    std::vector<TileSnapshot>* tiles = records_.find(record);
    if (tiles == nullptr) return;
    for (TileSnapshot& stored : *tiles) {
        size_t index = 0;
        TileLayer* layer = findLayer(stored.layerId, index);
        if (layer == nullptr) continue;
        TileSnapshot current = snapshotTile(device, *layer, stored.tile);
        restoreTile(device, *layer, stored.tile, stored);
        releaseGpuSnapshot(stored);
        stored = std::move(current);  // jetzt liegt der vorige Inhalt im Eintrag: nochmal tauschen = zurück
        markLayerChanged(index, stored.tile);
        if (index < layers_.size()) thumbnailsDirty_.insert(stored.layerId);
    }
    records_.recount(record);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::retainHistory(const std::vector<int64_t>& layers, const std::vector<uint64_t>& records) {
    const std::set<int64_t> keepLayers(layers.begin(), layers.end());
    for (auto it = removed_.begin(); it != removed_.end();) {
        if (keepLayers.count(it->first) == 0) {
            for (size_t tile : it->second.allocatedTiles()) layerAtlas_.release(it->second.take(tile));
            it = removed_.erase(it);
        } else {
            ++it;
        }
    }
    for (TileSnapshot& dropped : records_.retainOnly(std::set<uint64_t>(records.begin(), records.end()))) {
        releaseGpuSnapshot(dropped);
    }
}

std::vector<uint8_t> Renderer::readLayerTile(rhi::Device& device, int64_t layerId, size_t tile) {
    size_t index = 0;
    TileLayer* layer = findLayer(layerId, index);
    if (layer == nullptr || !layer->has(tile)) return {};
    const rhi::Rect region = slotRegion(layer->slot(tile), tile);
    std::vector<uint8_t> pixels(static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * 4);
    device.readRegion(*pageOf(layerPages_, layer->slot(tile)), region, pixels.data());
    return pixels;
}

std::optional<rhi::Color> Renderer::sampleColor(rhi::Device& device, float canvasX, float canvasY,
                                                bool activeLayerOnly, int32_t size) {
    const SurfaceSize canvas = canvasSize();
    if (!(canvasX >= 0.0f && canvasY >= 0.0f && canvasX < static_cast<float>(canvas.width) &&
          canvasY < static_cast<float>(canvas.height))) {
        return std::nullopt;
    }
    if (!activeLayerOnly) compose(device);
    const int32_t n = std::clamp(size, 1, 64);
    const int32_t cx = static_cast<int32_t>(std::floor(canvasX));
    const int32_t cy = static_cast<int32_t>(std::floor(canvasY));
    const int32_t left = std::max(0, cx - (n - 1) / 2);
    const int32_t top = std::max(0, cy - (n - 1) / 2);
    const int32_t right = std::min(canvas.width, cx - (n - 1) / 2 + n);
    const int32_t bottom = std::min(canvas.height, cy - (n - 1) / 2 + n);
    const rhi::Rect area{static_cast<float>(left), static_cast<float>(top), static_cast<float>(right - left),
                         static_cast<float>(bottom - top)};
    const TileLayer& source = activeLayerOnly ? layers_[active_] : final_;
    Pages& pages = activeLayerOnly ? layerPages_ : cachePages_;
    double sum[4] = {0, 0, 0, 0};
    for (size_t tile : grid_.tilesIn(area)) {
        rhi::Texture* page = source.has(tile) ? pageOf(pages, source.slot(tile)) : nullptr;
        if (page == nullptr) continue;  // leeres Tile: durchsichtig
        const rhi::Rect rect = grid_.tileRect(tile);
        const float x0 = std::max(area.x, rect.x);
        const float y0 = std::max(area.y, rect.y);
        const float x1 = std::min(area.x + area.width, rect.x + rect.width);
        const float y1 = std::min(area.y + area.height, rect.y + rect.height);
        if (x1 <= x0 || y1 <= y0) continue;
        const rhi::Rect slot = slotRegion(source.slot(tile), tile);
        const rhi::Rect region{slot.x + x0 - rect.x, slot.y + y0 - rect.y, x1 - x0, y1 - y0};
        tilePixels_.resize(static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * 4);
        if (!device.readRegion(*page, region, tilePixels_.data())) continue;
        for (size_t i = 0; i < tilePixels_.size(); ++i) sum[i % 4] += tilePixels_[i];
    }
    device.setRenderTarget(nullptr);
    const double count = static_cast<double>(right - left) * static_cast<double>(bottom - top) * 255.0;
    return rhi::Color{static_cast<float>(sum[0] / count), static_cast<float>(sum[1] / count),
                      static_cast<float>(sum[2] / count), static_cast<float>(sum[3] / count)};
}

std::vector<uint8_t> Renderer::readCanvas(rhi::Device& device) {
    compose(device);
    const SurfaceSize canvas = canvasSize();
    const auto width = static_cast<size_t>(canvas.width);
    std::vector<uint8_t> out(width * static_cast<size_t>(canvas.height) * 4, 0);
    for (size_t tile = 0; tile < grid_.tileCount(); ++tile) {
        rhi::Texture* page = final_.has(tile) ? pageOf(cachePages_, final_.slot(tile)) : nullptr;
        if (page == nullptr) continue;
        const rhi::Rect region = slotRegion(final_.slot(tile), tile);
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<size_t>(region.width);
        tilePixels_.resize(w * static_cast<size_t>(region.height) * 4);
        if (!device.readRegion(*page, region, tilePixels_.data())) continue;
        for (size_t y = 0; y < static_cast<size_t>(region.height); ++y) {
            const size_t row = static_cast<size_t>(rect.y) + y;
            std::copy_n(tilePixels_.begin() + static_cast<std::ptrdiff_t>(y * w * 4), w * 4,
                        out.begin() + static_cast<std::ptrdiff_t>((row * width + static_cast<size_t>(rect.x)) * 4));
        }
    }
    device.setRenderTarget(nullptr);
    return out;
}

// --- Vorschaubilder --------------------------------------------------------------

SurfaceSize Renderer::thumbnailSize() const {
    const SurfaceSize canvas = canvasSize();
    const float scale = static_cast<float>(kThumbnailSize) / static_cast<float>(std::max(canvas.width, canvas.height));
    return {std::max(1, static_cast<int32_t>(static_cast<float>(canvas.width) * scale + 0.5f)),
            std::max(1, static_cast<int32_t>(static_cast<float>(canvas.height) * scale + 0.5f))};
}

void Renderer::renderThumbnails(rhi::Device& device) {
    if (!thumbnailSink_ || !thumbnailTexture_) {
        thumbnailsDirty_.clear();
        return;
    }
    const SurfaceSize size = thumbnailSize();
    const float scale = static_cast<float>(size.width) / static_cast<float>(canvasSize().width);
    size_t done = 0;
    for (auto it = thumbnailsDirty_.begin(); it != thumbnailsDirty_.end() && done < kThumbnailsPerFrame;) {
        const size_t index = layerIndex(*it);
        if (index < layers_.size()) {
            // Roher Inhalt ohne Deckkraft und Füllmethode, wie im Ebenen-Panel des Referenzprodukts.
            device.setRenderTarget(thumbnailTexture_.get());
            device.clear(kTransparent);
            const TileLayer& layer = layers_[index];
            for (size_t tile : layer.allocatedTiles()) {
                const rhi::Rect r = grid_.tileRect(tile);
                device.drawTexturedQuad(*pageOf(layerPages_, layer.slot(tile)),
                                        {r.x * scale, r.y * scale, r.width * scale, r.height * scale},
                                        slotRegion(layer.slot(tile), tile));
            }
            thumbnailPixels_.resize(static_cast<size_t>(kThumbnailSize) * kThumbnailSize * 4);
            if (device.readTexture(*thumbnailTexture_, thumbnailPixels_.data())) {
                // Nur den genutzten Ausschnitt (Seitenverhältnis der Leinwand) weitergeben.
                std::vector<uint8_t> cropped(static_cast<size_t>(size.width) * static_cast<size_t>(size.height) * 4);
                for (int32_t y = 0; y < size.height; ++y) {
                    std::copy_n(thumbnailPixels_.data() + static_cast<size_t>(y) * kThumbnailSize * 4,
                                static_cast<size_t>(size.width) * 4,
                                cropped.data() + static_cast<size_t>(y) * static_cast<size_t>(size.width) * 4);
                }
                thumbnailSink_(*it, cropped.data(), size.width, size.height);
            }
            ++done;
        }
        it = thumbnailsDirty_.erase(it);
    }
    device.setRenderTarget(nullptr);
}

// --- Pinselbilder ----------------------------------------------------------------

void Renderer::defineBrushImage(int32_t id, BrushImage image) {
    if (id <= 0) return;
    if (!image.valid()) {
        brushImages_.erase(id);
        return;
    }
    BrushTexture& entry = brushImages_[id];
    entry.image = std::move(image);
    entry.shape.reset();  // beim nächsten Gebrauch neu hochladen
    entry.grain.reset();
}

std::vector<int32_t> Renderer::brushImageIds() const {
    std::vector<int32_t> ids;
    for (const auto& [id, entry] : brushImages_) ids.push_back(id);
    std::sort(ids.begin(), ids.end());
    return ids;
}

const BrushImage* Renderer::brushImage(int32_t id) const {
    const auto it = brushImages_.find(id);
    return it == brushImages_.end() ? nullptr : &it->second.image;
}

const rhi::Texture* Renderer::brushTexture(rhi::Device& device, int32_t id, bool grain) {
    const auto it = brushImages_.find(id);
    if (it == brushImages_.end()) return nullptr;
    BrushTexture& entry = it->second;
    std::unique_ptr<rhi::Texture>& texture = grain ? entry.grain : entry.shape;
    if (!texture) {
        // Graustufen in alle Kanäle; der Shader liest Rot.
        const BrushImage& image = entry.image;
        std::vector<uint8_t> rgba(image.gray.size() * 4);
        for (size_t i = 0; i < image.gray.size(); ++i) {
            std::fill_n(rgba.begin() + static_cast<std::ptrdiff_t>(i * 4), 4, image.gray[i]);
        }
        rhi::TextureDesc desc{image.width, image.height};
        desc.repeat = grain;
        desc.mipmaps = true;
        texture = device.createTexture(desc, rgba.data());
    }
    return texture.get();
}

void Renderer::combineDual(rhi::Device& device, const rhi::Rect& bounds) {
    device.setRenderTarget(strokeTexture_.get());
    for (size_t tile : grid_.tilesIn(bounds)) {
        const rhi::Rect r = grid_.tileRect(tile);
        // Zweiter Teil per Füllmethode auf den ersten, wie eine Ebene auf die darunter (§3.14).
        device.drawComposite(r, {dualSecondary_.get(), r}, {dualPrimary_.get(), r}, {}, drawnBrush_.combineMode, 1.0f);
    }
}

void Renderer::saturateTint(rhi::DabInstance& dab) {
    if (dab.tinted <= 0.5f) return;
    const float gray = 0.299f * dab.r + 0.587f * dab.g + 0.114f * dab.b;
    const auto saturate = [gray](float v) { return std::clamp(gray + (v - gray) * kHeavySaturation, 0.0f, 1.0f); };
    dab.r = saturate(dab.r);
    dab.g = saturate(dab.g);
    dab.b = saturate(dab.b);
}

rhi::DabStyle Renderer::dabStyle(rhi::Device& device, const BrushParams& brush) {
    rhi::DabStyle style;
    style.color = brush.color;
    style.hardness = brush.hardness;
    if (brush.shape != 0) style.shape = brushTexture(device, brush.shape, false);
    style.invertShape = brush.invertShape;
    if (brush.grain != 0) style.grain = brushTexture(device, brush.grain, true);
    style.grainScale = std::max(brush.grainScale, 1e-3f);
    if (brush.tool != BrushTool::Paint) {
        // Radieren und Wischen tragen keine Farbe auf: nur die Deckung zählt (Farb-Alpha ist kein Radierbetrag).
        style.color = {1.0f, 1.0f, 1.0f, 1.0f};
        style.harden = brush.renderMode == RenderMode::HeavyGlaze || brush.renderMode == RenderMode::IntenseBlending;
        if (brush.tool == BrushTool::Smudge) {
            style.accumulate = rhi::DabAccumulate::Smudge;
            style.grade = brush.wetMix.grade;
        } else if (paintsDirectly(brush.renderMode)) {
            style.accumulate = rhi::DabAccumulate::Erase;
        } else if (brush.renderMode == RenderMode::LightGlaze) {
            style.accumulate = rhi::DabAccumulate::Max;  // mit Strich-Puffer sammeln wie beim Malen
        } else if (brush.renderMode == RenderMode::IntenseGlaze || brush.renderMode == RenderMode::HeavyGlaze) {
            style.accumulate = rhi::DabAccumulate::Add;
        }
        return style;
    }
    style.grade = brush.wetMix.grade;
    if (brush.wetPaint()) {
        // Nassmischung: wie Wischen in zwei Durchgängen, die Dab-Farbe mischt sich mit der mitgenommenen (DabInstance::mix).
        style.accumulate = rhi::DabAccumulate::Smudge;
        style.harden = brush.renderMode == RenderMode::HeavyGlaze || brush.renderMode == RenderMode::IntenseBlending;
        return style;
    }
    switch (brush.renderMode) {
        case RenderMode::LightGlaze:
            style.accumulate = rhi::DabAccumulate::Max;
            break;
        case RenderMode::UniformGlaze:
        case RenderMode::UniformBlending:
            break;
        case RenderMode::IntenseGlaze:
            style.accumulate = rhi::DabAccumulate::Add;
            break;
        case RenderMode::HeavyGlaze: {
            style.accumulate = rhi::DabAccumulate::Add;
            style.harden = true;
            // Gesättigter: Abstand zum Grau gleicher Helligkeit um ein Drittel vergrößern.
            rhi::Color& c = style.color;
            const float gray = 0.299f * c.r + 0.587f * c.g + 0.114f * c.b;
            const auto saturate = [gray](float v) { return std::clamp(gray + (v - gray) * kHeavySaturation, 0.0f, 1.0f); };
            c = {saturate(c.r), saturate(c.g), saturate(c.b), c.a};
            break;
        }
        case RenderMode::IntenseBlending:
            style.harden = true;
            break;
    }
    return style;
}

// --- Anzeige -------------------------------------------------------------------

void Renderer::setBrush(const BrushParams& brush) {
    brush_ = brush;
    if (!stroke_.active()) {
        stroke_.setBrush(brush);
        if (hover_.visible) fullRedraw_ = true;  // Cursor in neuer Größe
    }
}

float Renderer::hoverRadius(const CanvasLayout& layout) const {
    return stroke_.diameterFor(1.0f) * 0.5f * layout.scale;
}

rhi::Rect Renderer::overlayBounds(const CanvasLayout& layout) const {
    rhi::Rect canvas;
    const bool shaped = stroke_.brush().shape != 0;
    for (const auto& dab : predictionDabs_) {
        canvas = rhi::unite(canvas, dabBounds(dab, shaped));
    }
    rhi::Rect screen = toScreen(canvas, layout);
    if (hover_.visible) {
        screen = rhi::unite(screen, dabBounds({hover_.x, hover_.y, hoverRadius(layout), kHoverOpacity}));
    }
    return screen;
}

void Renderer::drawScene(rhi::Device& device, const CanvasLayout& layout) {
    device.clear(kWorkspaceColor);
    // Leinwand in Leinwandpixeln, die Abbildung übernimmt Zoom, Drehung und Lage. Benachbarte Tiles teilen so
    // exakt dieselbe Kante.
    const rhi::Transform2D transform = layout.transform();
    device.setQuadTransform(&transform, layout.scale > kNearestZoom);
    const SurfaceSize canvas = canvasSize();
    if (!backgroundVisible_ && checkerTexture_) {
        device.drawTexturedQuad(*checkerTexture_,
                                {0.0f, 0.0f, static_cast<float>(canvas.width), static_cast<float>(canvas.height)},
                                {0.0f, 0.0f, static_cast<float>(canvas.width) / kCheckerCell,
                                 static_cast<float>(canvas.height) / kCheckerCell});
    }
    for (size_t tile = 0; tile < final_.tileCount(); ++tile) {
        rhi::Texture* page = final_.has(tile) ? pageOf(cachePages_, final_.slot(tile)) : nullptr;
        if (page == nullptr) continue;
        device.drawTexturedQuad(*page, grid_.tileRect(tile), slotRegion(final_.slot(tile), tile));
    }
    device.setQuadTransform(nullptr, false);
    if (!predictionDabs_.empty() && stroke_.brush().tool == BrushTool::Paint) {
        screenDabs_.clear();
        for (rhi::DabInstance dab : predictionDabs_) {
            // Überlappende Vorhersage-Dabs summieren sich etwas auf; als kurzlebige Vorschau unauffällig.
            // Die Körnung bleibt in Leinwandkoordinaten (toCanvas), Form und Lage folgen der Ansicht.
            const float x = dab.x;
            dab.x = transform.mapX(x, dab.y);
            dab.y = transform.mapY(x, dab.y);
            dab.radius *= layout.scale;
            dab.angle += layout.rotation;
            dab.opacity *= stroke_.brush().opacity;
            screenDabs_.push_back(dab);
        }
        rhi::DabStyle style = dabStyle(device, stroke_.brush());
        style.toCanvas = layout.inverse();
        device.drawDabs(screenDabs_.data(), screenDabs_.size(), style);
    }
    if (hover_.visible) {
        const rhi::DabInstance cursor{hover_.x, hover_.y, hoverRadius(layout), kHoverOpacity};
        device.drawDabs(&cursor, 1, kHoverColor, kHoverHardness);
    }
}

SurfaceSize Renderer::renderFrame(rhi::Device& device, SurfaceSize requested) {
    if (requested.isEmpty()) {
        return {};
    }
    lastSurface_ = requested;
    const SurfaceSize size = device.beginFrame(requested);
    if (size.isEmpty()) {
        return {};
    }
    if (strokeTexture_) {
        flushCommands(device);
        executeOps(device);
        compose(device);
        renderThumbnails(device);
    }

    const CanvasLayout layout = layoutFor(size);
    const rhi::Rect overlay = overlayBounds(layout);
    // Teilweise neu zeichnen nur, wenn der Puffer den vorigen, vollständig gezeichneten Frame noch enthält.
    const bool preserved = device.frameContentsPreserved();
    const bool partial = preserved && lastFramePreserved_ && !fullRedraw_ && size == lastFrameSize_;
    if (partial) {
        const rhi::Rect dirty = rhi::unite(rhi::unite(toScreen(dirtyCanvas_, layout), lastOverlay_), overlay);
        if (!dirty.isEmpty()) {
            device.setScissor(&dirty);
            drawScene(device, layout);
            device.setScissor(nullptr);
        }
        lastDirty_ = dirty;
    } else {
        drawScene(device, layout);
        lastDirty_ = {0.0f, 0.0f, static_cast<float>(size.width), static_cast<float>(size.height)};
    }
    dirtyCanvas_ = {};
    lastOverlay_ = overlay;
    lastFrameSize_ = size;
    lastFramePreserved_ = preserved;
    fullRedraw_ = false;
    device.endFrame();
    return size;
}

}  // namespace atelier

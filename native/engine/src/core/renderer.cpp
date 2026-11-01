#include "atelier/renderer.h"

#include <algorithm>

namespace atelier {

namespace {

constexpr rhi::Color kTransparent{0.0f, 0.0f, 0.0f, 0.0f};
/// Pinselcursor beim Hover (Spec 03 §7): halbtransparente Scheibe in Pinselgröße.
constexpr rhi::Color kHoverColor{0.5f, 0.5f, 0.5f, 1.0f};
constexpr float kHoverOpacity = 0.35f;
constexpr float kHoverHardness = 0.9f;
/// Zuschlag um Dabs: 1 px Kantenglättung im Shader plus Rundung.
constexpr float kDabPadding = 2.0f;
/// Zuschlag auf dem Bildschirm für die lineare Filterung beim Skalieren der Leinwand.
constexpr float kScreenPadding = 2.0f;

/// Schachbrett bei ausgeblendetem Hintergrund (Transparenz): Kantenlänge eines Felds in Leinwandpixeln.
constexpr float kCheckerCell = 32.0f;

constexpr rhi::TextureDesc kPageDesc{TileAtlas::kPageSize, TileAtlas::kPageSize, rhi::TextureFormat::RGBA8,
                                     rhi::TextureFilter::Linear, /* renderTarget = */ true};
constexpr size_t kPageBytes = static_cast<size_t>(TileAtlas::kPageSize) * TileAtlas::kPageSize * 4;

rhi::Rect inflate(const rhi::Rect& r, float by) {
    if (r.isEmpty()) return r;
    return {r.x - by, r.y - by, r.width + 2 * by, r.height + 2 * by};
}

std::unique_ptr<rhi::Texture> createPaper(rhi::Device& device, const rhi::Color& c) {
    const auto channel = [](float v) { return static_cast<uint8_t>(std::clamp(v, 0.0f, 1.0f) * 255.0f + 0.5f); };
    // Premultiplied ablegen wie alle Farben im Kern.
    const uint8_t pixel[4] = {channel(c.r * c.a), channel(c.g * c.a), channel(c.b * c.a), channel(c.a)};
    return device.createTexture({1, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest}, pixel);
}

rhi::Texture* pageOf(std::vector<std::unique_ptr<rhi::Texture>>& pages, TileSlot slot) {
    return slot.valid() && static_cast<size_t>(slot.page) < pages.size() ? pages[static_cast<size_t>(slot.page)].get()
                                                                         : nullptr;
}

}  // namespace

Renderer::Renderer(SurfaceSize canvasSize)
    : grid_(canvasSize),
      below_(grid_.tileCount()),
      above_(grid_.tileCount()),
      belowDirty_(grid_.tileCount(), false),
      aboveDirty_(grid_.tileCount(), false) {
    syncLayers(LayerStack::initial());
}

rhi::Rect Renderer::dabBounds(const rhi::DabInstance& dab) {
    const float extent = dab.radius + kDabPadding;
    return {dab.x - extent, dab.y - extent, 2 * extent, 2 * extent};
}

rhi::Rect Renderer::toScreen(const rhi::Rect& canvas, const CanvasLayout& layout) {
    if (canvas.isEmpty()) return canvas;
    return inflate({layout.screenRect.x + canvas.x * layout.scale, layout.screenRect.y + canvas.y * layout.scale,
                    canvas.width * layout.scale, canvas.height * layout.scale},
                   kScreenPadding);
}

rhi::Rect Renderer::slotRegion(TileSlot slot, size_t tile) const {
    const rhi::Rect slotRect = TileAtlas::slotRect(slot);
    const rhi::Rect tileRect = grid_.tileRect(tile);
    return {slotRect.x, slotRect.y, tileRect.width, tileRect.height};
}

void Renderer::init(rhi::Device& device) {
    paperTexture_ = createPaper(device, background_);
    paperDirty_ = false;
    const SurfaceSize canvas = canvasSize();
    strokeTexture_ = device.createTexture(
        {canvas.width, canvas.height, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear, /* renderTarget = */ true},
        nullptr);  // wird zu Strichbeginn geleert
    strokeVisible_ = false;
    const uint8_t checker[16] = {0xFF, 0xFF, 0xFF, 0xFF, 0xD9, 0xD9, 0xD9, 0xFF,
                                 0xD9, 0xD9, 0xD9, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF};
    checkerTexture_ = device.createTexture(
        {2, 2, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest, /* renderTarget = */ false, /* repeat = */ true},
        checker);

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
    markCachesDirty();
    fullRedraw_ = true;
}

void Renderer::release(rhi::Device* device) {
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
    paperTexture_.reset();
    checkerTexture_.reset();
    strokeTexture_.reset();
    layerPages_.clear();
    cachePages_.clear();

    // Ohne Strich-Puffer kann ein laufender Strich nicht fortgesetzt werden.
    stroke_.end();
    strokePointer_ = -1;
    strokeVisible_ = false;
    dabs_.clear();
    ops_.clear();
    predictionDabs_.clear();
    dirtyCanvas_ = {};
    strokeBounds_ = {};
    fullRedraw_ = true;
}

bool Renderer::paints(ToolType tool) {
    // Radierer folgt in M1-BR-05; bis dahin malt die Stift-Rückseite nicht.
    return tool != ToolType::Eraser;
}

CanvasLayout Renderer::fitCanvas(SurfaceSize canvas, SurfaceSize surface) {
    const float availableW = std::max(1.0f, static_cast<float>(surface.width) - 2.0f * kCanvasMargin);
    const float availableH = std::max(1.0f, static_cast<float>(surface.height) - 2.0f * kCanvasMargin);
    const float scale = std::min(availableW / static_cast<float>(canvas.width),
                                 availableH / static_cast<float>(canvas.height));
    const float w = static_cast<float>(canvas.width) * scale;
    const float h = static_cast<float>(canvas.height) * scale;
    return {{(static_cast<float>(surface.width) - w) * 0.5f, (static_cast<float>(surface.height) - h) * 0.5f, w, h}, scale};
}

// --- Ebenen --------------------------------------------------------------------

void Renderer::markCachesDirty() {
    std::fill(belowDirty_.begin(), belowDirty_.end(), true);
    std::fill(aboveDirty_.begin(), aboveDirty_.end(), true);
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
    strokePointer_ = -1;
    predictionDabs_.clear();
    ops_.push_back({OpType::CancelStroke});
}

void Renderer::syncLayers(const LayerStack& stack) {
    if (stack.layers.empty()) return;

    if (stack.background != background_) {
        background_ = stack.background;
        paperDirty_ = true;
        fullRedraw_ = true;
    }
    if (stack.backgroundVisible != backgroundVisible_) {
        backgroundVisible_ = stack.backgroundVisible;
        fullRedraw_ = true;
    }

    const int64_t oldActiveId = layers_.empty() ? 0 : layers_[active_].id;
    std::vector<int64_t> oldOrder;
    for (const auto& layer : layers_) oldOrder.push_back(layer.id);

    // Neue Reihenfolge aus den vorhandenen Ebenen (per Id) und neuen, leeren aufbauen.
    std::vector<TileLayer> next;
    std::vector<bool> taken(layers_.size(), false);
    std::vector<size_t> changed;  // Ebenen (neuer Index), deren Sichtbarkeit oder Deckkraft sich änderte
    for (const LayerDesc& desc : stack.layers) {
        const size_t old = layerIndex(desc.id);
        if (old < layers_.size() && !taken[old]) {
            taken[old] = true;
            next.push_back(std::move(layers_[old]));
            if (next.back().visible != desc.visible || next.back().opacity != desc.opacity) {
                changed.push_back(next.size() - 1);
            }
        } else {
            next.emplace_back(grid_.tileCount());
            next.back().id = desc.id;
        }
        next.back().visible = desc.visible;
        next.back().opacity = std::clamp(desc.opacity, 0.0f, 1.0f);
    }
    // Entfernte Ebenen geben ihre Atlasplätze frei.
    for (size_t i = 0; i < layers_.size(); ++i) {
        if (taken[i]) continue;
        for (size_t tile : layers_[i].allocatedTiles()) layerAtlas_.release(layers_[i].take(tile));
    }

    layers_ = std::move(next);
    active_ = layerIndex(stack.activeId);
    if (active_ >= layers_.size()) active_ = layers_.size() - 1;

    std::vector<int64_t> newOrder;
    for (const auto& layer : layers_) newOrder.push_back(layer.id);
    if (newOrder != oldOrder || layers_[active_].id != oldActiveId) {
        cancelStroke();  // der Strich gehört zu einer Ebene, die nicht mehr aktiv oder nicht mehr da ist
        markCachesDirty();
        fullRedraw_ = true;
        return;
    }
    // Tile-genau: nur die belegten Tiles geänderter Ebenen im zuständigen Cache neu aufbauen.
    for (size_t index : changed) {
        if (index != active_) {
            std::vector<bool>& dirty = index < active_ ? belowDirty_ : aboveDirty_;
            for (size_t tile : layers_[index].allocatedTiles()) dirty[tile] = true;
        }
        fullRedraw_ = true;
    }
}

// --- Eingabe -------------------------------------------------------------------

void Renderer::appendDabs(size_t firstNewDab) {
    const size_t added = dabs_.size() - firstNewDab;
    if (added == 0) {
        return;
    }
    if (!ops_.empty() && ops_.back().type == OpType::Dabs && ops_.back().first + ops_.back().count == firstNewDab) {
        ops_.back().count += added;
    } else {
        ops_.push_back({OpType::Dabs, firstNewDab, added});
    }
}

void Renderer::applyInput(const InputSample* samples, size_t count, SurfaceSize surface) {
    const CanvasLayout layout = layoutFor(surface);
    for (size_t i = 0; i < count; ++i) {
        const InputSample& s = samples[i];
        const StrokePoint point = layout.toCanvas(s.x, s.y, s.pressure);
        const bool owner = stroke_.active() && s.pointerId == strokePointer_;

        // Vorhersage (Spec 10 §3): verlängert den Strich nur zur Anzeige, bis das nächste echte Sample sie ersetzt.
        // Eine Kopie des StrokeBuilder führt den Dab-Abstand nahtlos fort, ohne den echten Strich zu verändern.
        if ((s.flags & InputFlags::Predicted) != 0) {
            if (owner && s.phase == InputPhase::Move) {
                predictionDabs_.clear();
                StrokeBuilder preview = stroke_;
                preview.moveTo(point, predictionDabs_);
            }
            continue;
        }
        if (owner || s.phase == InputPhase::Down) {
            predictionDabs_.clear();
        }

        const size_t before = dabs_.size();
        switch (s.phase) {
            case InputPhase::Down:
                // Ein weiterer Finger während eines Strichs malt nicht mit (Gesten folgen in M1-IN-02);
                // auf eine ausgeblendete Ebene wird nicht gemalt.
                if (stroke_.active() || !paints(s.tool) || !layers_[active_].visible) break;
                strokePointer_ = s.pointerId;
                ops_.push_back({OpType::BeginStroke});
                stroke_.begin(point, dabs_);
                hover_.visible = false;
                break;
            case InputPhase::Move:
                if (owner) stroke_.moveTo(point, dabs_);
                break;
            case InputPhase::Up: {
                if (!owner) break;
                // Viele Geräte melden beim Abheben Druck 0; das würde das Strichende zu einer Spitze verjüngen.
                // Verjüngung ist ein eigener Pinselparameter (M1-BR-04), daher hier der letzte Druck.
                stroke_.moveTo({point.x, point.y, stroke_.lastPoint().pressure}, dabs_);
                appendDabs(before);
                stroke_.end();
                strokePointer_ = -1;
                ops_.push_back({OpType::CommitStroke});
                continue;
            }
            case InputPhase::Cancel:
                if (!owner) break;
                stroke_.end();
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

// --- GPU-Arbeit ----------------------------------------------------------------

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
    // Nur die Tiles unter dem Strich werden angelegt und beschrieben; der Rest der Ebene bleibt unberührt.
    TileLayer& layer = layers_[active_];
    for (size_t tile : grid_.tilesIn(strokeBounds_)) {
        if (!layer.has(tile)) {
            layer.set(tile, allocateSlot(device, layerAtlas_, layerPages_));
        }
        rhi::Texture* target = pageOf(layerPages_, layer.slot(tile));
        if (target == nullptr) continue;
        device.setRenderTarget(target);
        device.drawTexturedQuad(*strokeTexture_, slotRegion(layer.slot(tile), tile), grid_.tileRect(tile));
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

    const BrushParams& brush = stroke_.brush();
    for (const Op& op : ops_) {
        switch (op.type) {
            case OpType::BeginStroke:
                device.setRenderTarget(strokeTexture_.get());
                device.clear(kTransparent);
                strokeVisible_ = true;
                strokeBounds_ = {};
                break;
            case OpType::Dabs:
                device.setRenderTarget(strokeTexture_.get());
                device.drawDabs(dabs_.data() + op.first, op.count, brush.color, brush.hardness);
                for (size_t i = op.first; i < op.first + op.count; ++i) {
                    const rhi::Rect bounds = dabBounds(dabs_[i]);
                    dirtyCanvas_ = rhi::unite(dirtyCanvas_, bounds);
                    strokeBounds_ = rhi::unite(strokeBounds_, bounds);
                }
                break;
            case OpType::CommitStroke:
                commitStroke(device);
                strokeVisible_ = false;
                // Sieht fast gleich aus, aber Filterung von „Ebene + Puffer" und „übernommener Ebene" kann abweichen.
                dirtyCanvas_ = rhi::unite(dirtyCanvas_, strokeBounds_);
                break;
            case OpType::CancelStroke:
                strokeVisible_ = false;
                dirtyCanvas_ = rhi::unite(dirtyCanvas_, strokeBounds_);  // der verworfene Strich muss verschwinden
                break;
        }
    }
    ops_.clear();
    dabs_.clear();
    device.setRenderTarget(nullptr);
}

void Renderer::rebuildCacheTile(rhi::Device& device, TileLayer& cache, size_t tile, size_t firstLayer, size_t endLayer) {
    const auto contributes = [&](const TileLayer& layer) {
        return layer.visible && layer.opacity > 0.0f && layer.has(tile);
    };
    bool any = false;
    for (size_t l = firstLayer; l < endLayer && !any; ++l) {
        any = contributes(layers_[l]);
    }
    if (!any) {
        if (cache.has(tile)) {
            cacheAtlas_.release(cache.take(tile));  // war belegt: zählt als Neuaufbau
            ++cacheTilesRebuilt_;
        }
        return;
    }
    if (cache.has(tile)) {
        const rhi::Rect rect = TileAtlas::slotRect(cache.slot(tile));
        device.setRenderTarget(pageOf(cachePages_, cache.slot(tile)));
        device.setScissor(&rect);
        device.clear(kTransparent);
        device.setScissor(nullptr);
    } else {
        cache.set(tile, allocateSlot(device, cacheAtlas_, cachePages_));
        device.setRenderTarget(pageOf(cachePages_, cache.slot(tile)));
    }
    const rhi::Rect destination = slotRegion(cache.slot(tile), tile);
    for (size_t l = firstLayer; l < endLayer; ++l) {
        const TileLayer& layer = layers_[l];
        rhi::Texture* source = contributes(layer) ? pageOf(layerPages_, layer.slot(tile)) : nullptr;
        if (source != nullptr) {
            device.drawTexturedQuad(*source, destination, slotRegion(layer.slot(tile), tile), layer.opacity);
        }
    }
    ++cacheTilesRebuilt_;
}

void Renderer::rebuildCaches(rhi::Device& device) {
    for (size_t tile = 0; tile < grid_.tileCount(); ++tile) {
        if (belowDirty_[tile]) {
            rebuildCacheTile(device, below_, tile, 0, active_);
            belowDirty_[tile] = false;
        }
        if (aboveDirty_[tile]) {
            rebuildCacheTile(device, above_, tile, active_ + 1, layers_.size());
            aboveDirty_[tile] = false;
        }
    }
    device.setRenderTarget(nullptr);
}

// --- Anzeige -------------------------------------------------------------------

float Renderer::hoverRadius(const CanvasLayout& layout) const {
    return stroke_.diameterFor(1.0f) * 0.5f * layout.scale;
}

rhi::Rect Renderer::overlayBounds(const CanvasLayout& layout) const {
    rhi::Rect canvas;
    for (const auto& dab : predictionDabs_) {
        canvas = rhi::unite(canvas, dabBounds(dab));
    }
    rhi::Rect screen = toScreen(canvas, layout);
    if (hover_.visible) {
        screen = rhi::unite(screen, dabBounds({hover_.x, hover_.y, hoverRadius(layout), kHoverOpacity}));
    }
    return screen;
}

void Renderer::drawTiles(rhi::Device& device, const TileLayer& tiles, Pages& pages, const CanvasLayout& layout,
                         float opacity) {
    // Kanten aus den Tile-Ecken berechnen: benachbarte Tiles teilen exakt dieselbe Kante, ohne Spalt.
    const auto sx = [&](float x) { return layout.screenRect.x + x * layout.scale; };
    const auto sy = [&](float y) { return layout.screenRect.y + y * layout.scale; };
    for (size_t tile = 0; tile < tiles.tileCount(); ++tile) {
        rhi::Texture* page = tiles.has(tile) ? pageOf(pages, tiles.slot(tile)) : nullptr;
        if (page == nullptr) continue;
        const rhi::Rect r = grid_.tileRect(tile);
        const float left = sx(r.x);
        const float top = sy(r.y);
        device.drawTexturedQuad(*page, {left, top, sx(r.x + r.width) - left, sy(r.y + r.height) - top},
                                slotRegion(tiles.slot(tile), tile), opacity);
    }
}

void Renderer::drawScene(rhi::Device& device, const CanvasLayout& layout) {
    device.clear(kWorkspaceColor);
    if (backgroundVisible_ && paperTexture_) {
        device.drawTexturedQuad(*paperTexture_, layout.screenRect);
    } else if (!backgroundVisible_ && checkerTexture_) {
        const SurfaceSize canvas = canvasSize();
        device.drawTexturedQuad(*checkerTexture_, layout.screenRect,
                                {0.0f, 0.0f, static_cast<float>(canvas.width) / kCheckerCell,
                                 static_cast<float>(canvas.height) / kCheckerCell});
    }
    drawTiles(device, below_, cachePages_, layout, 1.0f);  // Deckkraft ist im Cache schon enthalten
    const TileLayer& active = layers_[active_];
    if (active.visible && active.opacity > 0.0f) {
        drawTiles(device, active, layerPages_, layout, active.opacity);
        // Vereinfachung bis M1-BR-03: Ebene und Strich werden einzeln abgeschwächt statt gemeinsam;
        // bei Deckkraft unter 100 % wirkt der Strich bis zum Absetzen etwas kräftiger.
        if (strokeVisible_ && strokeTexture_) {
            device.drawTexturedQuad(*strokeTexture_, layout.screenRect,
                                    {0.0f, 0.0f, static_cast<float>(canvasSize().width),
                                     static_cast<float>(canvasSize().height)},
                                    active.opacity);
        }
    }
    drawTiles(device, above_, cachePages_, layout, 1.0f);
    if (!predictionDabs_.empty()) {
        screenDabs_.clear();
        for (const auto& dab : predictionDabs_) {
            screenDabs_.push_back({layout.screenRect.x + dab.x * layout.scale, layout.screenRect.y + dab.y * layout.scale,
                                   dab.radius * layout.scale, dab.opacity});
        }
        const BrushParams& brush = stroke_.brush();
        device.drawDabs(screenDabs_.data(), screenDabs_.size(), brush.color, brush.hardness);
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
    const SurfaceSize size = device.beginFrame(requested);
    if (size.isEmpty()) {
        return {};
    }
    if (paperDirty_) {
        paperTexture_ = createPaper(device, background_);
        paperDirty_ = false;
    }
    if (strokeTexture_) {
        executeOps(device);
        rebuildCaches(device);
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

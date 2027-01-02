#include "atelier/renderer.h"

#include "atelier/half.h"

#include "atelier/flood_fill.h"
#include "atelier/sampling.h"
#include "atelier/tile_codec.h"
#include "atelier/value_view.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <chrono>
#include <cstring>
#include <functional>
#include <numeric>

namespace atelier {

namespace {

constexpr rhi::Color kTransparent{0.0f, 0.0f, 0.0f, 0.0f};
/// Pinselcursor beim Hover (Spec 03 §7): halbtransparente Scheibe in Pinselgröße.
constexpr rhi::Color kHoverColor{0.5f, 0.5f, 0.5f, 1.0f};
constexpr float kHoverOpacity = 0.35f;
constexpr float kPi = 3.14159265358979f;
constexpr float kHoverHardness = 0.9f;
/// Zuschlag um Dabs: 1 px Kantenglättung im Shader plus Rundung.
constexpr float kDabPadding = 2.0f;
/// Schwere Lasur: Faktor auf den Abstand der Pinselfarbe zum Grau.
constexpr float kHeavySaturation = 1.33f;
/// Zuschlag auf dem Bildschirm für die lineare Filterung beim Skalieren der Leinwand.
constexpr float kScreenPadding = 2.0f;

/// Schachbrett bei ausgeblendetem Hintergrund (Transparenz): Kantenlänge eines Felds in Leinwandpixeln.
constexpr float kCheckerCell = 32.0f;
/// Papier unter dem Bild (Spec 13 §3.2): dunkelster Schatten auf hellem, hellstes Licht auf dunklem Grund.
constexpr float kPaperShadow = 0.35f;
constexpr float kPaperLight = 0.25f;

/// Anzeige der Auswahl: nicht Ausgewähltes mit diagonalen Streifen abgedunkelt (Spec 06 §1).
constexpr int32_t kSelectionStripe = 12;
constexpr float kSelectionShadeDark = 0.45f;
constexpr float kSelectionShadeLight = 0.28f;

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

float selectionShade(int32_t x, int32_t y, uint8_t selected, float visibility) {
    const bool dark = ((x + y) / kSelectionStripe) % 2 == 0;
    return (dark ? kSelectionShadeDark : kSelectionShadeLight) * (1.0f - static_cast<float>(selected) / 255.0f) *
           std::clamp(visibility, 0.0f, 1.0f);
}

Renderer::Renderer(SurfaceSize canvasSize, bool deepColor)
    : grid_(canvasSize),
      below_(grid_.tileCount()),
      above_(grid_.tileCount()),
      final_(grid_.tileCount()),
      belowDirty_(grid_.tileCount(), true),
      aboveDirty_(grid_.tileCount(), true),
      finalDirty_(grid_.tileCount(), true) {
    if (deepColor) pageFormat_ = rhi::TextureFormat::RGBA16F;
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
    const float m = mirrored ? -1.0f : 1.0f;
    return {m * c, m * s, -s, c, originX, originY};
}

rhi::Transform2D CanvasLayout::inverse() const {
    const float c = std::cos(rotation) / scale;
    const float s = std::sin(rotation) / scale;
    // Zeilen der inversen Drehung (c, s; −s, c), dann der Ursprung zurückverschoben.
    const float m = mirrored ? -1.0f : 1.0f;
    return {m * c, -s, m * s, c, -m * (c * originX + s * originY), -(-s * originX + c * originY)};
}

StrokePoint CanvasLayout::toCanvas(float screenX, float screenY, float pressure) const {
    const float dx = screenX - originX;
    const float dy = screenY - originY;
    const float c = std::cos(rotation);
    const float s = std::sin(rotation);
    return {(mirrored ? -1.0f : 1.0f) * (c * dx + s * dy) / scale, (-s * dx + c * dy) / scale, pressure};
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

rhi::TextureDesc Renderer::pageDesc() const {
    return {TileAtlas::kPageSize, TileAtlas::kPageSize, pageFormat_, rhi::TextureFilter::Linear, /* renderTarget = */ true};
}

rhi::TextureDesc Renderer::scratchDesc() const {
    return {TileGrid::kTileSize, TileGrid::kTileSize, pageFormat_, rhi::TextureFilter::Nearest, /* renderTarget = */ true};
}

size_t Renderer::pageBytes() const {
    return static_cast<size_t>(TileAtlas::kPageSize) * TileAtlas::kPageSize * pixelBytes();
}

bool Renderer::readNative(rhi::Device& device, const rhi::Texture& page, rhi::Rect region, std::vector<uint8_t>& out) {
    out.resize(static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * pixelBytes());
    return deepColor() ? device.readRegionNative(page, region, out.data()) : device.readRegion(page, region, out.data());
}

void Renderer::writeNative(rhi::Device& device, rhi::Texture& page, rhi::Rect region, const std::vector<uint8_t>& pixels) {
    if (deepColor()) {
        device.writeRegionNative(page, region, pixels.data());
    } else {
        device.writeRegion(page, region, pixels.data());
    }
}

void Renderer::setColorProof(int32_t model) {
    if (model == colorProof_) return;
    colorProof_ = model;
    fullRedraw_ = true;
}

void Renderer::setViewAids(const ViewAids& aids) {
    if (aids == viewAids_) return;
    viewAids_ = aids;
    if (!aids.smoothZoom) zoomTexture_.reset();
    fullRedraw_ = true;
}

void Renderer::init(rhi::Device& device) {
    const SurfaceSize canvas = canvasSize();
    // 16-Bit-Leinwand (Spec 01 §2): beim ersten Anlegen prüfen, ob das Gerät Halbfloat-Zeichenziele kann; sonst 8 Bit.
    if (!formatChosen_) {
        formatChosen_ = true;
        if (pageFormat_ == rhi::TextureFormat::RGBA16F &&
            !device.createTexture({1, 1, rhi::TextureFormat::RGBA16F, rhi::TextureFilter::Linear, true}, nullptr)) {
            pageFormat_ = rhi::TextureFormat::RGBA8;
        }
    }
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
    scratch_[0] = device.createTexture(scratchDesc(), nullptr);
    scratch_[1] = device.createTexture(scratchDesc(), nullptr);
    maskScratch_ = device.createTexture(scratchDesc(), nullptr);
    clipScratch_ = device.createTexture(scratchDesc(), nullptr);
    groupScratch_.clear();
    selectionTexture_.reset();
    selectionOverlay_.reset();
    selectionDirty_ = !selection_.empty();
    thumbnailTexture_ = device.createTexture({kThumbnailSize, kThumbnailSize, rhi::TextureFormat::RGBA8,
                                              rhi::TextureFilter::Linear, /* renderTarget = */ true},
                                             nullptr);
    for (const auto& layer : layers_) thumbnailsDirty_.insert(layer.id);

    // Die Ebenen liegen in der Ablage und kommen erst auf die GPU, wenn sie gebraucht werden.
    device_ = &device;
    layerPages_.clear();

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
    if (device != nullptr) finishWork(*device);  // abgesetzte Striche, die noch warten, gehören ins Bild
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
    if (device == nullptr || !storeAll(*device)) {
        // Ohne lesbares Gerät ist verloren, was nur auf der GPU lag.
        forEachLayer([this](TileLayer& layer) {
            for (size_t tile = 0; tile < layer.tileCount(); ++tile) {
                if (!layer.resident(tile)) continue;
                contentLost_ = contentLost_ || layer.stored(tile) == 0;
                layer.take(tile);
            }
        });
    }
    layerAtlas_ = TileAtlas();
    device_ = nullptr;
    checkerTexture_.reset();
    mesh_.reset();
    albedo_.reset();
    view3D_.reset();
    lights3D_.reset();
    albedoStamp_ = SIZE_MAX;
    for (auto& [id, entry] : brushImages_) {
        entry.shape.reset();  // die Bilder bleiben auf der CPU
        entry.grain.reset();
    }
    strokeTexture_.reset();
    smudgeTexture_.reset();
    smudgePrev_.reset();
    scratch_[0].reset();
    scratch_[1].reset();
    maskScratch_.reset();
    clipScratch_.reset();
    for (auto& scratch : filterScratch_) scratch.reset();
    filterTextures_.clear();
    limitScratch_.reset();
    paperTexture_.reset();
    paperView_.reset();
    zoomTexture_.reset();
    groupScratch_.clear();
    selectionTexture_.reset();
    selectionOverlay_.reset();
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
    committing_.clear();
    predictionDabs_.clear();
    lasso_.end();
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
    CanvasLayout layout{{}, std::max(view.scale, 1e-4f), view.rotation, view.originX, view.originY, view.mirrored};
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
    if (stroke_.brush().lasso != LassoMode::Off) stroke_.setBrush(brush_);
    secondaryStroke_.end();
    strokePointer_ = -1;
    predictionDabs_.clear();
    dropOpenOps();
    ops_.push_back({OpType::CancelStroke});
}

namespace {

/// Angezeigt: laut Dokument und nicht durch Solo ausgeblendet, oder nur für die Anzeige gezeigt (Zwiebelhaut).
bool shownFor(const LayerDesc& desc) { return (desc.visible && !desc.soloHidden) || desc.viewShown; }

/// Angezeigte Deckkraft: Dokument mal Anzeige-Faktor.
float viewOpacityFor(const LayerDesc& desc) {
    return std::clamp(desc.opacity * std::clamp(desc.viewOpacity, 0.0f, 1.0f), 0.0f, 1.0f);
}

/// Solange es lebt, gilt die Sichtbarkeit laut Dokument (ohne Solo und Zwiebelhaut).
class DocumentVisibility {
public:
    explicit DocumentVisibility(std::vector<TileLayer>& layers) : layers_(layers) {
        for (TileLayer& layer : layers_) {
            shown_.push_back(layer.visible);
            layer.visible = layer.docVisible;
        }
    }
    ~DocumentVisibility() {
        for (size_t i = 0; i < layers_.size(); ++i) layers_[i].visible = shown_[i];
    }
    DocumentVisibility(const DocumentVisibility&) = delete;
    DocumentVisibility& operator=(const DocumentVisibility&) = delete;

private:
    std::vector<TileLayer>& layers_;
    std::vector<bool> shown_;
};

bool sameFilter(const std::shared_ptr<const AdjustParams>& a, const std::shared_ptr<const AdjustParams>& b) {
    return a == b || (a != nullptr && b != nullptr && *a == *b);
}

}  // namespace

void Renderer::syncLayers(const LayerStack& stack) {
    if (stack.layers.empty()) return;

    if (stack.background != background_ || stack.backgroundVisible != backgroundVisible_) {
        background_ = stack.background;
        backgroundVisible_ = stack.backgroundVisible;
        paperView_.reset();  // Schattierung hängt von der Helligkeit der Farbe ab
        markAll(belowDirty_);  // der Hintergrund ist der Ausgangspunkt jedes Tiles unten
        markAll(finalDirty_);
        fullRedraw_ = true;
    }

    const int64_t oldActiveId = layers_.empty() ? 0 : layers_[active_].id;
    const bool oldAboveNormal = layers_.empty() || aboveAllNormal();
    std::vector<int64_t> oldOrder;
    for (const auto& layer : layers_) oldOrder.push_back(layer.id);
    // Aufbau des Baums: ändert er sich, wird alles neu zusammengesetzt.
    const auto structure = [](const std::vector<TileLayer>& layers) {
        std::vector<int64_t> out;
        for (const auto& l : layers) {
            out.insert(out.end(), {l.id, static_cast<int64_t>(l.kind), l.parent, l.clipping ? 1 : 0, l.passThrough ? 1 : 0});
        }
        return out;
    };
    const std::vector<int64_t> oldStructure = structure(layers_);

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
            if (l.visible != shownFor(desc) || l.opacity != viewOpacityFor(desc) || l.blendMode != desc.blendMode ||
                l.tinted != desc.tinted || (desc.tinted && l.tint != desc.tint) || !sameFilter(l.filter, desc.filter)) {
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
        next.back().visible = shownFor(desc);
        next.back().docVisible = desc.visible;
        next.back().privateLayer = desc.privateLayer;
        next.back().opacity = viewOpacityFor(desc);
        next.back().docOpacity = std::clamp(desc.opacity, 0.0f, 1.0f);
        next.back().faded = desc.faded;
        next.back().tinted = desc.tinted;
        next.back().tint = desc.tint;
        next.back().blendMode = desc.blendMode;
        next.back().kind = desc.kind;
        next.back().parent = desc.parent;
        next.back().alphaLock = desc.alphaLock;
        next.back().clipping = desc.clipping;
        next.back().reference = desc.reference;
        next.back().passThrough = desc.passThrough;
        next.back().filter = desc.filter;
    }
    // Entfernte Ebenen behalten ihre Pixel, bis die Historie sie nicht mehr braucht (retainHistory).
    for (size_t i = 0; i < layers_.size(); ++i) {
        if (taken[i]) continue;
        removed_.insert_or_assign(layers_[i].id, std::move(layers_[i]));
    }

    layers_ = std::move(next);
    std::erase_if(filterTextures_, [this](const auto& entry) { return layerIndex(entry.first) >= layers_.size(); });
    active_ = layerIndex(stack.activeId);
    if (active_ >= layers_.size()) active_ = layers_.size() - 1;
    buildUnits();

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
    if (structure(layers_) != oldStructure) {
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
        markSubtree(index);
        fullRedraw_ = true;
    }
}

// --- Eingabe -------------------------------------------------------------------

void Renderer::mirrorDabs(std::vector<rhi::DabInstance>& dabs, size_t first) const {
    if (strokeCopies_.empty()) return;
    const size_t end = dabs.size();
    dabs.reserve(end + (end - first) * strokeCopies_.size());
    for (const SymmetryCopy& copy : strokeCopies_) {
        for (size_t i = first; i < end; ++i) dabs.push_back(mirrorDab(dabs[i], copy, symmetryX_, symmetryY_));
    }
}

void Renderer::appendDabs(size_t firstNewDab, OpType type) {
    // Symmetrie (Spec 08 §1): jede Gruppe neuer Dabs gleich mit ihren Kopien, im selben Op.
    mirrorDabs(dabs_, firstNewDab);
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

void Renderer::appendLasso(const std::vector<StrokePoint>& points) {
    if (points.empty()) return;
    Op op{OpType::Lasso};
    op.path.reserve(points.size());
    for (const StrokePoint& p : points) op.path.push_back({p.x, p.y});
    ops_.push_back(std::move(op));
}

void Renderer::applyInput(const InputSample* samples, size_t count, SurfaceSize surface) {
    if (view3DActive() && !mapping3D_) {
        mapInput3D(samples, count, surface);
        return;
    }
    if (count > 0) lastInputMillis_ = nowMillis();
    // In der 3D-Ansicht liegen die Samples schon in Leinwandpixeln (mapInput3D).
    const CanvasLayout layout = mapping3D_ ? CanvasLayout{{0.0f, 0.0f, static_cast<float>(canvasSize().width),
                                                           static_cast<float>(canvasSize().height)}}
                                           : layoutFor(surface);
    for (size_t i = 0; i < count; ++i) {
        const InputSample& s = samples[i];
        StrokePoint point = layout.toCanvas(s.x, s.y, s.pressure);
        // Azimut relativ zur gedrehten Leinwand; gespiegelt läuft der Winkel andersherum (0 = oben bleibt oben).
        point.azimuth = layout.mirrored ? layout.rotation - s.orientation : s.orientation - layout.rotation;
        point.tilt = s.tilt;
        point.roll = layout.mirrored ? -s.barrelRoll : s.barrelRoll;
        const bool owner = stroke_.active() && s.pointerId == strokePointer_;

        // Vorhersage (Spec 10 §3): verlängert den Strich nur zur Anzeige, bis das nächste echte Sample sie ersetzt.
        if ((s.flags & InputFlags::Predicted) != 0) {
            if (owner && s.phase == InputPhase::Move && !shape_) {
                if (assist_.active() && !assist_.decided()) continue;
                if (assist_.active()) assist_.apply(point.x, point.y);
                updatePreview(&point, s.timestampNanos);
            }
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
                if (stroke_.active() || !paintable(active_)) break;
                if (fillCommitting() && device_ != nullptr) advanceFill(*device_, true);  // der Strich gehört obendrauf
            {
                BrushParams brush = brush_;
                if (s.tool == ToolType::Eraser) brush.tool = BrushTool::Erase;  // Stift-Rückseite radiert (Spec 02 §3)
                // Gestensteuerung (Spec 02 §3.1): Auslöser machen diesen Strich zum Wischen bzw. Radieren.
                if ((s.flags & InputFlags::ToolSmudge) != 0) brush.tool = BrushTool::Smudge;
                if ((s.flags & InputFlags::ToolErase) != 0) brush.tool = BrushTool::Erase;
                GuideParams guide = guide_;
                if ((s.flags & InputFlags::Assisted) != 0) guide.assist = true;
                // Lasso-Füllung (Spec 13 §3.1): nicht beim Wischen und nicht auf 3D-Modellen, dort malt der Pinsel normal.
                // Zeichenhilfen, die auf Geraden zwingen, ließen keine Fläche zu und gelten nicht.
                if (brush.tool == BrushTool::Smudge || mapping3D_) brush.lasso = LassoMode::Off;
                if (brush.lasso != LassoMode::Off) {
                    brush = lassoBrush(brush, std::max(kLassoLinePx / std::max(layout.scale, 1e-3f), 1.5f));
                    if (guide.projects()) guide.assist = false;
                }
                // Alpha-Sperre: Radieren nähme Deckung weg und bleibt daher wirkungslos (Spec 04 §4).
                if (brush.tool == BrushTool::Erase && layers_[active_].alphaLock) break;
                strokePointer_ = s.pointerId;
                stroke_.setBrush(brush);
                ops_.push_back({OpType::BeginStroke, 0, 0, brush});
                strokeSeed_ = ++strokeCount_;
                filter_.setParams(brush_.smoothing);
                filtered_.clear();
                filter_.begin(point, s.timestampNanos, filtered_);
                stroke_.begin(filtered_.front(), dabs_, strokeSeed_, s.tool == ToolType::Finger);
                strokePath_.assign(filtered_.begin(), filtered_.end());
                // Zeichenhilfe des Strichs festhalten: eine Änderung währenddessen gilt erst für den nächsten.
                if (guide.projects()) {
                    assist_.begin(guide, point.x, point.y, kAssistDecidePx / std::max(layout.scale, 1e-3f));
                } else {
                    assist_.end();
                }
                strokeCopies_.clear();
                if (guide.mirrors() && brush.tool != BrushTool::Smudge) {
                    strokeCopies_ = symmetryCopies(guide);
                    symmetryX_ = guide.originX;
                    symmetryY_ = guide.originY;
                }
                if (brush.lasso != LassoMode::Off) {
                    ops_.back().copies = strokeCopies_;
                    ops_.back().origin = {symmetryX_, symmetryY_};
                    if (brush.lasso == LassoMode::Area) {
                        dabs_.resize(before);
                        appendLasso(filtered_);
                    }
                }
                strokeTouch_ = s.tool == ToolType::Finger;
                shape_.reset();
                lastShape_.reset();  // ein neuer Strich beendet das Bearbeiten der letzten Form
                for (ShapeSession& waiting : committing_) waiting.stale = true;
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
                if (shape_) {
                    shape_->finger = {point.x, point.y};
                    dragShape();
                    break;
                }
                if (!assist_.apply(point.x, point.y)) break;  // Richtung noch offen
                filtered_.clear();
                filter_.add(point, s.timestampNanos, filtered_);
                strokePath_.insert(strokePath_.end(), filtered_.begin(), filtered_.end());
                for (const StrokePoint& p : filtered_) stroke_.moveTo(p, dabs_);
                if (stroke_.brush().lasso == LassoMode::Area) {
                    dabs_.resize(before);  // die Linie zeigt nur, was der Fläche noch vorausläuft (updatePreview)
                    appendLasso(filtered_);
                }
                secondary([&] { for (const StrokePoint& p : filtered_) secondaryStroke_.moveTo(p, dabs_); });
                updatePreview(nullptr, s.timestampNanos);
                break;
            case InputPhase::Up: {
                if (!owner) break;
                if (shape_) {
                    // Eingerastete Form: der zuletzt gezeichnete Stand wird übernommen.
                    if (shapeDirty_) emitShapeStroke(*shape_, 0);
                    shapeDirty_ = false;
                    stroke_.end();
                    secondaryStroke_.end();
                    predictionDabs_.clear();
                    strokePointer_ = -1;
                    committing_.push_back(std::move(*shape_));
                    shape_.reset();
                    ops_.push_back({OpType::CommitStroke});
                    continue;
                }
                // Viele Geräte melden beim Abheben Druck 0; das würde das Strichende zu einer Spitze verjüngen.
                // Verjüngung ist ein eigener Pinselparameter (§3.3), daher hier der letzte Druck. Der Filter holt den
                // Strich bis zum Endpunkt auf, dann kommt das zurückgehaltene Ende mit Verjüngung.
                assist_.apply(point.x, point.y, /* final = */ true);
                assist_.end();
                filtered_.clear();
                StrokePoint end = point;
                end.pressure = stroke_.lastPoint().pressure;
                filter_.finish(end, filtered_);
                strokePath_.insert(strokePath_.end(), filtered_.begin(), filtered_.end());
                for (const StrokePoint& p : filtered_) stroke_.moveTo(p, dabs_);
                stroke_.finish(dabs_);
                const LassoMode lasso = stroke_.brush().lasso;
                if (lasso != LassoMode::Off) {
                    if (lasso == LassoMode::Area) {
                        dabs_.resize(before);
                        appendLasso(filtered_);
                    } else {
                        appendDabs(before);
                        before = dabs_.size();
                        appendLasso(strokePath_);  // jetzt die ganze Fläche auf einmal
                        ops_.back().brush.opacity = stroke_.brush().opacity;
                    }
                }
                secondary([&] {
                    for (const StrokePoint& p : filtered_) secondaryStroke_.moveTo(p, dabs_);
                    secondaryStroke_.finish(dabs_);
                });
                predictionDabs_.clear();
                appendDabs(before);
                strokePointer_ = -1;
                committing_.push_back(strokeSession());  // nachträglich in eine Form umwandelbar
                if (lasso != LassoMode::Off) {
                    committing_.back().stale = true;  // eine Fläche ist keine Form
                    stroke_.setBrush(brush_);
                }
                ops_.push_back({OpType::CommitStroke});
                continue;
            }
            case InputPhase::Shape:
                if (!owner || stroke_.brush().lasso != LassoMode::Off) break;
                if (!shape_) {
                    beginShape((s.flags & InputFlags::ShapePerfect) != 0);
                } else if ((s.flags & InputFlags::ShapePerfect) != 0 && !shape_->perfect) {
                    shape_->perfect = true;
                    if (shape_->base.type == ShapeType::Ellipse) shape_->ellipse = shape_->base;
                    shape_->base = perfectShape(shape_->base);
                    dragShape();
                }
                break;
            case InputPhase::Cancel:
                if (!owner) break;
                shape_.reset();
                assist_.end();
                shapeDirty_ = false;
                predictionDabs_.clear();
                stroke_.end();
                if (stroke_.brush().lasso != LassoMode::Off) stroke_.setBrush(brush_);
                secondaryStroke_.end();
                strokePointer_ = -1;
                dropOpenOps();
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
    // Eingerastete Form: höchstens einmal je Eingabe-Paket neu zeichnen.
    if (shapeDirty_ && shape_) emitShapeStroke(*shape_, 0);
    shapeDirty_ = false;
}

// --- QuickShape (Spec 08 §2) -----------------------------------------------------

Renderer::ShapeSession Renderer::strokeSession() const {
    ShapeSession session;
    session.profile = strokePath_;
    session.profileLength.reserve(strokePath_.size());
    float total = 0.0f;
    for (size_t i = 0; i < strokePath_.size(); ++i) {
        if (i > 0) total += std::hypot(strokePath_[i].x - strokePath_[i - 1].x, strokePath_[i].y - strokePath_[i - 1].y);
        session.profileLength.push_back(total);
    }
    session.brush = stroke_.brush();
    session.seed = strokeSeed_;
    session.touch = strokeTouch_;
    return session;
}

QuickShape Renderer::recognizeProfile(const std::vector<StrokePoint>& profile) {
    if (profile.size() < 3) return {};
    std::vector<ShapePoint> points;
    points.reserve(profile.size());
    for (const StrokePoint& p : profile) points.push_back({p.x, p.y});
    return recognizeShape(points);
}

void Renderer::beginShape(bool perfect) {
    QuickShape shape = recognizeProfile(strokePath_);
    if (!shape) return;
    ShapeSession session = strokeSession();
    session.base = shape;
    if (perfect && hasPerfectShape(shape.type)) {
        if (shape.type == ShapeType::Ellipse) session.ellipse = shape;
        session.base = perfectShape(shape);
    }
    session.perfect = perfect;
    session.current = session.base;
    session.hold = session.finger = {strokePath_.back().x, strokePath_.back().y};
    session.anchor = shapeAnchor(session.base);
    shape_ = std::move(session);
    predictionDabs_.clear();
    shapeDirty_ = true;
}

void Renderer::dragShape() {
    ShapeSession& s = *shape_;
    const float hx = s.hold.x - s.anchor.x, hy = s.hold.y - s.anchor.y;
    const float fx = s.finger.x - s.anchor.x, fy = s.finger.y - s.anchor.y;
    const float holdLength = std::hypot(hx, hy);
    if (holdLength < 1.0f) {
        s.current = s.base;
    } else {
        const float scale = std::max(std::hypot(fx, fy) / holdLength, 0.01f);
        float angle = std::atan2(fy, fx) - std::atan2(hy, hx);
        if (s.perfect && s.base.type != ShapeType::Line) angle = std::round(angle / (kPi / 12.0f)) * (kPi / 12.0f);
        s.current = transformShape(s.base, s.anchor, scale, angle);
        if (s.perfect && s.base.type == ShapeType::Line) s.current = perfectShape(s.current);  // Linie: absolut 15°
    }
    shapeDirty_ = true;
}

void Renderer::emitShapeStroke(const ShapeSession& shape, uint64_t replace) {
    const std::vector<ShapePoint> path = shapePath(shape.current, kShapeStep);
    if (path.size() < 2) return;
    // Stift-Werte entlang des Pfads aus dem Originalstrich (gleicher Anteil der Länge).
    std::vector<float> lengths(path.size(), 0.0f);
    for (size_t i = 1; i < path.size(); ++i) {
        lengths[i] = lengths[i - 1] + std::hypot(path[i].x - path[i - 1].x, path[i].y - path[i - 1].y);
    }
    const float pathTotal = std::max(lengths.back(), 1e-3f);
    const float profileTotal = shape.profileLength.empty() ? 0.0f : shape.profileLength.back();
    std::vector<StrokePoint> points;
    points.reserve(path.size());
    for (size_t i = 0; i < path.size(); ++i) {
        StrokePoint p = shape.profile.front();
        if (profileTotal > 0.0f) {
            const float target = lengths[i] / pathTotal * profileTotal;
            const auto it = std::lower_bound(shape.profileLength.begin(), shape.profileLength.end(), target);
            const size_t b = std::min(static_cast<size_t>(it - shape.profileLength.begin()), shape.profile.size() - 1);
            const size_t a = b == 0 ? 0 : b - 1;
            const float span = shape.profileLength[b] - shape.profileLength[a];
            const float t = span > 0.0f ? std::clamp((target - shape.profileLength[a]) / span, 0.0f, 1.0f) : 0.0f;
            p = interpolate(shape.profile[a], shape.profile[b], t);
        }
        p.x = path[i].x;
        p.y = path[i].y;
        points.push_back(p);
    }
    if (replace != 0) {
        ops_.push_back({OpType::ShapeRestore, 0, 0, {}, replace});
    } else {
        dropOpenOps();  // ein überholter Stand der Form, der noch wartet, muss nicht mehr gezeichnet werden
        ops_.push_back({OpType::CancelStroke});
    }
    ops_.push_back({OpType::BeginStroke, 0, 0, shape.brush});
    // Gleicher Seed wie der Originalstrich: Zufall (Streuung, Körnung) bleibt beim Neuzeichnen gleich.
    StrokeBuilder builder(shape.brush);
    size_t before = dabs_.size();
    builder.begin(points.front(), dabs_, shape.seed, shape.touch);
    for (size_t i = 1; i < points.size(); ++i) builder.moveTo(points[i], dabs_);
    builder.finish(dabs_);
    appendDabs(before);
    if (shape.brush.dual()) {
        StrokeBuilder second(secondaryFor(shape.brush));
        before = dabs_.size();
        second.begin(points.front(), dabs_, shape.seed * 0x9E3779B97F4A7C15ull + 1, shape.touch);
        for (size_t i = 1; i < points.size(); ++i) second.moveTo(points[i], dabs_);
        second.finish(dabs_);
        appendDabs(before, OpType::SecondaryDabs);
    }
    if (replace != 0) ops_.push_back({OpType::CommitStroke, 0, 0, {}, replace});
}

void Renderer::shapeLastStroke(rhi::Device* device) {
    // Gerade abgesetzt und noch nicht in der Ebene: erst übernehmen, dann gibt es den Eintrag.
    if (!committing_.empty() && !stroke_.active() && device != nullptr) executeOps(*device);
    // Neu gezeichnet wird auf die aktive Ebene; sie muss die des Strichs sein und ihn noch annehmen.
    const bool usable = lastShape_ && !stroke_.active() && layerIndex(lastShape_->layerId) == active_ && paintable(active_) &&
                        !(lastShape_->brush.tool == BrushTool::Erase && layers_[active_].alphaLock) &&
                        records_.find(lastShape_->record) != nullptr;
    if (usable && lastShape_->current) {
        publishShape(*lastShape_);  // ist schon eine Form: nur wieder anbieten
        return;
    }
    const QuickShape shape = usable ? recognizeProfile(lastShape_->profile) : QuickShape{};
    if (!shape) {
        if (shapeSink_) shapeSink_(ShapeEvent{});
        return;
    }
    lastShape_->base = lastShape_->current = shape;
    emitShapeStroke(*lastShape_, lastShape_->record);
}

void Renderer::editShape(const DocumentCommand& command) {
    if (!lastShape_ || !lastShape_->current || lastShape_->record != command.record || stroke_.active()) return;
    // Neu gezeichnet wird auf die aktive Ebene: hat sie gewechselt oder ist der Eintrag weg, ist die Form erledigt.
    if (layerIndex(lastShape_->layerId) != active_ || records_.find(command.record) == nullptr) {
        lastShape_.reset();
        return;
    }
    ShapeSession& s = *lastShape_;
    switch (command.shapeOp) {
        case 0:
            if (command.index >= 0) s.current = moveShapeHandle(s.current, static_cast<size_t>(command.index), {command.x, command.y});
            break;
        case 1:
            if (command.amount > 0.0f && std::isfinite(command.amount)) {
                s.current = transformShape(s.current, shapeCenter(s.current), command.amount, 0.0f);
            }
            break;
        case 2:
            if (s.current.type == ShapeType::Circle && s.ellipse.type == ShapeType::Ellipse) {
                // Zurück zur Ellipse: Achsen wie vorher, aber an der aktuellen Mitte.
                QuickShape back = s.ellipse;
                const float dx = s.current.points[0].x - back.points[0].x;
                const float dy = s.current.points[0].y - back.points[0].y;
                for (ShapePoint& p : back.points) p = {p.x + dx, p.y + dy};
                s.current = back;
            } else if (hasPerfectShape(s.current.type)) {
                if (s.current.type == ShapeType::Ellipse) s.ellipse = s.current;
                s.current = perfectShape(s.current);
            }
            break;
        default:
            return;
    }
    emitShapeStroke(s, command.record);
}

void Renderer::publishShape(const ShapeSession& shape) {
    if (!shapeSink_) return;
    ShapeEvent event;
    event.record = shape.record;
    event.layerId = shape.layerId;
    event.type = shape.current.type;
    event.handles = shapeHandles(shape.current);
    event.canPerfect = hasPerfectShape(shape.current.type) ||
                       (shape.current.type == ShapeType::Circle && shape.ellipse.type == ShapeType::Ellipse);
    if (shape.current.type == ShapeType::Polyline && shape.current.closed) event.canPerfect = false;
    shapeSink_(event);
}

void Renderer::storeStrokeRecord(std::vector<TileSnapshot> before, int64_t layerId) {
    if (replaceRecord_ != 0) {
        // Bearbeitete Form: der Rückgängig-Schritt bleibt derselbe, nur sein Inhalt wird ersetzt.
        if (std::vector<TileSnapshot>* old = records_.find(replaceRecord_)) {
            for (TileSnapshot& snapshot : *old) releaseGpuSnapshot(snapshot);
        }
        records_.put(replaceRecord_, std::move(before));
        if (lastShape_ && lastShape_->record == replaceRecord_) publishShape(*lastShape_);
        return;
    }
    std::optional<ShapeSession> session;
    if (!committing_.empty()) {
        session = std::move(committing_.front());
        committing_.pop_front();
    }
    if (before.empty()) return;
    const uint64_t record = nextStrokeRecord_++;
    records_.put(record, std::move(before));
    if (strokeSink_) strokeSink_(record, layerId);
    if (session && !session->stale) {
        session->record = record;
        session->layerId = layerId;
        lastShape_ = std::move(session);
        if (lastShape_->current) publishShape(*lastShape_);
    }
}

void Renderer::updatePreview(const StrokePoint* predicted, int64_t timestampNanos) {
    predictionDabs_.clear();
    if (shape_) return;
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
    mirrorDabs(predictionDabs_, 0);
}

// --- GPU-Arbeit: Strich ---------------------------------------------------------

TileSlot Renderer::claimSlot(rhi::Device& device, TileAtlas& atlas, Pages& pages) {
    if (!atlas.full()) return atlas.allocate();
    std::unique_ptr<rhi::Texture> page = device.createTexture(pageDesc(), nullptr);
    if (!page) {
        // Die GPU ist voll: alles auslagern, was dieser Schritt nicht gerade benutzt, dann noch einmal.
        spillSnapshots(device, SIZE_MAX);
        retireEmptyPages(undoAtlas_, undoPages_);
        evictTo(device, 0, /* includeActive = */ true);
        retireEmptyPages(layerAtlas_, layerPages_);
        if (!atlas.full()) return atlas.allocate();
        page = device.createTexture(pageDesc(), nullptr);
        if (!page) throw GpuFailure("Kein GPU-Speicher für eine Atlasseite");
    }
    const TileSlot slot = atlas.allocate();
    if (pages.size() <= static_cast<size_t>(slot.page)) pages.resize(static_cast<size_t>(slot.page) + 1);
    pages[static_cast<size_t>(slot.page)] = std::move(page);
    return slot;
}

void Renderer::retireEmptyPages(TileAtlas& atlas, Pages& pages) {
    for (int32_t p = 0; p < atlas.pageCount(); ++p) {
        if (atlas.usedOnPage(p) != 0 || atlas.retired(p)) continue;
        atlas.retire(p);
        if (static_cast<size_t>(p) < pages.size()) pages[static_cast<size_t>(p)].reset();
    }
}

// --- Auslagern (Spec 13 §1.1) ----------------------------------------------------

void Renderer::ensureResident(const TileLayer& layer, size_t tile) {
    if (!layer.has(tile)) return;
    layer.touch(tile, ++useClock_);
    if (layer.resident(tile) || device_ == nullptr) return;
    // Der Platz wird ganz überschrieben und braucht kein Leeren; so bleibt das aktuelle Ziel gesetzt. Erst der Platz,
    // dann die Pixel: claimSlot kann selbst auslagern und benutzt dafür denselben Zwischenspeicher.
    const TileSlot slot = claimSlot(*device_, layerAtlas_, layerPages_);
    const rhi::Rect region = slotRegion(slot, tile);
    const auto w = static_cast<int32_t>(region.width);
    const auto h = static_cast<int32_t>(region.height);
    if (!store_.get(layer.stored(tile), storedBytes_) ||
        !(deepColor() ? decodeTileHalf(storedBytes_, w, h, loadPixels_) : decodeTile(storedBytes_, w, h, loadPixels_))) {
        layerAtlas_.release(slot);
        throw GpuFailure("Ausgelagertes Tile nicht lesbar");
    }
    layer.load(tile, slot);
    writeNative(*device_, *pageOf(layerPages_, slot), region, loadPixels_);
}

void Renderer::prepareWrite(rhi::Device& device, TileLayer& layer, size_t tile) {
    if (!layer.has(tile)) {
        layer.set(tile, allocateSlot(device, layerAtlas_, layerPages_));
        layer.touch(tile, ++useClock_);
        return;
    }
    ensureResident(layer, tile);
    store_.drop(layer.stored(tile));
    layer.setStored(tile, 0);
}

void Renderer::dropTile(TileLayer& layer, size_t tile) {
    layerAtlas_.release(layer.take(tile));
    store_.drop(layer.stored(tile));
    layer.setStored(tile, 0);
}

void Renderer::storeTile(TileLayer& layer, size_t tile, const uint8_t* pixels) {
    const rhi::Rect rect = grid_.tileRect(tile);
    layer.setStored(tile, store_.put(encodeTile(pixels, static_cast<int32_t>(rect.width), static_cast<int32_t>(rect.height),
                                                deepColor() ? TileFormat::Rgba16F : TileFormat::Rgba8)));
}

void Renderer::evict(rhi::Device& device, TileLayer& layer, size_t tile) {
    const TileSlot slot = layer.slot(tile);
    if (layer.stored(tile) == 0) {
        if (!readNative(device, *pageOf(layerPages_, slot), slotRegion(slot, tile), loadPixels_)) {
            throw GpuFailure("Tile vor dem Auslagern nicht lesbar");
        }
        storeTile(layer, tile, loadPixels_.data());
    }
    layerAtlas_.release(layer.take(tile));
}

void Renderer::evictTo(rhi::Device& device, size_t targetTiles, bool includeActive) {
    if (layerAtlas_.usedSlots() <= targetTiles) return;
    struct Candidate {
        uint64_t used;
        TileLayer* layer;
        size_t tile;
    };
    std::vector<Candidate> candidates;
    const TileLayer* active = !includeActive && active_ < layers_.size() ? &layers_[active_] : nullptr;
    forEachLayer([&](TileLayer& layer) {
        if (&layer == active) return;
        for (size_t tile = 0; tile < layer.tileCount(); ++tile) {
            // Mitten in einem Schritt (includeActive) kann eben Benutztes noch Quelle des Zeichenaufrufs sein.
            if (!layer.resident(tile) || (includeActive && layer.lastUse(tile) + kPinnedUses > useClock_)) continue;
            candidates.push_back({layer.lastUse(tile), &layer, tile});
        }
    });
    std::sort(candidates.begin(), candidates.end(), [](const Candidate& a, const Candidate& b) { return a.used < b.used; });
    for (const Candidate& c : candidates) {
        if (layerAtlas_.usedSlots() <= targetTiles) break;
        evict(device, *c.layer, c.tile);
    }
}

void Renderer::trimLayers(rhi::Device& device) {
    if (budgetTiles_ == 0 || layerAtlas_.usedSlots() <= budgetTiles_) return;
    evictTo(device, budgetTiles_ - budgetTiles_ / 8, /* includeActive = */ false);  // Luft, damit nicht jeder Schritt auslagert
}

bool Renderer::storeAll(rhi::Device& device) {
    // Je Seite einmal lesen statt je Tile auf die GPU warten.
    std::vector<std::vector<std::pair<TileLayer*, size_t>>> onPage(layerPages_.size());
    forEachLayer([&](TileLayer& layer) {
        for (size_t tile = 0; tile < layer.tileCount(); ++tile) {
            if (layer.resident(tile) && layer.stored(tile) == 0) {
                onPage[static_cast<size_t>(layer.slot(tile).page)].emplace_back(&layer, tile);
            }
        }
    });
    const size_t stride = static_cast<size_t>(TileAtlas::kPageSize) * pixelBytes();
    const rhi::Rect whole{0.0f, 0.0f, static_cast<float>(TileAtlas::kPageSize), static_cast<float>(TileAtlas::kPageSize)};
    std::vector<uint8_t> page;
    bool ok = true;
    for (size_t p = 0; p < onPage.size(); ++p) {
        if (onPage[p].empty()) continue;
        page.resize(pageBytes());
        if (!(deepColor() ? device.readRegionNative(*layerPages_[p], whole, page.data())
                          : device.readTexture(*layerPages_[p], page.data())) ||
            device.lost()) {
            ok = false;
            continue;
        }
        for (const auto& [layer, tile] : onPage[p]) {
            const rhi::Rect region = slotRegion(layer->slot(tile), tile);
            const size_t row = static_cast<size_t>(region.width) * pixelBytes();
            const auto h = static_cast<size_t>(region.height);
            loadPixels_.resize(row * h);
            for (size_t y = 0; y < h; ++y) {
                const size_t from = (static_cast<size_t>(region.y) + y) * stride + static_cast<size_t>(region.x) * pixelBytes();
                std::copy_n(page.begin() + static_cast<std::ptrdiff_t>(from), row,
                            loadPixels_.begin() + static_cast<std::ptrdiff_t>(y * row));
            }
            storeTile(*layer, tile, loadPixels_.data());
        }
    }
    if (!ok) return false;
    forEachLayer([](TileLayer& layer) {
        for (size_t tile = 0; tile < layer.tileCount(); ++tile) layer.take(tile);
    });
    return true;
}

void Renderer::setMemoryBudget(size_t gpuBytes, size_t storeBytes, const std::string& directory) {
    const size_t tileBytes = static_cast<size_t>(TileGrid::kTileSize) * TileGrid::kTileSize * pixelBytes();
    budgetTiles_ = gpuBytes == 0 ? 0 : std::max<size_t>(1, gpuBytes / tileBytes);
    storeBudget_ = storeBytes;
    store_.configure(storeBytes, directory);
}

void Renderer::trimMemory(rhi::Device* device, Pressure pressure) {
    const bool critical = pressure == Pressure::Critical;
    if (device != nullptr && device_ != nullptr) {
        spillSnapshots(*device, SIZE_MAX);
        retireEmptyPages(undoAtlas_, undoPages_);
        evictTo(*device, critical ? 0 : layerAtlas_.usedSlots() / 2, /* includeActive = */ false);
        retireEmptyPages(layerAtlas_, layerPages_);
        device->setRenderTarget(nullptr);
    }
    if (critical) store_.spill(storeBudget_ / 4);
}

TileSlot Renderer::allocateSlot(rhi::Device& device, TileAtlas& atlas, Pages& pages) {
    const TileSlot slot = claimSlot(device, atlas, pages);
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
    std::vector<size_t> touched = grid_.tilesIn(strokeBounds_);
    const bool lasso = drawnBrush_.lasso != LassoMode::Off;
    touched.erase(std::remove_if(touched.begin(), touched.end(),
                                 [&](size_t t) { return !selectionTouches(t) || (lasso && !lasso_.touches(grid_.tileRect(t))); }),
                  touched.end());
    if (layer.alphaLock) {
        // Alpha-Sperre: nur vorhandene Pixel bekommen Farbe, ihre Deckung bleibt.
        touched.erase(std::remove_if(touched.begin(), touched.end(), [&](size_t t) { return !layer.has(t); }),
                      touched.end());
    }
    std::vector<TileSnapshot> before;
    before.reserve(touched.size());
    for (size_t tile : touched) before.push_back(snapshotTile(device, layer, tile));
    for (size_t tile : touched) {
        if (layer.alphaLock || hasSelection() || paperApplies(drawnBrush_)) {
            rhi::CompositeOptions options;
            options.overlayKeepsAlpha = layer.alphaLock;
            options.selection = strokeLimit(device, tile);
            device.setRenderTarget(scratch_[0].get());
            device.drawComposite(scratchRect(tile), layerInput(layer, layerPages_, tile), {}, strokeInput(tile),
                                 BlendMode::Normal, 1.0f, options);
            storeScratchInLayer(device, layer, tile, 0);
            continue;
        }
        prepareWrite(device, layer, tile);
        markUnsaved(layer.id, tile);
        rhi::Texture* target = pageOf(layerPages_, layer.slot(tile));
        if (target == nullptr) continue;
        device.setRenderTarget(target);
        device.drawTexturedQuad(*strokeTexture_, slotRegion(layer.slot(tile), tile), grid_.tileRect(tile),
                                drawnBrush_.opacity);
    }
    markTiles(finalDirty_, strokeBounds_);  // jetzt ohne Strich-Puffer, dafür mit der beschriebenen Ebene
    thumbnailsDirty_.insert(layer.id);
    storeStrokeRecord(std::move(before), layer.id);
}

void Renderer::commitErase(rhi::Device& device) {
    // Nur belegte Tiles verlieren Deckung; leere bleiben leer und brauchen keinen Rückgängig-Eintrag.
    TileLayer& layer = layers_[active_];
    std::vector<TileSnapshot> before;
    for (size_t tile : grid_.tilesIn(strokeBounds_)) {
        if (!layer.has(tile) || !selectionTouches(tile)) continue;
        if (drawnBrush_.lasso != LassoMode::Off && !lasso_.touches(grid_.tileRect(tile))) continue;
        before.push_back(snapshotTile(device, layer, tile));
        rhi::CompositeOptions options;
        options.selection = selectionInput(tile);
        device.setRenderTarget(scratch_[0].get());
        device.drawComposite(scratchRect(tile), layerInput(layer, layerPages_, tile), {},
                             {strokeTexture_.get(), grid_.tileRect(tile), drawnBrush_.opacity, /* erase = */ true},
                             BlendMode::Normal, 1.0f, options);
        storeScratchInLayer(device, layer, tile, 0);
    }
    markTiles(finalDirty_, strokeBounds_);
    thumbnailsDirty_.insert(layer.id);
    storeStrokeRecord(std::move(before), layer.id);
}

double Renderer::dabCost(const rhi::DabInstance& dab, const BrushParams& brush, bool shaped) const {
    // Nur was auf der Leinwand liegt, kostet Füllrate; dazu ein kleiner Sockel je Dab.
    const SurfaceSize canvas = canvasSize();
    const rhi::Rect b = dabBounds(dab, shaped);
    const float w = std::min(b.x + b.width, static_cast<float>(canvas.width)) - std::max(b.x, 0.0f);
    const float h = std::min(b.y + b.height, static_cast<float>(canvas.height)) - std::max(b.y, 0.0f);
    const double area = w > 0.0f && h > 0.0f ? static_cast<double>(w) * static_cast<double>(h) : 0.0;
    // Nassmischung und Wischen nehmen je Dab erst Farbe auf und wechseln dafür zweimal das Ziel; Dual Brush verrechnet
    // beide Teile; direktes Malen verteilt den Dab auf die Tiles.
    if (brush.wetPaint() || brush.tool == BrushTool::Smudge) return 3.0 * area + 3e4;
    if (brush.dual()) return 3.0 * area + 256.0;
    return (paintsDirectly(brush.renderMode) ? 1.3 : 1.0) * area + 256.0;
}

bool Renderer::shapedDabs(const Op& op, const BrushParams& brush) {
    return op.type == OpType::SecondaryDabs && brush.dual() ? secondaryFor(brush).shape != 0 : brush.shape != 0;
}

double Renderer::stepCost(const Op& op) const {
    const SurfaceSize canvas = canvasSize();
    switch (op.type) {
        case OpType::Lasso:
            return lasso_.cost(op.path);
        case OpType::BeginStroke:  // Strich-Puffer leeren: auf Kachel-GPUs fast umsonst
            return static_cast<double>(canvas.width) * static_cast<double>(canvas.height) / 16.0;
        case OpType::CommitStroke:
            if (direct_) return 0.0;
            return 2.0 * static_cast<double>(grid_.tilesIn(strokeBounds_).size()) * TileGrid::kTileSize * TileGrid::kTileSize;
        default:
            return 0.0;
    }
}

double Renderer::executeOps(rhi::Device& device, double limit) {
    double spent = 0.0;
    size_t done = 0;
    for (; done < ops_.size(); ++done) {
        Op& op = ops_[done];
        const bool dabs = op.type == OpType::Dabs || op.type == OpType::SecondaryDabs;
        if (!dabs) {
            const double cost = stepCost(op);
            if (spent > 0.0 && spent + cost > limit) break;
            executeStep(device, op);
            spent += cost;
            continue;
        }
        // So viele Dabs, wie hineinpassen; der Rest des Schritts bleibt vorn stehen. Aufteilen ändert das Ergebnis
        // nicht: Dabs wirken der Reihe nach, und was sie voneinander brauchen (smudgePrev_), überdauert den Frame.
        Op part = op;
        if (std::isfinite(limit)) {
            const bool shaped = shapedDabs(op, drawnBrush_);
            part.count = 0;
            while (part.count < op.count) {
                const double cost = dabCost(dabs_[op.first + part.count], drawnBrush_, shaped);
                if (spent > 0.0 && spent + cost > limit) break;
                spent += cost;
                ++part.count;
            }
        }
        if (part.count > 0) executeStep(device, part);
        if (part.count < op.count) {
            op.first += part.count;
            op.count -= part.count;
            break;
        }
    }
    flushLasso(device);
    ops_.erase(ops_.begin(), ops_.begin() + static_cast<std::ptrdiff_t>(done));
    // Gezeichnete Dabs vorn abschneiden, die Bereiche der übrigen Schritte rücken nach.
    size_t used = dabs_.size();
    for (const Op& op : ops_) {
        if (op.type == OpType::Dabs || op.type == OpType::SecondaryDabs) {
            used = op.first;
            break;
        }
    }
    dabs_.erase(dabs_.begin(), dabs_.begin() + static_cast<std::ptrdiff_t>(used));
    for (Op& op : ops_) {
        if (op.type == OpType::Dabs || op.type == OpType::SecondaryDabs) op.first -= used;
    }
    device.setRenderTarget(nullptr);
    return spent;
}

void Renderer::finishStrokes(rhi::Device& device) {
    if (ops_.empty() || strokeTexture_ == nullptr) return;
    uploadSelection(device);
    executeOps(device);
}

void Renderer::finishWork(rhi::Device& device) {
    finishStrokes(device);
    if (fill_) advanceFill(device, true);
}

void Renderer::dropOpenOps() {
    while (!ops_.empty() && ops_.back().type != OpType::CommitStroke) ops_.pop_back();
}

void Renderer::executeStep(rhi::Device& device, const Op& op) {
    const BrushParams& brush = drawnBrush_;
    switch (op.type) {
        case OpType::BeginStroke:
            drawnBrush_ = op.brush;
            strokeBounds_ = {};
            lassoLine_ = op.brush.lasso == LassoMode::Outline;
            if (op.brush.lasso != LassoMode::Off) {
                lasso_.begin(canvasSize(), op.copies, op.origin.x, op.origin.y);
                // Die Linie soll auch bei schwacher Deckkraft zu sehen sein; die eigene gilt erst für die Fläche.
                if (op.brush.lasso == LassoMode::Outline) drawnBrush_.opacity = 1.0f;
            }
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
                if (brush.lasso != LassoMode::Off) markTiles(finalDirty_, bounds);  // siehe compose
            }
            break;
        }
        case OpType::Lasso:
            if (brush.lasso == LassoMode::Outline) {
                // Abgesetzt: die Linie verschwindet, an ihre Stelle tritt die Fläche.
                device.setRenderTarget(strokeTexture_.get());
                device.clear(kTransparent);
                markTiles(finalDirty_, strokeBounds_);
                dirtyCanvas_ = rhi::unite(dirtyCanvas_, strokeBounds_);
                strokeBounds_ = {};
                drawnBrush_.opacity = op.brush.opacity;
                lassoLine_ = false;
            }
            lasso_.add(op.path);
            break;
        case OpType::CommitStroke:
            flushLasso(device);
            replaceRecord_ = op.record;
            if (direct_) {
                commitDirect();
                replaceRecord_ = 0;
                break;
            }
            commitStroke(device);
            lasso_.end();
            replaceRecord_ = 0;
            strokeVisible_ = false;
            dirtyCanvas_ = rhi::unite(dirtyCanvas_, strokeBounds_);
            break;
        case OpType::ShapeRestore: {
            // Form bearbeiten: die Tiles des Strichs auf den Stand davor, dann zeichnet BeginStroke neu.
            std::vector<TileSnapshot>* tiles = records_.find(op.record);
            if (tiles == nullptr) break;
            for (const TileSnapshot& stored : *tiles) {
                size_t index = 0;
                TileLayer* layer = findLayer(stored.layerId, index);
                if (layer == nullptr) continue;
                restoreTile(device, *layer, stored.tile, stored);
                markLayerChanged(index, stored.tile);
                if (index < layers_.size()) thumbnailsDirty_.insert(stored.layerId);
            }
            break;
        }
        case OpType::CancelStroke:
            if (direct_) {
                cancelDirect(device);
                break;
            }
            strokeVisible_ = false;
            lasso_.end();
            markTiles(finalDirty_, strokeBounds_);  // der verworfene Strich muss aus dem Bild verschwinden
            dirtyCanvas_ = rhi::unite(dirtyCanvas_, strokeBounds_);
            break;
    }
}

void Renderer::flushLasso(rhi::Device& device) {
    const std::vector<rhi::Rect> dirty = lasso_.takeDirty();
    if (dirty.empty()) return;
    // Beim Radieren zählt nur die Deckung (wie in dabStyle).
    const rhi::Color color = drawnBrush_.tool == BrushTool::Erase ? rhi::Color{1.0f, 1.0f, 1.0f, 1.0f} : drawnBrush_.color;
    // Farbe je Deckungsstufe einmal ausrechnen, premultiplied.
    std::array<std::array<uint8_t, 4>, 256> shades;
    for (size_t a = 0; a < shades.size(); ++a) {
        const auto shade = [a](float v) {
            return static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, 1.0f) * static_cast<float>(a)));
        };
        shades[a] = {shade(color.r), shade(color.g), shade(color.b), static_cast<uint8_t>(a)};
    }
    for (const rhi::Rect& rect : dirty) {
        lasso_.coverage(static_cast<int32_t>(rect.x), static_cast<int32_t>(rect.y), static_cast<int32_t>(rect.width),
                        static_cast<int32_t>(rect.height), lassoCoverage_);
        lassoPixels_.resize(lassoCoverage_.size() * 4);
        for (size_t i = 0; i < lassoCoverage_.size(); ++i) {
            std::copy_n(shades[lassoCoverage_[i]].data(), 4, &lassoPixels_[i * 4]);
        }
        device.writeRegion(*strokeTexture_, rect, lassoPixels_.data());
        markTiles(finalDirty_, rect);
        dirtyCanvas_ = rhi::unite(dirtyCanvas_, rect);
        strokeBounds_ = rhi::unite(strokeBounds_, rect);
    }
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
        if ((erase || layer->alphaLock) && !layer->has(tile)) continue;  // nichts zu radieren bzw. zu färben
        if (!selectionTouches(tile)) continue;
        if (directSnapshots_.find(tile) == directSnapshots_.end()) {
            directSnapshots_.emplace(tile, snapshotTile(device, *layer, tile));
        }
        prepareWrite(device, *layer, tile);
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
        // Ohne Strich-Puffer nimmt jeder Dab das Papier für sich an.
        if (paperApplies(drawnBrush_)) tileStyle.paper = paperTexture(device);
        device.setRenderTarget(page);
        device.setScissor(&region);
        device.drawDabs(tileDabs_.data(), tileDabs_.size(), tileStyle);
        device.setScissor(nullptr);
        if (layer->alphaLock || hasSelection()) restoreAlpha(device, *layer, tile);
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
        ensureResident(layer, tile);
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
            if ((layer->alphaLock && !layer->has(tile)) || !selectionTouches(tile)) continue;
            if (directSnapshots_.find(tile) == directSnapshots_.end()) {
                directSnapshots_.emplace(tile, snapshotTile(device, *layer, tile));
            }
            prepareWrite(device, *layer, tile);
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
            if (layer->alphaLock || hasSelection()) restoreAlpha(device, *layer, tile);
            markLayerChanged(index, tile);
        }
    }
    thumbnailsDirty_.insert(directLayer_);
}

void Renderer::commitDirect() {
    std::vector<TileSnapshot> before;
    before.reserve(directSnapshots_.size());
    for (auto& [tile, snapshot] : directSnapshots_) before.push_back(std::move(snapshot));
    directSnapshots_.clear();
    storeStrokeRecord(std::move(before), directLayer_);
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

bool Renderer::shown(const TileLayer& layer, const ComposeCtx& ctx) const {
    return layer.opacity > 0.0f && (layer.visible || ctx.includeHidden);
}

Renderer::TrueLayers::TrueLayers(std::vector<TileLayer>& layers, bool fadedOnly) : layers_(layers) {
    for (size_t i = 0; i < layers_.size(); ++i) {
        TileLayer& layer = layers_[i];
        if (fadedOnly ? !layer.faded : (layer.opacity == layer.docOpacity && !layer.tinted)) continue;
        shown_.push_back({i, layer.opacity, layer.tinted});
        layer.opacity = layer.docOpacity;
        layer.tinted = false;
    }
}

Renderer::TrueLayers::~TrueLayers() {
    for (const Shown& s : shown_) {
        layers_[s.index].opacity = s.opacity;
        layers_[s.index].tinted = s.tinted;
    }
}

rhi::Texture* Renderer::scratchAt(int level, int index) const {
    if (level < 0) return filterScratch_[static_cast<size_t>(index)].get();
    if (level == 0) return scratch_[index].get();
    const auto l = static_cast<size_t>(level - 1);
    return l < groupScratch_.size() ? groupScratch_[l][static_cast<size_t>(index)].get() : nullptr;
}

void Renderer::ensureLevel(rhi::Device& device, int level) {
    while (static_cast<int>(groupScratch_.size()) < level) {
        groupScratch_.push_back({device.createTexture(scratchDesc(), nullptr), device.createTexture(scratchDesc(), nullptr)});
    }
}

// --- Aufbau des Ebenenbaums (Spec 04 §2, §4) ---

std::vector<Renderer::ComposeNode> Renderer::buildNodes(int64_t parent, const std::set<int64_t>* only) const {
    std::vector<ComposeNode> nodes;
    for (size_t i = 0; i < layers_.size(); ++i) {
        const TileLayer& layer = layers_[i];
        if (layer.parent != parent || layer.kind == LayerKind::Mask) continue;
        if (only != nullptr && only->count(layer.id) == 0) continue;
        // Clipping-Ebenen hängen an der nächsten nicht beschnittenen Rasterebene darunter. Ohne solche Basis
        // (ganz unten, über einer Gruppe oder Filterebene) sind sie inaktiv und werden normal gezeichnet.
        if ((layer.kind == LayerKind::Raster || layer.kind == LayerKind::Filter) && layer.clipping && !nodes.empty() &&
            layers_[nodes.back().layer].kind == LayerKind::Raster) {
            nodes.back().clips.push_back(i);
            continue;
        }
        ComposeNode node;
        node.layer = i;
        if (layer.kind == LayerKind::Group) node.children = buildNodes(layer.id, nullptr);
        nodes.push_back(std::move(node));
    }
    return nodes;
}

void Renderer::buildUnits() {
    units_ = buildNodes(0, nullptr);
    unitOf_.assign(layers_.size(), units_.size());
    maskOf_.assign(layers_.size(), kNone);
    for (size_t i = 0; i < layers_.size(); ++i) {
        if (layers_[i].kind != LayerKind::Mask) continue;
        const size_t owner = layerIndex(layers_[i].parent);
        if (owner < layers_.size() && maskOf_[owner] == kNone) maskOf_[owner] = i;
    }
    const std::function<void(const ComposeNode&, size_t)> assign = [&](const ComposeNode& node, size_t unit) {
        unitOf_[node.layer] = unit;
        if (maskOf_[node.layer] != kNone) unitOf_[maskOf_[node.layer]] = unit;
        for (size_t clip : node.clips) {
            unitOf_[clip] = unit;
            if (maskOf_[clip] != kNone) unitOf_[maskOf_[clip]] = unit;
        }
        for (const ComposeNode& child : node.children) assign(child, unit);
    };
    for (size_t u = 0; u < units_.size(); ++u) assign(units_[u], u);
    activeUnit_ = active_ < unitOf_.size() ? unitOf_[active_] : units_.size();
}

bool Renderer::paintable(size_t index) const {
    if (index >= layers_.size()) return false;
    const TileLayer& layer = layers_[index];
    if (layer.kind == LayerKind::Group || layer.kind == LayerKind::Filter || !layer.visible || layer.locked) return false;
    // Über alle Eltern: eine ausgeblendete oder gesperrte Gruppe (bzw. Eigentümerin der Maske) sperrt mit.
    int64_t parent = layer.parent;
    for (size_t guard = 0; parent != 0 && guard < layers_.size(); ++guard) {
        const size_t p = layerIndex(parent);
        if (p >= layers_.size()) break;
        if (!layers_[p].visible || layers_[p].locked) return false;
        parent = layers_[p].parent;
    }
    return true;
}

void Renderer::markRegion(size_t index, size_t tile) {
    finalDirty_[tile] = true;
    const size_t unit = index < unitOf_.size() ? unitOf_[index] : units_.size();
    if (unit == activeUnit_ || unit >= units_.size()) return;
    if (unit < activeUnit_) belowDirty_[tile] = true;
    if (unit > activeUnit_) aboveDirty_[tile] = true;
}

void Renderer::markSubtree(size_t index) {
    std::vector<int64_t> ids{layers_[index].id};
    for (size_t k = 0; k < ids.size(); ++k) {
        for (const TileLayer& layer : layers_) {
            if (layer.parent == ids[k]) ids.push_back(layer.id);
        }
    }
    for (int64_t id : ids) {
        const size_t i = layerIndex(id);
        if (i >= layers_.size()) continue;
        if (layers_[i].kind == LayerKind::Filter) {  // wirkt überall, wo etwas darunter liegt
            for (size_t tile = 0; tile < grid_.tileCount(); ++tile) markRegion(index, tile);
            return;
        }
        for (size_t tile : layers_[i].allocatedTiles()) markRegion(index, tile);
    }
}

// --- Zusammensetzen ---

bool Renderer::strokeHits(size_t tile) const { return strokeVisible_ && intersects(grid_.tileRect(tile), strokeBounds_); }

bool Renderer::nodeHasContent(const ComposeNode& node, size_t tile, const ComposeCtx& ctx) const {
    const TileLayer& layer = layers_[node.layer];
    if (!shown(layer, ctx) || layer.kind == LayerKind::Filter) return false;  // ein Filter verändert nur Vorhandenes
    if (layer.kind == LayerKind::Group) {
        return std::any_of(node.children.begin(), node.children.end(),
                           [&](const ComposeNode& child) { return nodeHasContent(child, tile, ctx); });
    }
    const bool stroke = ctx.stroke && strokeHits(tile);
    const auto has = [&](size_t index) {
        return layers_[index].has(tile) || (stroke && (active_ == index));
    };
    if (has(node.layer)) return true;
    // Beschnittene Ebenen zeigen nur über Inhalt der Basis; die Maske selbst erzeugt keinen.
    return false;
}

rhi::CompositeInput Renderer::strokeInput(size_t tile) const {
    return {strokeTexture_.get(), grid_.tileRect(tile), drawnBrush_.opacity, drawnBrush_.tool == BrushTool::Erase};
}

rhi::CompositeInput Renderer::maskInput(rhi::Device& device, size_t tile, size_t owner, const ComposeCtx& ctx) {
    const size_t m = owner < maskOf_.size() ? maskOf_[owner] : kNone;
    if (m == kNone) return {};
    const TileLayer& mask = layers_[m];
    if (!mask.visible) return {};  // ausgeblendete Maske wirkt nicht
    if (ctx.stroke && active_ == m && strokeHits(tile)) {
        // Malen auf der Maske: Maske und Strich erst zusammenlegen.
        const rhi::Rect area = scratchRect(tile);
        rhi::CompositeOptions options;
        options.selection = strokeLimit(device, tile);
        device.setRenderTarget(maskScratch_.get());
        device.drawComposite(area, layerInput(mask, layerPages_, tile), {}, strokeInput(tile), BlendMode::Normal, 1.0f,
                             options);
        return {maskScratch_.get(), area};
    }
    return layerInput(mask, layerPages_, tile);
}

void Renderer::applyTint(const TileLayer& layer, rhi::CompositeOptions& options) {
    if (!layer.tinted) return;
    options.tinted = true;
    std::copy(layer.tint.begin(), layer.tint.end(), options.tint);
}

// --- Filterebenen (Spec 13 §5.2) ---

bool Renderer::filters(const TileLayer& layer, const ComposeCtx& ctx) const {
    // Beim Zusammenführen zählt die Sichtbarkeit laut Dokument: ein ausgeblendeter Filter darf nicht plötzlich wirken.
    const bool on = ctx.includeHidden ? layer.docVisible && layer.opacity > 0.0f : shown(layer, ctx);
    return layer.kind == LayerKind::Filter && on && !layer.tinted && layer.filter != nullptr &&
           filterSupported(*layer.filter);
}

bool Renderer::isolated(const ComposeNode& node, const ComposeCtx& ctx) const {
    const TileLayer& layer = layers_[node.layer];
    if (!layer.passThrough || layer.opacity < 1.0f || layer.tinted) return true;
    return std::any_of(node.children.begin(), node.children.end(),
                       [&](const ComposeNode& child) { return filters(layers_[child.layer], ctx); });
}

const rhi::Texture* Renderer::filterTexture(rhi::Device& device, const TileLayer& layer) {
    FilterTexture& entry = filterTextures_[layer.id];
    if (entry.texture != nullptr && sameFilter(entry.params, layer.filter)) return entry.texture.get();
    // Immer eine neue Textur: die vorige kann noch in einem übergebenen Frame stecken.
    entry.texture = device.createTexture(
        {kFilterTexels, 2, rhi::TextureFormat::RGBA16F, rhi::TextureFilter::Nearest, /* renderTarget = */ false}, nullptr);
    entry.params = layer.filter;
    if (entry.texture != nullptr) {
        device.writeRegionNative(*entry.texture, {0.0f, 0.0f, static_cast<float>(kFilterTexels), 2.0f},
                                 filterTexels(*layer.filter).data());
    }
    return entry.texture.get();
}

void Renderer::drawFilter(rhi::Device& device, size_t tile, size_t index, Target& target, const ComposeCtx& ctx) {
    const TileLayer& layer = layers_[index];
    if (!filters(layer, ctx)) return;
    rhi::CompositeOptions options;
    options.filter = filterTexture(device, layer);
    if (options.filter == nullptr) return;
    options.filterKind = static_cast<int32_t>(layer.filter->kind);
    options.mask = maskInput(device, tile, index, ctx);
    draw(device, tile, target, {}, {}, layer.blendMode, layer.opacity, options);
}

rhi::CompositeInput Renderer::filteredBase(rhi::Device& device, size_t tile, const ComposeNode& node, const ComposeCtx& ctx) {
    const TileLayer& layer = layers_[node.layer];
    const bool stroke = ctx.stroke && active_ == node.layer && strokeHits(tile);
    if ((!layer.has(tile) && !stroke) ||
        std::none_of(node.clips.begin(), node.clips.end(), [&](size_t clip) { return filters(layers_[clip], ctx); })) {
        return {};
    }
    for (auto& scratch : filterScratch_) {
        if (scratch == nullptr) scratch = device.createTexture(scratchDesc(), nullptr);
        if (scratch == nullptr) return {};
    }
    // Ohne Maske und Deckkraft: die wirken erst, wenn das Ergebnis als Ebene gezeichnet wird.
    rhi::CompositeOptions options;
    options.overlayKeepsAlpha = stroke && layer.alphaLock;
    if (stroke) options.selection = strokeLimit(device, tile);
    device.setRenderTarget(filterScratch_[0].get());
    device.drawComposite(scratchRect(tile), layerInput(layer, layerPages_, tile), {},
                         stroke ? strokeInput(tile) : rhi::CompositeInput{}, BlendMode::Normal, 1.0f, options);
    Target target{-1, 0, false, {}};
    for (size_t clip : node.clips) drawFilter(device, tile, clip, target, ctx);
    return {filterScratch_[static_cast<size_t>(target.current)].get(), scratchRect(tile)};
}

int Renderer::composeFiltered(rhi::Device& device, size_t tile, size_t index, const std::vector<ComposeNode>& siblings) {
    const ComposeCtx ctx;
    const bool withBackground = layers_[index].parent == 0 && backgroundVisible_;
    Target target;
    const auto clear = [&](rhi::Color color) {
        device.setRenderTarget(scratch_[0].get());
        device.clear(color);
    };
    bool content = false;
    for (const ComposeNode& node : siblings) {
        const bool attached = std::find(node.clips.begin(), node.clips.end(), index) != node.clips.end();
        if (attached || (node.layer == index && layers_[index].kind == LayerKind::Raster)) {
            // Nur die Pixel der Basis, durch ihre Filter.
            if (!layers_[node.layer].has(tile)) return -1;
            clear(kTransparent);
            rhi::CompositeInput pixels = filteredBase(device, tile, node, ctx);
            if (pixels.texture == nullptr) pixels = layerInput(layers_[node.layer], layerPages_, tile);
            Target base;
            draw(device, tile, base, pixels, {}, BlendMode::Normal, 1.0f, {});
            return base.current;
        }
    }
    clear(withBackground ? premultiplied(background_) : kTransparent);
    for (const ComposeNode& node : siblings) {
        content = content || nodeHasContent(node, tile, ctx);
        composeNode(device, tile, node, target, ctx);
        if (node.layer == index) break;
    }
    return withBackground || content ? target.current : -1;
}

void Renderer::drawLayer(rhi::Device& device, size_t tile, size_t index, rhi::CompositeInput clip, rhi::CompositeInput filtered,
                         Target& target, const ComposeCtx& ctx) {
    const TileLayer& layer = layers_[index];
    if (!shown(layer, ctx)) return;
    const bool stroke = ctx.stroke && active_ == index && strokeHits(tile);
    if (!layer.has(tile) && !stroke) return;
    rhi::CompositeOptions options;
    options.mask = maskInput(device, tile, index, ctx);
    options.clip = clip;
    applyTint(layer, options);
    if (filtered.texture != nullptr) {  // der laufende Strich ist schon enthalten
        draw(device, tile, target, filtered, {}, layer.blendMode, layer.opacity, options);
        return;
    }
    options.overlayKeepsAlpha = stroke && layer.alphaLock;
    if (stroke) options.selection = strokeLimit(device, tile);
    draw(device, tile, target, layerInput(layer, layerPages_, tile), stroke ? strokeInput(tile) : rhi::CompositeInput{},
         layer.blendMode, layer.opacity, options);
}

void Renderer::draw(rhi::Device& device, size_t tile, Target& target, rhi::CompositeInput source,
                    rhi::CompositeInput overlay, BlendMode mode, float opacity, const rhi::CompositeOptions& options) {
    const rhi::Rect area = scratchRect(tile);
    const rhi::CompositeInput backdrop =
        target.external ? target.backdrop : rhi::CompositeInput{scratchAt(target.level, target.current), area};
    const int next = target.external ? target.current : 1 - target.current;
    device.setRenderTarget(scratchAt(target.level, next));
    device.drawComposite(area, source, backdrop, overlay, mode, opacity, options);
    target.current = next;
    target.external = false;
}

void Renderer::composeNode(rhi::Device& device, size_t tile, const ComposeNode& node, Target& target,
                           const ComposeCtx& ctx) {
    const TileLayer& layer = layers_[node.layer];
    if (layer.kind == LayerKind::Group) {
        if (!nodeHasContent(node, tile, ctx)) return;
        if (!isolated(node, ctx)) {
            // Durchreichen: die Kinder liegen direkt auf dem Bild darunter.
            for (const ComposeNode& child : node.children) composeNode(device, tile, child, target, ctx);
            return;
        }
        // Isoliert: Kinder auf transparentem Grund zusammensetzen, dann als Ganzes mischen.
        ensureLevel(device, target.level + 1);
        Target inner{target.level + 1, 0, false, {}};
        device.setRenderTarget(scratchAt(inner.level, 0));
        device.clear(kTransparent);
        for (const ComposeNode& child : node.children) composeNode(device, tile, child, inner, ctx);
        rhi::CompositeOptions groupOptions;
        applyTint(layer, groupOptions);
        draw(device, tile, target, {scratchAt(inner.level, inner.current), scratchRect(tile)}, {},
             layer.passThrough ? BlendMode::Normal : layer.blendMode, layer.opacity, groupOptions);
        return;
    }
    if (layer.kind == LayerKind::Filter) {
        drawFilter(device, tile, node.layer, target, ctx);
        return;
    }
    if (!shown(layer, ctx)) return;
    drawLayer(device, tile, node.layer, {}, filteredBase(device, tile, node, ctx), target, ctx);
    if (node.clips.empty() || !shown(layer, ctx)) return;  // ausgeblendete Basis verbirgt auch die beschnittenen
    const bool stroke = ctx.stroke && active_ == node.layer && strokeHits(tile);
    if (!layer.has(tile) && !stroke) return;  // ohne Basis bleibt nichts sichtbar
    bool any = false;
    for (size_t clip : node.clips) {
        any = any || (layers_[clip].kind != LayerKind::Filter && shown(layers_[clip], ctx) && (layers_[clip].has(tile) || (ctx.stroke && active_ == clip && strokeHits(tile))));
    }
    if (!any) return;
    // Deckung der Basis (mit Maske und laufendem Strich) als Clipping-Eingang.
    rhi::CompositeOptions baseOptions;
    baseOptions.mask = maskInput(device, tile, node.layer, ctx);
    baseOptions.overlayKeepsAlpha = stroke && layer.alphaLock;
    if (stroke) baseOptions.selection = strokeLimit(device, tile);
    const rhi::Rect area = scratchRect(tile);
    device.setRenderTarget(clipScratch_.get());
    device.drawComposite(area, layerInput(layer, layerPages_, tile), {}, stroke ? strokeInput(tile) : rhi::CompositeInput{},
                         BlendMode::Normal, 1.0f, baseOptions);
    for (size_t clip : node.clips) {
        if (layers_[clip].kind != LayerKind::Filter) drawLayer(device, tile, clip, {clipScratch_.get(), area}, {}, target, ctx);
    }
}

void Renderer::composeUnits(rhi::Device& device, size_t tile, size_t first, size_t end, Target& target,
                            const ComposeCtx& ctx) {
    for (size_t u = first; u < end && u < units_.size(); ++u) composeNode(device, tile, units_[u], target, ctx);
}

bool Renderer::normalNode(const ComposeNode& node) const {
    const TileLayer& layer = layers_[node.layer];
    if (!layer.visible || layer.opacity <= 0.0f) return true;
    if (layer.kind == LayerKind::Group) {
        if (isolated(node, ComposeCtx{})) {
            return layer.passThrough || layer.blendMode == BlendMode::Normal;
        }
        return std::all_of(node.children.begin(), node.children.end(), [&](const ComposeNode& c) { return normalNode(c); });
    }
    if (layer.kind == LayerKind::Filter) return !filters(layer, ComposeCtx{});  // braucht das Bild darunter
    if (layer.blendMode != BlendMode::Normal) return false;
    return std::all_of(node.clips.begin(), node.clips.end(), [&](size_t clip) {
        return layers_[clip].kind == LayerKind::Filter || !layers_[clip].visible || layers_[clip].opacity <= 0.0f || layers_[clip].blendMode == BlendMode::Normal;
    });
}

bool Renderer::aboveAllNormal() const {
    for (size_t u = activeUnit_ + 1; u < units_.size(); ++u) {
        if (!normalNode(units_[u])) return false;
    }
    return true;
}

rhi::CompositeInput Renderer::layerInput(const TileLayer& layer, Pages& pages, size_t tile) {
    if (&pages == &layerPages_) ensureResident(layer, tile);
    rhi::Texture* page = layer.has(tile) ? pageOf(pages, layer.slot(tile)) : nullptr;
    return page != nullptr ? rhi::CompositeInput{page, slotRegion(layer.slot(tile), tile)} : rhi::CompositeInput{};
}

void Renderer::storeScratchInLayer(rhi::Device& device, TileLayer& layer, size_t tile, int current) {
    markUnsaved(layer.id, tile);
    prepareWrite(device, layer, tile);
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

bool Renderer::unitsHaveContent(size_t tile, size_t first, size_t end, const ComposeCtx& ctx) const {
    for (size_t u = first; u < end && u < units_.size(); ++u) {
        if (nodeHasContent(units_[u], tile, ctx)) return true;
    }
    return false;
}

void Renderer::rebuildBelow(rhi::Device& device, size_t tile) {
    const ComposeCtx ctx;
    const bool hasContent = backgroundVisible_ || unitsHaveContent(tile, 0, activeUnit_, ctx);
    if (!hasContent && !below_.has(tile)) return;  // war und bleibt leer

    Target target;
    const rhi::Texture* view = paperView(device);
    device.setRenderTarget(scratch_[0].get());
    device.clear(backgroundVisible_ ? premultiplied(background_) : kTransparent);
    if (view != nullptr) {
        device.drawTexturedQuad(*view, scratchRect(tile), paperRect(*view, tile), std::clamp(paper_.visibility, 0.0f, 1.0f));
    }
    composeUnits(device, tile, 0, activeUnit_, target, ctx);
    storeScratch(device, below_, tile, target.current, hasContent);
    ++cacheTilesRebuilt_;
}

void Renderer::rebuildAbove(rhi::Device& device, size_t tile) {
    const ComposeCtx ctx;
    const bool hasContent = aboveAllNormal() && unitsHaveContent(tile, activeUnit_ + 1, units_.size(), ctx);
    if (!hasContent && !above_.has(tile)) return;

    Target target;
    device.setRenderTarget(scratch_[0].get());
    device.clear(kTransparent);
    if (hasContent) composeUnits(device, tile, activeUnit_ + 1, units_.size(), target, ctx);
    storeScratch(device, above_, tile, target.current, hasContent);
    ++cacheTilesRebuilt_;
}

void Renderer::composeFinal(rhi::Device& device, size_t tile) {
    ComposeCtx ctx;
    ctx.stroke = true;
    const bool normalAbove = aboveAllNormal();
    const bool aboveContent =
        normalAbove ? above_.has(tile) : unitsHaveContent(tile, activeUnit_ + 1, units_.size(), ComposeCtx{});
    const bool unitContent = activeUnit_ < units_.size() && nodeHasContent(units_[activeUnit_], tile, ctx);
    const bool hasContent = below_.has(tile) || unitContent || aboveContent;
    if (!hasContent && !final_.has(tile)) return;

    const rhi::Rect area = scratchRect(tile);
    // Die Einheit der aktiven Ebene (mit Strich) direkt auf den Cache unten.
    Target target{0, 0, true, layerInput(below_, cachePages_, tile)};
    if (activeUnit_ < units_.size()) composeNode(device, tile, units_[activeUnit_], target, ctx);
    if (target.external) draw(device, tile, target, {}, {}, BlendMode::Normal, 1.0f, {});  // nur den Cache übernehmen
    // Darüber: zusammengefasster Cache, solange alle Ebenen oben „Normal" sind, sonst Ebene für Ebene.
    if (normalAbove) {
        if (above_.has(tile)) {
            draw(device, tile, target, layerInput(above_, cachePages_, tile), {}, BlendMode::Normal, 1.0f, {});
        }
    } else {
        composeUnits(device, tile, activeUnit_ + 1, units_.size(), target, ComposeCtx{});
    }
    (void)area;
    storeScratch(device, final_, tile, target.current, hasContent);
    ++finalTilesComposed_;
}

void Renderer::compose(rhi::Device& device) {
    // Während eines Strichs: Tiles unter neuen Dabs live mit Strich-Puffer neu zusammensetzen.
    // Die Lasso-Füllung hat ihre Tiles schon einzeln vorgemerkt: ihr Zuwachs ist ein schmaler Streifen quer durchs Bild,
    // dessen umschließendes Rechteck viel zu groß wäre.
    if (strokeVisible_ && drawnBrush_.lasso == LassoMode::Off) markTiles(finalDirty_, dirtyCanvas_);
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
        trimLayers(device);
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
        case DocumentCommand::Type::PlaceImage:
        case DocumentCommand::Type::PasteMask:
        case DocumentCommand::Type::ApplyMask:
        case DocumentCommand::Type::RasterizeFilter:
        case DocumentCommand::Type::InvertLayer:
        case DocumentCommand::Type::FillLayer:
        case DocumentCommand::Type::CopySelection:
        case DocumentCommand::Type::TransformBegin:
        case DocumentCommand::Type::TransformUpdate:
        case DocumentCommand::Type::TransformCancel:
        case DocumentCommand::Type::AdjustBegin:
        case DocumentCommand::Type::AdjustSet:
        case DocumentCommand::Type::AdjustPaint:
        case DocumentCommand::Type::AdjustPreview:
        case DocumentCommand::Type::AdjustCancel:
            return true;
        case DocumentCommand::Type::Select:  // Flächen und Ebenen werden aus den Tiles gelesen
            return command.selectionOp == SelectionOp::Flood || command.selectionOp == SelectionOp::FromLayer;
        case DocumentCommand::Type::ClearLayer:
            return command.record != 0 || hasSelection();  // Sichern bzw. teilweises Leeren liest die Tiles
        default:
            return false;
    }
}

bool Renderer::needsFinishedWork(const DocumentCommand& command) {
    // Aufräumen der Historie kommt nach jedem Strich und berührt keine Ebene: das darf nichts aufhalten.
    return command.type != DocumentCommand::Type::RetainHistory;
}

void Renderer::submit(DocumentCommand command, rhi::Device* device) {
    const bool gpuReady = device != nullptr && strokeTexture_ != nullptr;
    // Wartende Striche gehören zum Stand vor dem Befehl (aktive Ebene, Auswahl, Pixel): erst fertig zeichnen.
    if (gpuReady && pendingCommands_.empty() && needsFinishedWork(command)) finishStrokes(*device);
    if (pendingCommands_.empty() && (!needsDevice(command) || gpuReady)) {
        execute(command, device);
        if (gpuReady) trimLayers(*device);
    } else {
        pendingCommands_.push_back(std::move(command));
    }
}

void Renderer::flushCommands(rhi::Device& device) {
    while (!pendingCommands_.empty()) {
        execute(pendingCommands_.front(), &device);
        pendingCommands_.pop_front();
        trimLayers(device);
    }
}

void Renderer::execute(const DocumentCommand& command, rhi::Device* device) {
    // Jede andere Pixel-Änderung (auch Rückgängig) macht die letzte Form unbearbeitbar: ihr Stand davor stimmt nicht mehr.
    if (command.type != DocumentCommand::Type::SyncLayers && command.type != DocumentCommand::Type::RetainHistory &&
        command.type != DocumentCommand::Type::ShapeEdit) {
        lastShape_.reset();
    }
    // Ebenso eine Füllung, die noch rechnet oder wächst; ihre eigenen Befehle regeln das selbst.
    if (fill_ && device != nullptr && needsFinishedWork(command) && command.type != DocumentCommand::Type::FillPreview &&
        command.type != DocumentCommand::Type::FillCommit && command.type != DocumentCommand::Type::FillCancel) {
        advanceFill(*device, true);
    }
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
            retainHistory(command.sources, command.records, command.knownStroke);
            break;
        case DocumentCommand::Type::FillPreview:
            if (device != nullptr) fillPreview(*device, command);
            break;
        case DocumentCommand::Type::FillCommit:
            fillCommit(command.record);
            break;
        case DocumentCommand::Type::FillCancel:
            if (device != nullptr) fillCancel(*device, command.record);
            break;
        case DocumentCommand::Type::ImportTiles:
            if (command.tiles) importTiles(*command.tiles);
            break;
        case DocumentCommand::Type::PlaceImage:
            if (device != nullptr && command.pixels) placeImage(*device, command.target, *command.pixels);
            break;
        case DocumentCommand::Type::PasteMask:
            if (device != nullptr && command.pixels) pasteMask(*device, command.target, *command.pixels, command.record);
            break;
        case DocumentCommand::Type::ApplyMask:
            if (device != nullptr) applyMask(*device, command.target, command.record);
            break;
        case DocumentCommand::Type::RasterizeFilter:
            if (device != nullptr) rasterizeFilter(*device, command.target, command.record);
            break;
        case DocumentCommand::Type::InvertLayer:
            if (device != nullptr) invertLayer(*device, command.target, command.record);
            break;
        case DocumentCommand::Type::FillLayer:
            if (device != nullptr) fillLayer(*device, command.target, command.color, command.record);
            break;
        case DocumentCommand::Type::Select:
            select(device, command);
            break;
        case DocumentCommand::Type::CopySelection:
            if (device != nullptr && !command.sources.empty()) copySelection(*device, command.sources[0], command.target);
            break;
        case DocumentCommand::Type::TransformBegin:
            if (device != nullptr) transformBegin(*device, command.sources);
            break;
        case DocumentCommand::Type::TransformUpdate:
            if (device != nullptr && command.mesh) transformUpdate(*device, *command.mesh);
            break;
        case DocumentCommand::Type::TransformCommit:
            transformCommit(command.record);
            break;
        case DocumentCommand::Type::TransformCancel:
            if (device != nullptr) transformCancel(*device);
            break;
        case DocumentCommand::Type::AdjustBegin:
            if (device != nullptr) adjustBegin(*device, command.target, command.subtract);
            break;
        case DocumentCommand::Type::AdjustSet:
            if (device != nullptr && command.adjust) adjustSet(*device, *command.adjust);
            break;
        case DocumentCommand::Type::AdjustPaint:
            if (device != nullptr && command.points) adjustPaint(*device, *command.points, command.amount, command.threshold);
            break;
        case DocumentCommand::Type::AdjustPreview:
            if (device != nullptr) adjustPreview(*device, command.subtract);
            break;
        case DocumentCommand::Type::AdjustCommit:
            adjustCommit(command.record);
            break;
        case DocumentCommand::Type::AdjustCancel:
            if (device != nullptr) adjustCancel(*device);
            break;
        case DocumentCommand::Type::ShapeEdit:
            if (command.shapeOp == 3) {
                shapeLastStroke(device);
            } else {
                editShape(command);
            }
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
        markRegion(dst, tile);
    }
    thumbnailsDirty_.insert(to);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::mergeLayers(rhi::Device& device, const std::vector<int64_t>& sources, int64_t target, uint64_t record) {
    const size_t dst = layerIndex(target);
    if (dst >= layers_.size() || sources.empty()) return;
    const size_t first = layerIndex(sources.front());
    if (first >= layers_.size()) return;
    // Quellen sind Geschwister: zusammengesetzt wird ihr Teilbaum, wie er angezeigt wird (Gruppen, Masken, Clipping).
    const std::set<int64_t> only(sources.begin(), sources.end());
    const std::vector<ComposeNode> nodes = buildNodes(layers_[first].parent, &only);
    std::set<int64_t> ids(sources.begin(), sources.end());
    for (bool grown = true; grown;) {
        grown = false;
        for (const TileLayer& layer : layers_) {
            if (layer.parent != 0 && ids.count(layer.parent) != 0 && ids.insert(layer.id).second) grown = true;
        }
    }
    std::set<size_t> tileSet;
    for (int64_t id : ids) {
        const size_t index = layerIndex(id);
        if (index >= layers_.size() || layers_[index].kind == LayerKind::Mask) continue;
        for (size_t tile : layers_[index].allocatedTiles()) tileSet.insert(tile);
    }
    const std::vector<size_t> tiles(tileSet.begin(), tileSet.end());
    // Vorigen Inhalt des Ziels sichern; die oberen Ebenen bewahrt der Abgleich danach ohnehin auf.
    recordTiles(device, layers_[dst], tiles, record);
    // Isoliert zusammensetzen (auf transparentem Grund) und als neuen Inhalt des Ziels speichern; die Eigenschaften
    // der Ebenen sind damit eingebacken (Spec 04 §6).
    ComposeCtx ctx;
    ctx.includeHidden = true;
    const TrueLayers truth(layers_, false);  // Zwiebelhaut und Durchpausen werden nicht eingebacken
    for (size_t tile : tiles) {
        Target t;
        device.setRenderTarget(scratch_[0].get());
        device.clear(kTransparent);
        for (const ComposeNode& node : nodes) composeNode(device, tile, node, t, ctx);
        storeScratchInLayer(device, layers_[dst], tile, t.current);
        trimLayers(device);
        finalDirty_[tile] = true;
        belowDirty_[tile] = true;
        aboveDirty_[tile] = true;
    }
    thumbnailsDirty_.insert(target);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::recordTiles(rhi::Device& device, TileLayer& layer, const std::vector<size_t>& tiles, uint64_t record) {
    if (record == 0) return;
    std::vector<TileSnapshot> before;
    before.reserve(tiles.size());
    for (size_t tile : tiles) before.push_back(snapshotTile(device, layer, tile));
    records_.put(record, std::move(before));
}

void Renderer::applyMask(rhi::Device& device, int64_t owner, uint64_t record) {
    const size_t index = layerIndex(owner);
    if (index >= layers_.size() || maskOf_[index] == kNone) return;
    TileLayer& layer = layers_[index];
    const TileLayer& mask = layers_[maskOf_[index]];
    const std::vector<size_t> tiles = layer.allocatedTiles();
    recordTiles(device, layer, tiles, record);
    for (size_t tile : tiles) {
        rhi::CompositeOptions options;
        options.mask = layerInput(mask, layerPages_, tile);
        device.setRenderTarget(scratch_[0].get());
        device.drawComposite(scratchRect(tile), layerInput(layer, layerPages_, tile), {}, {}, BlendMode::Normal, 1.0f,
                             options);
        storeScratchInLayer(device, layer, tile, 0);
        markLayerChanged(index, tile);
    }
    thumbnailsDirty_.insert(owner);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::rasterizeFilter(rhi::Device& device, int64_t id, uint64_t record) {
    const size_t index = layerIndex(id);
    if (index >= layers_.size() || layers_[index].kind != LayerKind::Filter) return;
    std::vector<size_t> tiles(grid_.tileCount());
    std::iota(tiles.begin(), tiles.end(), size_t{0});
    recordTiles(device, layers_[index], tiles, record);
    const TrueLayers truth(layers_, false);  // Zwiebelhaut und Durchpausen werden nicht eingebacken
    const DocumentVisibility visibility(layers_);
    const std::vector<ComposeNode> siblings = buildNodes(layers_[index].parent, nullptr);
    for (size_t tile : tiles) {
        const int result = composeFiltered(device, tile, index, siblings);
        if (result >= 0) storeScratchInLayer(device, layers_[index], tile, result);
        trimLayers(device);
        finalDirty_[tile] = true;
        belowDirty_[tile] = true;
        aboveDirty_[tile] = true;
    }
    thumbnailsDirty_.insert(id);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::invertLayer(rhi::Device& device, int64_t id, uint64_t record) {
    const size_t index = layerIndex(id);
    if (index >= layers_.size() || layers_[index].kind == LayerKind::Group) return;
    TileLayer& layer = layers_[index];
    // Maske: alle Tiles, denn leere zeigen (Wert 1) und werden verborgen (0). Ebene: nur belegte.
    const bool mask = layer.kind == LayerKind::Mask;
    std::vector<size_t> tiles;
    if (mask) {
        for (size_t t = 0; t < grid_.tileCount(); ++t) tiles.push_back(t);
    } else {
        tiles = layer.allocatedTiles();
    }
    recordTiles(device, layer, tiles, record);
    for (size_t tile : tiles) {
        const rhi::Rect rect = grid_.tileRect(tile);
        tilePixels_.assign(static_cast<size_t>(rect.width) * static_cast<size_t>(rect.height) * 4, 0);
        ensureResident(layer, tile);
        if (layer.has(tile) &&
            !device.readRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile),
                               tilePixels_.data())) {
            continue;
        }
        if (!selectionTouches(tile)) continue;
        const auto tw = static_cast<size_t>(rect.width);
        const std::vector<uint8_t> original = tilePixels_;
        for (size_t i = 0; i < tilePixels_.size(); i += 4) {
            uint8_t* p = tilePixels_.data() + i;
            if (mask) {
                // Wert v = 1 − a + lum(rgb); umgekehrt als deckendes Grau 1 − v = a − lum(rgb).
                const int lum = (30 * p[0] + 59 * p[1] + 11 * p[2] + 50) / 100;
                const auto g = static_cast<uint8_t>(std::clamp(p[3] - lum, 0, 255));
                p[0] = p[1] = p[2] = g;
                p[3] = 255;
            } else {
                for (int c = 0; c < 3; ++c) p[c] = static_cast<uint8_t>(std::max(0, p[3] - p[c]));
            }
            if (hasSelection()) {
                const size_t px = i / 4;
                const float a = selectionAt(static_cast<size_t>(rect.x) + px % tw, static_cast<size_t>(rect.y) + px / tw);
                for (int c = 0; c < 4; ++c) p[c] = static_cast<uint8_t>(std::lround(original[i + c] + (p[c] - original[i + c]) * a));
            }
        }
        prepareWrite(device, layer, tile);
        device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), tilePixels_.data());
        markLayerChanged(index, tile);
    }
    thumbnailsDirty_.insert(id);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::fillLayer(rhi::Device& device, int64_t id, rhi::Color color, uint64_t record) {
    const size_t index = layerIndex(id);
    if (index >= layers_.size() || layers_[index].kind == LayerKind::Group) return;
    TileLayer& layer = layers_[index];
    std::vector<size_t> tiles;
    if (layer.alphaLock) {
        tiles = layer.allocatedTiles();
    } else {
        for (size_t t = 0; t < grid_.tileCount(); ++t) tiles.push_back(t);
    }
    recordTiles(device, layer, tiles, record);
    const float a = std::clamp(color.a, 0.0f, 1.0f);
    const float rgb[3] = {std::clamp(color.r, 0.0f, 1.0f), std::clamp(color.g, 0.0f, 1.0f), std::clamp(color.b, 0.0f, 1.0f)};
    for (size_t tile : tiles) {
        const rhi::Rect rect = grid_.tileRect(tile);
        if (!selectionTouches(tile)) continue;
        tilePixels_.assign(static_cast<size_t>(rect.width) * static_cast<size_t>(rect.height) * 4, 0);
        if (layer.alphaLock || hasSelection()) ensureResident(layer, tile);
        if ((layer.alphaLock || hasSelection()) && layer.has(tile) &&
            !device.readRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile),
                               tilePixels_.data())) {
            continue;
        }
        const auto tw = static_cast<size_t>(rect.width);
        for (size_t i = 0; i < tilePixels_.size(); i += 4) {
            uint8_t* p = tilePixels_.data() + i;
            const float alpha = layer.alphaLock ? static_cast<float>(p[3]) / 255.0f : a;
            uint8_t filled[4];
            for (int c = 0; c < 3; ++c) filled[c] = static_cast<uint8_t>(std::lround(rgb[c] * alpha * 255.0f));
            filled[3] = static_cast<uint8_t>(std::lround(alpha * 255.0f));
            const size_t px = i / 4;
            const float sel = selectionAt(static_cast<size_t>(rect.x) + px % tw, static_cast<size_t>(rect.y) + px / tw);
            for (int c = 0; c < 4; ++c) p[c] = static_cast<uint8_t>(std::lround(p[c] + (filled[c] - p[c]) * sel));
        }
        prepareWrite(device, layer, tile);
        device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), tilePixels_.data());
        markLayerChanged(index, tile);
    }
    thumbnailsDirty_.insert(id);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::restoreAlpha(rhi::Device& device, TileLayer& layer, size_t tile) {
    // Direktes Malen: Alpha-Sperre (Deckung von vorher) und Auswahl (außerhalb der Stand von vorher) nachträglich.
    const auto it = directSnapshots_.find(tile);
    if (it == directSnapshots_.end()) return;
    rhi::CompositeInput before;
    if (it->second.onGpu()) {
        const TileSlot slot{it->second.gpuPage, it->second.gpuIndex};
        before = {pageOf(undoPages_, slot), slotRegion(slot, tile)};
    }
    rhi::CompositeOptions options;
    if (layer.alphaLock) {
        if (before.texture == nullptr) return;
        options.clip = before;
        options.clipReplacesAlpha = true;
    }
    rhi::CompositeInput backdrop;
    if (hasSelection()) {
        options.selection = selectionInput(tile);
        options.selectionBlend = true;
        backdrop = before;
    }
    device.setRenderTarget(scratch_[0].get());
    device.drawComposite(scratchRect(tile), layerInput(layer, layerPages_, tile), backdrop, {}, BlendMode::Normal, 1.0f,
                         options);
    storeScratchInLayer(device, layer, tile, 0);
}

void Renderer::clearLayer(rhi::Device* device, int64_t layer, uint64_t record) {
    const size_t index = layerIndex(layer);
    if (index >= layers_.size()) return;
    if (record != 0 && device != nullptr) {
        std::vector<TileSnapshot> before;
        for (size_t tile : layers_[index].allocatedTiles()) before.push_back(snapshotTile(*device, layers_[index], tile));
        records_.put(record, std::move(before));
    }
    if (hasSelection() && device != nullptr) {
        // Nur die Auswahl leeren: Deckung mit (1 − Auswahl) abschwächen.
        TileLayer& l = layers_[index];
        const auto width = static_cast<size_t>(canvasSize().width);
        for (size_t tile : l.allocatedTiles()) {
            if (!selectionTouches(tile)) continue;
            const rhi::Rect rect = grid_.tileRect(tile);
            const auto w = static_cast<size_t>(rect.width);
            tilePixels_.resize(w * static_cast<size_t>(rect.height) * 4);
            ensureResident(l, tile);
            if (!device->readRegion(*pageOf(layerPages_, l.slot(tile)), slotRegion(l.slot(tile), tile), tilePixels_.data())) {
                continue;
            }
            for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
                for (size_t x = 0; x < w; ++x) {
                    const uint8_t sel = selection_[(static_cast<size_t>(rect.y) + y) * width + static_cast<size_t>(rect.x) + x];
                    uint8_t* p = tilePixels_.data() + (y * w + x) * 4;
                    for (int c = 0; c < 4; ++c) p[c] = static_cast<uint8_t>((p[c] * (255 - sel) + 127) / 255);
                }
            }
            prepareWrite(*device, l, tile);
            device->writeRegion(*pageOf(layerPages_, l.slot(tile)), slotRegion(l.slot(tile), tile), tilePixels_.data());
            markLayerChanged(index, tile);
        }
        thumbnailsDirty_.insert(layer);
        fullRedraw_ = true;
        return;
    }
    for (size_t tile : layers_[index].allocatedTiles()) {
        markUnsaved(layer, tile);
        dropTile(layers_[index], tile);
        markRegion(index, tile);
    }
    thumbnailsDirty_.insert(layer);
    fullRedraw_ = true;
}

// --- ColorDrop (Spec 05 §3) -----------------------------------------------------

void Renderer::writeCanvasTile(rhi::Device& device, size_t index, size_t tile, const std::vector<uint8_t>& canvas) {
    const rhi::Rect rect = grid_.tileRect(tile);
    const auto w = static_cast<size_t>(rect.width);
    const auto h = static_cast<size_t>(rect.height);
    const auto stride = static_cast<size_t>(canvasSize().width) * 4;
    tilePixels_.resize(w * h * 4);
    for (size_t y = 0; y < h; ++y) {
        const uint8_t* src = canvas.data() + (static_cast<size_t>(rect.y) + y) * stride + static_cast<size_t>(rect.x) * 4;
        std::copy_n(src, w * 4, tilePixels_.begin() + static_cast<std::ptrdiff_t>(y * w * 4));
    }
    writeTilePixels(device, index, tile);
}

void Renderer::writeCanvasTile(rhi::Device& device, size_t index, size_t tile, const std::vector<uint16_t>& canvas) {
    const rhi::Rect rect = grid_.tileRect(tile);
    const auto w = static_cast<size_t>(rect.width) * 4;
    const auto h = static_cast<size_t>(rect.height);
    const auto stride = static_cast<size_t>(canvasSize().width) * 4;
    std::vector<uint8_t> bytes(w * h * sizeof(uint16_t));
    bool any = false;
    for (size_t y = 0; y < h; ++y) {
        const uint16_t* src = canvas.data() + (static_cast<size_t>(rect.y) + y) * stride + static_cast<size_t>(rect.x) * 4;
        for (size_t x = 3; x < w && !any; x += 4) any = src[x] != 0;
        std::memcpy(bytes.data() + y * w * sizeof(uint16_t), src, w * sizeof(uint16_t));
    }
    TileLayer& layer = layers_[index];
    if (!any) {
        dropTile(layer, tile);
    } else {
        prepareWrite(device, layer, tile);
        writeNative(device, *pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), bytes);
    }
    markLayerChanged(index, tile);
}

void Renderer::writeTilePixels(rhi::Device& device, size_t index, size_t tile) {
    TileLayer& layer = layers_[index];
    bool any = false;
    for (size_t i = 3; i < tilePixels_.size() && !any; i += 4) any = tilePixels_[i] != 0;
    if (!any) {
        dropTile(layer, tile);
    } else {
        prepareWrite(device, layer, tile);
        device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), tilePixels_.data());
    }
    markLayerChanged(index, tile);
}

void Renderer::fillPreview(rhi::Device& device, const DocumentCommand& command) {
    const size_t index = layerIndex(command.target);
    if (!paintable(index)) return;
    if (fillCommitting()) advanceFill(device, true);
    if (fill_ && fill_->layer != command.target) fillCancel(device);
    const SurfaceSize canvas = canvasSize();
    if (!fill_) {
        // Inhalt davor einmal zurücklesen: jede weitere Vorschau rechnet von hier aus neu.
        const size_t bytes = static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height) * 4;
        FillState state;
        state.layer = command.target;
        state.baseEmpty.assign(grid_.tileCount(), true);
        std::vector<uint8_t> base(bytes, 0);
        readLayerCanvas(device, layers_[index], base, &state.baseEmpty);
        state.base = std::make_shared<const std::vector<uint8_t>>(std::move(base));
        state.source = state.base;
        if (!command.recolor && command.fill.boundary == FillBoundary::Visible) {
            state.source = std::make_shared<const std::vector<uint8_t>>(readCanvas(device, CanvasView::Boundary));
        } else if (!command.recolor && command.fill.boundary == FillBoundary::Reference) {
            for (const TileLayer& other : layers_) {
                if (!other.reference || other.kind != LayerKind::Raster || other.id == command.target) continue;
                std::vector<uint8_t> reference(bytes, 0);
                readLayerCanvas(device, other, reference, nullptr);
                state.source = std::make_shared<const std::vector<uint8_t>>(std::move(reference));
                break;
            }
        }
        fill_.emplace(std::move(state));
        device.setRenderTarget(nullptr);
    }
    // Beim Ziehen des Schwellwerts zählt nur die jüngste Vorschau; die laufende rechnet zu Ende, damit sich auch bei
    // großen Leinwänden laufend etwas tut.
    fill_->next = command;
    startFillJob();
}

void Renderer::startFillJob() {
    if (!fill_ || fill_->job || !fill_->next) return;
    const DocumentCommand command = *std::exchange(fill_->next, std::nullopt);
    const SurfaceSize canvas = canvasSize();
    // Oberflächen- → Leinwandpunkt wie bei der Eingabe: mit der zuletzt gemeldeten Oberflächengröße.
    const rhi::Transform2D toCanvas = layoutFor(lastSurface_.isEmpty() ? canvas : lastSurface_).inverse();
    const float cx = toCanvas.mapX(command.x, command.y);
    const float cy = toCanvas.mapY(command.x, command.y);
    const auto seedAt = [](float x, float y) {
        return FillSeed{static_cast<int32_t>(std::floor(x)), static_cast<int32_t>(std::floor(y))};
    };
    FillJob job;
    job.command = command;
    job.seeds.push_back(seedAt(cx, cy));
    if (command.fill.mirror && !command.recolor && guide_.mirrors()) {
        for (const SymmetryCopy& copy : symmetryCopies(guide_)) {
            const float dx = cx - guide_.originX, dy = cy - guide_.originY;
            job.seeds.push_back(seedAt(guide_.originX + copy.a * dx + copy.c * dy, guide_.originY + copy.b * dx + copy.d * dy));
        }
    }
    job.cancel = std::make_shared<std::atomic<bool>>(false);
    job.mask = std::async(std::launch::async, [source = fill_->source, canvas, seeds = job.seeds, threshold = command.threshold,
                                               gap = command.fill.gap, recolor = command.recolor, cancel = job.cancel] {
        if (recolor) {
            // Umfärben: nur in der Ebene selbst, die Deckung jedes Pixels bleibt.
            return recolorMask(source->data(), canvas.width, canvas.height, seeds[0].x, seeds[0].y, threshold);
        }
        return floodFill(FillRequest{source->data(), canvas.width, canvas.height, seeds, threshold, gap, cancel.get()});
    });
    fill_->job.emplace(std::move(job));
}

int64_t Renderer::fillSpreadMillis(float distance) {
    return static_cast<int64_t>(std::clamp(distance / 6.0f, 80.0f, 320.0f));
}

namespace {

/// Kleinste und größte Entfernung eines Rechtecks zum nächsten der Punkte (größte: höchstens, nicht genau).
std::pair<float, float> seedDistance(const rhi::Rect& rect, const std::vector<FillSeed>& seeds) {
    float nearest = std::numeric_limits<float>::infinity();
    float farthest = nearest;
    for (const FillSeed& s : seeds) {
        const auto x = static_cast<float>(s.x), y = static_cast<float>(s.y);
        const float right = rect.x + rect.width, bottom = rect.y + rect.height;
        nearest = std::min(nearest, std::hypot(std::max({rect.x - x, x - right, 0.0f}), std::max({rect.y - y, y - bottom, 0.0f})));
        farthest = std::min(farthest, std::hypot(std::max(x - rect.x, right - x), std::max(y - rect.y, bottom - y)));
    }
    return {nearest, farthest};
}

}  // namespace

void Renderer::adoptFill(FillMask mask, const DocumentCommand& command, std::vector<FillSeed> seeds) {
    FillState& fill = *fill_;
    const rhi::Color& c = command.color;
    const bool sameLook = fill.recolor == command.recolor && fill.color.r == c.r && fill.color.g == c.g &&
                          fill.color.b == c.b && fill.color.a == c.a;
    const auto width = static_cast<size_t>(canvasSize().width);
    const auto touched = [this](const FillMask& m) {
        if (m.empty()) return std::vector<size_t>{};
        return grid_.tilesIn({static_cast<float>(m.left), static_cast<float>(m.top), static_cast<float>(m.right - m.left),
                              static_cast<float>(m.bottom - m.top)});
    };
    const auto cellsDiffer = [&](size_t tile) {
        if (fill.mask.empty() || mask.empty() || !sameLook) return true;
        const rhi::Rect rect = grid_.tileRect(tile);
        for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
            const size_t at = (static_cast<size_t>(rect.y) + y) * width + static_cast<size_t>(rect.x);
            if (std::memcmp(&fill.mask.cells[at], &mask.cells[at], static_cast<size_t>(rect.width)) != 0) return true;
        }
        return false;
    };
    // Auch Tiles der vorigen Vorschau, die jetzt nicht mehr betroffen sind: sie kehren zum Inhalt davor zurück.
    for (const FillMask* m : {static_cast<const FillMask*>(&fill.mask), static_cast<const FillMask*>(&mask)}) {
        for (size_t tile : touched(*m)) {
            if (cellsDiffer(tile)) fill.open.insert(tile);
        }
    }
    fill.mask = std::move(mask);
    fill.color = c;
    fill.recolor = command.recolor;
    fill.seeds = std::move(seeds);
    fill.spreadStart = 0;
    if (!fill.shown && !fill.recolor) {
        fill.spreadStart = nowMillis();
        fill.spreadEnd = 0.0f;
        for (size_t tile : fill.open) {
            fill.spreadEnd = std::max(fill.spreadEnd, seedDistance(grid_.tileRect(tile), fill.seeds).second);
        }
    }
    fill.shown = true;
}

void Renderer::writeFillTile(rhi::Device& device, size_t index, size_t tile, float radius) {
    const FillState& fill = *fill_;
    const rhi::Rect rect = grid_.tileRect(tile);
    const auto x0 = static_cast<size_t>(rect.x), y0 = static_cast<size_t>(rect.y);
    const auto w = static_cast<size_t>(rect.width), h = static_cast<size_t>(rect.height);
    const auto width = static_cast<size_t>(canvasSize().width);
    tilePixels_.resize(w * h * 4);
    for (size_t y = 0; y < h; ++y) {
        std::copy_n(fill.base->data() + ((y0 + y) * width + x0) * 4, w * 4, tilePixels_.data() + y * w * 4);
    }
    if (!fill.mask.empty()) {
        FillMask part;
        part.width = part.right = static_cast<int32_t>(w);
        part.height = part.bottom = static_cast<int32_t>(h);
        part.cells.resize(w * h);
        const bool whole = seedDistance(rect, fill.seeds).second <= radius;
        for (size_t y = 0; y < h; ++y) {
            uint8_t* row = part.cells.data() + y * w;
            std::copy_n(fill.mask.cells.data() + (y0 + y) * width + x0, w, row);
            if (whole) continue;
            for (size_t x = 0; x < w; ++x) {
                bool reached = false;
                for (const FillSeed& s : fill.seeds) {
                    const float dx = static_cast<float>(x0 + x) - static_cast<float>(s.x);
                    const float dy = static_cast<float>(y0 + y) - static_cast<float>(s.y);
                    reached = reached || dx * dx + dy * dy <= radius * radius;
                }
                if (!reached) row[x] = 0;
            }
        }
        const std::vector<uint8_t> before = tilePixels_;
        const auto to8 = [](float v) { return static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, 1.0f) * 255.0f)); };
        const rhi::Color& c = fill.color;
        if (fill.recolor) {
            const uint8_t rgb[3] = {to8(c.r), to8(c.g), to8(c.b)};
            applyRecolor(tilePixels_.data(), part, rgb);
        } else {
            const float a = std::clamp(c.a, 0.0f, 1.0f);
            const uint8_t color[4] = {to8(c.r * a), to8(c.g * a), to8(c.b * a), to8(a)};
            applyFill(tilePixels_.data(), part, color);
        }
        const bool keepAlpha = !fill.recolor && layers_[index].alphaLock;
        if (keepAlpha || hasSelection()) {
            for (size_t i = 0; i < w * h; ++i) {
                if (part.cells[i] == 0) continue;
                uint8_t* p = tilePixels_.data() + i * 4;
                const uint8_t* old = before.data() + i * 4;
                if (keepAlpha) {
                    // Alpha-Sperre: neue Farbe, aber die Deckung von vorher.
                    const uint8_t keep = old[3];
                    if (p[3] == 0 || keep == 0) {
                        p[0] = p[1] = p[2] = p[3] = 0;
                    } else {
                        for (int k = 0; k < 3; ++k) p[k] = static_cast<uint8_t>(std::min<int>(keep, p[k] * keep / p[3]));
                        p[3] = keep;
                    }
                }
                if (hasSelection()) {
                    // Nur innerhalb der Auswahl: zwischen vorher und Füllung nach dem Auswahlwert.
                    const float sel = selectionAt(x0 + i % w, y0 + i / w);
                    for (int k = 0; k < 4; ++k) p[k] = static_cast<uint8_t>(std::lround(old[k] + (p[k] - old[k]) * sel));
                }
            }
        }
    }
    writeTilePixels(device, index, tile);
}

void Renderer::advanceFill(rhi::Device& device, bool finish) {
    while (fill_ && (fill_->job || fill_->next)) {
        if (finish && fill_->next) fill_->job.reset();  // überholt: gleich die jüngste rechnen
        startFillJob();
        // Beim Zeichnen nur kurz warten: so dreht die Schleife nicht leer, und kleine Flächen erscheinen sofort.
        if (!finish && fill_->job->mask.wait_for(std::chrono::milliseconds(4)) != std::future_status::ready) break;
        FillJob done = std::move(*fill_->job);
        fill_->job.reset();
        FillMask mask;
        try {
            mask = done.mask.get();
        } catch (...) {
            fillCancel(device, fill_->record);  // zu wenig Speicher: nichts Halbes stehen lassen
            throw;
        }
        adoptFill(std::move(mask), done.command, std::move(done.seeds));
        if (!finish) {
            startFillJob();
            break;
        }
    }
    if (!fill_) return;
    const size_t index = layerIndex(fill_->layer);
    if (index >= layers_.size()) {
        fill_.reset();
        return;
    }
    if (!fill_->open.empty()) {
        float radius = std::numeric_limits<float>::infinity();
        if (!finish && fill_->spreadStart != 0) {
            const float done = static_cast<float>(nowMillis() - fill_->spreadStart + 16) /
                               static_cast<float>(fillSpreadMillis(fill_->spreadEnd));
            if (done < 1.0f) radius = fill_->spreadEnd * done;
        }
        for (auto it = fill_->open.begin(); it != fill_->open.end();) {
            const auto [nearest, farthest] = seedDistance(grid_.tileRect(*it), fill_->seeds);
            if (nearest > radius) {
                ++it;
                continue;
            }
            writeFillTile(device, index, *it, radius);
            fill_->written.insert(*it);
            it = farthest <= radius ? fill_->open.erase(it) : std::next(it);
        }
        if (fill_->open.empty()) thumbnailsDirty_.insert(fill_->layer);
        device.setRenderTarget(nullptr);
    }
    if (fill_->committed && !fillWorking()) finishFill();
}

void Renderer::readLayerCanvas(rhi::Device& device, const TileLayer& layer, std::vector<uint8_t>& out,
                               std::vector<bool>* empty) {
    const auto stride = static_cast<size_t>(canvasSize().width) * 4;
    for (size_t tile : layer.allocatedTiles()) {
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<size_t>(rect.width);
        tilePixels_.resize(w * static_cast<size_t>(rect.height) * 4);
        ensureResident(layer, tile);
        if (!device.readRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile),
                               tilePixels_.data())) {
            continue;
        }
        if (empty != nullptr) (*empty)[tile] = false;
        for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
            std::copy_n(tilePixels_.begin() + static_cast<std::ptrdiff_t>(y * w * 4), w * 4,
                        out.begin() + static_cast<std::ptrdiff_t>((static_cast<size_t>(rect.y) + y) * stride +
                                                                  static_cast<size_t>(rect.x) * 4));
        }
        trimLayers(device);
    }
}

void Renderer::readLayerCanvas(rhi::Device& device, const TileLayer& layer, std::vector<uint16_t>& out,
                               std::vector<bool>* empty) {
    const auto stride = static_cast<size_t>(canvasSize().width) * 4;
    std::vector<uint8_t> bytes;
    for (size_t tile : layer.allocatedTiles()) {
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<size_t>(rect.width) * 4;
        ensureResident(layer, tile);
        if (!readNative(device, *pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), bytes)) continue;
        if (empty != nullptr) (*empty)[tile] = false;
        for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
            std::memcpy(out.data() + (static_cast<size_t>(rect.y) + y) * stride + static_cast<size_t>(rect.x) * 4,
                        bytes.data() + y * w * sizeof(uint16_t), w * sizeof(uint16_t));
        }
        trimLayers(device);
    }
}

void Renderer::fillCommit(uint64_t record) {
    if (!fill_ || fill_->committed) return;
    fill_->committed = true;
    fill_->record = record;
    if (!fillWorking()) finishFill();  // sonst, sobald sie fertig ist
}

void Renderer::finishFill() {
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
                std::copy_n(fill_->base->begin() + static_cast<std::ptrdiff_t>((static_cast<size_t>(rect.y) + y) * stride +
                                                                             static_cast<size_t>(rect.x) * 4),
                            w * 4, pixels.begin() + static_cast<std::ptrdiff_t>(y * w * 4));
            }
            snapshot.data = PixelRecords::compress(pixels.data(), pixels.size());
        }
        before.push_back(std::move(snapshot));
    }
    if (fill_->record != 0) records_.put(fill_->record, std::move(before));
    fill_.reset();
}

void Renderer::fillCancel(rhi::Device& device, uint64_t record) {
    const uint64_t running = fill_ && fill_->committed ? fill_->record : 0;
    if (record != running) {
        if (record != 0) swapRecord(device, record);  // schon fertig: wie Rückgängig
        return;
    }
    if (!fill_) return;
    fill_->job.reset();
    const size_t index = layerIndex(fill_->layer);
    if (index < layers_.size()) {
        for (size_t tile : fill_->written) writeCanvasTile(device, index, tile, *fill_->base);
        thumbnailsDirty_.insert(fill_->layer);
    }
    fill_.reset();
    device.setRenderTarget(nullptr);
}

// --- Speichern und Laden (Spec 09 §1) ---------------------------------------------

std::vector<TileData> Renderer::exportTiles(rhi::Device* device, const std::vector<int64_t>& fullLayers, bool* ok) {
    if (ok != nullptr) *ok = false;
    if (contentLost_) return {};
    // Ausstehende Befehle und abgesetzte Striche erst in die Ebenen schreiben (sonst erst im nächsten Frame).
    if (device != nullptr && strokeTexture_) {
        flushCommands(*device);
        executeOps(*device);
        if (fillWorking()) advanceFill(*device, true);
    }
    std::vector<TileData> out;
    bool complete = true;
    for (const TileLayer& layer : layers_) {
        std::set<size_t> tiles = unsaved_[layer.id];
        if (std::find(fullLayers.begin(), fullLayers.end(), layer.id) != fullLayers.end()) {
            for (size_t tile : layer.allocatedTiles()) tiles.insert(tile);
        }
        for (size_t tile : tiles) {
            TileData data;
            data.layer = layer.id;
            data.tile = static_cast<int32_t>(tile);
            if (layer.stored(tile) != 0) {
                // Eine unlesbare Kopie ist endgültig weg, anders als ein gescheitertes Zurücklesen von der GPU.
                if (!store_.get(layer.stored(tile), data.data)) {
                    contentLost_ = true;
                    return {};
                }
            } else if (layer.resident(tile)) {
                const rhi::Rect region = slotRegion(layer.slot(tile), tile);
                if (device != nullptr && readNative(*device, *pageOf(layerPages_, layer.slot(tile)), region, tilePixels_)) {
                    data.data = encodeTile(tilePixels_.data(), static_cast<int32_t>(region.width),
                                           static_cast<int32_t>(region.height),
                                           deepColor() ? TileFormat::Rgba16F : TileFormat::Rgba8);
                } else {
                    complete = false;
                }
            }
            out.push_back(std::move(data));
        }
    }
    if (device != nullptr) {
        device->setRenderTarget(nullptr);
        complete = complete && !device->lost();
    }
    // Ein halber Stand wird nicht übergeben: alles bleibt vorgemerkt, die Datei behält ihren letzten.
    if (!complete) return {};
    for (const TileLayer& layer : layers_) unsaved_[layer.id].clear();
    if (ok != nullptr) *ok = true;
    return out;
}

std::vector<uint8_t> Renderer::readThumbnail(rhi::Device& device, int32_t maxSide, int32_t& width, int32_t& height,
                                             CanvasView view) {
    const SurfaceSize canvas = canvasSize();
    const float scale = std::min(1.0f, static_cast<float>(maxSide) / static_cast<float>(std::max(canvas.width, canvas.height)));
    width = std::max(1, static_cast<int32_t>(std::lround(static_cast<float>(canvas.width) * scale)));
    height = std::max(1, static_cast<int32_t>(std::lround(static_cast<float>(canvas.height) * scale)));
    const std::vector<uint8_t> full = readCanvas(device, view);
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

void Renderer::importTiles(const std::vector<TileData>& tiles) {
    std::vector<uint8_t> rgba;
    for (const TileData& data : tiles) {
        const size_t index = layerIndex(data.layer);
        const auto tile = static_cast<size_t>(data.tile);
        if (index >= layers_.size() || data.tile < 0 || tile >= grid_.tileCount()) continue;
        TileLayer& layer = layers_[index];
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<int32_t>(rect.width);
        const auto h = static_cast<int32_t>(rect.height);
        if (data.data.empty() || !(deepColor() ? decodeTileHalf(data.data, w, h, rgba) : decodeTile(data.data, w, h, rgba))) {
            continue;
        }
        // Unverändert in die Ablage: auf die GPU kommt nur, was gebraucht wird.
        dropTile(layer, tile);
        layer.setStored(tile, store_.put(data.data));
        markLayerChanged(index, tile);
        unsaved_[layer.id].erase(tile);  // steht genau so in der Datei
        thumbnailsDirty_.insert(layer.id);
    }
}

void Renderer::placeImage(rhi::Device& device, int64_t layer, const std::vector<uint8_t>& canvasPixels) {
    const size_t index = layerIndex(layer);
    const SurfaceSize canvas = canvasSize();
    if (index >= layers_.size() ||
        canvasPixels.size() != static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height) * 4) {
        return;
    }
    for (size_t tile = 0; tile < grid_.tileCount(); ++tile) {
        // Nur Tiles anfassen, in denen das Bild etwas zeigt: die Ebene bleibt sparsam belegt.
        if (!layers_[index].has(tile) && !showsInTile(canvasPixels, tile)) continue;
        writeCanvasTile(device, index, tile, canvasPixels);
    }
    device.setRenderTarget(nullptr);
    thumbnailsDirty_.insert(layer);
}

bool Renderer::showsInTile(const std::vector<uint8_t>& canvasPixels, size_t tile) const {
    const rhi::Rect rect = grid_.tileRect(tile);
    const auto stride = static_cast<size_t>(canvasSize().width) * 4;
    for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
        const uint8_t* row =
            canvasPixels.data() + (static_cast<size_t>(rect.y) + y) * stride + static_cast<size_t>(rect.x) * 4;
        for (size_t x = 0; x < static_cast<size_t>(rect.width); ++x) {
            if (row[x * 4 + 3] != 0) return true;
        }
    }
    return false;
}

void Renderer::pasteMask(rhi::Device& device, int64_t mask, const std::vector<uint8_t>& canvasPixels, uint64_t record) {
    const size_t index = layerIndex(mask);
    const SurfaceSize canvas = canvasSize();
    if (index >= layers_.size() || layers_[index].kind != LayerKind::Mask ||
        canvasPixels.size() != static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height) * 4) {
        return;
    }
    TileLayer& layer = layers_[index];
    std::vector<size_t> tiles;
    for (size_t tile = 0; tile < grid_.tileCount(); ++tile) {
        if (showsInTile(canvasPixels, tile)) tiles.push_back(tile);
    }
    recordTiles(device, layer, tiles, record);
    const auto stride = static_cast<size_t>(canvas.width) * 4;
    for (size_t tile : tiles) {
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<size_t>(rect.width);
        const auto h = static_cast<size_t>(rect.height);
        tilePixels_.assign(w * h * 4, 0);
        ensureResident(layer, tile);
        if (layer.has(tile) && !device.readRegion(*pageOf(layerPages_, layer.slot(tile)),
                                                  slotRegion(layer.slot(tile), tile), tilePixels_.data())) {
            continue;
        }
        for (size_t y = 0; y < h; ++y) {
            const uint8_t* src =
                canvasPixels.data() + (static_cast<size_t>(rect.y) + y) * stride + static_cast<size_t>(rect.x) * 4;
            uint8_t* dst = tilePixels_.data() + y * w * 4;
            for (size_t x = 0; x < w; ++x, src += 4, dst += 4) {
                if (src[3] == 0) continue;
                // Grau über den Inhalt legen: der Maskenwert 1 − a + lum(rgb) mischt sich damit genau nach Deckung.
                const int lum = (30 * src[0] + 59 * src[1] + 11 * src[2] + 50) / 100;
                const int rest = 255 - src[3];
                for (int c = 0; c < 4; ++c) {
                    const int over = c == 3 ? src[3] : std::min(lum, static_cast<int>(src[3]));
                    dst[c] = static_cast<uint8_t>(std::min(255, over + (dst[c] * rest + 127) / 255));
                }
            }
        }
        prepareWrite(device, layer, tile);
        device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), tilePixels_.data());
        markLayerChanged(index, tile);
        trimLayers(device);
    }
    thumbnailsDirty_.insert(mask);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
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
    ensureResident(layer, tile);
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
    return !stroke_.active() && !workPending() && nowMillis() - lastInputMillis_ >= kSpillIdleMillis;
}

size_t Renderer::spillSnapshots(rhi::Device& device, size_t maxTiles) {
    size_t done = 0;
    records_.forEach([&](uint64_t, TileSnapshot& t) {
        if (done >= maxTiles) return false;
        if (!t.onGpu()) return true;
        const TileSlot slot{t.gpuPage, t.gpuIndex};
        const rhi::Rect region = slotRegion(slot, t.tile);
        if (readNative(device, *pageOf(undoPages_, slot), region, loadPixels_)) {
            t.data = PixelRecords::compress(loadPixels_.data(), loadPixels_.size());
            t.half = deepColor();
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
        dropTile(layer, tile);
        return;
    }
    prepareWrite(device, layer, tile);
    const rhi::Rect region = slotRegion(layer.slot(tile), tile);
    if (snapshot.onGpu()) {
        const TileSlot slot{snapshot.gpuPage, snapshot.gpuIndex};
        device.setRenderTarget(pageOf(layerPages_, layer.slot(tile)));
        device.drawComposite(region, {pageOf(undoPages_, slot), slotRegion(slot, tile)}, {}, {}, BlendMode::Normal, 1.0f);
        return;
    }
    tilePixels_.resize(static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * (snapshot.half ? 8 : 4));
    if (PixelRecords::decompress(snapshot.data, tilePixels_.data(), tilePixels_.size())) {
        if (snapshot.half) {
            device.writeRegionNative(*pageOf(layerPages_, layer.slot(tile)), region, tilePixels_.data());
        } else {
            device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), region, tilePixels_.data());
        }
    }
}

void Renderer::markLayerChanged(size_t index, size_t tile) {
    if (index >= layers_.size()) return;  // entfernte Ebene: nicht sichtbar
    markUnsaved(layers_[index].id, tile);
    markRegion(index, tile);
    dirtyCanvas_ = rhi::unite(dirtyCanvas_, grid_.tileRect(tile));
}

void Renderer::swapRecord(rhi::Device& device, uint64_t record) {
    if (auto sel = selectionRecords_.find(record); sel != selectionRecords_.end()) {
        // Auswahl-Schritt: gesicherten Stand mit dem aktuellen tauschen.
        std::vector<uint8_t> current;
        if (!selection_.empty()) current = PixelRecords::compress(selection_.data(), selection_.size());
        std::vector<uint8_t> restored;
        if (!sel->second.empty()) {
            const SurfaceSize canvas = canvasSize();
            restored.resize(static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height));
            if (!PixelRecords::decompress(sel->second, restored.data(), restored.size())) restored.clear();
        }
        selection_ = std::move(restored);
        sel->second = std::move(current);
        selectionRecord_ = 0;
        markSelectionChanged();
        // Transformieren sichert Pixel und Auswahl unter demselben Eintrag: weiter mit den Pixeln.
    }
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

void Renderer::retainHistory(const std::vector<int64_t>& layers, const std::vector<uint64_t>& records,
                             uint64_t knownStroke) {
    const std::set<int64_t> keepLayers(layers.begin(), layers.end());
    for (auto it = removed_.begin(); it != removed_.end();) {
        if (keepLayers.count(it->first) == 0) {
            for (size_t tile : it->second.allocatedTiles()) dropTile(it->second, tile);
            it = removed_.erase(it);
        } else {
            ++it;
        }
    }
    std::set<uint64_t> keepRecords(records.begin(), records.end());
    for (uint64_t id = nextStrokeRecord_; id > 1 && id - 1 > knownStroke; --id) keepRecords.insert(id - 1);
    for (auto it = selectionRecords_.begin(); it != selectionRecords_.end();) {
        it = keepRecords.count(it->first) == 0 ? selectionRecords_.erase(it) : std::next(it);
    }
    for (TileSnapshot& dropped : records_.retainOnly(keepRecords)) {
        releaseGpuSnapshot(dropped);
    }
}

std::vector<uint8_t> Renderer::readLayerTile(rhi::Device& device, int64_t layerId, size_t tile) {
    if (fillWorking()) advanceFill(device, true);
    size_t index = 0;
    TileLayer* layer = findLayer(layerId, index);
    if (layer == nullptr || !layer->has(tile)) return {};
    ensureResident(*layer, tile);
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
    // Durchpausen senkt die Deckkraft nur in der Anzeige: die berührten Tiles kurz mit der echten zusammensetzen.
    const std::vector<size_t> tiles = grid_.tilesIn(area);
    const auto rebuild = [&] {
        for (size_t tile : tiles) {
            rebuildBelow(device, tile);
            rebuildAbove(device, tile);
            composeFinal(device, tile);
            trimLayers(device);
        }
    };
    std::optional<TrueLayers> truth;
    if (!activeLayerOnly) {
        truth.emplace(layers_, true);
        if (truth->changed()) rebuild();
    }
    const TileLayer& source = activeLayerOnly ? layers_[active_] : final_;
    Pages& pages = activeLayerOnly ? layerPages_ : cachePages_;
    double sum[4] = {0, 0, 0, 0};
    for (size_t tile : tiles) {
        if (activeLayerOnly) ensureResident(source, tile);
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
    if (truth && truth->changed()) {
        truth.reset();
        rebuild();
    }
    device.setRenderTarget(nullptr);
    const double count = static_cast<double>(right - left) * static_cast<double>(bottom - top) * 255.0;
    return rhi::Color{static_cast<float>(sum[0] / count), static_cast<float>(sum[1] / count),
                      static_cast<float>(sum[2] / count), static_cast<float>(sum[3] / count)};
}

std::vector<uint8_t> Renderer::readLayer(rhi::Device& device, int64_t layerId) {
    const size_t index = layerIndex(layerId);
    if (index >= layers_.size()) return {};
    const SurfaceSize canvas = canvasSize();
    std::vector<uint8_t> out(static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height) * 4, 0);
    readLayerCanvas(device, layers_[index], out, nullptr);
    return out;
}

std::vector<uint8_t> Renderer::readFiltered(rhi::Device& device, int64_t layerId) {
    if (fillWorking()) advanceFill(device, true);
    const size_t index = layerIndex(layerId);
    if (index >= layers_.size() || layers_[index].kind == LayerKind::Group || layers_[index].kind == LayerKind::Mask) return {};
    const auto width = static_cast<size_t>(canvasSize().width);
    std::vector<uint8_t> out(width * static_cast<size_t>(canvasSize().height) * 4, 0);
    const TrueLayers truth(layers_, false);
    const DocumentVisibility visibility(layers_);
    const std::vector<ComposeNode> siblings = buildNodes(layers_[index].parent, nullptr);
    for (size_t tile = 0; tile < grid_.tileCount(); ++tile) {
        const int result = composeFiltered(device, tile, index, siblings);
        if (result < 0) continue;
        const rhi::Rect region = scratchRect(tile);
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<size_t>(region.width);
        tilePixels_.resize(w * static_cast<size_t>(region.height) * 4);
        if (!device.readRegion(*scratch_[result], region, tilePixels_.data())) continue;
        for (size_t y = 0; y < static_cast<size_t>(region.height); ++y) {
            const size_t at = ((static_cast<size_t>(rect.y) + y) * width + static_cast<size_t>(rect.x)) * 4;
            std::copy_n(tilePixels_.begin() + static_cast<std::ptrdiff_t>(y * w * 4), w * 4, out.begin() + static_cast<std::ptrdiff_t>(at));
        }
        trimLayers(device);
    }
    device.setRenderTarget(nullptr);
    return out;
}

std::vector<uint8_t> Renderer::readCanvas(rhi::Device& device) { return readCanvasImpl(device, false); }

std::vector<uint8_t> Renderer::readCanvasImpl(rhi::Device& device, bool native) {
    if (fillWorking()) advanceFill(device, true);
    compose(device);
    const SurfaceSize canvas = canvasSize();
    const auto width = static_cast<size_t>(canvas.width);
    const size_t bpp = native ? pixelBytes() : 4;
    std::vector<uint8_t> out(width * static_cast<size_t>(canvas.height) * bpp, 0);
    for (size_t tile = 0; tile < grid_.tileCount(); ++tile) {
        rhi::Texture* page = final_.has(tile) ? pageOf(cachePages_, final_.slot(tile)) : nullptr;
        if (page == nullptr) continue;
        const rhi::Rect region = slotRegion(final_.slot(tile), tile);
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<size_t>(region.width);
        if (native) {
            if (!readNative(device, *page, region, tilePixels_)) continue;
        } else {
            tilePixels_.resize(w * static_cast<size_t>(region.height) * 4);
            if (!device.readRegion(*page, region, tilePixels_.data())) continue;
        }
        for (size_t y = 0; y < static_cast<size_t>(region.height); ++y) {
            const size_t row = static_cast<size_t>(rect.y) + y;
            std::copy_n(tilePixels_.begin() + static_cast<std::ptrdiff_t>(y * w * bpp), w * bpp,
                        out.begin() + static_cast<std::ptrdiff_t>((row * width + static_cast<size_t>(rect.x)) * bpp));
        }
    }
    device.setRenderTarget(nullptr);
    return out;
}

std::vector<uint8_t> Renderer::readCanvas(rhi::Device& device, CanvasView view) {
    return readCanvasNativeOr8(device, view, false);
}

std::vector<uint8_t> Renderer::readCanvasNative(rhi::Device& device, CanvasView view) {
    return readCanvasNativeOr8(device, view, true);
}

std::vector<uint8_t> Renderer::readCanvasNativeOr8(rhi::Device& device, CanvasView view, bool native) {
    if (view == CanvasView::Display) return readCanvasImpl(device, native);
    // Ohne Solo und ohne Zwiebelhaut: Sichtbarkeit und Deckkraft laut Dokument, keine Einfärbung.
    struct Shown {
        bool visible;
        float opacity;
        bool tinted;
    };
    const auto wanted = [view](const TileLayer& layer) {
        if (view == CanvasView::Boundary) return layer.visible && !layer.tinted;
        return layer.docVisible && !(view == CanvasView::Preview && layer.privateLayer);
    };
    std::vector<Shown> shown;
    bool differs = false;
    for (const TileLayer& layer : layers_) {
        shown.push_back({layer.visible, layer.opacity, layer.tinted});
        const bool want = wanted(layer);
        differs = differs || want != layer.visible || layer.opacity != layer.docOpacity || layer.tinted;
    }
    const bool hidePaper = (view == CanvasView::Plain || view == CanvasView::Boundary) && backgroundVisible_ && paper_.image != 0 && paper_.visibility > 0.0f;
    if (!differs && !hidePaper) return readCanvasImpl(device, native);
    paperHidden_ = hidePaper;
    const auto recompose = [this] {
        markAll(belowDirty_);
        markAll(aboveDirty_);
        markAll(finalDirty_);
        fullRedraw_ = true;
    };
    for (TileLayer& layer : layers_) {
        layer.visible = wanted(layer);
        layer.opacity = layer.docOpacity;
        layer.tinted = false;
    }
    recompose();
    std::vector<uint8_t> out = readCanvasImpl(device, native);
    for (size_t i = 0; i < layers_.size(); ++i) {
        layers_[i].visible = shown[i].visible;
        layers_[i].opacity = shown[i].opacity;
        layers_[i].tinted = shown[i].tinted;
    }
    paperHidden_ = false;
    recompose();
    return out;
}

// --- Auswahl (Spec 06 §1) ----------------------------------------------------------

namespace {

/// Weichzeichnen einer 8-Bit-Maske mit drei Box-Durchgängen (nähert eine Gauß-Kurve), getrennt nach Zeilen und Spalten.
void blurMask(std::vector<uint8_t>& mask, int32_t width, int32_t height, float radius) {
    const int32_t r = std::max(1, static_cast<int32_t>(std::lround(radius / 1.73f)));  // 3 Durchgänge ≈ σ
    std::vector<float> line;
    std::vector<float> data(mask.begin(), mask.end());
    const auto pass = [&](int32_t count, int32_t length, size_t step, size_t stride) {
        line.resize(static_cast<size_t>(length));
        for (int32_t k = 0; k < count; ++k) {
            float* base = data.data() + static_cast<size_t>(k) * stride;
            for (int32_t i = 0; i < length; ++i) line[static_cast<size_t>(i)] = base[static_cast<size_t>(i) * step];
            float sum = 0.0f;
            // Rand: über die Kante hinaus wie der Randwert.
            for (int32_t i = -r; i <= r; ++i) sum += line[static_cast<size_t>(std::clamp(i, 0, length - 1))];
            const float scale = 1.0f / static_cast<float>(2 * r + 1);
            for (int32_t i = 0; i < length; ++i) {
                base[static_cast<size_t>(i) * step] = sum * scale;
                sum += line[static_cast<size_t>(std::min(i + r + 1, length - 1))] -
                       line[static_cast<size_t>(std::max(i - r, 0))];
            }
        }
    };
    for (int n = 0; n < 3; ++n) {
        pass(height, width, 1, static_cast<size_t>(width));
        pass(width, height, static_cast<size_t>(width), 1);
    }
    for (size_t i = 0; i < mask.size(); ++i) mask[i] = static_cast<uint8_t>(std::clamp(std::lround(data[i]), 0L, 255L));
}

}  // namespace

std::vector<uint8_t> Renderer::rasterizePolygon(const std::vector<float>& points) const {
    const SurfaceSize canvas = canvasSize();
    const auto width = static_cast<size_t>(canvas.width);
    std::vector<uint8_t> out(width * static_cast<size_t>(canvas.height), 0);
    const size_t n = points.size() / 2;
    if (n < 3) return out;
    constexpr int kSub = 4;  // Teilzeilen je Pixelzeile
    float top = points[1], bottom = points[1];
    for (size_t i = 0; i < n; ++i) {
        top = std::min(top, points[i * 2 + 1]);
        bottom = std::max(bottom, points[i * 2 + 1]);
    }
    const int32_t y0 = std::max(0, static_cast<int32_t>(std::floor(top)));
    const int32_t y1 = std::min(canvas.height, static_cast<int32_t>(std::ceil(bottom)) + 1);
    std::vector<float> coverage(width + 1);
    std::vector<float> xs;
    for (int32_t y = y0; y < y1; ++y) {
        std::fill(coverage.begin(), coverage.end(), 0.0f);
        bool any = false;
        for (int s = 0; s < kSub; ++s) {
            const float sy = static_cast<float>(y) + (static_cast<float>(s) + 0.5f) / kSub;
            xs.clear();
            for (size_t i = 0; i < n; ++i) {
                const float ax = points[i * 2], ay = points[i * 2 + 1];
                const float bx = points[((i + 1) % n) * 2], by = points[((i + 1) % n) * 2 + 1];
                if ((ay <= sy && by > sy) || (by <= sy && ay > sy)) xs.push_back(ax + (sy - ay) / (by - ay) * (bx - ax));
            }
            std::sort(xs.begin(), xs.end());
            // Gerade-Ungerade-Regel: Spannen zwischen Paaren, an den Enden anteilig.
            for (size_t k = 0; k + 1 < xs.size(); k += 2) {
                const float a = std::clamp(xs[k], 0.0f, static_cast<float>(width));
                const float b = std::clamp(xs[k + 1], 0.0f, static_cast<float>(width));
                if (b <= a) continue;
                any = true;
                const auto ia = static_cast<size_t>(a);
                const auto ib = static_cast<size_t>(b);
                if (ia == ib) {
                    coverage[ia] += (b - a) / kSub;
                    continue;
                }
                coverage[ia] += (static_cast<float>(ia + 1) - a) / kSub;
                for (size_t x = ia + 1; x < ib; ++x) coverage[x] += 1.0f / kSub;
                if (ib < width) coverage[ib] += (b - static_cast<float>(ib)) / kSub;
            }
        }
        if (!any) continue;
        uint8_t* row = out.data() + static_cast<size_t>(y) * width;
        for (size_t x = 0; x < width; ++x) row[x] = static_cast<uint8_t>(std::lround(std::clamp(coverage[x], 0.0f, 1.0f) * 255.0f));
    }
    return out;
}

void Renderer::select(rhi::Device* device, const DocumentCommand& command) {
    const SurfaceSize canvas = canvasSize();
    const size_t count = static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height);
    // Neuer Schritt: Stand davor für Rückgängig sichern; derselbe record rechnet vom selben Ausgangsstand neu.
    if (command.record == 0 || command.record != selectionRecord_) {
        if (command.record != 0) {
            selectionRecords_[command.record] =
                selection_.empty() ? std::vector<uint8_t>{} : PixelRecords::compress(selection_.data(), selection_.size());
        }
        selectionBase_ = selection_;
        selectionRecord_ = command.record;
    }
    const std::vector<uint8_t>& base = selectionBase_;
    // Form (0..255) mit der Auswahl davor verbinden: Hinzufügen = Maximum, Entfernen = abschwächen.
    const auto combine = [&](const std::vector<uint8_t>& shape) {
        std::vector<uint8_t> next(count, 0);
        for (size_t i = 0; i < count; ++i) {
            const int b = base.empty() ? 0 : base[i];
            next[i] = command.subtract ? static_cast<uint8_t>(b * (255 - shape[i]) / 255)
                                       : static_cast<uint8_t>(std::max<int>(b, shape[i]));
        }
        return next;
    };
    // Pixel einer Ebene (RGBA8 der ganzen Leinwand); leer ohne Gerät oder Ebene.
    const auto layerPixels = [&](int64_t id) {
        std::vector<uint8_t> rgba;
        const size_t index = layerIndex(id);
        if (device == nullptr || index >= layers_.size()) return rgba;
        rgba.assign(count * 4, 0);
        readLayerCanvas(*device, layers_[index], rgba, nullptr);
        return rgba;
    };

    std::vector<uint8_t> next;
    switch (command.selectionOp) {
        case SelectionOp::Polygon: {
            if (!command.points) break;
            const rhi::Transform2D toCanvas = layoutFor(lastSurface_.isEmpty() ? canvas : lastSurface_).inverse();
            std::vector<float> pts;
            pts.reserve(command.points->size());
            for (size_t i = 0; i + 1 < command.points->size(); i += 2) {
                const float x = (*command.points)[i], y = (*command.points)[i + 1];
                pts.push_back(toCanvas.mapX(x, y));
                pts.push_back(toCanvas.mapY(x, y));
            }
            next = combine(rasterizePolygon(pts));
            break;
        }
        case SelectionOp::Flood: {
            // Fläche in der aktiven Ebene (bzw. der Referenz-Ebene), wie ColorDrop.
            int64_t source = layers_[active_].id;
            for (const TileLayer& l : layers_) {
                if (l.reference && l.kind == LayerKind::Raster) source = l.id;
            }
            const std::vector<uint8_t> rgba = layerPixels(source);
            if (rgba.empty()) return;
            const rhi::Transform2D toCanvas = layoutFor(lastSurface_.isEmpty() ? canvas : lastSurface_).inverse();
            const auto cx = static_cast<int32_t>(std::floor(toCanvas.mapX(command.x, command.y)));
            const auto cy = static_cast<int32_t>(std::floor(toCanvas.mapY(command.x, command.y)));
            const FillMask fill = floodFill(rgba.data(), canvas.width, canvas.height, cx, cy, command.threshold);
            std::vector<uint8_t> shape(count, 0);
            for (size_t i = 0; i < fill.cells.size() && i < count; ++i) {
                shape[i] = fill.cells[i] == FillMask::kArea ? 255 : fill.cells[i] == FillMask::kEdge ? 128 : 0;
            }
            next = combine(shape);
            break;
        }
        case SelectionOp::Invert:
            next.assign(count, 255);
            if (!base.empty()) {
                for (size_t i = 0; i < count; ++i) next[i] = static_cast<uint8_t>(255 - base[i]);
            }
            break;
        case SelectionOp::Clear:
            break;
        case SelectionOp::All:
            next.assign(count, 255);
            break;
        case SelectionOp::Feather:
            next = base;
            if (!next.empty() && command.amount >= 0.5f) blurMask(next, canvas.width, canvas.height, command.amount);
            break;
        case SelectionOp::FromLayer: {
            const std::vector<uint8_t> rgba = layerPixels(command.target);
            if (rgba.empty()) return;
            std::vector<uint8_t> shape(count);
            for (size_t i = 0; i < count; ++i) shape[i] = rgba[i * 4 + 3];
            next = combine(shape);
            break;
        }
        case SelectionOp::Load:
            if (command.pixels && command.pixels->size() == count) next = *command.pixels;
            break;
    }
    // Nichts ausgewählt = keine Auswahl.
    if (std::none_of(next.begin(), next.end(), [](uint8_t v) { return v != 0; })) next.clear();
    selection_ = std::move(next);
    markSelectionChanged();
}

void Renderer::markSelectionChanged() {
    selectionDirty_ = true;
    fullRedraw_ = true;
}

bool Renderer::selectionTouches(size_t tile) const {
    if (selection_.empty()) return true;
    const rhi::Rect rect = grid_.tileRect(tile);
    const auto width = static_cast<size_t>(canvasSize().width);
    for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
        const uint8_t* row = selection_.data() + (static_cast<size_t>(rect.y) + y) * width + static_cast<size_t>(rect.x);
        for (size_t x = 0; x < static_cast<size_t>(rect.width); ++x) {
            if (row[x] != 0) return true;
        }
    }
    return false;
}

rhi::CompositeInput Renderer::selectionInput(size_t tile) const {
    if (selection_.empty() || !selectionTexture_) return {};
    return {selectionTexture_.get(), grid_.tileRect(tile)};
}

void Renderer::setSelectionVisibility(float visibility) {
    const float v = std::clamp(visibility, 0.0f, 1.0f);
    if (v == selectionVisibility_) return;
    selectionVisibility_ = v;
    if (!selection_.empty()) selectionDirty_ = true;
}

void Renderer::setWorkspaceColor(rhi::Color color) {
    if (color == workspaceColor_) return;
    workspaceColor_ = color;
    fullRedraw_ = true;
}

void Renderer::uploadSelection(rhi::Device& device) {
    if (!selectionDirty_) return;
    selectionDirty_ = false;
    if (selection_.empty()) {
        selectionTexture_.reset();
        selectionOverlay_.reset();
        return;
    }
    const SurfaceSize canvas = canvasSize();
    const rhi::TextureDesc desc{canvas.width, canvas.height, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest,
                                /* renderTarget = */ false};
    const rhi::TextureDesc overlayDesc{canvas.width, canvas.height, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear,
                                       /* renderTarget = */ false};
    // Maske als premultiplied Weiß (Alpha = Auswahlwert) und Streifen-Anzeige des nicht Ausgewählten.
    std::vector<uint8_t> rgba(selection_.size() * 4);
    std::vector<uint8_t> shade(selection_.size() * 4);
    const auto width = static_cast<size_t>(canvas.width);
    for (size_t i = 0; i < selection_.size(); ++i) {
        const uint8_t v = selection_[i];
        rgba[i * 4] = rgba[i * 4 + 1] = rgba[i * 4 + 2] = rgba[i * 4 + 3] = v;
        const auto x = static_cast<int32_t>(i % width), y = static_cast<int32_t>(i / width);
        const float a = selectionShade(x, y, v, selectionVisibility_);
        shade[i * 4] = shade[i * 4 + 1] = shade[i * 4 + 2] = static_cast<uint8_t>(std::lround(a * 20.0f));
        shade[i * 4 + 3] = static_cast<uint8_t>(std::lround(a * 255.0f));
    }
    if (!selectionTexture_ || !(selectionTexture_->desc() == desc)) selectionTexture_ = device.createTexture(desc, nullptr);
    if (!selectionOverlay_ || !(selectionOverlay_->desc() == overlayDesc)) {
        selectionOverlay_ = device.createTexture(overlayDesc, nullptr);
    }
    const rhi::Rect all{0.0f, 0.0f, static_cast<float>(canvas.width), static_cast<float>(canvas.height)};
    if (selectionTexture_) device.writeRegion(*selectionTexture_, all, rgba.data());
    if (selectionOverlay_) device.writeRegion(*selectionOverlay_, all, shade.data());
}

void Renderer::copySelection(rhi::Device& device, int64_t from, int64_t to) {
    if (selection_.empty()) {
        copyLayer(device, from, to);
        return;
    }
    const size_t src = layerIndex(from);
    const size_t dst = layerIndex(to);
    if (src >= layers_.size() || dst >= layers_.size() || src == dst) return;
    const auto width = static_cast<size_t>(canvasSize().width);
    for (size_t tile : layers_[src].allocatedTiles()) {
        if (!selectionTouches(tile)) continue;
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<size_t>(rect.width);
        tilePixels_.resize(w * static_cast<size_t>(rect.height) * 4);
        TileLayer& s = layers_[src];
        ensureResident(s, tile);
        if (!device.readRegion(*pageOf(layerPages_, s.slot(tile)), slotRegion(s.slot(tile), tile), tilePixels_.data())) {
            continue;
        }
        bool any = false;
        for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
            for (size_t x = 0; x < w; ++x) {
                const uint8_t sel = selection_[(static_cast<size_t>(rect.y) + y) * width + static_cast<size_t>(rect.x) + x];
                uint8_t* p = tilePixels_.data() + (y * w + x) * 4;
                for (int c = 0; c < 4; ++c) p[c] = static_cast<uint8_t>((p[c] * sel + 127) / 255);
                any = any || p[3] != 0;
            }
        }
        if (!any) continue;
        TileLayer& d = layers_[dst];
        prepareWrite(device, d, tile);
        device.writeRegion(*pageOf(layerPages_, d.slot(tile)), slotRegion(d.slot(tile), tile), tilePixels_.data());
        markLayerChanged(dst, tile);
    }
    thumbnailsDirty_.insert(to);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

// --- Transformieren (Spec 06 §2) ---------------------------------------------------

namespace {

/// Dreieck des Netzes: Ziel (Leinwand) und Quelle (Original).
struct MeshTriangle {
    float dx[3], dy[3];
    float sx[3], sy[3];
};

std::vector<MeshTriangle> meshTriangles(const TransformMesh& mesh) {
    std::vector<MeshTriangle> out;
    const int32_t cols = mesh.cols, rows = mesh.rows;
    if (cols < 1 || rows < 1 || mesh.points.size() != static_cast<size_t>((cols + 1) * (rows + 1) * 2)) return out;
    const auto node = [&](int32_t i, int32_t j, float& dx, float& dy, float& sx, float& sy) {
        const size_t k = static_cast<size_t>(j * (cols + 1) + i) * 2;
        dx = mesh.points[k];
        dy = mesh.points[k + 1];
        sx = mesh.source.x + mesh.source.width * static_cast<float>(i) / static_cast<float>(cols);
        sy = mesh.source.y + mesh.source.height * static_cast<float>(j) / static_cast<float>(rows);
    };
    for (int32_t j = 0; j < rows; ++j) {
        for (int32_t i = 0; i < cols; ++i) {
            MeshTriangle a, b;
            float px[4], py[4], qx[4], qy[4];
            node(i, j, px[0], py[0], qx[0], qy[0]);
            node(i + 1, j, px[1], py[1], qx[1], qy[1]);
            node(i + 1, j + 1, px[2], py[2], qx[2], qy[2]);
            node(i, j + 1, px[3], py[3], qx[3], qy[3]);
            const int ta[3] = {0, 1, 2}, tb[3] = {0, 2, 3};
            for (int k = 0; k < 3; ++k) {
                a.dx[k] = px[ta[k]]; a.dy[k] = py[ta[k]]; a.sx[k] = qx[ta[k]]; a.sy[k] = qy[ta[k]];
                b.dx[k] = px[tb[k]]; b.dy[k] = py[tb[k]]; b.sx[k] = qx[tb[k]]; b.sy[k] = qy[tb[k]];
            }
            out.push_back(a);
            out.push_back(b);
        }
    }
    return out;
}

rhi::Rect meshBounds(const TransformMesh& mesh) {
    if (mesh.points.size() < 2) return {};
    float x0 = mesh.points[0], x1 = x0, y0 = mesh.points[1], y1 = y0;
    for (size_t i = 0; i + 1 < mesh.points.size(); i += 2) {
        x0 = std::min(x0, mesh.points[i]);
        x1 = std::max(x1, mesh.points[i]);
        y0 = std::min(y0, mesh.points[i + 1]);
        y1 = std::max(y1, mesh.points[i + 1]);
    }
    return {std::floor(x0) - 2, std::floor(y0) - 2, std::ceil(x1) - std::floor(x0) + 4, std::ceil(y1) - std::floor(y0) + 4};
}

/// Rastert das Netz in den Ausschnitt area (Leinwandpixel) von out (RGBA8 des Ausschnitts) und legt die Proben über
/// den vorhandenen Inhalt. channelOnly: nur Alpha (Auswahl), dann ist out 1 Byte je Pixel.
void rasterizeMesh(const std::vector<MeshTriangle>& triangles, const Sampler& sampler, int interpolation,
                   const rhi::Rect& area, std::vector<uint8_t>& out, bool alphaOnly) {
    const auto ax = static_cast<int32_t>(area.x), ay = static_cast<int32_t>(area.y);
    const auto aw = static_cast<int32_t>(area.width), ah = static_cast<int32_t>(area.height);
    std::vector<uint8_t> done(static_cast<size_t>(aw) * static_cast<size_t>(ah), 0);
    float s[4];
    for (const MeshTriangle& t : triangles) {
        const float area2 = (t.dx[1] - t.dx[0]) * (t.dy[2] - t.dy[0]) - (t.dx[2] - t.dx[0]) * (t.dy[1] - t.dy[0]);
        if (std::abs(area2) < 1e-6f) continue;
        const auto minX = std::max(ax, static_cast<int32_t>(std::floor(std::min({t.dx[0], t.dx[1], t.dx[2]}))));
        const auto maxX = std::min(ax + aw - 1, static_cast<int32_t>(std::ceil(std::max({t.dx[0], t.dx[1], t.dx[2]}))));
        const auto minY = std::max(ay, static_cast<int32_t>(std::floor(std::min({t.dy[0], t.dy[1], t.dy[2]}))));
        const auto maxY = std::min(ay + ah - 1, static_cast<int32_t>(std::ceil(std::max({t.dy[0], t.dy[1], t.dy[2]}))));
        constexpr float kEps = -1e-4f;
        for (int32_t y = minY; y <= maxY; ++y) {
            for (int32_t x = minX; x <= maxX; ++x) {
                const size_t local = static_cast<size_t>(y - ay) * static_cast<size_t>(aw) + static_cast<size_t>(x - ax);
                if (done[local]) continue;
                const float px = static_cast<float>(x) + 0.5f, py = static_cast<float>(y) + 0.5f;
                const float w0 = ((t.dx[1] - px) * (t.dy[2] - py) - (t.dx[2] - px) * (t.dy[1] - py)) / area2;
                const float w1 = ((t.dx[2] - px) * (t.dy[0] - py) - (t.dx[0] - px) * (t.dy[2] - py)) / area2;
                const float w2 = 1.0f - w0 - w1;
                if (w0 < kEps || w1 < kEps || w2 < kEps) continue;
                done[local] = 1;
                const float sx = w0 * t.sx[0] + w1 * t.sx[1] + w2 * t.sx[2];
                const float sy = w0 * t.sy[0] + w1 * t.sy[1] + w2 * t.sy[2];
                sampler.sample(sx, sy, interpolation, s);
                if (alphaOnly) {
                    // Die Auswahl selbst: Wert im Alpha-Kanal der Probe.
                    out[local] = static_cast<uint8_t>(std::lround(std::clamp(s[3], 0.0f, 255.0f)));
                    continue;
                }
                if (s[3] <= 0.0f) continue;
                uint8_t* d = out.data() + local * 4;
                const float keep = 1.0f - s[3] / 255.0f;  // Normal über den Rest
                for (int c = 0; c < 4; ++c) {
                    d[c] = static_cast<uint8_t>(std::lround(std::clamp(s[c] + static_cast<float>(d[c]) * keep, 0.0f, 255.0f)));
                }
            }
        }
    }
}

}  // namespace

void Renderer::transformBegin(rhi::Device& device, const std::vector<int64_t>& layers) {
    if (transform_) transformCancel(device);
    TransformSession session;
    const SurfaceSize canvas = canvasSize();
    const size_t count = static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height);
    float x0 = static_cast<float>(canvas.width), y0 = static_cast<float>(canvas.height), x1 = 0, y1 = 0;
    for (int64_t id : layers) {
        const size_t index = layerIndex(id);
        if (index >= layers_.size() || layers_[index].kind == LayerKind::Group) continue;
        TransformSession::Target target;
        target.id = id;
        target.original.assign(count * 4, 0);
        target.empty.assign(grid_.tileCount(), true);
        readLayerCanvas(device, layers_[index], target.original, &target.empty);
        // Inhalt (in der Auswahl) für den Rahmen.
        const auto width = static_cast<size_t>(canvas.width);
        for (size_t tile : layers_[index].allocatedTiles()) {
            const rhi::Rect r = grid_.tileRect(tile);
            for (size_t y = static_cast<size_t>(r.y); y < static_cast<size_t>(r.y + r.height); ++y) {
                for (size_t x = static_cast<size_t>(r.x); x < static_cast<size_t>(r.x + r.width); ++x) {
                    const size_t i = y * width + x;
                    if (target.original[i * 4 + 3] == 0 || (!selection_.empty() && selection_[i] == 0)) continue;
                    x0 = std::min(x0, static_cast<float>(x));
                    y0 = std::min(y0, static_cast<float>(y));
                    x1 = std::max(x1, static_cast<float>(x + 1));
                    y1 = std::max(y1, static_cast<float>(y + 1));
                }
            }
        }
        session.targets.push_back(std::move(target));
    }
    session.selection = selection_;
    session.bounds = x1 > x0 ? rhi::Rect{x0, y0, x1 - x0, y1 - y0} : rhi::Rect{};
    transform_ = std::move(session);
    device.setRenderTarget(nullptr);
}

void Renderer::transformUpdate(rhi::Device& device, const TransformMesh& mesh) {
    if (!transform_) return;
    TransformSession& session = *transform_;
    const SurfaceSize canvas = canvasSize();
    const auto width = static_cast<size_t>(canvas.width);
    const std::vector<MeshTriangle> triangles = meshTriangles(mesh);
    const rhi::Rect dest = rhi::intersect(meshBounds(mesh), {0, 0, static_cast<float>(canvas.width), static_cast<float>(canvas.height)});
    // Betroffen: bisher beschriebene Tiles, der Ursprung des Inhalts und das neue Ziel.
    std::set<size_t> tiles(session.written.begin(), session.written.end());
    for (size_t t : grid_.tilesIn(session.bounds)) tiles.insert(t);
    for (size_t t : grid_.tilesIn(dest)) tiles.insert(t);
    const uint8_t* sel = session.selection.empty() ? nullptr : session.selection.data();
    for (TransformSession::Target& target : session.targets) {
        const size_t index = layerIndex(target.id);
        if (index >= layers_.size()) continue;
        const Sampler sampler{target.original.data(), sel, canvas.width, canvas.height};
        std::vector<uint8_t> canvasTile;
        for (size_t tile : tiles) {
            const rhi::Rect rect = grid_.tileRect(tile);
            const auto w = static_cast<size_t>(rect.width), h = static_cast<size_t>(rect.height);
            // Rest: was nicht transformiert wird (außerhalb der Auswahl), dann das Netz darüber.
            canvasTile.assign(w * h * 4, 0);
            if (sel != nullptr) {
                for (size_t y = 0; y < h; ++y) {
                    for (size_t x = 0; x < w; ++x) {
                        const size_t i = (static_cast<size_t>(rect.y) + y) * width + static_cast<size_t>(rect.x) + x;
                        const int keep = 255 - sel[i];
                        for (int c = 0; c < 4; ++c) {
                            canvasTile[(y * w + x) * 4 + c] = static_cast<uint8_t>((target.original[i * 4 + c] * keep + 127) / 255);
                        }
                    }
                }
            }
            if (!rhi::intersect(rect, dest).isEmpty()) {
                rasterizeMesh(triangles, sampler, mesh.interpolation, rect, canvasTile, false);
            }
            // In die Ebene (ganz leer = Tile freigeben).
            TileLayer& layer = layers_[index];
            const bool any = std::any_of(canvasTile.begin(), canvasTile.end(), [](uint8_t v) { return v != 0; });
            if (!any) {
                dropTile(layer, tile);
            } else {
                prepareWrite(device, layer, tile);
                device.writeRegion(*pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile), canvasTile.data());
            }
            markLayerChanged(index, tile);
            session.written.insert(tile);
        }
        thumbnailsDirty_.insert(target.id);
    }
    // Die Auswahl wandert mit.
    if (!session.selection.empty()) {
        std::vector<uint8_t> moved(session.selection.size(), 0);
        // Auswahl als Alpha-Bild abtasten: RGBA mit Alpha = Auswahl.
        std::vector<uint8_t> asRgba(session.selection.size() * 4);
        for (size_t i = 0; i < session.selection.size(); ++i) {
            asRgba[i * 4] = asRgba[i * 4 + 1] = asRgba[i * 4 + 2] = asRgba[i * 4 + 3] = session.selection[i];
        }
        const Sampler maskSampler{asRgba.data(), nullptr, canvas.width, canvas.height};
        rasterizeMesh(triangles, maskSampler, 1, {0, 0, static_cast<float>(canvas.width), static_cast<float>(canvas.height)},
                      moved, true);
        if (std::none_of(moved.begin(), moved.end(), [](uint8_t v) { return v != 0; })) moved.clear();
        selection_ = std::move(moved);
        markSelectionChanged();
    }
    session.updated = true;
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

void Renderer::transformCommit(uint64_t record) {
    if (!transform_) return;
    TransformSession& session = *transform_;
    // Rückgängig: Inhalt davor aller beschriebenen Tiles aus den Originalen, dazu die Auswahl davor.
    std::vector<TileSnapshot> before;
    const auto stride = static_cast<size_t>(canvasSize().width) * 4;
    for (const TransformSession::Target& target : session.targets) {
        for (size_t tile : session.written) {
            TileSnapshot snapshot;
            snapshot.layerId = target.id;
            snapshot.tile = tile;
            snapshot.empty = target.empty[tile];
            if (!snapshot.empty) {
                const rhi::Rect rect = grid_.tileRect(tile);
                const auto w = static_cast<size_t>(rect.width);
                std::vector<uint8_t> pixels(w * static_cast<size_t>(rect.height) * 4);
                for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
                    std::copy_n(target.original.begin() +
                                    static_cast<std::ptrdiff_t>((static_cast<size_t>(rect.y) + y) * stride + static_cast<size_t>(rect.x) * 4),
                                w * 4, pixels.begin() + static_cast<std::ptrdiff_t>(y * w * 4));
                }
                snapshot.data = PixelRecords::compress(pixels.data(), pixels.size());
            }
            before.push_back(std::move(snapshot));
        }
    }
    if (record != 0 && session.updated) {
        records_.put(record, std::move(before));
        if (!session.selection.empty()) {
            selectionRecords_[record] = PixelRecords::compress(session.selection.data(), session.selection.size());
        }
    }
    transform_.reset();
}

void Renderer::transformCancel(rhi::Device& device) {
    if (!transform_) return;
    TransformSession& session = *transform_;
    for (const TransformSession::Target& target : session.targets) {
        const size_t index = layerIndex(target.id);
        if (index >= layers_.size()) continue;
        for (size_t tile : session.written) writeCanvasTile(device, index, tile, target.original);
        thumbnailsDirty_.insert(target.id);
    }
    if (session.updated) {
        selection_ = session.selection;
        markSelectionChanged();
    }
    transform_.reset();
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

// --- Anpassungen (Spec 07) ---------------------------------------------------------

void Renderer::adjustBegin(rhi::Device& device, int64_t layer, bool pen) {
    if (adjust_) adjustCancel(device);
    const size_t index = layerIndex(layer);
    if (index >= layers_.size() || layers_[index].kind == LayerKind::Group) return;
    AdjustSession session;
    session.layer = layer;
    session.pen = pen;
    const SurfaceSize canvas = canvasSize();
    const size_t count = static_cast<size_t>(canvas.width) * static_cast<size_t>(canvas.height);
    session.half = deepColor();
    session.empty.assign(grid_.tileCount(), true);
    session.pixels([&](auto& original, auto& filtered) {
        original.assign(count * 4, 0);
        readLayerCanvas(device, layers_[index], original, &session.empty);
        filtered = original;
    });
    if (pen) session.mask.assign(count, 0);
    // Rahmen des Inhalts: nur dort (und in der Reichweite von Weichzeichnern) wird gerechnet.
    const auto width = static_cast<size_t>(canvas.width);
    float x0 = static_cast<float>(canvas.width), y0 = static_cast<float>(canvas.height), x1 = 0, y1 = 0;
    for (size_t tile : layers_[index].allocatedTiles()) {
        const rhi::Rect r = grid_.tileRect(tile);
        for (size_t y = static_cast<size_t>(r.y); y < static_cast<size_t>(r.y + r.height); ++y) {
            for (size_t x = static_cast<size_t>(r.x); x < static_cast<size_t>(r.x + r.width); ++x) {
                const size_t alpha = (y * width + x) * 4 + 3;
                if (session.half ? session.original16[alpha] == 0 : session.original[alpha] == 0) continue;
                x0 = std::min(x0, static_cast<float>(x));
                y0 = std::min(y0, static_cast<float>(y));
                x1 = std::max(x1, static_cast<float>(x + 1));
                y1 = std::max(y1, static_cast<float>(y + 1));
            }
        }
    }
    session.content = x1 > x0 ? rhi::Rect{x0, y0, x1 - x0, y1 - y0} : rhi::Rect{};
    adjust_ = std::move(session);
    device.setRenderTarget(nullptr);
}

void Renderer::adjustSet(rhi::Device& device, const AdjustParams& params) {
    if (!adjust_) return;
    AdjustSession& s = *adjust_;
    const SurfaceSize canvas = canvasSize();
    const rhi::Rect all{0, 0, static_cast<float>(canvas.width), static_cast<float>(canvas.height)};
    const rhi::Rect before = s.region;
    s.params = params;
    if (params.kind == AdjustKind::Liquify) {
        s.region = s.fieldBounds;  // nur die Menge kann sich geändert haben
    } else {
        if (s.fieldWidth != 0) {
            s.fieldX.clear();
            s.fieldY.clear();
            s.fieldWidth = s.fieldHeight = 0;
            s.fieldBounds = {};
        }
        const bool covers = adjustCoversCanvas(params);
        s.region = covers ? all : s.content.isEmpty() ? rhi::Rect{} : rhi::intersect(inflate(s.content, adjustReach(params)), all);
    }
    // Gefiltertes Bild immer vom Original; außerhalb des Bereichs gleich dem Original.
    if (!before.isEmpty()) {
        const auto w = static_cast<size_t>(canvas.width);
        for (auto y = static_cast<size_t>(before.y); y < static_cast<size_t>(before.y + before.height); ++y) {
            const size_t i = (y * w + static_cast<size_t>(before.x)) * 4;
            s.pixels([&](auto& original, auto& filtered) {
                std::copy_n(original.begin() + static_cast<std::ptrdiff_t>(i), static_cast<size_t>(before.width) * 4,
                            filtered.begin() + static_cast<std::ptrdiff_t>(i));
            });
        }
    }
    if (!s.region.isEmpty()) {
        if (params.kind == AdjustKind::Liquify) {
            liquifyRender(s.region);
        } else {
            s.pixels([&](auto& original, auto& filtered) {
                applyAdjustment(original, filtered, canvas.width, canvas.height, s.region, params);
            });
        }
    }
    s.updated = true;
    adjustWrite(device, rhi::unite(before, s.region));
}

void Renderer::adjustPaint(rhi::Device& device, const std::vector<float>& points, float radius, float opacity) {
    if (adjust_ && adjust_->params.kind == AdjustKind::Liquify) {
        liquifyPaint(device, points, radius);
        return;
    }
    if (!adjust_ || !adjust_->pen || points.size() < 2) return;
    AdjustSession& s = *adjust_;
    const SurfaceSize canvas = canvasSize();
    const auto w = static_cast<size_t>(canvas.width);
    const float r = std::max(1.0f, radius);
    const float strength = std::clamp(opacity, 0.0f, 1.0f);
    rhi::Rect touched;
    // Runde, weiche Dabs entlang der Punkte (Abstand ein Viertel des Radius); die Maske nimmt das Maximum.
    std::vector<float> dabs;
    for (size_t i = 0; i + 1 < points.size(); i += 2) {
        if (i >= 2) {
            const float px = points[i - 2], py = points[i - 1];
            const float d = std::hypot(points[i] - px, points[i + 1] - py);
            const int steps = static_cast<int>(d / (r * 0.25f));
            for (int k = 1; k < steps; ++k) {
                const float t = static_cast<float>(k) / static_cast<float>(steps);
                dabs.push_back(px + (points[i] - px) * t);
                dabs.push_back(py + (points[i + 1] - py) * t);
            }
        }
        dabs.push_back(points[i]);
        dabs.push_back(points[i + 1]);
    }
    for (size_t i = 0; i + 1 < dabs.size(); i += 2) {
        const float cx = dabs[i], cy = dabs[i + 1];
        const rhi::Rect box = rhi::intersect({cx - r - 1, cy - r - 1, 2 * r + 2, 2 * r + 2},
                                             {0, 0, static_cast<float>(canvas.width), static_cast<float>(canvas.height)});
        if (box.isEmpty()) continue;
        touched = rhi::unite(touched, box);
        for (auto y = static_cast<int32_t>(box.y); y < static_cast<int32_t>(box.y + box.height); ++y) {
            for (auto x = static_cast<int32_t>(box.x); x < static_cast<int32_t>(box.x + box.width); ++x) {
                const float d = std::hypot(static_cast<float>(x) + 0.5f - cx, static_cast<float>(y) + 0.5f - cy) / r;
                if (d >= 1.0f) continue;
                const float v = std::clamp((1.0f - d) * 2.0f, 0.0f, 1.0f) * strength;  // weicher Rand außen
                uint8_t& m = s.mask[static_cast<size_t>(y) * w + static_cast<size_t>(x)];
                m = std::max<uint8_t>(m, static_cast<uint8_t>(std::lround(v * 255.0f)));
            }
        }
    }
    s.updated = true;
    adjustWrite(device, touched);
}

void Renderer::adjustPreview(rhi::Device& device, bool showOriginal) {
    if (!adjust_ || adjust_->showOriginal == showOriginal) return;
    adjust_->showOriginal = showOriginal;
    adjustWrite(device, adjust_->region);
}

void Renderer::adjustWrite(rhi::Device& device, const rhi::Rect& area) {
    if (!adjust_ || area.isEmpty()) return;
    AdjustSession& s = *adjust_;
    const size_t index = layerIndex(s.layer);
    if (index >= layers_.size()) return;
    const auto width = static_cast<size_t>(canvasSize().width);
    std::vector<uint8_t> deepPixels;  // 16-Bit-Leinwand: Halbfloat-Bytes des Tiles
    for (size_t tile : grid_.tilesIn(area)) {
        const rhi::Rect rect = grid_.tileRect(tile);
        const auto w = static_cast<size_t>(rect.width), h = static_cast<size_t>(rect.height);
        tilePixels_.resize(w * h * 4);
        deepPixels.resize(s.half ? w * h * 4 * sizeof(uint16_t) : 0);
        bool any = false;
        for (size_t y = 0; y < h; ++y) {
            for (size_t x = 0; x < w; ++x) {
                const size_t px = (static_cast<size_t>(rect.y) + y) * width + static_cast<size_t>(rect.x) + x;
                float weight = s.showOriginal ? 0.0f : 1.0f;
                if (s.pen) weight *= static_cast<float>(s.mask[px]) / 255.0f;
                if (!selection_.empty()) weight *= static_cast<float>(selection_[px]) / 255.0f;
                if (s.half) {
                    uint16_t d[4];
                    for (int c = 0; c < 4; ++c) {
                        const float o = halfToFloat(s.original16[px * 4 + c]);
                        d[c] = floatToHalf(o + (halfToFloat(s.filtered16[px * 4 + c]) - o) * weight);
                    }
                    std::memcpy(deepPixels.data() + (y * w + x) * sizeof(d), d, sizeof(d));
                    any = any || d[3] != 0;
                    continue;
                }
                uint8_t* d = tilePixels_.data() + (y * w + x) * 4;
                for (int c = 0; c < 4; ++c) {
                    const float o = s.original[px * 4 + c];
                    d[c] = static_cast<uint8_t>(std::lround(o + (static_cast<float>(s.filtered[px * 4 + c]) - o) * weight));
                }
                any = any || d[3] != 0;
            }
        }
        TileLayer& layer = layers_[index];
        if (!any) {
            dropTile(layer, tile);
        } else {
            prepareWrite(device, layer, tile);
            writeNative(device, *pageOf(layerPages_, layer.slot(tile)), slotRegion(layer.slot(tile), tile),
                        s.half ? deepPixels : tilePixels_);
        }
        markLayerChanged(index, tile);
        s.written.insert(tile);
    }
    thumbnailsDirty_.insert(s.layer);
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
}

namespace {

uint32_t liquifyHash(int32_t x, int32_t y) {
    uint32_t v = static_cast<uint32_t>(x) * 374761393u + static_cast<uint32_t>(y) * 668265263u;
    v = (v ^ (v >> 13)) * 1274126177u;
    return v ^ (v >> 16);
}

}  // namespace

void Renderer::liquifyPaint(rhi::Device& device, const std::vector<float>& points, float radius) {
    AdjustSession& s = *adjust_;
    if (points.size() < 2) {
        s.lastLiquify = {-1e9f, -1e9f};  // Strich zu Ende
        return;
    }
    const SurfaceSize canvas = canvasSize();
    if (s.fieldWidth == 0) {
        s.fieldWidth = (canvas.width + 1) / 2;
        s.fieldHeight = (canvas.height + 1) / 2;
        const size_t cells = static_cast<size_t>(s.fieldWidth) * static_cast<size_t>(s.fieldHeight);
        s.fieldX.assign(cells, 0.0f);
        s.fieldY.assign(cells, 0.0f);
    }
    const int mode = static_cast<int>(std::lround(s.params.v[0]));
    const float pressure = std::clamp(s.params.v[1], 0.0f, 1.0f);
    const float distortion = std::clamp(s.params.v[2], 0.0f, 1.0f);
    const float r = std::max(2.0f, radius);
    // Dabs im Abstand eines Viertels des Radius; ein neuer Aufruf setzt den Strich fort, wenn er nah genug beginnt.
    std::vector<float> dabs;
    Offset2 previous = s.lastLiquify;
    if (std::hypot(points[0] - previous.x, points[1] - previous.y) > r * 4) previous = {points[0], points[1]};
    for (size_t i = 0; i + 1 < points.size(); i += 2) {
        const float d = std::hypot(points[i] - previous.x, points[i + 1] - previous.y);
        const int steps = std::max(1, static_cast<int>(std::ceil(d / (r * 0.25f))));
        for (int k = 1; k <= steps; ++k) {
            const float t = static_cast<float>(k) / static_cast<float>(steps);
            dabs.push_back(previous.x + (points[i] - previous.x) * t);
            dabs.push_back(previous.y + (points[i + 1] - previous.y) * t);
        }
        previous = {points[i], points[i + 1]};
    }
    Offset2 last = s.lastLiquify;
    if (std::hypot(dabs[0] - last.x, dabs[1] - last.y) > r * 4) last = {points[0], points[1]};
    const auto fw = static_cast<size_t>(s.fieldWidth);
    rhi::Rect touched;
    for (size_t i = 0; i + 1 < dabs.size(); i += 2) {
        const float cx = dabs[i], cy = dabs[i + 1];
        float mx = cx - last.x, my = cy - last.y;
        last = {cx, cy};
        const float moved = std::hypot(mx, my);
        const float dirX = moved > 1e-4f ? mx / moved : 1.0f, dirY = moved > 1e-4f ? my / moved : 0.0f;
        if (mode == 0 && moved <= 1e-4f) continue;  // Schieben braucht Bewegung
        // Feldzellen im Kreis (Zellmitte in Leinwandpixeln: 2·i + 1).
        const auto fx0 = std::max<int32_t>(0, static_cast<int32_t>((cx - r) / 2) - 1);
        const auto fy0 = std::max<int32_t>(0, static_cast<int32_t>((cy - r) / 2) - 1);
        const auto fx1 = std::min<int32_t>(s.fieldWidth, static_cast<int32_t>((cx + r) / 2) + 2);
        const auto fy1 = std::min<int32_t>(s.fieldHeight, static_cast<int32_t>((cy + r) / 2) + 2);
        for (int32_t fy = fy0; fy < fy1; ++fy) {
            for (int32_t fx = fx0; fx < fx1; ++fx) {
                const float px = static_cast<float>(fx) * 2 + 1, py = static_cast<float>(fy) * 2 + 1;
                const float dist = std::hypot(px - cx, py - cy) / r;
                if (dist >= 1.0f) continue;
                const float smooth = 1.0f - dist * dist;
                float f = smooth * smooth;  // weicher Abfall zum Rand
                if (distortion > 0) {
                    const float noise = static_cast<float>(liquifyHash(fx, fy) & 0xFFFF) / 65535.0f;
                    f *= 1.0f + distortion * (noise * 2.0f - 1.0f);
                }
                const size_t cell = static_cast<size_t>(fy) * fw + static_cast<size_t>(fx);
                float& dx = s.fieldX[cell];
                float& dy = s.fieldY[cell];
                // Abgetastete Stelle q = p + d; die Modi verschieben q (Ausgabe(p) = Original(q)).
                const float qx = px + dx - cx, qy = py + dy - cy;
                switch (mode) {
                    case 0:  // Schieben: Inhalt folgt dem Finger
                        dx -= mx * f * pressure;
                        dy -= my * f * pressure;
                        break;
                    case 1:
                    case 2: {  // Wirbel links bzw. rechts
                        const float angle = (mode == 1 ? 1.0f : -1.0f) * 0.12f * pressure * f;
                        const float cs = std::cos(angle), sn = std::sin(angle);
                        dx = cx + qx * cs - qy * sn - px;
                        dy = cy + qx * sn + qy * cs - py;
                        break;
                    }
                    case 3:  // Zusammenziehen: von weiter außen abtasten
                    case 4: {  // Ausdehnen: von weiter innen abtasten
                        const float k = (mode == 3 ? 1.0f : -1.0f) * 0.06f * pressure * f;
                        dx += qx * k;
                        dy += qy * k;
                        break;
                    }
                    case 5: {  // Kristalle: zufällige Versätze je Zelle
                        const uint32_t h = liquifyHash(fx * 7 + 3, fy * 13 + static_cast<int32_t>(i));
                        const float ax = static_cast<float>(h & 0xFFFF) / 65535.0f - 0.5f;
                        const float ay = static_cast<float>(h >> 16) / 65535.0f - 0.5f;
                        dx += ax * r * 0.08f * pressure * f;
                        dy += ay * r * 0.08f * pressure * f;
                        break;
                    }
                    case 6: {  // Kante: quer zur Strichrichtung zusammenziehen
                        const float across = -qx * dirY + qy * dirX;
                        const float k = 0.06f * pressure * f;
                        dx += -dirY * across * k;
                        dy += dirX * across * k;
                        break;
                    }
                    default: {  // Rekonstruieren: zurück zum Original
                        const float k = 1.0f - std::clamp(0.15f * pressure * f, 0.0f, 1.0f);
                        dx *= k;
                        dy *= k;
                        break;
                    }
                }
            }
        }
        touched = rhi::unite(touched, {cx - r - 2, cy - r - 2, 2 * r + 4, 2 * r + 4});
    }
    s.lastLiquify = last;
    const rhi::Rect all{0, 0, static_cast<float>(canvas.width), static_cast<float>(canvas.height)};
    touched = rhi::intersect(touched, all);
    if (touched.isEmpty()) return;
    s.fieldBounds = rhi::unite(s.fieldBounds, touched);
    s.region = s.fieldBounds;
    liquifyRender(touched);
    s.updated = true;
    adjustWrite(device, touched);
}

void Renderer::liquifyRender(const rhi::Rect& area) {
    if (!adjust_ || area.isEmpty()) return;
    AdjustSession& s = *adjust_;
    const SurfaceSize canvas = canvasSize();
    const int32_t w = canvas.width, h = canvas.height;
    const float amount = std::clamp(s.params.v[3], 0.0f, 1.0f);
    const auto x0 = std::max<int32_t>(0, static_cast<int32_t>(area.x));
    const auto y0 = std::max<int32_t>(0, static_cast<int32_t>(area.y));
    const auto x1 = std::min<int32_t>(w, static_cast<int32_t>(std::ceil(area.x + area.width)));
    const auto y1 = std::min<int32_t>(h, static_cast<int32_t>(std::ceil(area.y + area.height)));
    const auto fieldAt = [&](float fx, float fy, float& ox, float& oy) {
        ox = oy = 0;
        if (s.fieldWidth == 0) return;
        const auto ix = static_cast<int32_t>(std::floor(fx)), iy = static_cast<int32_t>(std::floor(fy));
        const float tx = fx - static_cast<float>(ix), ty = fy - static_cast<float>(iy);
        for (int k = 0; k < 4; ++k) {
            const int32_t cx = std::clamp(ix + (k & 1), 0, s.fieldWidth - 1);
            const int32_t cy = std::clamp(iy + (k >> 1), 0, s.fieldHeight - 1);
            const float wt = ((k & 1) ? tx : 1 - tx) * ((k >> 1) ? ty : 1 - ty);
            const size_t cell = static_cast<size_t>(cy) * static_cast<size_t>(s.fieldWidth) + static_cast<size_t>(cx);
            ox += s.fieldX[cell] * wt;
            oy += s.fieldY[cell] * wt;
        }
    };
    for (int32_t y = y0; y < y1; ++y) {
        for (int32_t x = x0; x < x1; ++x) {
            float ox, oy;
            fieldAt((static_cast<float>(x) + 0.5f) / 2 - 0.5f, (static_cast<float>(y) + 0.5f) / 2 - 0.5f, ox, oy);
            // Original bilinear an p + Feld·Menge (außerhalb transparent).
            const float sx = static_cast<float>(x) + ox * amount, sy = static_cast<float>(y) + oy * amount;
            const auto ix = static_cast<int32_t>(std::floor(sx)), iy = static_cast<int32_t>(std::floor(sy));
            const float tx = sx - static_cast<float>(ix), ty = sy - static_cast<float>(iy);
            float out[4] = {0, 0, 0, 0};
            for (int k = 0; k < 4; ++k) {
                const int32_t px = ix + (k & 1), py = iy + (k >> 1);
                if (px < 0 || py < 0 || px >= w || py >= h) continue;
                const float wt = ((k & 1) ? tx : 1 - tx) * ((k >> 1) ? ty : 1 - ty);
                const size_t i = (static_cast<size_t>(py) * static_cast<size_t>(w) + static_cast<size_t>(px)) * 4;
                for (int c = 0; c < 4; ++c) {
                    out[c] += (s.half ? halfToFloat(s.original16[i + c]) : static_cast<float>(s.original[i + c])) * wt;
                }
            }
            const size_t o = (static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)) * 4;
            if (s.half) {
                for (int c = 0; c < 4; ++c) s.filtered16[o + c] = floatToHalf(std::clamp(out[c], 0.0f, 1.0f));
                continue;
            }
            for (int c = 0; c < 4; ++c) s.filtered[o + c] = static_cast<uint8_t>(std::lround(std::clamp(out[c], 0.0f, 255.0f)));
        }
    }
}

void Renderer::adjustCommit(uint64_t record) {
    if (!adjust_) return;
    AdjustSession& s = *adjust_;
    if (record != 0 && s.updated && !s.written.empty()) {
        std::vector<TileSnapshot> before;
        const auto stride = static_cast<size_t>(canvasSize().width) * 4;
        for (size_t tile : s.written) {
            TileSnapshot snapshot;
            snapshot.layerId = s.layer;
            snapshot.tile = tile;
            snapshot.empty = s.empty[tile];
            if (!snapshot.empty) {
                const rhi::Rect rect = grid_.tileRect(tile);
                const auto w = static_cast<size_t>(rect.width);
                const size_t channel = s.half ? sizeof(uint16_t) : sizeof(uint8_t);
                std::vector<uint8_t> pixels(w * static_cast<size_t>(rect.height) * 4 * channel);
                s.pixels([&](auto& original, auto&) {
                    for (size_t y = 0; y < static_cast<size_t>(rect.height); ++y) {
                        std::memcpy(pixels.data() + y * w * 4 * channel,
                                    original.data() + (static_cast<size_t>(rect.y) + y) * stride + static_cast<size_t>(rect.x) * 4,
                                    w * 4 * channel);
                    }
                });
                snapshot.half = s.half;
                snapshot.data = PixelRecords::compress(pixels.data(), pixels.size());
            }
            before.push_back(std::move(snapshot));
        }
        records_.put(record, std::move(before));
    }
    adjust_.reset();
}

void Renderer::adjustCancel(rhi::Device& device) {
    if (!adjust_) return;
    const size_t index = layerIndex(adjust_->layer);
    if (index < layers_.size()) {
        adjust_->pixels([&](auto& original, auto&) {
            for (size_t tile : adjust_->written) writeCanvasTile(device, index, tile, original);
        });
        thumbnailsDirty_.insert(adjust_->layer);
    }
    adjust_.reset();
    fullRedraw_ = true;
    device.setRenderTarget(nullptr);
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
                ensureResident(layer, tile);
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
            trimLayers(device);
            ++done;
        }
        it = thumbnailsDirty_.erase(it);
    }
    device.setRenderTarget(nullptr);
}

// --- Pinselbilder ----------------------------------------------------------------

void Renderer::setPaper(const Paper& paper) {
    if (paper == paper_) return;
    const bool sameTile = paper.image == paper_.image && paper.scale == paper_.scale;
    const bool sameView = sameTile && paper.visibility == paper_.visibility;
    paper_ = paper;
    paperTexture_.reset();
    if (!sameTile) {
        paperHeights_ = {};
        paperView_.reset();
    }
    if (!sameView) markPaperChanged();
}

void Renderer::markPaperChanged() {
    if (!backgroundVisible_) return;  // dann ist kein Papier zu sehen
    markAll(belowDirty_);
    markAll(finalDirty_);
    fullRedraw_ = true;
}

bool Renderer::paperApplies(const BrushParams& brush) const {
    return paper_.image != 0 && paper_.strength > 0.0f && brush.paper && brush.tool == BrushTool::Paint && !model_ &&
           brushImages_.find(paper_.image) != brushImages_.end();
}

const rhi::Texture* Renderer::paperTexture(rhi::Device& device) {
    if (paperTexture_) return paperTexture_.get();
    const BrushImage* image = brushImage(paper_.image);
    if (image == nullptr) return nullptr;
    if (!paperHeights_.valid()) paperHeights_ = scalePaper(*image, paper_.scale);
    const BrushImage limit = paperLimit(paperHeights_, paper_.strength, paper_.tooth);
    std::vector<uint8_t> rgba(limit.gray.size() * 4);
    for (size_t i = 0; i < limit.gray.size(); ++i) std::fill_n(&rgba[i * 4], 4, limit.gray[i]);
    rhi::TextureDesc desc{limit.width, limit.height};
    desc.repeat = true;
    desc.mipmaps = true;  // die Vorhersage zeichnet in Bildschirmpixeln
    paperTexture_ = device.createTexture(desc, rgba.data());
    return paperTexture_.get();
}

const rhi::Texture* Renderer::paperView(rhi::Device& device) {
    if (paperHidden_ || !backgroundVisible_ || paper_.visibility <= 0.0f || model_) return nullptr;
    if (paperView_) return paperView_.get();
    const BrushImage* image = brushImage(paper_.image);
    if (image == nullptr) return nullptr;
    if (!paperHeights_.valid()) paperHeights_ = scalePaper(*image, paper_.scale);
    // Auf hellem Grund werfen die Vertiefungen Schatten, auf dunklem fangen die Erhebungen Licht.
    const bool light = 0.299f * background_.r + 0.587f * background_.g + 0.114f * background_.b >= 0.5f;
    std::vector<uint8_t> rgba(paperHeights_.gray.size() * 4, 0);
    for (size_t i = 0; i < paperHeights_.gray.size(); ++i) {
        const float height = static_cast<float>(paperHeights_.gray[i]) / 255.0f;
        const float amount = light ? (1.0f - height) * kPaperShadow : height * kPaperLight;
        const auto alpha = static_cast<uint8_t>(std::lround(amount * 255.0f));
        if (!light) std::fill_n(&rgba[i * 4], 3, alpha);
        rgba[i * 4 + 3] = alpha;
    }
    rhi::TextureDesc desc{paperHeights_.width, paperHeights_.height};
    desc.repeat = true;
    paperView_ = device.createTexture(desc, rgba.data());
    return paperView_.get();
}

rhi::Rect Renderer::paperRect(const rhi::Texture& texture, size_t tile) const {
    const rhi::Rect rect = grid_.tileRect(tile);
    return {std::fmod(rect.x, static_cast<float>(texture.desc().width)),
            std::fmod(rect.y, static_cast<float>(texture.desc().height)), rect.width, rect.height};
}

rhi::CompositeInput Renderer::strokeLimit(rhi::Device& device, size_t tile) {
    const rhi::CompositeInput selection = selectionInput(tile);
    if (!paperApplies(drawnBrush_) || lassoLine_) return selection;
    const rhi::Texture* paper = paperTexture(device);
    if (paper == nullptr) return selection;
    if (!limitScratch_) {
        rhi::TextureDesc desc = scratchDesc();
        desc.format = rhi::TextureFormat::RGBA8;
        limitScratch_ = device.createTexture(desc, nullptr);
        if (!limitScratch_) return selection;
    }
    const rhi::Rect area = scratchRect(tile);
    rhi::CompositeOptions options;
    options.clip = selection;
    device.setRenderTarget(limitScratch_.get());
    device.drawComposite(area, {paper, paperRect(*paper, tile)}, {}, {}, BlendMode::Normal, 1.0f, options);
    return {limitScratch_.get(), area};
}

void Renderer::defineBrushImage(int32_t id, BrushImage image) {
    if (id <= 0) return;
    if (id == paper_.image) {
        paperHeights_ = {};
        paperTexture_.reset();
        paperView_.reset();
        markPaperChanged();
    }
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

void Renderer::gatherZoom(rhi::Device& device, const CanvasLayout& layout, SurfaceSize surface) {
    zoomArea_ = {};
    if (!viewAids_.smoothZoom || layout.scale <= kNearestZoom) return;
    // Tiles liegen einzeln im Atlas: direkt geglättet bliebe an jeder Tile-Grenze eine Kante. Der sichtbare Ausschnitt
    // (bei diesem Zoom höchstens ein Viertel der Bildschirmlänge) kommt daher erst 1:1 in eine eigene Textur.
    const SurfaceSize canvas = canvasSize();
    const rhi::Rect seen = layout.inverse().mapBounds(
        {0.0f, 0.0f, static_cast<float>(surface.width), static_cast<float>(surface.height)});
    const float left = std::max(0.0f, std::floor(seen.x) - 1.0f);
    const float top = std::max(0.0f, std::floor(seen.y) - 1.0f);
    const float right = std::min(static_cast<float>(canvas.width), std::ceil(seen.x + seen.width) + 1.0f);
    const float bottom = std::min(static_cast<float>(canvas.height), std::ceil(seen.y + seen.height) + 1.0f);
    if (right <= left || bottom <= top) return;
    const rhi::Rect area{left, top, right - left, bottom - top};
    const auto enough = [](float side, int32_t have) { return std::max(have, (static_cast<int32_t>(side) + 255) / 256 * 256); };
    const int32_t width = enough(area.width, zoomTexture_ ? zoomTexture_->desc().width : 0);
    const int32_t height = enough(area.height, zoomTexture_ ? zoomTexture_->desc().height : 0);
    if (!zoomTexture_ || zoomTexture_->desc().width != width || zoomTexture_->desc().height != height) {
        zoomTexture_ = device.createTexture({width, height, pageFormat_, rhi::TextureFilter::Linear, /* renderTarget = */ true}, nullptr);
        if (!zoomTexture_) return;  // dann eben mit sichtbaren Pixeln
    }
    device.setRenderTarget(zoomTexture_.get());
    device.clear(kTransparent);
    const rhi::Transform2D shift{1.0f, 0.0f, 0.0f, 1.0f, -area.x, -area.y};
    device.setQuadTransform(&shift, true);
    for (size_t tile : grid_.tilesIn(area)) {
        rhi::Texture* page = final_.has(tile) ? pageOf(cachePages_, final_.slot(tile)) : nullptr;
        if (page != nullptr) device.drawTexturedQuad(*page, grid_.tileRect(tile), slotRegion(final_.slot(tile), tile));
    }
    device.setQuadTransform(nullptr, false);
    device.setRenderTarget(nullptr);
    zoomArea_ = area;
}

void Renderer::drawScene(rhi::Device& device, const CanvasLayout& layout) {
    device.clear(workspaceColor_);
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
    // Druckvorschau nur für das Bild selbst, nicht für Schachbrett, Auswahl und Bedienelemente.
    device.setColorProof(colorProof_);
    device.setValueView(viewAids_.values);
    if (!zoomArea_.isEmpty()) {
        device.setQuadTransform(&transform, false);
        device.drawTexturedQuad(*zoomTexture_, zoomArea_, {0.0f, 0.0f, zoomArea_.width, zoomArea_.height});
    }
    for (size_t tile = 0; zoomArea_.isEmpty() && tile < final_.tileCount(); ++tile) {
        rhi::Texture* page = final_.has(tile) ? pageOf(cachePages_, final_.slot(tile)) : nullptr;
        if (page == nullptr) continue;
        device.drawTexturedQuad(*page, grid_.tileRect(tile), slotRegion(final_.slot(tile), tile));
    }
    device.setColorProof(0);
    device.setValueView(0.0f);
    if (!zoomArea_.isEmpty()) device.setQuadTransform(&transform, true);
    if (hasSelection() && selectionOverlay_) {
        const rhi::Rect all{0.0f, 0.0f, static_cast<float>(canvas.width), static_cast<float>(canvas.height)};
        device.drawTexturedQuad(*selectionOverlay_, all, all);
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
            if (layout.mirrored) {
                dab.angle = -dab.angle;
                dab.scaleX = -dab.scaleX;
            }
            dab.angle += layout.rotation;
            if (viewAids_.values > 0.0f) {
                dab.r = dab.g = dab.b = valueOf({dab.r, dab.g, dab.b, 1.0f}, viewAids_.values);
            }
            dab.opacity *= stroke_.brush().opacity;
            screenDabs_.push_back(dab);
        }
        rhi::DabStyle style = dabStyle(device, stroke_.brush());
        style.toCanvas = layout.inverse();
        if (viewAids_.values > 0.0f) {
            style.color.r = style.color.g = style.color.b = valueOf(style.color, viewAids_.values);
        }
        if (paperApplies(stroke_.brush()) && stroke_.brush().lasso != LassoMode::Outline) style.paper = paperTexture(device);
        device.drawDabs(screenDabs_.data(), screenDabs_.size(), style);
    }
    if (hover_.visible) {
        const rhi::DabInstance cursor{hover_.x, hover_.y, hoverRadius(layout), kHoverOpacity};
        device.drawDabs(&cursor, 1, kHoverColor, kHoverHardness);
    }
}

SurfaceSize Renderer::renderFrame(rhi::Device& device, SurfaceSize requested, double workLimit) {
    if (requested.isEmpty()) {
        return {};
    }
    lastSurface_ = requested;
    const SurfaceSize size = device.beginFrame(requested);
    if (size.isEmpty()) {
        return {};
    }
    if (strokeTexture_) {
        uploadSelection(device);
        flushCommands(device);
        uploadSelection(device);
        lastWork_ = executeOps(device, workLimit);
        if (fill_) advanceFill(device, false);
        compose(device);
        renderThumbnails(device);
    }

    if (view3DActive()) {
        drawScene3D(device, size);
        dirtyCanvas_ = {};
        lastDirty_ = {0.0f, 0.0f, static_cast<float>(size.width), static_cast<float>(size.height)};
        lastFrameSize_ = size;
        lastFramePreserved_ = false;  // zurück in 2D wird ganz neu gezeichnet
        fullRedraw_ = true;
        device.endFrame();
        return size;
    }
    const CanvasLayout layout = layoutFor(size);
    gatherZoom(device, layout, size);
    // Geglättet reicht jedes Pixel bis zur Mitte seiner Nachbarn.
    if (!zoomArea_.isEmpty() && !dirtyCanvas_.isEmpty()) {
        dirtyCanvas_ = {dirtyCanvas_.x - 1.0f, dirtyCanvas_.y - 1.0f, dirtyCanvas_.width + 2.0f, dirtyCanvas_.height + 2.0f};
    }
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

// --- 3D-Malen (Spec 08 §8) ----------------------------------------------------------

namespace {

/// Hintergrund der 3D-Ansicht ohne Umgebung.
constexpr rhi::Color k3DBackground{0.11f, 0.11f, 0.12f, 1.0f};
/// Sprung in Leinwandpixeln zwischen zwei Samples, ab dem eine UV-Naht angenommen wird (Anteil der langen Seite).
constexpr float kSeamJump = 0.08f;

uint8_t unorm(float v) { return static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, 1.0f) * 255.0f)); }

}  // namespace

void Renderer::setModel(std::shared_ptr<const Model3D> model) {
    if (contact3D_.down) {
        // Laufenden Strich auf dem alten Modell sauber beenden.
        InputSample up{};
        up.pointerId = contact3D_.pointer;
        up.phase = InputPhase::Up;
        up.x = contact3D_.x;
        up.y = contact3D_.y;
        up.pressure = 1.0f;
        mapping3D_ = true;
        applyInput(&up, 1, lastSurface_);
        mapping3D_ = false;
    }
    contact3D_ = {};
    model_ = std::move(model);
    mesh_.reset();
    fullRedraw_ = true;
}

void Renderer::setScene(const Scene3D& scene) {
    if (scene.active != scene_.active && contact3D_.down) {
        InputSample up{};
        up.pointerId = contact3D_.pointer;
        up.phase = InputPhase::Up;
        up.x = contact3D_.x;
        up.y = contact3D_.y;
        up.pressure = 1.0f;
        mapping3D_ = true;
        applyInput(&up, 1, lastSurface_);
        mapping3D_ = false;
        contact3D_ = {};
    }
    if (scene.active && !scene_.active) hover_.visible = false;
    scene_ = scene;
    fullRedraw_ = true;
}

std::optional<Model3D::Hit> Renderer::pick3D(const Model3D& model, const Scene3D& scene, SurfaceSize surface, float x,
                                             float y) {
    if (surface.isEmpty()) return std::nullopt;
    const auto w = static_cast<float>(surface.width);
    const auto h = static_cast<float>(surface.height);
    const Camera3D camera = Camera3D::of(scene, model, w, h);
    return model.raycast(camera.eye, camera.rayThrough(x, y, w, h), scene.selectedPart);
}

void Renderer::mapInput3D(const InputSample* samples, size_t count, SurfaceSize surface) {
    mapped3D_.clear();
    const SurfaceSize canvas = canvasSize();
    const float seam = kSeamJump * static_cast<float>(std::max(canvas.width, canvas.height));
    for (size_t i = 0; i < count; ++i) {
        InputSample s = samples[i];
        if (s.phase == InputPhase::Hover || s.phase == InputPhase::HoverExit) continue;  // kein Cursor in 3D
        if ((s.flags & InputFlags::Predicted) != 0) continue;  // keine Vorhersage auf dem Modell
        if (s.phase == InputPhase::Down) {
            if (contact3D_.down) continue;  // ein weiterer Kontakt malt nicht mit
            contact3D_ = {s.pointerId, false, 0.0f, 0.0f};
        } else if (s.pointerId != contact3D_.pointer) {
            continue;
        }
        const bool ends = s.phase == InputPhase::Up || s.phase == InputPhase::Cancel;
        std::optional<Model3D::Hit> hit;
        if (!ends && s.phase != InputPhase::Down && s.phase != InputPhase::Move) {
            // QuickShape und Ähnliches: die Leinwandlage stammt aus dem Strich, nicht aus dem Sample.
            if (contact3D_.down) {
                s.x = contact3D_.x;
                s.y = contact3D_.y;
                mapped3D_.push_back(s);
            }
            continue;
        }
        if (!ends) hit = pick3D(*model_, scene_, surface, s.x, s.y);
        const float cx = hit ? hit->u * static_cast<float>(canvas.width) : contact3D_.x;
        const float cy = hit ? hit->v * static_cast<float>(canvas.height) : contact3D_.y;
        if (ends) {
            if (contact3D_.down) {
                s.x = contact3D_.x;
                s.y = contact3D_.y;
                mapped3D_.push_back(s);
            }
            contact3D_ = {};
            continue;
        }
        const bool jump = contact3D_.down && hit && std::hypot(cx - contact3D_.x, cy - contact3D_.y) > seam;
        if (contact3D_.down && (!hit || jump)) {
            // Vom Modell herunter oder über eine Naht: Strich hier beenden.
            InputSample up = s;
            up.phase = InputPhase::Up;
            up.x = contact3D_.x;
            up.y = contact3D_.y;
            mapped3D_.push_back(up);
            contact3D_.down = false;
        }
        if (!hit) continue;
        s.x = cx;
        s.y = cy;
        if (!contact3D_.down) s.phase = InputPhase::Down;
        mapped3D_.push_back(s);
        contact3D_.down = true;
        contact3D_.x = cx;
        contact3D_.y = cy;
    }
    mapping3D_ = true;
    applyInput(mapped3D_.data(), mapped3D_.size(), surface);
    mapping3D_ = false;
}

void Renderer::updateAlbedo(rhi::Device& device) {
    const SurfaceSize canvas = canvasSize();
    if (!albedo_) {
        albedo_ = device.createTexture({canvas.width, canvas.height, rhi::TextureFormat::RGBA8,
                                        rhi::TextureFilter::Linear, /* renderTarget = */ true},
                                       nullptr);
        albedoStamp_ = SIZE_MAX;
        if (!albedo_) return;
    }
    // Neu aufbauen, sobald Tiles des fertigen Bilds neu zusammengesetzt oder freigegeben wurden.
    const size_t stamp = finalTilesComposed_ * 1315423911u + final_.allocatedTiles().size();
    if (stamp == albedoStamp_) return;
    albedoStamp_ = stamp;
    device.setRenderTarget(albedo_.get());
    device.clear(kTransparent);
    for (size_t tile = 0; tile < final_.tileCount(); ++tile) {
        rhi::Texture* page = final_.has(tile) ? pageOf(cachePages_, final_.slot(tile)) : nullptr;
        if (page == nullptr) continue;
        device.drawTexturedQuad(*page, grid_.tileRect(tile), slotRegion(final_.slot(tile), tile));
    }
}

void Renderer::updateLights3D(rhi::Device& device, const Scene3D& scene) {
    if (!lights3D_) {
        lights3D_ = device.createTexture({rhi::kMeshLightTexels, 2, rhi::TextureFormat::RGBA8,
                                          rhi::TextureFilter::Nearest, /* renderTarget = */ false},
                                         nullptr);
        if (!lights3D_) return;
    }
    std::array<uint8_t, rhi::kMeshLightTexels * 2 * 4> texels{};
    const auto put = [&](int x, int y, float r, float g, float b) {
        uint8_t* p = texels.data() + (static_cast<size_t>(y) * rhi::kMeshLightTexels + static_cast<size_t>(x)) * 4;
        p[0] = unorm(r);
        p[1] = unorm(g);
        p[2] = unorm(b);
        p[3] = 255;
    };
    for (int i = 0; i < 4; ++i) {
        const Light3D& light = scene.lights[static_cast<size_t>(i)];
        const Vec3 d = light.direction();
        put(i, 0, d.x * 0.5f + 0.5f, d.y * 0.5f + 0.5f, d.z * 0.5f + 0.5f);
        const float k = light.intensity / 4.0f;
        put(i, 1, light.color[0] * k, light.color[1] * k, light.color[2] * k);
    }
    put(4, 0, scene.sky[0] / 4.0f, scene.sky[1] / 4.0f, scene.sky[2] / 4.0f);
    put(5, 0, scene.horizon[0] / 4.0f, scene.horizon[1] / 4.0f, scene.horizon[2] / 4.0f);
    put(6, 0, scene.ground[0] / 4.0f, scene.ground[1] / 4.0f, scene.ground[2] / 4.0f);
    device.writeRegion(*lights3D_, {0.0f, 0.0f, static_cast<float>(rhi::kMeshLightTexels), 2.0f}, texels.data());
}

void Renderer::drawModel(rhi::Device& device, const Scene3D& scene, SurfaceSize size) {
    if (!model_) return;
    if (!mesh_) {
        mesh_ = device.createMesh(model_->vertices().data(), model_->vertices().size(), model_->indices().data(),
                                  model_->indices().size());
        if (!mesh_) return;
    }
    if (!albedo_ || !lights3D_) return;
    const Camera3D camera =
        Camera3D::of(scene, *model_, static_cast<float>(size.width), static_cast<float>(size.height));
    rhi::MeshDraw draw;
    std::copy(camera.viewProjection.begin(), camera.viewProjection.end(), draw.viewProjection);
    draw.camera[0] = camera.eye.x;
    draw.camera[1] = camera.eye.y;
    draw.camera[2] = camera.eye.z;
    draw.exposure = scene.exposure;
    draw.lightCount = std::clamp(scene.lightCount, 0, 4);
    draw.albedo = albedo_.get();
    draw.lights = lights3D_.get();
    const auto& parts = model_->parts();
    for (size_t i = 0; i < parts.size(); ++i) {
        draw.firstIndex = parts[i].firstIndex;
        draw.indexCount = parts[i].indexCount;
        draw.metallic = parts[i].metallic;
        draw.roughness = parts[i].roughness;
        draw.highlight = static_cast<int>(i) == scene.selectedPart ? scene.highlight * 0.6f : 0.0f;
        device.drawMesh(*mesh_, draw);
        ++meshDraws_;
    }
}

void Renderer::drawScene3D(rhi::Device& device, SurfaceSize size) {
    if (!view3D_ || view3D_->desc().width != size.width || view3D_->desc().height != size.height) {
        rhi::TextureDesc desc{size.width, size.height, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest,
                              /* renderTarget = */ true};
        desc.depth = true;
        view3D_ = device.createTexture(desc, nullptr);
    }
    updateAlbedo(device);
    updateLights3D(device, scene_);
    if (view3D_) {
        device.setRenderTarget(view3D_.get());
        const float* bg = scene_.horizon;
        const float e = scene_.exposure;
        device.clear(scene_.showEnvironment
                         ? rhi::Color{std::min(bg[0] * e, 1.0f), std::min(bg[1] * e, 1.0f), std::min(bg[2] * e, 1.0f), 1.0f}
                         : k3DBackground);
        drawModel(device, scene_, size);
    }
    device.setRenderTarget(nullptr);
    device.clear(k3DBackground);
    if (view3D_) device.drawTexturedQuad(*view3D_, {0.0f, 0.0f, static_cast<float>(size.width), static_cast<float>(size.height)});
}

std::vector<uint8_t> Renderer::readView3D(rhi::Device& device, const Scene3D& scene, int32_t width, int32_t height) {
    if (!model_ || width <= 0 || height <= 0) return {};
    rhi::TextureDesc desc{width, height, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest,
                          /* renderTarget = */ true};
    desc.depth = true;
    auto target = device.createTexture(desc, nullptr);
    if (!target) return {};
    updateAlbedo(device);
    updateLights3D(device, scene);
    device.setRenderTarget(target.get());
    if (scene.transparent) {
        device.clear(kTransparent);
    } else if (scene.showEnvironment) {
        const float e = scene.exposure;
        device.clear({std::min(scene.horizon[0] * e, 1.0f), std::min(scene.horizon[1] * e, 1.0f),
                      std::min(scene.horizon[2] * e, 1.0f), 1.0f});
    } else {
        device.clear(k3DBackground);
    }
    drawModel(device, scene, {width, height});
    device.setRenderTarget(nullptr);
    std::vector<uint8_t> pixels(static_cast<size_t>(width) * static_cast<size_t>(height) * 4);
    if (!device.readTexture(*target, pixels.data())) return {};
    if (scene_.active) updateLights3D(device, scene_);  // Anzeige behält ihr Licht
    return pixels;
}

}  // namespace atelier

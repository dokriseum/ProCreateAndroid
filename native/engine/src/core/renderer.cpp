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

rhi::Rect inflate(const rhi::Rect& r, float by) {
    if (r.isEmpty()) return r;
    return {r.x - by, r.y - by, r.width + 2 * by, r.height + 2 * by};
}

}  // namespace

size_t Renderer::canvasBytes() const {
    return static_cast<size_t>(canvasSize_.width) * static_cast<size_t>(canvasSize_.height) * 4;
}

rhi::Rect Renderer::canvasBounds() const {
    return {0.0f, 0.0f, static_cast<float>(canvasSize_.width), static_cast<float>(canvasSize_.height)};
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

void Renderer::init(rhi::Device& device) {
    const uint8_t white[4] = {0xFF, 0xFF, 0xFF, 0xFF};
    paperTexture_ = device.createTexture({1, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest}, white);

    const rhi::TextureDesc canvas{canvasSize_.width, canvasSize_.height, rhi::TextureFormat::RGBA8,
                                  rhi::TextureFilter::Linear, /* renderTarget = */ true};
    // Gesicherten Inhalt hochladen; eine neue Ebene wird billiger auf der GPU geleert als 16 MB Nullen zu senden.
    const bool restore = savedLayer_.size() == canvasBytes();
    layerTexture_ = device.createTexture(canvas, restore ? savedLayer_.data() : nullptr);
    layerNeedsClear_ = !restore;
    savedLayer_.clear();
    savedLayer_.shrink_to_fit();

    strokeTexture_ = device.createTexture(canvas, nullptr);  // wird zu Strichbeginn geleert
    strokeVisible_ = false;
    fullRedraw_ = true;
}

void Renderer::release(rhi::Device* device) {
    // Eine noch nie geleerte Ebene enthält nichts Sicherungswürdiges (und undefinierten Speicher).
    if (device != nullptr && layerTexture_ && !layerNeedsClear_) {
        savedLayer_.resize(canvasBytes());
        if (!device->readTexture(*layerTexture_, savedLayer_.data())) {
            savedLayer_.clear();
        }
    }
    paperTexture_.reset();
    layerTexture_.reset();
    strokeTexture_.reset();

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
                // Ein weiterer Finger während eines Strichs malt nicht mit (Gesten folgen in M1-IN-02).
                if (stroke_.active() || !paints(s.tool)) break;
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

void Renderer::executeOps(rhi::Device& device) {
    if (layerNeedsClear_) {
        device.setRenderTarget(layerTexture_.get());
        device.clear(kTransparent);
        layerNeedsClear_ = false;
    }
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
                device.setRenderTarget(layerTexture_.get());
                device.drawTexturedQuad(*strokeTexture_, canvasBounds());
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

void Renderer::drawScene(rhi::Device& device, const CanvasLayout& layout) {
    device.clear(kWorkspaceColor);
    if (paperTexture_) {
        device.drawTexturedQuad(*paperTexture_, layout.screenRect);
    }
    if (layerTexture_) {
        device.drawTexturedQuad(*layerTexture_, layout.screenRect);
    }
    if (strokeVisible_ && strokeTexture_) {
        device.drawTexturedQuad(*strokeTexture_, layout.screenRect);
    }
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
    if (layerTexture_ && strokeTexture_) {
        executeOps(device);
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

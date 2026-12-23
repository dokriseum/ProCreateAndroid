#pragma once

#include <atomic>
#include <climits>
#include <cstdint>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <thread>
#include <vector>

#include "atelier/rhi/rhi.h"

namespace atelier::testing {

/// Gemeinsames, thread-sicheres Protokoll für Aufrufe von Gerät und Oberfläche.
class CallLog {
public:
    void add(std::string entry) {
        std::lock_guard lock(mutex_);
        entries_.push_back(std::move(entry));
    }
    std::vector<std::string> entries() const {
        std::lock_guard lock(mutex_);
        return entries_;
    }
    size_t count(const std::string& entry) const {
        std::lock_guard lock(mutex_);
        size_t n = 0;
        for (const auto& e : entries_) {
            if (e == entry) ++n;
        }
        return n;
    }
    void clear() {
        std::lock_guard lock(mutex_);
        entries_.clear();
    }

private:
    mutable std::mutex mutex_;
    std::vector<std::string> entries_;
};

class FakeTexture final : public rhi::Texture {
public:
    FakeTexture(rhi::TextureDesc desc, int index, CallLog* log) : desc_(desc), index_(index), log_(log) {}
    ~FakeTexture() override {
        if (log_) log_->add("texture-destroyed");
    }
    const rhi::TextureDesc& desc() const override { return desc_; }
    /// Erzeugungsreihenfolge auf dem Gerät, ab 0.
    int index() const { return index_; }

private:
    rhi::TextureDesc desc_;
    int index_;
    CallLog* log_;
};

/// Protokolliert alle RHI-Aufrufe. Zeichenziele erscheinen als "target:surface" bzw. "target:<Index>".
class FakeMesh final : public rhi::Mesh {
public:
    FakeMesh(size_t vertices, size_t indices) : vertices_(vertices), indices_(indices) {}
    size_t vertexCount() const override { return vertices_; }
    size_t indexCount() const override { return indices_; }

private:
    size_t vertices_, indices_;
};

class FakeDevice final : public rhi::Device {
public:
    explicit FakeDevice(CallLog* log, bool beginSucceeds = true) : log_(log), beginSucceeds_(beginSucceeds) {
        log_->add("device-created");
        creatorThread = std::this_thread::get_id();
    }
    ~FakeDevice() override { log_->add("device-destroyed"); }

    std::unique_ptr<rhi::Texture> createTexture(const rhi::TextureDesc& desc, const void* pixels) override {
        if (desc.width == 2048 && desc.height == 2048 && desc.format == rhi::TextureFormat::RGBA8 && pagesLeft-- <= 0) {
            pagesLeft = 0;
            return nullptr;
        }
        log_->add(pixels ? "createTexture" : "createTexture(empty)");
        lastTextureDesc = desc;
        textureDescs.push_back(desc);
        uint8_t first = 0;
        if (pixels) std::memcpy(&first, pixels, 1);
        firstBytes.push_back(first);
        return std::make_unique<FakeTexture>(desc, static_cast<int>(textureDescs.size()) - 1, log_);
    }
    SurfaceSize beginFrame(SurfaceSize requested) override {
        log_->add("begin");
        target_ = "surface";
        if (!beginSucceeds_) return {};
        SurfaceSize size = requested;
        if (staleFrames > 0) {
            --staleFrames;
            size = staleSize;
        }
        lastFrameSize = size;
        return size;
    }
    rhi::Backend backend() const override { return rhi::Backend::None; }
    std::string gpuName() const override { return "Testgerät"; }
    bool lost() const override { return lostFlag != nullptr && lostFlag->load(); }
    /// Schalter „Gerät ausgefallen“ (auch von einem anderen Thread).
    std::atomic<bool>* lostFlag = nullptr;
    /// So viele Atlasseiten (2048²) lassen sich noch anlegen; darüber meldet das Gerät keinen Speicher.
    int pagesLeft = INT_MAX;
    bool frameContentsPreserved() const override { return preserveContents; }
    /// Gemeldete GPU-Zeit je Frame in ns; 0 = das Gerät misst nicht.
    std::atomic<int64_t>* frameNanos = nullptr;
    /// Übergebene, noch nicht fertige Frames.
    std::atomic<int>* inFlight = nullptr;
    bool takeFrameTime(uint64_t& frame, int64_t& nanos) override {
        if (frameNanos == nullptr || timedFrames_ == endedFrames_) return false;
        frame = ++timedFrames_;
        nanos = frameNanos->load();
        return true;
    }
    int framesInFlight() override { return inFlight != nullptr ? inFlight->load() : 0; }
    void setScissor(const rhi::Rect* rect) override {
        log_->add(rect ? "scissor" : "scissor:off");
        if (rect && target_ == "surface") scissors.push_back(*rect);  // nur Bildschirm-Ausschnitte
    }
    void setRenderTarget(rhi::Texture* target) override {
        quadTransform_.reset();
        quadNearest_ = false;
        target_ = target ? std::to_string(static_cast<FakeTexture*>(target)->index()) : "surface";
        log_->add("target:" + target_);
    }
    void clear(rhi::Color color) override {
        log_->add("clear");
        lastClear = color;
    }
    using rhi::Device::drawTexturedQuad;
    void setQuadTransform(const rhi::Transform2D* transform, bool nearest) override {
        quadTransform_ = transform != nullptr ? std::optional<rhi::Transform2D>(*transform) : std::nullopt;
        quadNearest_ = transform != nullptr && nearest;
    }
    void drawTexturedQuad(const rhi::Texture& texture, rhi::Rect destination, rhi::Rect source, float opacity) override {
        log_->add("quad");
        // Aufgezeichnet wird das Rechteck um das abgebildete Ziel, also Bildschirmpixel.
        if (quadTransform_) destination = quadTransform_->mapBounds(destination);
        quadNearest.push_back(quadNearest_);
        quadOpacities.push_back(opacity);
        lastQuad = destination;
        quads.push_back(destination);
        quadSourceRects.push_back(source);
        quadSources.push_back(static_cast<const FakeTexture&>(texture).index());
        quadTargets.push_back(target_);
    }
    using rhi::Device::drawDabs;
    void drawDabs(const rhi::DabInstance* dabs, size_t count, const rhi::DabStyle& style) override {
        log_->add("dabs");
        const auto index = [](const rhi::Texture* t) { return t ? static_cast<const FakeTexture*>(t)->index() : -1; };
        dabStyles.push_back({index(style.shape), index(style.grain), style.grainScale, style.toCanvas, target_,
                             style.accumulate, style.harden, style.color, index(style.smudge), style.toSmudge,
                             count});
        for (size_t i = 0; i < count; ++i) {
            drawnDabs.push_back(dabs[i]);
            dabTargets.push_back(target_);
        }
    }
    using rhi::Device::drawComposite;
    void drawComposite(rhi::Rect destination, rhi::CompositeInput source, rhi::CompositeInput backdrop,
                       rhi::CompositeInput overlay, BlendMode mode, float opacity,
                       const rhi::CompositeOptions& options) override {
        log_->add("composite");
        const auto index = [](const rhi::CompositeInput& in) {
            return in.texture ? static_cast<const FakeTexture*>(in.texture)->index() : -1;
        };
        composites.push_back({destination, index(source), index(backdrop), index(overlay), mode, opacity, target_,
                              overlay.opacity, overlay.erase, index(options.mask), index(options.clip),
                              options.clipReplacesAlpha, options.overlayKeepsAlpha, index(options.selection),
                              options.selectionBlend, options.tinted, {options.tint[0], options.tint[1], options.tint[2]}});
    }
    std::unique_ptr<rhi::Mesh> createMesh(const rhi::MeshVertex*, size_t vertexCount, const uint32_t*,
                                           size_t indexCount) override {
        log_->add("createMesh");
        if (vertexCount == 0 || indexCount == 0) return nullptr;
        return std::make_unique<FakeMesh>(vertexCount, indexCount);
    }
    void drawMesh(const rhi::Mesh&, const rhi::MeshDraw& draw) override {
        log_->add("mesh");
        meshDraws.push_back({draw, target_});
    }
    void endFrame() override {
        log_->add("end");
        ++endedFrames_;
        target_ = "surface";
        lastFrameId_ = presentTimestamps ? ++frameCounter_ : 0;
    }
    uint64_t lastFrameId() const override { return lastFrameId_; }
    rhi::PresentStatus queryPresentTime(uint64_t frameId, int64_t& presentNanos) override {
        if (!presentTimestamps || frameId == 0 || frameId > frameCounter_) return rhi::PresentStatus::Unavailable;
        const auto it = presentTimes.find(frameId);
        if (it == presentTimes.end()) return rhi::PresentStatus::Pending;
        if (it->second < 0) return rhi::PresentStatus::Unavailable;
        presentNanos = it->second;
        return rhi::PresentStatus::Available;
    }
    bool readRegion(const rhi::Texture&, rhi::Rect region, void* out) override {
        log_->add("readRegion");
        std::memset(out, readValue, static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * 4);
        return readSucceeds;
    }
    void writeRegion(rhi::Texture& texture, rhi::Rect region, const void* pixels) override {
        log_->add("writeRegion");
        uint8_t first = 0;
        std::memcpy(&first, pixels, 1);
        regionWrites.push_back({static_cast<FakeTexture&>(texture).index(), region, first});
    }
    bool readTexture(const rhi::Texture& texture, void* out) override {
        log_->add("read");
        const auto& d = texture.desc();
        std::memset(out, readValue, static_cast<size_t>(d.width) * static_cast<size_t>(d.height) * 4);
        return readSucceeds;
    }

    rhi::TextureDesc lastTextureDesc;
    std::vector<rhi::TextureDesc> textureDescs;
    std::vector<uint8_t> firstBytes;       ///< erstes Byte der hochgeladenen Pixel je Textur (0 ohne Pixel)
    SurfaceSize lastFrameSize;
    rhi::Color lastClear;
    rhi::Rect lastQuad;
    std::vector<rhi::Rect> quads;          ///< alle gezeichneten Rechtecke seit Erzeugung
    std::vector<bool> quadNearest;           ///< ohne Glättung abgetastet
    std::optional<rhi::Transform2D> quadTransform_;
    bool quadNearest_ = false;
    std::vector<int> quadSources;          ///< Quelltextur je Rechteck
    std::vector<rhi::Rect> quadSourceRects;  ///< Quellausschnitt je Rechteck (Texturpixel)
    std::vector<float> quadOpacities;        ///< Deckkraft je Rechteck
    std::vector<std::string> quadTargets;  ///< Ziel je Rechteck
    struct Composite {
        rhi::Rect destination;
        int source;    ///< Texturindex, -1 = transparent
        int backdrop;
        int overlay;
        BlendMode mode;
        float opacity;
        std::string target;
        float overlayOpacity = 1.0f;
        bool overlayErase = false;
        int mask = -1;
        int clip = -1;
        bool clipReplacesAlpha = false;
        bool overlayKeepsAlpha = false;
        int selection = -1;
        bool selectionBlend = false;
        bool tinted = false;
        float tint[3] = {0.0f, 0.0f, 0.0f};
    };
    std::vector<Composite> composites;
    struct MeshCall {
        rhi::MeshDraw draw;
        std::string target;
    };
    std::vector<MeshCall> meshDraws;  ///< ein Eintrag pro drawMesh-Aufruf
    struct DabCall {
        int shape;  ///< Texturindex, -1 = rund
        int grain;  ///< Texturindex, -1 = ohne
        float grainScale;
        rhi::Transform2D toCanvas;
        std::string target;
        rhi::DabAccumulate accumulate;
        bool harden;
        rhi::Color color;
        int smudge;  ///< Texturindex der Wisch-Quelle, -1 = keine
        rhi::Transform2D toSmudge;
        size_t count;  ///< Dabs in diesem Aufruf
    };
    std::vector<DabCall> dabStyles;  ///< ein Eintrag pro drawDabs-Aufruf
    struct RegionWrite {
        int texture;
        rhi::Rect region;
        uint8_t firstByte;
    };
    std::vector<RegionWrite> regionWrites;
    std::vector<rhi::DabInstance> drawnDabs;
    std::vector<std::string> dabTargets;
    std::thread::id creatorThread;
    /// Simuliert einen Puffer, der seiner neuen Größe hinterherhinkt: so viele Frames liefern staleSize.
    int staleFrames = 0;
    SurfaceSize staleSize;
    std::vector<rhi::Rect> scissors;  ///< Scissor-Rechtecke auf der Oberfläche (nicht in Texturzielen)
    bool preserveContents = false;    ///< simuliert Front-Buffer-Betrieb
    bool presentTimestamps = false;   ///< simuliert EGL_ANDROID_get_frame_timestamps
    std::map<uint64_t, int64_t> presentTimes;  ///< Anzeigezeitpunkt je Frame-Kennung; negativ = verworfen
    uint8_t readValue = 0x7F;  ///< Inhalt, den readTexture liefert
    bool readSucceeds = true;

private:
    CallLog* log_;
    bool beginSucceeds_;
    std::string target_ = "surface";
    uint64_t endedFrames_ = 0;
    uint64_t timedFrames_ = 0;
    uint64_t frameCounter_ = 0;
    uint64_t lastFrameId_ = 0;
};

}  // namespace atelier::testing

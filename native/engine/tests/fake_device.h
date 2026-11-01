#pragma once

#include <memory>
#include <mutex>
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

private:
    mutable std::mutex mutex_;
    std::vector<std::string> entries_;
};

class FakeTexture final : public rhi::Texture {
public:
    FakeTexture(rhi::TextureDesc desc, CallLog* log) : desc_(desc), log_(log) {}
    ~FakeTexture() override {
        if (log_) log_->add("texture-destroyed");
    }
    const rhi::TextureDesc& desc() const override { return desc_; }

private:
    rhi::TextureDesc desc_;
    CallLog* log_;
};

/// Protokolliert alle RHI-Aufrufe; drawTexturedQuad merkt sich das letzte Rechteck.
class FakeDevice final : public rhi::Device {
public:
    explicit FakeDevice(CallLog* log, bool beginSucceeds = true) : log_(log), beginSucceeds_(beginSucceeds) {
        log_->add("device-created");
        creatorThread = std::this_thread::get_id();
    }
    ~FakeDevice() override { log_->add("device-destroyed"); }

    std::unique_ptr<rhi::Texture> createTexture(const rhi::TextureDesc& desc, const void* pixels) override {
        log_->add(pixels ? "createTexture" : "createTexture(empty)");
        lastTextureDesc = desc;
        textureDescs.push_back(desc);
        return std::make_unique<FakeTexture>(desc, log_);
    }
    SurfaceSize beginFrame(SurfaceSize requested) override {
        log_->add("begin");
        if (!beginSucceeds_) return {};
        SurfaceSize size = requested;
        if (staleFrames > 0) {
            --staleFrames;
            size = staleSize;
        }
        lastFrameSize = size;
        return size;
    }
    void clear(rhi::Color color) override {
        log_->add("clear");
        lastClear = color;
    }
    void drawTexturedQuad(const rhi::Texture&, rhi::Rect destination) override {
        log_->add("quad");
        lastQuad = destination;
        quads.push_back(destination);
    }
    void endFrame() override { log_->add("end"); }

    rhi::TextureDesc lastTextureDesc;
    std::vector<rhi::TextureDesc> textureDescs;
    std::vector<rhi::Rect> quads;  ///< alle gezeichneten Rechtecke seit Erzeugung
    SurfaceSize lastFrameSize;
    rhi::Color lastClear;
    rhi::Rect lastQuad;
    std::thread::id creatorThread;
    /// Simuliert einen Puffer, der seiner neuen Größe hinterherhinkt: so viele Frames liefern staleSize.
    int staleFrames = 0;
    SurfaceSize staleSize;

private:
    CallLog* log_;
    bool beginSucceeds_;
};

}  // namespace atelier::testing

#include "atelier/renderer.h"

#include <algorithm>

namespace atelier {

std::vector<uint8_t> makeCheckerboard(int32_t size, int32_t cell) {
    std::vector<uint8_t> pixels(static_cast<size_t>(size) * static_cast<size_t>(size) * 4);
    for (int32_t y = 0; y < size; ++y) {
        for (int32_t x = 0; x < size; ++x) {
            const bool light = ((x / cell) + (y / cell)) % 2 == 0;
            const uint8_t v = light ? 0xF2 : 0xC8;
            uint8_t* p = &pixels[(static_cast<size_t>(y) * static_cast<size_t>(size) + static_cast<size_t>(x)) * 4];
            p[0] = v;
            p[1] = v;
            p[2] = v;
            p[3] = 0xFF;
        }
    }
    return pixels;
}

void Renderer::init(rhi::Device& device) {
    const auto pixels = makeCheckerboard(kTestTextureSize, kTestTextureCell);
    canvasTexture_ = device.createTexture(
        {kTestTextureSize, kTestTextureSize, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest},
        pixels.data());

    // Einfarbige 1×1-Texturen, premultiplied: Akzentblau für Kontakt, halbtransparentes Grau für Hover.
    const uint8_t contact[4] = {0x3D, 0x8B, 0xFF, 0xFF};
    const uint8_t hover[4] = {0x60, 0x60, 0x60, 0x80};
    const rhi::TextureDesc pixel{1, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest};
    contactTexture_ = device.createTexture(pixel, contact);
    hoverTexture_ = device.createTexture(pixel, hover);
}

void Renderer::release() {
    canvasTexture_.reset();
    contactTexture_.reset();
    hoverTexture_.reset();
}

void Renderer::applyInput(const InputSample* samples, size_t count) {
    for (size_t i = 0; i < count; ++i) {
        const InputSample& s = samples[i];
        switch (s.phase) {
            case InputPhase::Down:
            case InputPhase::Move:
                contact_ = {true, s.x, s.y, s.pressure};
                hover_.visible = false;
                break;
            case InputPhase::Up:
            case InputPhase::Cancel:
                contact_.visible = false;
                break;
            case InputPhase::Hover:
                hover_ = {true, s.x, s.y, s.pressure};
                break;
            case InputPhase::HoverExit:
                hover_.visible = false;
                break;
        }
    }
}

rhi::Rect Renderer::markerRect(float x, float y, float size) {
    return {x - size * 0.5f, y - size * 0.5f, size, size};
}

float Renderer::markerSize(float pressure) {
    return kMarkerMinSize + std::clamp(pressure, 0.0f, 1.0f) * (kMarkerMaxSize - kMarkerMinSize);
}

rhi::Rect Renderer::canvasRect(SurfaceSize size) {
    const float side = static_cast<float>(std::min(size.width, size.height)) * 0.5f;
    return {(static_cast<float>(size.width) - side) * 0.5f, (static_cast<float>(size.height) - side) * 0.5f, side, side};
}

SurfaceSize Renderer::renderFrame(rhi::Device& device, SurfaceSize requested) {
    if (requested.isEmpty()) {
        return {};
    }
    const SurfaceSize size = device.beginFrame(requested);
    if (size.isEmpty()) {
        return {};
    }
    device.clear(kWorkspaceColor);
    if (canvasTexture_) {
        device.drawTexturedQuad(*canvasTexture_, canvasRect(size));
    }
    if (hover_.visible && hoverTexture_) {
        device.drawTexturedQuad(*hoverTexture_, markerRect(hover_.x, hover_.y, kHoverMarkerSize));
    }
    if (contact_.visible && contactTexture_) {
        device.drawTexturedQuad(*contactTexture_, markerRect(contact_.x, contact_.y, markerSize(contact_.pressure)));
    }
    device.endFrame();
    return size;
}

}  // namespace atelier

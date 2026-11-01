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
}

void Renderer::release() {
    canvasTexture_.reset();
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
    device.endFrame();
    return size;
}

}  // namespace atelier

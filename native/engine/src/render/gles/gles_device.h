#pragma once

#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/native_window.h>

#include <memory>

#include "atelier/rhi/rhi.h"

namespace atelier::gles {

/// RHI-Gerät auf Basis von OpenGL ES 3 über EGL (Fallback-Backend, Architektur §4.1).
/// Lebt vollständig auf dem Render-Thread; der EGL-Kontext ist dort dauerhaft aktuell.
class GlesDevice final : public rhi::Device {
public:
    /// nullptr, wenn EGL oder die Shader nicht eingerichtet werden konnten (Grund im Log).
    static std::unique_ptr<GlesDevice> create(ANativeWindow* window);
    ~GlesDevice() override;

    GlesDevice(const GlesDevice&) = delete;
    GlesDevice& operator=(const GlesDevice&) = delete;

    std::unique_ptr<rhi::Texture> createTexture(const rhi::TextureDesc& desc, const void* pixels) override;
    SurfaceSize beginFrame(SurfaceSize requested) override;
    void clear(rhi::Color color) override;
    void drawTexturedQuad(const rhi::Texture& texture, rhi::Rect destination) override;
    void endFrame() override;

private:
    GlesDevice() = default;
    bool initEgl(ANativeWindow* window);
    bool initPipeline();

    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLContext context_ = EGL_NO_CONTEXT;
    EGLSurface surface_ = EGL_NO_SURFACE;

    GLuint program_ = 0;
    GLuint vertexArray_ = 0;
    GLuint vertexBuffer_ = 0;
    GLint uniformRect_ = -1;
    GLint uniformViewport_ = -1;
    GLint uniformTexture_ = -1;

    SurfaceSize frameSize_;
    bool inFrame_ = false;
};

}  // namespace atelier::gles

#pragma once

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/native_window.h>

#include <memory>

#include "atelier/rhi/rhi.h"

namespace atelier::gles {

class GlesTexture;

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
    bool frameContentsPreserved() const override { return singleBuffer_; }
    void setScissor(const rhi::Rect* rect) override;
    void setRenderTarget(rhi::Texture* target) override;
    void clear(rhi::Color color) override;
    using rhi::Device::drawTexturedQuad;
    void drawTexturedQuad(const rhi::Texture& texture, rhi::Rect destination, rhi::Rect source, float opacity) override;
    void drawDabs(const rhi::DabInstance* dabs, size_t count, rhi::Color color, float hardness) override;
    void endFrame() override;
    bool readTexture(const rhi::Texture& texture, void* out) override;
    uint64_t lastFrameId() const override { return lastFrameId_; }
    rhi::PresentStatus queryPresentTime(uint64_t frameId, int64_t& presentNanos) override;

private:
    GlesDevice() = default;
    bool initEgl(ANativeWindow* window);
    bool initPipelines();
    void initFrameTimestamps();

    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLContext context_ = EGL_NO_CONTEXT;
    EGLSurface surface_ = EGL_NO_SURFACE;

    GLuint quadCorners_ = 0;  ///< Ecken des Einheitsquadrats, von beiden Pipelines geteilt

    // Texturiertes Rechteck
    GLuint quadProgram_ = 0;
    GLuint quadVertexArray_ = 0;
    GLint quadRect_ = -1;
    GLint quadViewport_ = -1;
    GLint quadYSign_ = -1;
    GLint quadTexture_ = -1;
    GLint quadSource_ = -1;
    GLint quadClamp_ = -1;
    GLint quadOpacity_ = -1;

    // Runde Dabs, instanziert
    GLuint dabProgram_ = 0;
    GLuint dabVertexArray_ = 0;
    GLuint dabInstances_ = 0;
    GLint dabViewport_ = -1;
    GLint dabYSign_ = -1;
    GLint dabColor_ = -1;
    GLint dabHardness_ = -1;

    /// EGL_KHR_mutable_render_buffer: Front-Buffer angefordert bzw. vom Treiber tatsächlich aktiv.
    bool singleBufferRequested_ = false;
    bool singleBuffer_ = false;

    /// EGL_ANDROID_get_frame_timestamps: Anzeigezeitpunkte für die Latenzmessung (M0-QA-01).
    PFNEGLGETNEXTFRAMEIDANDROIDPROC getNextFrameId_ = nullptr;
    PFNEGLGETFRAMETIMESTAMPSANDROIDPROC getFrameTimestamps_ = nullptr;
    uint64_t lastFrameId_ = 0;

    SurfaceSize frameSize_;
    SurfaceSize targetSize_;
    /// Oberfläche: Pixel-y wächst nach unten (-1); Texturziel: Zeile 0 oben wie beim Hochladen (+1).
    float targetYSign_ = -1.0f;
    bool inFrame_ = false;
};

}  // namespace atelier::gles

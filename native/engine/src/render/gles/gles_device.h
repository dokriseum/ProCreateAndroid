#pragma once

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/native_window.h>

#include <array>
#include <deque>
#include <memory>
#include <utility>

#include "atelier/rhi/rhi.h"

namespace atelier::gles {

class GlesTexture;

/// RHI-Gerät auf Basis von OpenGL ES 3 über EGL (Fallback-Backend, Architektur §4.1).
/// Lebt vollständig auf dem Render-Thread; der EGL-Kontext ist dort dauerhaft aktuell.
class GlesDevice final : public rhi::Device {
public:
    /// nullptr, wenn EGL oder die Shader nicht eingerichtet werden konnten (Grund im Log).
    static std::unique_ptr<GlesDevice> create(ANativeWindow* window);

    /// Gerät ohne Fenster (Pbuffer) zum Zeichnen in Texturen, z. B. für GPU-Tests. Frames auf der Oberfläche
    /// sind damit nicht möglich.
    static std::unique_ptr<GlesDevice> createOffscreen();
    ~GlesDevice() override;

    GlesDevice(const GlesDevice&) = delete;
    GlesDevice& operator=(const GlesDevice&) = delete;

    rhi::Backend backend() const override { return rhi::Backend::Gles; }
    std::string gpuName() const override;
    std::unique_ptr<rhi::Texture> createTexture(const rhi::TextureDesc& desc, const void* pixels) override;
    SurfaceSize beginFrame(SurfaceSize requested) override;
    bool frameContentsPreserved() const override { return singleBuffer_; }
    void setScissor(const rhi::Rect* rect) override;
    void setRenderTarget(rhi::Texture* target) override;
    void clear(rhi::Color color) override;
    void setQuadTransform(const rhi::Transform2D* transform, bool nearest) override;
    using rhi::Device::drawTexturedQuad;
    void drawTexturedQuad(const rhi::Texture& texture, rhi::Rect destination, rhi::Rect source, float opacity) override;
    using rhi::Device::drawDabs;
    void drawDabs(const rhi::DabInstance* dabs, size_t count, const rhi::DabStyle& style) override;
    using rhi::Device::drawComposite;
    void drawComposite(rhi::Rect destination, rhi::CompositeInput source, rhi::CompositeInput backdrop,
                       rhi::CompositeInput overlay, BlendMode mode, float opacity,
                       const rhi::CompositeOptions& options) override;
    std::unique_ptr<rhi::Mesh> createMesh(const rhi::MeshVertex* vertices, size_t vertexCount, const uint32_t* indices,
                                           size_t indexCount) override;
    void drawMesh(const rhi::Mesh& mesh, const rhi::MeshDraw& draw) override;
    void endFrame() override;
    bool takeFrameTime(uint64_t& frame, int64_t& nanos) override;
    int framesInFlight() override;
    bool readTexture(const rhi::Texture& texture, void* out) override;
    bool readRegion(const rhi::Texture& texture, rhi::Rect region, void* out) override;
    void writeRegion(rhi::Texture& texture, rhi::Rect region, const void* pixels) override;
    bool readRegionNative(const rhi::Texture& texture, rhi::Rect region, void* out) override;
    void writeRegionNative(rhi::Texture& texture, rhi::Rect region, const void* pixels) override;
    void setColorProof(int32_t model) override { colorProof_ = model; }
    void setValueView(float contrast) override { valueView_ = contrast; }
    uint64_t lastFrameId() const override { return lastFrameId_; }
    rhi::PresentStatus queryPresentTime(uint64_t frameId, int64_t& presentNanos) override;

    bool lost() const override { return lost_; }

private:
    GlesDevice() = default;
    /// Fragt den Treiber nach einem Reset (nur mit robustem Kontext) und merkt ihn.
    bool checkLost();
    using GraphicsResetStatus = GLenum (*)();
    GraphicsResetStatus resetStatus_ = nullptr;
    bool lost_ = false;
    bool initEgl(ANativeWindow* window);  ///< ohne Fenster: Pbuffer-Oberfläche
    bool initPipelines();
    void initFrameTimestamps();
    void initFrameTimers();

    // GPU-Zeit je Frame (GL_EXT_disjoint_timer_query) und Fences der übergebenen Frames.
    struct Timer {
        GLuint query = 0;
        uint64_t frame = 0;  ///< 0 = frei
    };
    std::array<Timer, 4> timers_{};
    bool timersReady_ = false;
    bool timing_ = false;        ///< im laufenden Frame läuft eine Messung
    uint64_t frameNumber_ = 0;   ///< beendete Frames
    std::deque<GLsync> fences_;  ///< übergebene Frames, älteste zuerst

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
    GLint quadProof_ = -1;
    GLint quadValue_ = -1;
    int32_t colorProof_ = 0;
    float valueView_ = 0.0f;
    GLint quadTexture_ = -1;
    GLint quadSource_ = -1;
    GLint quadClamp_ = -1;
    GLint quadOpacity_ = -1;

    // Dabs mit Form und Körnung, instanziert
    GLuint dabProgram_ = 0;
    GLuint dabVertexArray_ = 0;
    GLuint dabInstances_ = 0;
    GLint dabViewport_ = -1;
    GLint dabYSign_ = -1;
    GLint dabColor_ = -1;
    GLint dabHardness_ = -1;
    GLint dabMargin_ = -1;
    GLint dabToCanvasX_ = -1;
    GLint dabToCanvasY_ = -1;
    GLint dabShapeMode_ = -1;
    GLint dabHasGrain_ = -1;
    GLint dabGrainSize_ = -1;
    GLint dabHarden_ = -1;
    GLint dabPass_ = -1;
    GLint dabToSmudgeX_ = -1;
    GLint dabToSmudgeY_ = -1;
    GLint dabSmudgeSize_ = -1;
    GLint dabGrade_ = -1;
    GLint dabHasPaper_ = -1;
    bool halfFloatTargets_ = false;  ///< RGBA16F als Zeichenziel (Strich-Puffer der Rendering-Modi)

    /// Ausschnitt eines Zeichenziels als Halbfloat (8 Byte je Pixel) lesen; nur RGBA16F.
    bool readHalf(const rhi::Texture& texture, rhi::Rect region, uint16_t* out);

    // Zusammensetzen mit Füllmethode
    GLuint compositeProgram_ = 0;
    GLint compositeRect_ = -1;
    GLint compositeViewport_ = -1;
    GLint compositeYSign_ = -1;
    GLint compositeAt_[6] = {-1, -1, -1, -1, -1, -1};
    GLint compositeFlags_ = -1;
    GLint compositeMode_ = -1;
    GLint compositeOpacity_ = -1;
    GLint quadMapX_ = -1;
    GLint quadMapY_ = -1;
    rhi::Transform2D quadTransform_;
    bool quadNearest_ = false;
    GLint compositeOverlayOpacity_ = -1;
    GLint compositeTint_ = -1;

    // 3D-Netze (Spec 08 §8)
    GLuint meshProgram_ = 0;
    GLint meshViewProjection_ = -1;
    GLint meshCamera_ = -1;
    GLint meshMaterial_ = -1;
    bool targetDepth_ = false;  ///< aktuelles Ziel hat einen Tiefenpuffer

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

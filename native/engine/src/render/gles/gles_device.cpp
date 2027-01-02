#include "gles_device.h"

#include "atelier/half.h"

#include "shaders_gles.h"

#include <EGL/eglext.h>
#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <vector>

#define LOG_TAG "AtelierGles"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace atelier::gles {

namespace {

// Shader-Quellen liegen gemeinsam mit Vulkan in native/engine/shaders (siehe common.glsl); jede Datei enthält
// beide Stufen, getrennt über VERTEX bzw. FRAGMENT.
constexpr const char* kVertexPrefix = "#version 300 es\n#define VERTEX 1\n";
constexpr const char* kFragmentPrefix = "#version 300 es\n#define FRAGMENT 1\n";

#ifndef EGL_MUTABLE_RENDER_BUFFER_BIT_KHR
#define EGL_MUTABLE_RENDER_BUFFER_BIT_KHR 0x1000
#endif

// GL_EXT_disjoint_timer_query; die Abfragen selbst sind Kern von GLES 3.0.
constexpr GLenum kTimeElapsed = 0x88BF;
constexpr GLenum kGpuDisjoint = 0x8FBB;

bool hasExtension(const char* extensions, const char* name) {
    if (extensions == nullptr) return false;
    const size_t length = std::strlen(name);
    for (const char* p = std::strstr(extensions, name); p != nullptr; p = std::strstr(p + length, name)) {
        const bool startOk = p == extensions || p[-1] == ' ';
        const bool endOk = p[length] == ' ' || p[length] == '\0';
        if (startOk && endOk) return true;
    }
    return false;
}

constexpr GLfloat kQuadCorners[] = {0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f, 1.0f, 1.0f};
/// Dabs pro Draw-Aufruf; größere Mengen werden in Abschnitten gezeichnet.
constexpr size_t kMaxDabsPerDraw = 8192;

GLuint compileShader(GLenum type, const char* source) {
    GLuint shader = glCreateShader(type);
    const char* parts[2] = {type == GL_VERTEX_SHADER ? kVertexPrefix : kFragmentPrefix, source};
    glShaderSource(shader, 2, parts, nullptr);
    glCompileShader(shader);
    GLint ok = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[1024];
        glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
        LOGE("Shader-Kompilierung fehlgeschlagen: %s", log);
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

GLuint linkProgram(const char* source) {
    GLuint vs = compileShader(GL_VERTEX_SHADER, source);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, source);
    if (vs == 0 || fs == 0) {
        glDeleteShader(vs);
        glDeleteShader(fs);
        return 0;
    }
    GLuint program = glCreateProgram();
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glLinkProgram(program);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint linked = GL_FALSE;
    glGetProgramiv(program, GL_LINK_STATUS, &linked);
    if (linked != GL_TRUE) {
        char log[1024];
        glGetProgramInfoLog(program, sizeof(log), nullptr, log);
        LOGE("Shader-Programm konnte nicht gelinkt werden: %s", log);
        glDeleteProgram(program);
        return 0;
    }
    return program;
}

}  // namespace

/// Textur; als Render-Target zusätzlich mit eigenem Framebuffer (und auf Wunsch Tiefenpuffer).
class GlesTexture final : public rhi::Texture {
public:
    GlesTexture(const rhi::TextureDesc& desc, GLuint id, GLuint framebuffer, GLuint depth)
        : desc_(desc), id_(id), framebuffer_(framebuffer), depth_(depth) {}
    ~GlesTexture() override {
        if (framebuffer_ != 0) glDeleteFramebuffers(1, &framebuffer_);
        if (depth_ != 0) glDeleteRenderbuffers(1, &depth_);
        glDeleteTextures(1, &id_);
    }

    const rhi::TextureDesc& desc() const override { return desc_; }
    GLuint id() const { return id_; }
    GLuint framebuffer() const { return framebuffer_; }
    bool hasDepth() const { return depth_ != 0; }

private:
    rhi::TextureDesc desc_;
    GLuint id_;
    GLuint framebuffer_;
    GLuint depth_;
};

/// Netz: Vertex-Array mit Ecken- und Indexpuffer.
class GlesMesh final : public rhi::Mesh {
public:
    GlesMesh(GLuint vao, GLuint vbo, GLuint ibo, size_t vertices, size_t indices)
        : vao_(vao), vbo_(vbo), ibo_(ibo), vertices_(vertices), indices_(indices) {}
    ~GlesMesh() override {
        glDeleteVertexArrays(1, &vao_);
        glDeleteBuffers(1, &vbo_);
        glDeleteBuffers(1, &ibo_);
    }
    size_t vertexCount() const override { return vertices_; }
    size_t indexCount() const override { return indices_; }
    GLuint vao() const { return vao_; }

private:
    GLuint vao_, vbo_, ibo_;
    size_t vertices_, indices_;
};

std::unique_ptr<GlesDevice> GlesDevice::createOffscreen() {
    std::unique_ptr<GlesDevice> device(new GlesDevice());
    if (!device->initEgl(nullptr) || !device->initPipelines()) {
        return nullptr;
    }
    return device;
}

std::unique_ptr<GlesDevice> GlesDevice::create(ANativeWindow* window) {
    std::unique_ptr<GlesDevice> device(new GlesDevice());
    if (!device->initEgl(window) || !device->initPipelines()) {
        return nullptr;
    }
    device->initFrameTimestamps();
    return device;
}

bool GlesDevice::initEgl(ANativeWindow* window) {
    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display_ == EGL_NO_DISPLAY || eglInitialize(display_, nullptr, nullptr) != EGL_TRUE) {
        LOGE("eglInitialize fehlgeschlagen: 0x%x", eglGetError());
        return false;
    }

    // Front-Buffer (Spec 10 §3) über EGL_KHR_mutable_render_buffer, sofern Treiber und Konfiguration es erlauben.
    const bool mutableSupported =
        hasExtension(eglQueryString(display_, EGL_EXTENSIONS), "EGL_KHR_mutable_render_buffer");
    auto chooseConfig = [this](EGLint surfaceType, EGLConfig* config) {
        const EGLint attribs[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL_SURFACE_TYPE, surfaceType,
            EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_BLUE_SIZE, 8,
            EGL_ALPHA_SIZE, 8,
            EGL_NONE,
        };
        EGLint numConfigs = 0;
        return eglChooseConfig(display_, attribs, config, 1, &numConfigs) == EGL_TRUE && numConfigs > 0;
    };
    EGLConfig config = nullptr;
    const EGLint surfaceBit = window != nullptr ? EGL_WINDOW_BIT : EGL_PBUFFER_BIT;
    singleBufferRequested_ = window != nullptr && mutableSupported &&
                             chooseConfig(EGL_WINDOW_BIT | EGL_MUTABLE_RENDER_BUFFER_BIT_KHR, &config);
    if (!singleBufferRequested_ && !chooseConfig(surfaceBit, &config)) {
        LOGE("Keine passende EGL-Konfiguration: 0x%x", eglGetError());
        return false;
    }

    // Mit Reset-Meldung erfährt der Kern, dass der Treiber den Kontext verworfen hat. Ohne sie läse er danach leere
    // Texturen und hielte sie für das Bild; dann bleibt nur EGL_CONTEXT_LOST beim Präsentieren.
    if (hasExtension(eglQueryString(display_, EGL_EXTENSIONS), "EGL_EXT_create_context_robustness")) {
        const EGLint robustAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3,
                                        EGL_CONTEXT_OPENGL_RESET_NOTIFICATION_STRATEGY_EXT, EGL_LOSE_CONTEXT_ON_RESET_EXT,
                                        EGL_NONE};
        context_ = eglCreateContext(display_, config, EGL_NO_CONTEXT, robustAttribs);
    }
    const bool robust = context_ != EGL_NO_CONTEXT;
    if (!robust) {
        const EGLint contextAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
        context_ = eglCreateContext(display_, config, EGL_NO_CONTEXT, contextAttribs);
    }
    if (context_ == EGL_NO_CONTEXT) {
        LOGE("eglCreateContext fehlgeschlagen: 0x%x", eglGetError());
        return false;
    }

    if (window != nullptr) {
        surface_ = eglCreateWindowSurface(display_, config, window, nullptr);
    } else {
        const EGLint pbuffer[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
        surface_ = eglCreatePbufferSurface(display_, config, pbuffer);
    }
    if (surface_ == EGL_NO_SURFACE) {
        LOGE("eglCreateWindowSurface fehlgeschlagen: 0x%x", eglGetError());
        return false;
    }

    if (eglMakeCurrent(display_, surface_, surface_, context_) != EGL_TRUE) {
        LOGE("eglMakeCurrent fehlgeschlagen: 0x%x", eglGetError());
        return false;
    }

    if (robust) {
        for (const char* name : {"glGetGraphicsResetStatus", "glGetGraphicsResetStatusEXT", "glGetGraphicsResetStatusKHR"}) {
            const bool core = std::strcmp(name, "glGetGraphicsResetStatus") == 0;
            GLint major = 0;
            GLint minor = 0;
            glGetIntegerv(GL_MAJOR_VERSION, &major);
            glGetIntegerv(GL_MINOR_VERSION, &minor);
            const char* extensions = reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS));
            const bool available = core ? major > 3 || (major == 3 && minor >= 2)
                                        : hasExtension(extensions, std::strstr(name, "EXT") != nullptr ? "GL_EXT_robustness"
                                                                                                     : "GL_KHR_robustness");
            if (!available) continue;
            resetStatus_ = reinterpret_cast<GraphicsResetStatus>(eglGetProcAddress(name));
            if (resetStatus_ != nullptr) break;
        }
    }

    // Wirkt erst ab dem nächsten eglSwapBuffers; ob der Treiber folgt, prüft beginFrame.
    if (singleBufferRequested_ && eglSurfaceAttrib(display_, surface_, EGL_RENDER_BUFFER, EGL_SINGLE_BUFFER) != EGL_TRUE) {
        LOGE("Front-Buffer abgelehnt: 0x%x", eglGetError());
        singleBufferRequested_ = false;
    }

    LOGI("GLES bereit: %s / %s, Front-Buffer %s", glGetString(GL_RENDERER), glGetString(GL_VERSION),
         singleBufferRequested_ ? "angefordert" : "nicht verfügbar (Doppelpufferung)");
    return true;
}

std::string GlesDevice::gpuName() const {
    const auto* name = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    return name != nullptr ? name : "";
}

bool GlesDevice::checkLost() {
    if (!lost_ && resetStatus_ != nullptr && resetStatus_() != GL_NO_ERROR) {
        LOGE("Kontext vom Treiber zurückgesetzt");
        lost_ = true;
    }
    return lost_;
}

void GlesDevice::initFrameTimestamps() {
    if (!hasExtension(eglQueryString(display_, EGL_EXTENSIONS), "EGL_ANDROID_get_frame_timestamps")) {
        LOGI("Anzeigezeitpunkte nicht verfügbar: Latenz nur bis zur Übergabe messbar");
        return;
    }
    auto supported = reinterpret_cast<PFNEGLGETFRAMETIMESTAMPSUPPORTEDANDROIDPROC>(
        eglGetProcAddress("eglGetFrameTimestampSupportedANDROID"));
    getNextFrameId_ = reinterpret_cast<PFNEGLGETNEXTFRAMEIDANDROIDPROC>(eglGetProcAddress("eglGetNextFrameIdANDROID"));
    getFrameTimestamps_ =
        reinterpret_cast<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>(eglGetProcAddress("eglGetFrameTimestampsANDROID"));
    const bool usable = supported != nullptr && getNextFrameId_ != nullptr && getFrameTimestamps_ != nullptr &&
                        eglSurfaceAttrib(display_, surface_, EGL_TIMESTAMPS_ANDROID, EGL_TRUE) == EGL_TRUE &&
                        supported(display_, surface_, EGL_DISPLAY_PRESENT_TIME_ANDROID) == EGL_TRUE;
    if (!usable) {
        getNextFrameId_ = nullptr;
        getFrameTimestamps_ = nullptr;
        LOGI("Anzeigezeitpunkte nicht verfügbar: Latenz nur bis zur Übergabe messbar");
        return;
    }
    LOGI("Anzeigezeitpunkte verfügbar");
}

rhi::PresentStatus GlesDevice::queryPresentTime(uint64_t frameId, int64_t& presentNanos) {
    if (getFrameTimestamps_ == nullptr || frameId == 0) {
        return rhi::PresentStatus::Unavailable;
    }
    const EGLint name = EGL_DISPLAY_PRESENT_TIME_ANDROID;
    EGLnsecsANDROID value = EGL_TIMESTAMP_INVALID_ANDROID;
    if (getFrameTimestamps_(display_, surface_, frameId, 1, &name, &value) != EGL_TRUE) {
        // EGL_BAD_ACCESS: Frame ist zu alt oder wurde nie übergeben.
        return rhi::PresentStatus::Unavailable;
    }
    if (value == EGL_TIMESTAMP_PENDING_ANDROID) {
        return rhi::PresentStatus::Pending;
    }
    if (value == EGL_TIMESTAMP_INVALID_ANDROID) {
        return rhi::PresentStatus::Unavailable;
    }
    presentNanos = value;
    return rhi::PresentStatus::Available;
}

void GlesDevice::initFrameTimers() {
    if (!hasExtension(reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS)), "GL_EXT_disjoint_timer_query")) return;
    for (Timer& t : timers_) glGenQueries(1, &t.query);
    GLint disjoint = 0;
    glGetIntegerv(kGpuDisjoint, &disjoint);  // Abfragen setzt zurück
    timersReady_ = glGetError() == GL_NO_ERROR;
}

bool GlesDevice::takeFrameTime(uint64_t& frame, int64_t& nanos) {
    if (!timersReady_ || lost_) return false;
    while (true) {
        Timer* oldest = nullptr;
        for (Timer& t : timers_) {
            if (t.frame != 0 && (oldest == nullptr || t.frame < oldest->frame)) oldest = &t;
        }
        if (oldest == nullptr) return false;
        GLuint available = GL_FALSE;
        glGetQueryObjectuiv(oldest->query, GL_QUERY_RESULT_AVAILABLE, &available);
        if (available == GL_FALSE) return false;
        GLuint value = 0;  // 32 Bit reichen für gut vier Sekunden
        glGetQueryObjectuiv(oldest->query, GL_QUERY_RESULT, &value);
        frame = std::exchange(oldest->frame, 0);
        nanos = static_cast<int64_t>(value);
        GLint disjoint = 0;
        glGetIntegerv(kGpuDisjoint, &disjoint);
        if (disjoint == 0) return true;  // sonst wechselte zwischendurch der Takt der GPU: der Wert taugt nicht
    }
}

int GlesDevice::framesInFlight() {
    while (!fences_.empty()) {
        const GLenum state = glClientWaitSync(fences_.front(), 0, 0);
        if (state == GL_TIMEOUT_EXPIRED) break;
        glDeleteSync(fences_.front());
        fences_.pop_front();
    }
    return static_cast<int>(fences_.size());
}

bool GlesDevice::initPipelines() {
    initFrameTimers();
    const auto* glExtensions = reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS));
    halfFloatTargets_ = hasExtension(glExtensions, "GL_EXT_color_buffer_half_float") ||
                        hasExtension(glExtensions, "GL_EXT_color_buffer_float");
    quadProgram_ = linkProgram(shaders::k_quad);
    dabProgram_ = linkProgram(shaders::k_dab);
    compositeProgram_ = linkProgram(shaders::k_composite);
    meshProgram_ = linkProgram(shaders::k_mesh);
    if (quadProgram_ == 0 || dabProgram_ == 0 || compositeProgram_ == 0 || meshProgram_ == 0) {
        return false;
    }
    meshViewProjection_ = glGetUniformLocation(meshProgram_, "uViewProjection");
    meshCamera_ = glGetUniformLocation(meshProgram_, "uCamera");
    meshMaterial_ = glGetUniformLocation(meshProgram_, "uMaterial");
    glUseProgram(meshProgram_);
    glUniform1i(glGetUniformLocation(meshProgram_, "uAlbedo"), 0);
    glUniform1i(glGetUniformLocation(meshProgram_, "uLights"), 1);
    glUseProgram(0);
    compositeRect_ = glGetUniformLocation(compositeProgram_, "uRect");
    compositeViewport_ = glGetUniformLocation(compositeProgram_, "uViewport");
    compositeYSign_ = glGetUniformLocation(compositeProgram_, "uYSign");
    const char* atNames[6] = {"uSourceAt", "uBackdropAt", "uOverlayAt", "uMaskAt", "uClipAt", "uSelectionAt"};
    const char* samplerNames[6] = {"uSource", "uBackdrop", "uOverlay", "uMask", "uClip", "uSelection"};
    glUseProgram(compositeProgram_);
    for (int i = 0; i < 6; ++i) {
        compositeAt_[i] = glGetUniformLocation(compositeProgram_, atNames[i]);
        glUniform1i(glGetUniformLocation(compositeProgram_, samplerNames[i]), i);  // Textureinheit i
    }
    compositeFlags_ = glGetUniformLocation(compositeProgram_, "uFlags");
    compositeMode_ = glGetUniformLocation(compositeProgram_, "uMode");
    compositeOpacity_ = glGetUniformLocation(compositeProgram_, "uOpacity");
    compositeOverlayOpacity_ = glGetUniformLocation(compositeProgram_, "uOverlayOpacity");
    compositeTint_ = glGetUniformLocation(compositeProgram_, "uTint");
    glUseProgram(0);
    quadRect_ = glGetUniformLocation(quadProgram_, "uRect");
    quadMapX_ = glGetUniformLocation(quadProgram_, "uMapX");
    quadMapY_ = glGetUniformLocation(quadProgram_, "uMapY");
    quadViewport_ = glGetUniformLocation(quadProgram_, "uViewport");
    quadYSign_ = glGetUniformLocation(quadProgram_, "uYSign");
    quadTexture_ = glGetUniformLocation(quadProgram_, "uTexture");
    quadSource_ = glGetUniformLocation(quadProgram_, "uSource");
    quadClamp_ = glGetUniformLocation(quadProgram_, "uClamp");
    quadOpacity_ = glGetUniformLocation(quadProgram_, "uOpacity");
    quadProof_ = glGetUniformLocation(quadProgram_, "uProof");
    quadValue_ = glGetUniformLocation(quadProgram_, "uValue");
    dabViewport_ = glGetUniformLocation(dabProgram_, "uViewport");
    dabYSign_ = glGetUniformLocation(dabProgram_, "uYSign");
    dabColor_ = glGetUniformLocation(dabProgram_, "uColor");
    dabHardness_ = glGetUniformLocation(dabProgram_, "uHardness");
    dabMargin_ = glGetUniformLocation(dabProgram_, "uMargin");
    dabToCanvasX_ = glGetUniformLocation(dabProgram_, "uToCanvasX");
    dabToCanvasY_ = glGetUniformLocation(dabProgram_, "uToCanvasY");
    dabShapeMode_ = glGetUniformLocation(dabProgram_, "uShapeMode");
    dabHasGrain_ = glGetUniformLocation(dabProgram_, "uHasGrain");
    dabGrainSize_ = glGetUniformLocation(dabProgram_, "uGrainSize");
    dabHarden_ = glGetUniformLocation(dabProgram_, "uHarden");
    dabPass_ = glGetUniformLocation(dabProgram_, "uPass");
    dabToSmudgeX_ = glGetUniformLocation(dabProgram_, "uToSmudgeX");
    dabToSmudgeY_ = glGetUniformLocation(dabProgram_, "uToSmudgeY");
    dabSmudgeSize_ = glGetUniformLocation(dabProgram_, "uSmudgeSize");
    dabGrade_ = glGetUniformLocation(dabProgram_, "uGrade");
    dabHasPaper_ = glGetUniformLocation(dabProgram_, "uHasPaper");
    glUseProgram(dabProgram_);
    glUniform1i(glGetUniformLocation(dabProgram_, "uPaper"), 3);  // Textureinheit 3
    glUniform1i(glGetUniformLocation(dabProgram_, "uSmudge"), 2);  // Textureinheit 2
    glUniform1i(glGetUniformLocation(dabProgram_, "uShape"), 0);  // Textureinheit 0
    glUniform1i(glGetUniformLocation(dabProgram_, "uGrain"), 1);  // Textureinheit 1
    glUseProgram(0);

    glGenBuffers(1, &quadCorners_);
    glBindBuffer(GL_ARRAY_BUFFER, quadCorners_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(kQuadCorners), kQuadCorners, GL_STATIC_DRAW);

    glGenVertexArrays(1, &quadVertexArray_);
    glBindVertexArray(quadVertexArray_);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);

    glGenVertexArrays(1, &dabVertexArray_);
    glBindVertexArray(dabVertexArray_);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
    glGenBuffers(1, &dabInstances_);
    glBindBuffer(GL_ARRAY_BUFFER, dabInstances_);
    // Drei vec4 pro Instanz, siehe rhi::DabInstance.
    // Fünf vec4 pro Instanz, siehe rhi::DabInstance.
    static_assert(sizeof(rhi::DabInstance) == 20 * sizeof(float), "Instanzlayout des Dab-Shaders");
    for (GLuint attribute = 1; attribute <= 5; ++attribute) {
        glEnableVertexAttribArray(attribute);
        glVertexAttribPointer(attribute, 4, GL_FLOAT, GL_FALSE, sizeof(rhi::DabInstance),
                              reinterpret_cast<const void*>(static_cast<uintptr_t>((attribute - 1) * 4 * sizeof(float))));
        glVertexAttribDivisor(attribute, 1);
    }

    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);

    // Alle Farben sind premultiplied (Spec: Farbwerte intern premultiplied).
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    return true;
}

GlesDevice::~GlesDevice() {
    if (display_ == EGL_NO_DISPLAY) {
        return;
    }
    if (context_ != EGL_NO_CONTEXT && eglGetCurrentContext() == context_) {
        for (GLsync fence : fences_) glDeleteSync(fence);
        for (const Timer& t : timers_) {
            if (t.query != 0) glDeleteQueries(1, &t.query);
        }
        glDeleteBuffers(1, &dabInstances_);
        glDeleteBuffers(1, &quadCorners_);
        glDeleteVertexArrays(1, &dabVertexArray_);
        glDeleteVertexArrays(1, &quadVertexArray_);
        glDeleteProgram(compositeProgram_);
        glDeleteProgram(meshProgram_);
        glDeleteProgram(dabProgram_);
        glDeleteProgram(quadProgram_);
    }
    eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (surface_ != EGL_NO_SURFACE) {
        eglDestroySurface(display_, surface_);
    }
    if (context_ != EGL_NO_CONTEXT) {
        eglDestroyContext(display_, context_);
    }
    // Kein eglTerminate: die Default-Display-Verbindung wird prozessweit geteilt (mehrere Engines möglich).
    eglReleaseThread();
}

std::unique_ptr<rhi::Texture> GlesDevice::createTexture(const rhi::TextureDesc& desc, const void* pixels) {
    // Gleitkomma-Texturen nur ohne Startinhalt; als Zeichenziel braucht es EXT_color_buffer_(half_)float.
    if (desc.format == rhi::TextureFormat::RGBA16F && (pixels != nullptr || (desc.renderTarget && !halfFloatTargets_))) {
        return nullptr;
    }
    GLuint id = 0;
    glGenTextures(1, &id);
    glBindTexture(GL_TEXTURE_2D, id);
    const GLint filter = desc.filter == rhi::TextureFilter::Nearest ? GL_NEAREST : GL_LINEAR;
    const GLint minFilter = desc.mipmaps ? (desc.filter == rhi::TextureFilter::Nearest ? GL_NEAREST_MIPMAP_NEAREST
                                                                                       : GL_LINEAR_MIPMAP_LINEAR)
                                         : filter;
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, minFilter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
    const GLint wrap = desc.repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE;
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    if (desc.format == rhi::TextureFormat::RGBA16F) {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, desc.width, desc.height, 0, GL_RGBA, GL_HALF_FLOAT, nullptr);
    } else {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, desc.width, desc.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    }
    if (glGetError() == GL_OUT_OF_MEMORY) {
        LOGE("Kein Speicher für Textur %dx%d", desc.width, desc.height);
        glBindTexture(GL_TEXTURE_2D, 0);
        glDeleteTextures(1, &id);
        return nullptr;
    }
    if (desc.mipmaps) glGenerateMipmap(GL_TEXTURE_2D);
    glBindTexture(GL_TEXTURE_2D, 0);

    GLuint framebuffer = 0;
    GLuint depth = 0;
    if (desc.renderTarget) {
        // Texturen entstehen auch mitten im Zeichnen: das aktuelle Ziel bleibt gebunden.
        GLint previous = 0;
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &previous);
        glGenFramebuffers(1, &framebuffer);
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, id, 0);
        if (desc.depth) {
            glGenRenderbuffers(1, &depth);
            glBindRenderbuffer(GL_RENDERBUFFER, depth);
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, desc.width, desc.height);
            glBindRenderbuffer(GL_RENDERBUFFER, 0);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth);
        }
        const GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(previous));
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            LOGE("Framebuffer unvollständig (0x%x) für %dx%d", status, desc.width, desc.height);
            glDeleteFramebuffers(1, &framebuffer);
            if (depth != 0) glDeleteRenderbuffers(1, &depth);
            glDeleteTextures(1, &id);
            return nullptr;
        }
    }
    return std::make_unique<GlesTexture>(desc, id, framebuffer, depth);
}

SurfaceSize GlesDevice::beginFrame(SurfaceSize requested) {
    if (eglMakeCurrent(display_, surface_, surface_, context_) != EGL_TRUE) {
        const EGLint error = eglGetError();
        LOGE("eglMakeCurrent im Frame fehlgeschlagen: 0x%x", error);
        if (error == EGL_CONTEXT_LOST) lost_ = true;
        return {};
    }
    if (checkLost()) return {};
    // Maßgeblich ist der aktuelle Puffer, nicht die gemeldete Größe (siehe rhi::Device::beginFrame).
    EGLint width = 0;
    EGLint height = 0;
    eglQuerySurface(display_, surface_, EGL_WIDTH, &width);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &height);
    SurfaceSize size{width, height};
    if (size.isEmpty()) {
        size = requested;
    }
    frameSize_ = size;
    inFrame_ = true;

    if (singleBufferRequested_) {
        EGLint renderBuffer = EGL_BACK_BUFFER;
        eglQueryContext(display_, context_, EGL_RENDER_BUFFER, &renderBuffer);
        const bool active = renderBuffer == EGL_SINGLE_BUFFER;
        if (active != singleBuffer_) {
            LOGI("Front-Buffer %s", active ? "aktiv" : "inaktiv");
        }
        singleBuffer_ = active;
    }

    if (timersReady_ && !timing_) {
        for (Timer& t : timers_) {
            if (t.frame != 0) continue;
            glBeginQuery(kTimeElapsed, t.query);
            t.frame = frameNumber_ + 1;
            timing_ = true;
            break;
        }
    }

    setRenderTarget(nullptr);
    return size;
}

void GlesDevice::setScissor(const rhi::Rect* rect) {
    if (rect == nullptr) {
        glDisable(GL_SCISSOR_TEST);
        return;
    }
    // Nach außen auf ganze Pixel runden und auf das Ziel begrenzen.
    const GLint left = std::max(0, static_cast<GLint>(std::floor(rect->x)));
    const GLint top = std::max(0, static_cast<GLint>(std::floor(rect->y)));
    const GLint right = std::min(targetSize_.width, static_cast<GLint>(std::ceil(rect->x + rect->width)));
    const GLint bottom = std::min(targetSize_.height, static_cast<GLint>(std::ceil(rect->y + rect->height)));
    const GLint width = std::max(0, right - left);
    const GLint height = std::max(0, bottom - top);
    // GL zählt Zeilen von unten; auf der Oberfläche liegt Pixelzeile 0 oben (siehe targetYSign_).
    const GLint y = targetYSign_ < 0.0f ? targetSize_.height - bottom : top;
    glEnable(GL_SCISSOR_TEST);
    glScissor(left, y, width, height);
}

void GlesDevice::setRenderTarget(rhi::Texture* target) {
    glDisable(GL_SCISSOR_TEST);
    setQuadTransform(nullptr, false);
    if (target == nullptr) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        targetSize_ = frameSize_;
        targetYSign_ = -1.0f;
        targetDepth_ = false;
    } else {
        const auto* texture = static_cast<GlesTexture*>(target);
        glBindFramebuffer(GL_FRAMEBUFFER, texture->framebuffer());
        targetSize_ = {texture->desc().width, texture->desc().height};
        targetYSign_ = 1.0f;
        targetDepth_ = texture->hasDepth();
    }
    glViewport(0, 0, targetSize_.width, targetSize_.height);
}

void GlesDevice::clear(rhi::Color color) {
    glClearColor(color.r, color.g, color.b, color.a);
    if (targetDepth_) {
        glDepthMask(GL_TRUE);
        glClearDepthf(1.0f);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    } else {
        glClear(GL_COLOR_BUFFER_BIT);
    }
}

std::unique_ptr<rhi::Mesh> GlesDevice::createMesh(const rhi::MeshVertex* vertices, size_t vertexCount,
                                                  const uint32_t* indices, size_t indexCount) {
    if (vertexCount == 0 || indexCount == 0) return nullptr;
    static_assert(sizeof(rhi::MeshVertex) == 8 * sizeof(float), "Eckenlayout des Netz-Shaders");
    GLuint vao = 0, vbo = 0, ibo = 0;
    glGenVertexArrays(1, &vao);
    glBindVertexArray(vao);
    glGenBuffers(1, &vbo);
    glBindBuffer(GL_ARRAY_BUFFER, vbo);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(vertexCount * sizeof(rhi::MeshVertex)), vertices,
                 GL_STATIC_DRAW);
    glGenBuffers(1, &ibo);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo);
    glBufferData(GL_ELEMENT_ARRAY_BUFFER, static_cast<GLsizeiptr>(indexCount * sizeof(uint32_t)), indices,
                 GL_STATIC_DRAW);
    const GLsizei stride = sizeof(rhi::MeshVertex);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, stride, nullptr);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(1, 3, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<const void*>(3 * sizeof(float)));
    glEnableVertexAttribArray(2);
    glVertexAttribPointer(2, 2, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<const void*>(6 * sizeof(float)));
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    if (glGetError() != GL_NO_ERROR) {
        glDeleteVertexArrays(1, &vao);
        glDeleteBuffers(1, &vbo);
        glDeleteBuffers(1, &ibo);
        return nullptr;
    }
    return std::make_unique<GlesMesh>(vao, vbo, ibo, vertexCount, indexCount);
}

void GlesDevice::drawMesh(const rhi::Mesh& mesh, const rhi::MeshDraw& draw) {
    if (!targetDepth_ || draw.albedo == nullptr || draw.lights == nullptr || draw.indexCount == 0) return;
    const auto& m = static_cast<const GlesMesh&>(mesh);
    if (draw.firstIndex + draw.indexCount > m.indexCount()) return;
    glUseProgram(meshProgram_);
    glUniformMatrix4fv(meshViewProjection_, 1, GL_FALSE, draw.viewProjection);
    glUniform4f(meshCamera_, draw.camera[0], draw.camera[1], draw.camera[2], draw.exposure);
    glUniform4f(meshMaterial_, draw.metallic, draw.roughness, draw.highlight, static_cast<float>(draw.lightCount));
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, static_cast<const GlesTexture*>(draw.albedo)->id());
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, static_cast<const GlesTexture*>(draw.lights)->id());
    glDisable(GL_BLEND);
    glEnable(GL_DEPTH_TEST);
    glDepthFunc(GL_LEQUAL);
    glDepthMask(GL_TRUE);
    glBindVertexArray(m.vao());
    glDrawElements(GL_TRIANGLES, static_cast<GLsizei>(draw.indexCount), GL_UNSIGNED_INT,
                   reinterpret_cast<const void*>(static_cast<uintptr_t>(draw.firstIndex) * sizeof(uint32_t)));
    glBindVertexArray(0);
    glDisable(GL_DEPTH_TEST);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE0);
}

void GlesDevice::drawTexturedQuad(const rhi::Texture& texture, rhi::Rect destination, rhi::Rect source, float opacity) {
    const auto& glTexture = static_cast<const GlesTexture&>(texture);
    const float tw = static_cast<float>(glTexture.desc().width);
    const float th = static_cast<float>(glTexture.desc().height);
    glUseProgram(quadProgram_);
    glUniform4f(quadRect_, destination.x, destination.y, destination.width, destination.height);
    glUniform4f(quadSource_, source.x / tw, source.y / th, source.width / tw, source.height / th);
    if (glTexture.desc().repeat) {
        glUniform4f(quadClamp_, -1e6f, -1e6f, 1e6f, 1e6f);  // Wiederholung übernimmt GL_REPEAT
    } else {
        const float halfU = 0.5f / tw;
        const float halfV = 0.5f / th;
        glUniform4f(quadClamp_, source.x / tw + halfU, source.y / th + halfV, (source.x + source.width) / tw - halfU,
                    (source.y + source.height) / th - halfV);
    }
    glUniform1f(quadOpacity_, opacity);
    const rhi::Transform2D& m = quadTransform_;
    glUniform3f(quadMapX_, m.a, m.c, m.tx);
    glUniform3f(quadMapY_, m.b, m.d, m.ty);
    glUniform2f(quadViewport_, static_cast<float>(targetSize_.width), static_cast<float>(targetSize_.height));
    glUniform1f(quadYSign_, targetYSign_);
    glUniform1f(quadProof_, static_cast<float>(colorProof_));
    glUniform1f(quadValue_, valueView_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, glTexture.id());
    glUniform1i(quadTexture_, 0);
    const bool nearest = quadNearest_ && glTexture.desc().filter != rhi::TextureFilter::Nearest;
    if (nearest) {
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    }
    glBindVertexArray(quadVertexArray_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
    if (nearest) {
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    }
}

void GlesDevice::setQuadTransform(const rhi::Transform2D* transform, bool nearest) {
    quadTransform_ = transform != nullptr ? *transform : rhi::Transform2D{};
    quadNearest_ = transform != nullptr && nearest;
}

void GlesDevice::drawDabs(const rhi::DabInstance* dabs, size_t count, const rhi::DabStyle& style) {
    if (count == 0) {
        return;
    }
    glUseProgram(dabProgram_);
    glUniform2f(dabViewport_, static_cast<float>(targetSize_.width), static_cast<float>(targetSize_.height));
    glUniform1f(dabYSign_, targetYSign_);
    const rhi::Color& color = style.color;
    glUniform4f(dabColor_, color.r, color.g, color.b, color.a);
    glUniform1f(dabHardness_, style.hardness);
    glUniform1f(dabMargin_, style.shape != nullptr ? 0.0f : 1.0f);
    const rhi::Transform2D& m = style.toCanvas;
    glUniform3f(dabToCanvasX_, m.a, m.c, m.tx);
    glUniform3f(dabToCanvasY_, m.b, m.d, m.ty);
    glUniform1i(dabShapeMode_, style.shape == nullptr ? 0 : (style.invertShape ? 2 : 1));
    if (style.shape != nullptr) {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, static_cast<const GlesTexture*>(style.shape)->id());
    }
    glUniform1i(dabHarden_, style.harden ? 1 : 0);
    glUniform1f(dabGrade_, std::clamp(style.grade, 0.0f, 1.0f));
    glUniform1i(dabHasGrain_, style.grain != nullptr ? 1 : 0);
    if (style.grain != nullptr) {
        const rhi::TextureDesc& d = style.grain->desc();
        glUniform2f(dabGrainSize_, static_cast<float>(d.width) * style.grainScale,
                    static_cast<float>(d.height) * style.grainScale);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, static_cast<const GlesTexture*>(style.grain)->id());
        glActiveTexture(GL_TEXTURE0);
    }
    glUniform1i(dabHasPaper_, style.paper != nullptr ? 1 : 0);
    if (style.paper != nullptr) {
        glActiveTexture(GL_TEXTURE3);
        glBindTexture(GL_TEXTURE_2D, static_cast<const GlesTexture*>(style.paper)->id());
        glActiveTexture(GL_TEXTURE0);
    }
    const bool smudge = style.accumulate == rhi::DabAccumulate::Smudge && style.smudge != nullptr;
    if (smudge) {
        const rhi::Transform2D& s = style.toSmudge;
        glUniform3f(dabToSmudgeX_, s.a, s.c, s.tx);
        glUniform3f(dabToSmudgeY_, s.b, s.d, s.ty);
        glUniform2f(dabSmudgeSize_, static_cast<float>(style.smudge->desc().width),
                    static_cast<float>(style.smudge->desc().height));
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D, static_cast<const GlesTexture*>(style.smudge)->id());
        glActiveTexture(GL_TEXTURE0);
    } else {
        glUniform2f(dabSmudgeSize_, 1.0f, 1.0f);
    }
    if (style.accumulate == rhi::DabAccumulate::Max) glBlendEquation(GL_MAX);
    if (style.accumulate == rhi::DabAccumulate::Add) glBlendFunc(GL_ONE, GL_ONE);
    // Radieren und erster Wisch-Durchgang: Ziel · (1 − Deckung).
    if (style.accumulate == rhi::DabAccumulate::Erase || smudge) glBlendFunc(GL_ZERO, GL_ONE_MINUS_SRC_ALPHA);
    glBindVertexArray(dabVertexArray_);
    glBindBuffer(GL_ARRAY_BUFFER, dabInstances_);
    const auto drawAll = [&](GLint pass) {
        glUniform1i(dabPass_, pass);
        for (size_t first = 0; first < count; first += kMaxDabsPerDraw) {
            const size_t n = std::min(kMaxDabsPerDraw, count - first);
            // Puffer pro Abschnitt neu anlegen: der Treiber muss nicht auf den vorigen Draw warten.
            glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(n * sizeof(rhi::DabInstance)), dabs + first,
                         GL_STREAM_DRAW);
            glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, static_cast<GLsizei>(n));
        }
    };
    drawAll(smudge ? 1 : 0);
    if (smudge) {
        // Zweiter Durchgang: Quelle · Deckung dazu.
        glBlendFunc(GL_ONE, GL_ONE);
        drawAll(2);
    }
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindVertexArray(0);
    glBlendEquation(GL_FUNC_ADD);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
}

void GlesDevice::drawComposite(rhi::Rect destination, rhi::CompositeInput source, rhi::CompositeInput backdrop,
                               rhi::CompositeInput overlay, BlendMode mode, float opacity,
                               const rhi::CompositeOptions& options) {
    glUseProgram(compositeProgram_);
    glUniform4f(compositeRect_, destination.x, destination.y, destination.width, destination.height);
    glUniform2f(compositeViewport_, static_cast<float>(targetSize_.width), static_cast<float>(targetSize_.height));
    glUniform1f(compositeYSign_, targetYSign_);
    if (options.filter != nullptr) source = {options.filter, {}};
    const rhi::CompositeInput inputs[6] = {source, backdrop, overlay, options.mask, options.clip, options.selection};
    GLint flags = options.filter != nullptr ? 2048 | (options.filterKind & 15) << 12 : 0;
    for (int i = 0; i < 6; ++i) {
        const auto* texture = static_cast<const GlesTexture*>(inputs[i].texture);
        glActiveTexture(GL_TEXTURE0 + static_cast<GLenum>(i));
        if (texture == nullptr) {
            glBindTexture(GL_TEXTURE_2D, 0);
            glUniform2f(compositeAt_[i], 0.0f, 0.0f);
            continue;
        }
        flags |= i < 5 ? 1 << i : 256;
        glBindTexture(GL_TEXTURE_2D, texture->id());
        glUniform2f(compositeAt_[i], inputs[i].rect.x, inputs[i].rect.y);
    }
    if (overlay.erase) flags |= 32;
    if (options.overlayKeepsAlpha) flags |= 64;
    if (options.clipReplacesAlpha) flags |= 128;
    if (options.selectionBlend) flags |= 512;
    if (options.tinted) flags |= 1024;
    glUniform4f(compositeTint_, options.tint[0], options.tint[1], options.tint[2], 1.0f);
    glUniform1i(compositeFlags_, flags);
    glUniform1i(compositeMode_, static_cast<GLint>(mode));
    glUniform1f(compositeOpacity_, opacity);
    glUniform1f(compositeOverlayOpacity_, overlay.opacity);
    // Das Ergebnis enthält den Hintergrund schon: ersetzen statt mischen.
    glDisable(GL_BLEND);
    glBindVertexArray(quadVertexArray_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
    glEnable(GL_BLEND);
    glActiveTexture(GL_TEXTURE0);
}

void GlesDevice::endFrame() {
    if (!inFrame_) {
        return;
    }
    inFrame_ = false;
    setRenderTarget(nullptr);
    ++frameNumber_;
    if (std::exchange(timing_, false)) glEndQuery(kTimeElapsed);
    if (framesInFlight() >= 8) {  // das Fenster wartet ohnehin; nicht endlos sammeln
        glDeleteSync(fences_.front());
        fences_.pop_front();
    }
    if (GLsync fence = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0)) fences_.push_back(fence);
    // Die Kennung gilt für den Frame, den das folgende eglSwapBuffers übergibt.
    EGLuint64KHR frameId = 0;
    if (getNextFrameId_ == nullptr || getNextFrameId_(display_, surface_, &frameId) != EGL_TRUE) {
        frameId = 0;
    }
    if (eglSwapBuffers(display_, surface_) != EGL_TRUE) {
        const EGLint error = eglGetError();
        LOGE("eglSwapBuffers fehlgeschlagen: 0x%x", error);
        if (error == EGL_CONTEXT_LOST) lost_ = true;
        frameId = 0;
    }
    lastFrameId_ = frameId;
}

bool GlesDevice::readHalf(const rhi::Texture& texture, rhi::Rect region, uint16_t* out) {
    const auto& glTexture = static_cast<const GlesTexture&>(texture);
    if (glTexture.framebuffer() == 0) {
        LOGE("readRegion: Textur ist kein Render-Target");
        return false;
    }
    GLint previous = 0;
    glGetIntegerv(GL_FRAMEBUFFER_BINDING, &previous);
    glBindFramebuffer(GL_FRAMEBUFFER, glTexture.framebuffer());
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    const auto x = static_cast<GLint>(region.x);
    const auto y = static_cast<GLint>(region.y);
    const auto w = static_cast<GLsizei>(region.width);
    const auto h = static_cast<GLsizei>(region.height);
    const size_t channels = static_cast<size_t>(w) * static_cast<size_t>(h) * 4;
    // Gleitkomma-Ziele liefern RGBA/FLOAT; manche Treiber nennen RGBA/HALF_FLOAT als eigenes Leseformat.
    GLint readFormat = 0;
    GLint readType = 0;
    glGetIntegerv(GL_IMPLEMENTATION_COLOR_READ_FORMAT, &readFormat);
    glGetIntegerv(GL_IMPLEMENTATION_COLOR_READ_TYPE, &readType);
    if (readFormat == GL_RGBA && readType == GL_HALF_FLOAT) {
        glReadPixels(x, y, w, h, GL_RGBA, GL_HALF_FLOAT, out);
    } else {
        std::vector<float> floats(channels);
        glReadPixels(x, y, w, h, GL_RGBA, GL_FLOAT, floats.data());
        for (size_t i = 0; i < channels; ++i) out[i] = floatToHalf(floats[i]);
    }
    glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(previous));
    const GLenum error = glGetError();
    if (checkLost()) return false;
    if (error != GL_NO_ERROR) {
        LOGE("readRegion (RGBA16F) fehlgeschlagen: 0x%x", error);
        return false;
    }
    return true;
}

bool GlesDevice::readRegion(const rhi::Texture& texture, rhi::Rect region, void* out) {
    const auto& glTexture = static_cast<const GlesTexture&>(texture);
    if (glTexture.desc().format == rhi::TextureFormat::RGBA16F) {
        const size_t channels = static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * 4;
        std::vector<uint16_t> half(channels);
        if (!readHalf(texture, region, half.data())) return false;
        halfToUnorm(half.data(), static_cast<uint8_t*>(out), channels);
        return true;
    }
    if (glTexture.framebuffer() == 0) {
        LOGE("readRegion: Textur ist kein Render-Target");
        return false;
    }
    GLint previous = 0;
    glGetIntegerv(GL_FRAMEBUFFER_BINDING, &previous);
    glBindFramebuffer(GL_FRAMEBUFFER, glTexture.framebuffer());
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    // Texturziele: Zeile 0 oben wie beim Hochladen, daher keine Spiegelung.
    glReadPixels(static_cast<GLint>(region.x), static_cast<GLint>(region.y), static_cast<GLsizei>(region.width),
                 static_cast<GLsizei>(region.height), GL_RGBA, GL_UNSIGNED_BYTE, out);
    glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(previous));
    const GLenum error = glGetError();
    if (checkLost()) return false;
    if (error != GL_NO_ERROR) {
        LOGE("readRegion fehlgeschlagen: 0x%x", error);
        return false;
    }
    return true;
}

void GlesDevice::writeRegion(rhi::Texture& texture, rhi::Rect region, const void* pixels) {
    const auto& glTexture = static_cast<const GlesTexture&>(texture);
    if (glTexture.desc().format == rhi::TextureFormat::RGBA16F) {
        const size_t channels = static_cast<size_t>(region.width) * static_cast<size_t>(region.height) * 4;
        std::vector<uint16_t> half(channels);
        unormToHalf(static_cast<const uint8_t*>(pixels), half.data(), channels);
        writeRegionNative(texture, region, half.data());
        return;
    }
    glBindTexture(GL_TEXTURE_2D, glTexture.id());
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexSubImage2D(GL_TEXTURE_2D, 0, static_cast<GLint>(region.x), static_cast<GLint>(region.y),
                    static_cast<GLsizei>(region.width), static_cast<GLsizei>(region.height), GL_RGBA, GL_UNSIGNED_BYTE,
                    pixels);
    glBindTexture(GL_TEXTURE_2D, 0);
}

bool GlesDevice::readRegionNative(const rhi::Texture& texture, rhi::Rect region, void* out) {
    if (texture.desc().format == rhi::TextureFormat::RGBA16F) {
        return readHalf(texture, region, static_cast<uint16_t*>(out));
    }
    return readRegion(texture, region, out);
}

void GlesDevice::writeRegionNative(rhi::Texture& texture, rhi::Rect region, const void* pixels) {
    const auto& glTexture = static_cast<const GlesTexture&>(texture);
    if (glTexture.desc().format != rhi::TextureFormat::RGBA16F) {
        writeRegion(texture, region, pixels);
        return;
    }
    glBindTexture(GL_TEXTURE_2D, glTexture.id());
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexSubImage2D(GL_TEXTURE_2D, 0, static_cast<GLint>(region.x), static_cast<GLint>(region.y),
                    static_cast<GLsizei>(region.width), static_cast<GLsizei>(region.height), GL_RGBA, GL_HALF_FLOAT,
                    pixels);
    glBindTexture(GL_TEXTURE_2D, 0);
}

bool GlesDevice::readTexture(const rhi::Texture& texture, void* out) {
    const auto& d = texture.desc();
    return readRegion(texture, {0.0f, 0.0f, static_cast<float>(d.width), static_cast<float>(d.height)}, out);
}

}  // namespace atelier::gles

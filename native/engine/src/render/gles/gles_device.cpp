#include "gles_device.h"

#include <android/log.h>

#define LOG_TAG "AtelierGles"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace atelier::gles {

namespace {

// aCorner läuft über die Ecken des Einheitsquadrats; uRect positioniert in Pixeln (Ursprung oben links).
constexpr const char* kVertexShader = R"(#version 300 es
layout(location = 0) in vec2 aCorner;
uniform vec4 uRect;
uniform vec2 uViewport;
out vec2 vUv;
void main() {
    vec2 p = uRect.xy + aCorner * uRect.zw;
    gl_Position = vec4(p.x / uViewport.x * 2.0 - 1.0, 1.0 - p.y / uViewport.y * 2.0, 0.0, 1.0);
    vUv = aCorner;
}
)";

constexpr const char* kFragmentShader = R"(#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTexture;
out vec4 outColor;
void main() {
    outColor = texture(uTexture, vUv);
}
)";

constexpr GLfloat kQuadCorners[] = {0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f, 1.0f, 1.0f};

GLuint compileShader(GLenum type, const char* source) {
    GLuint shader = glCreateShader(type);
    glShaderSource(shader, 1, &source, nullptr);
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

class GlesTexture final : public rhi::Texture {
public:
    GlesTexture(const rhi::TextureDesc& desc, GLuint id) : desc_(desc), id_(id) {}
    ~GlesTexture() override { glDeleteTextures(1, &id_); }

    const rhi::TextureDesc& desc() const override { return desc_; }
    GLuint id() const { return id_; }

private:
    rhi::TextureDesc desc_;
    GLuint id_;
};

}  // namespace

std::unique_ptr<GlesDevice> GlesDevice::create(ANativeWindow* window) {
    std::unique_ptr<GlesDevice> device(new GlesDevice());
    if (!device->initEgl(window) || !device->initPipeline()) {
        return nullptr;
    }
    return device;
}

bool GlesDevice::initEgl(ANativeWindow* window) {
    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display_ == EGL_NO_DISPLAY || eglInitialize(display_, nullptr, nullptr) != EGL_TRUE) {
        LOGE("eglInitialize fehlgeschlagen: 0x%x", eglGetError());
        return false;
    }

    const EGLint configAttribs[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_NONE,
    };
    EGLConfig config = nullptr;
    EGLint numConfigs = 0;
    if (eglChooseConfig(display_, configAttribs, &config, 1, &numConfigs) != EGL_TRUE || numConfigs < 1) {
        LOGE("Keine passende EGL-Konfiguration: 0x%x", eglGetError());
        return false;
    }

    const EGLint contextAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    context_ = eglCreateContext(display_, config, EGL_NO_CONTEXT, contextAttribs);
    if (context_ == EGL_NO_CONTEXT) {
        LOGE("eglCreateContext fehlgeschlagen: 0x%x", eglGetError());
        return false;
    }

    surface_ = eglCreateWindowSurface(display_, config, window, nullptr);
    if (surface_ == EGL_NO_SURFACE) {
        LOGE("eglCreateWindowSurface fehlgeschlagen: 0x%x", eglGetError());
        return false;
    }

    if (eglMakeCurrent(display_, surface_, surface_, context_) != EGL_TRUE) {
        LOGE("eglMakeCurrent fehlgeschlagen: 0x%x", eglGetError());
        return false;
    }

    LOGI("GLES bereit: %s / %s", glGetString(GL_RENDERER), glGetString(GL_VERSION));
    return true;
}

bool GlesDevice::initPipeline() {
    GLuint vs = compileShader(GL_VERTEX_SHADER, kVertexShader);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, kFragmentShader);
    if (vs == 0 || fs == 0) {
        glDeleteShader(vs);
        glDeleteShader(fs);
        return false;
    }

    program_ = glCreateProgram();
    glAttachShader(program_, vs);
    glAttachShader(program_, fs);
    glLinkProgram(program_);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint linked = GL_FALSE;
    glGetProgramiv(program_, GL_LINK_STATUS, &linked);
    if (linked != GL_TRUE) {
        char log[1024];
        glGetProgramInfoLog(program_, sizeof(log), nullptr, log);
        LOGE("Shader-Programm konnte nicht gelinkt werden: %s", log);
        return false;
    }

    uniformRect_ = glGetUniformLocation(program_, "uRect");
    uniformViewport_ = glGetUniformLocation(program_, "uViewport");
    uniformTexture_ = glGetUniformLocation(program_, "uTexture");

    glGenVertexArrays(1, &vertexArray_);
    glBindVertexArray(vertexArray_);
    glGenBuffers(1, &vertexBuffer_);
    glBindBuffer(GL_ARRAY_BUFFER, vertexBuffer_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(kQuadCorners), kQuadCorners, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
    glBindVertexArray(0);

    // Texturen sind premultiplied (Spec: Farbwerte intern premultiplied).
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    return true;
}

GlesDevice::~GlesDevice() {
    if (display_ == EGL_NO_DISPLAY) {
        return;
    }
    if (context_ != EGL_NO_CONTEXT && eglGetCurrentContext() == context_) {
        glDeleteBuffers(1, &vertexBuffer_);
        glDeleteVertexArrays(1, &vertexArray_);
        glDeleteProgram(program_);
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
    GLuint id = 0;
    glGenTextures(1, &id);
    glBindTexture(GL_TEXTURE_2D, id);
    const GLint filter = desc.filter == rhi::TextureFilter::Nearest ? GL_NEAREST : GL_LINEAR;
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, desc.width, desc.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    glBindTexture(GL_TEXTURE_2D, 0);
    return std::make_unique<GlesTexture>(desc, id);
}

SurfaceSize GlesDevice::beginFrame(SurfaceSize requested) {
    if (eglMakeCurrent(display_, surface_, surface_, context_) != EGL_TRUE) {
        LOGE("eglMakeCurrent im Frame fehlgeschlagen: 0x%x", eglGetError());
        return {};
    }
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
    glViewport(0, 0, size.width, size.height);
    return size;
}

void GlesDevice::clear(rhi::Color color) {
    glClearColor(color.r, color.g, color.b, color.a);
    glClear(GL_COLOR_BUFFER_BIT);
}

void GlesDevice::drawTexturedQuad(const rhi::Texture& texture, rhi::Rect destination) {
    const auto& glTexture = static_cast<const GlesTexture&>(texture);
    glUseProgram(program_);
    glUniform4f(uniformRect_, destination.x, destination.y, destination.width, destination.height);
    glUniform2f(uniformViewport_, static_cast<float>(frameSize_.width), static_cast<float>(frameSize_.height));
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, glTexture.id());
    glUniform1i(uniformTexture_, 0);
    glBindVertexArray(vertexArray_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
}

void GlesDevice::endFrame() {
    if (!inFrame_) {
        return;
    }
    inFrame_ = false;
    if (eglSwapBuffers(display_, surface_) != EGL_TRUE) {
        LOGE("eglSwapBuffers fehlgeschlagen: 0x%x", eglGetError());
    }
}

}  // namespace atelier::gles

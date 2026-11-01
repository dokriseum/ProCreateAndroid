#pragma once

// Render Hardware Interface (Architektur §4.1): dünne Abstraktion über Vulkan und GLES.
// Alle Aufrufe erfolgen ausschließlich auf dem Render-Thread.

#include <cstdint>
#include <memory>

#include "atelier/types.h"

namespace atelier::rhi {

struct Color {
    float r = 0.0f;
    float g = 0.0f;
    float b = 0.0f;
    float a = 1.0f;

    bool operator==(const Color&) const = default;
};

/// Rechteck in Bildschirmpixeln, Ursprung oben links.
struct Rect {
    float x = 0.0f;
    float y = 0.0f;
    float width = 0.0f;
    float height = 0.0f;

    bool operator==(const Rect&) const = default;
};

enum class TextureFormat {
    RGBA8,  ///< 8 Bit pro Kanal, premultiplied
};

enum class TextureFilter {
    Nearest,
    Linear,
};

struct TextureDesc {
    int32_t width = 0;
    int32_t height = 0;
    TextureFormat format = TextureFormat::RGBA8;
    TextureFilter filter = TextureFilter::Linear;

    bool operator==(const TextureDesc&) const = default;
};

class Texture {
public:
    virtual ~Texture() = default;
    virtual const TextureDesc& desc() const = 0;
};

class Device {
public:
    virtual ~Device() = default;

    /// `pixels`: width × height Pixel im angegebenen Format, Zeilen ohne Padding; nullptr = uninitialisiert.
    virtual std::unique_ptr<Texture> createTexture(const TextureDesc& desc, const void* pixels) = 0;

    /// Beginnt einen Frame; `requested` ist die zuletzt gemeldete Oberflächengröße.
    /// Gibt die tatsächliche Größe des Zeichenpuffers zurück; leer = Frame überspringen (z. B. Oberfläche verloren).
    /// Nach einer Größenänderung kann der Puffer bis zum nächsten Präsentieren noch die alte Größe haben.
    virtual SurfaceSize beginFrame(SurfaceSize requested) = 0;
    virtual void clear(Color color) = 0;
    virtual void drawTexturedQuad(const Texture& texture, Rect destination) = 0;
    /// Präsentiert den Frame.
    virtual void endFrame() = 0;
};

}  // namespace atelier::rhi

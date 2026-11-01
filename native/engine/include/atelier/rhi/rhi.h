#pragma once

// Render Hardware Interface (Architektur §4.1): dünne Abstraktion über Vulkan und GLES.
// Alle Aufrufe erfolgen ausschließlich auf dem Render-Thread.

#include <cstddef>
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
    bool renderTarget = false;  ///< kann mit Device::setRenderTarget als Zeichenziel dienen

    bool operator==(const TextureDesc&) const = default;
};

/// Runder Dab in Pixeln des aktuellen Zeichenziels.
struct DabInstance {
    float x = 0.0f;
    float y = 0.0f;
    float radius = 0.0f;
    float opacity = 1.0f;

    bool operator==(const DabInstance&) const = default;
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

    /// Ziel der folgenden Zeichenbefehle: eine Textur mit renderTarget = true oder nullptr für die Oberfläche.
    /// Nur innerhalb eines Frames; beginFrame und endFrame setzen auf die Oberfläche zurück.
    /// In Texturziele wird so gezeichnet, dass Pixelzeile 0 oben liegt – wie beim Hochladen.
    virtual void setRenderTarget(Texture* target) = 0;

    /// Füllt das aktuelle Ziel vollständig (ohne Mischen). Farbe premultiplied.
    virtual void clear(Color color) = 0;
    /// Zeichnet die Textur ins Rechteck des aktuellen Ziels (premultiplied „über").
    virtual void drawTexturedQuad(const Texture& texture, Rect destination) = 0;
    /// Runde Dabs als instanzierte Quads in einem Aufruf (premultiplied „über").
    /// color ist nicht premultiplied; ab hardness (0..1 des Radius) fällt der Rand weich ab.
    virtual void drawDabs(const DabInstance* dabs, size_t count, Color color, float hardness) = 0;

    /// Präsentiert den Frame.
    virtual void endFrame() = 0;

    /// Liest eine Render-Target-Textur als RGBA8 zurück (Zeile 0 oben, ohne Padding), z. B. zur Sicherung
    /// vor einem Gerätewechsel. Auch außerhalb eines Frames erlaubt. false bei Fehler.
    virtual bool readTexture(const Texture& texture, void* out) = 0;
};

}  // namespace atelier::rhi

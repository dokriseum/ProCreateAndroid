#pragma once

#include <cstdint>
#include <memory>
#include <vector>

#include "atelier/rhi/rhi.h"
#include "atelier/types.h"

namespace atelier {

/// Hintergrundfarbe der Arbeitsfläche um die Leinwand (dunkle Oberfläche, Spec 02).
inline constexpr rhi::Color kWorkspaceColor{0.110f, 0.110f, 0.118f, 1.0f};

/// Erzeugt ein Schachbrett (RGBA8, premultiplied) mit size × size Pixeln und Zellen der Kantenlänge cell.
std::vector<uint8_t> makeCheckerboard(int32_t size, int32_t cell);

/// Zeichnet einen Frame über das RHI. Bis zum Ebenen-Compositing (M1-RD-01) eine Testtextur als Platzhalter-Leinwand.
class Renderer {
public:
    static constexpr int32_t kTestTextureSize = 256;
    static constexpr int32_t kTestTextureCell = 32;

    /// Legt die GPU-Ressourcen auf dem Gerät an. Muss vor renderFrame aufgerufen werden.
    void init(rhi::Device& device);
    /// Gibt alle GPU-Ressourcen frei; muss vor dem Zerstören des Geräts aufgerufen werden.
    void release();

    /// Zeichnet einen Frame im tatsächlichen Pufferformat; gibt dessen Größe zurück, leer = kein Frame.
    SurfaceSize renderFrame(rhi::Device& device, SurfaceSize requested);

    /// Zielrechteck der Platzhalter-Leinwand: quadratisch, zentriert, halbe kürzere Bildschirmkante.
    static rhi::Rect canvasRect(SurfaceSize size);

private:
    std::unique_ptr<rhi::Texture> canvasTexture_;
};

}  // namespace atelier

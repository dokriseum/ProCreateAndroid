#pragma once

#include <cstdint>
#include <memory>
#include <vector>

#include "atelier/input.h"
#include "atelier/rhi/rhi.h"
#include "atelier/types.h"

namespace atelier {

/// Hintergrundfarbe der Arbeitsfläche um die Leinwand (dunkle Oberfläche, Spec 02).
inline constexpr rhi::Color kWorkspaceColor{0.110f, 0.110f, 0.118f, 1.0f};

/// Erzeugt ein Schachbrett (RGBA8, premultiplied) mit size × size Pixeln und Zellen der Kantenlänge cell.
std::vector<uint8_t> makeCheckerboard(int32_t size, int32_t cell);

/// Zeichnet einen Frame über das RHI. Bis zum Ebenen-Compositing (M1-RD-01) eine Testtextur als Platzhalter-Leinwand,
/// bis zum ersten Pinsel (M0-BR-01) eine Markierung an der Stiftspitze als Sichtprüfung der Eingabekette.
class Renderer {
public:
    static constexpr int32_t kTestTextureSize = 256;
    static constexpr int32_t kTestTextureCell = 32;
    static constexpr float kMarkerMinSize = 8.0f;   ///< Kantenlänge bei Druck 0
    static constexpr float kMarkerMaxSize = 48.0f;  ///< Kantenlänge bei Druck 1
    static constexpr float kHoverMarkerSize = 16.0f;

    /// Legt die GPU-Ressourcen auf dem Gerät an. Muss vor renderFrame aufgerufen werden.
    void init(rhi::Device& device);
    /// Gibt alle GPU-Ressourcen frei; muss vor dem Zerstören des Geräts aufgerufen werden.
    void release();

    /// Zeichnet einen Frame im tatsächlichen Pufferformat; gibt dessen Größe zurück, leer = kein Frame.
    SurfaceSize renderFrame(rhi::Device& device, SurfaceSize requested);

    /// Übernimmt Eingabe-Samples in Reihenfolge; wirkt beim nächsten Frame. Nur auf dem Render-Thread.
    void applyInput(const InputSample* samples, size_t count);

    /// Zielrechteck der Platzhalter-Leinwand: quadratisch, zentriert, halbe kürzere Bildschirmkante.
    static rhi::Rect canvasRect(SurfaceSize size);

    /// Quadrat der Kantenlänge size, zentriert auf (x, y).
    static rhi::Rect markerRect(float x, float y, float size);

    /// Kantenlänge der Kontakt-Markierung für einen Druck von 0..1 (außerhalb wird begrenzt).
    static float markerSize(float pressure);

private:
    struct Marker {
        bool visible = false;
        float x = 0.0f;
        float y = 0.0f;
        float pressure = 0.0f;
    };

    std::unique_ptr<rhi::Texture> canvasTexture_;
    std::unique_ptr<rhi::Texture> contactTexture_;
    std::unique_ptr<rhi::Texture> hoverTexture_;
    Marker contact_;
    Marker hover_;
};

}  // namespace atelier

#pragma once

#include <cstdint>
#include <memory>
#include <vector>

#include "atelier/brush.h"
#include "atelier/input.h"
#include "atelier/rhi/rhi.h"
#include "atelier/types.h"

namespace atelier {

/// Hintergrundfarbe der Arbeitsfläche um die Leinwand (dunkle Oberfläche, Spec 02).
inline constexpr rhi::Color kWorkspaceColor{0.110f, 0.110f, 0.118f, 1.0f};

/// Abbildung zwischen Leinwand- und Bildschirmpixeln. Bis Pan/Zoom (M1-IN-02) eingepasst und zentriert.
struct CanvasLayout {
    rhi::Rect screenRect;  ///< Lage der Leinwand auf der Oberfläche
    float scale = 1.0f;    ///< Bildschirmpixel pro Leinwandpixel

    StrokePoint toCanvas(float screenX, float screenY, float pressure) const {
        return {(screenX - screenRect.x) / scale, (screenY - screenRect.y) / scale, pressure};
    }
};

/// Zeichnet die Leinwand und setzt Eingabe in Pinselstriche um (M0: eine Ebene auf weißem Papier).
///
/// Ablauf pro Strich (Spec 03 §2): Dabs landen im Strich-Puffer; erst beim Absetzen wird er in die Ebene
/// übernommen. Ein verworfener Kontakt (InputPhase::Cancel, z. B. Handballen) hinterlässt so nichts.
/// Vorhergesagte Samples verlängern den Strich nur in der Anzeige und werden vom nächsten echten ersetzt.
/// Hält das Gerät den Frame-Inhalt (Front-Buffer), wird nur der geänderte Bereich neu gezeichnet.
/// Ebenen-Tiles und Compositing-Caches folgen in M1-RD-01. Alle Methoden nur auf dem Render-Thread.
class Renderer {
public:
    explicit Renderer(SurfaceSize canvasSize = kDefaultCanvasSize) : canvasSize_(canvasSize) {}

    SurfaceSize canvasSize() const { return canvasSize_; }

    /// Mindestabstand der Leinwand zum Oberflächenrand in Pixeln.
    static constexpr float kCanvasMargin = 24.0f;

    /// Legt die GPU-Ressourcen an; eine bei release gesicherte Ebene wird wiederhergestellt.
    void init(rhi::Device& device);

    /// Gibt alle GPU-Ressourcen frei. Mit Gerät wird die Ebene vorher zurückgelesen, damit das Bild
    /// einen Gerätewechsel (z. B. App-Wechsel) übersteht. Ein laufender Strich wird verworfen.
    void release(rhi::Device* device);

    /// Übernimmt Eingabe-Samples in Reihenfolge; Koordinaten beziehen sich auf eine Oberfläche der Größe surface.
    void applyInput(const InputSample* samples, size_t count, SurfaceSize surface);

    /// Zeichnet ausstehende Dabs und einen Frame im tatsächlichen Pufferformat; gibt dessen Größe zurück,
    /// leer = kein Frame (ausstehende Dabs bleiben dann für den nächsten erhalten).
    SurfaceSize renderFrame(rhi::Device& device, SurfaceSize requested);

    /// Leinwand eingepasst und zentriert auf einer Oberfläche der Größe surface.
    CanvasLayout layoutFor(SurfaceSize surface) const { return fitCanvas(canvasSize_, surface); }
    static CanvasLayout fitCanvas(SurfaceSize canvas, SurfaceSize surface);

    const BrushParams& brush() const { return stroke_.brush(); }
    bool strokeActive() const { return stroke_.active(); }

    /// Diagnose und Tests: noch nicht auf die GPU übertragene Dabs.
    size_t pendingDabCount() const { return dabs_.size(); }
    /// Diagnose und Tests: Dabs der aktuellen Vorhersage (Leinwandkoordinaten).
    const std::vector<rhi::DabInstance>& predictionDabs() const { return predictionDabs_; }
    /// Diagnose und Tests: im letzten Frame neu gezeichneter Bildschirmbereich (ganzer Frame ohne Front-Buffer).
    rhi::Rect lastDirty() const { return lastDirty_; }

private:
    enum class OpType { BeginStroke, Dabs, CommitStroke, CancelStroke };
    struct Op {
        OpType type;
        size_t first = 0;  ///< nur Dabs: Bereich in dabs_
        size_t count = 0;
    };

    void appendDabs(size_t firstNewDab);
    void executeOps(rhi::Device& device);
    void drawScene(rhi::Device& device, const CanvasLayout& layout);
    rhi::Rect overlayBounds(const CanvasLayout& layout) const;
    float hoverRadius(const CanvasLayout& layout) const;
    static rhi::Rect dabBounds(const rhi::DabInstance& dab);
    static rhi::Rect toScreen(const rhi::Rect& canvas, const CanvasLayout& layout);
    static bool paints(ToolType tool);

    size_t canvasBytes() const;
    rhi::Rect canvasBounds() const;

    SurfaceSize canvasSize_;
    StrokeBuilder stroke_;
    int32_t strokePointer_ = -1;
    std::vector<rhi::DabInstance> dabs_;
    std::vector<Op> ops_;
    std::vector<rhi::DabInstance> predictionDabs_;
    std::vector<rhi::DabInstance> screenDabs_;  ///< wiederverwendeter Zwischenspeicher

    // Bereichsweises Neuzeichnen im Front-Buffer-Betrieb
    rhi::Rect dirtyCanvas_;   ///< seit dem letzten Frame geänderte Leinwandfläche
    rhi::Rect strokeBounds_;  ///< Fläche des laufenden Strichs (für Übernahme und Verwerfen)
    rhi::Rect lastOverlay_;   ///< Vorhersage und Cursor im letzten Frame (Bildschirm)
    rhi::Rect lastDirty_;
    SurfaceSize lastFrameSize_;
    bool lastFramePreserved_ = false;
    bool fullRedraw_ = true;

    struct Hover {
        bool visible = false;
        float x = 0.0f;
        float y = 0.0f;
    } hover_;

    std::unique_ptr<rhi::Texture> paperTexture_;
    std::unique_ptr<rhi::Texture> layerTexture_;
    std::unique_ptr<rhi::Texture> strokeTexture_;
    bool strokeVisible_ = false;          ///< Strich-Puffer hat Inhalt des laufenden Strichs
    bool layerNeedsClear_ = false;        ///< neue, leere Ebene: im nächsten Frame auf der GPU leeren
    std::vector<uint8_t> savedLayer_;     ///< Ebene zwischen release und init
};

}  // namespace atelier

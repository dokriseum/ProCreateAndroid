#pragma once

// Strich-Aufzeichnung und Wiedergabe (Spec 10 §4 „Stroke-Replay"): eine Sitzung als JSON mit allem, was den
// Renderer beeinflusst – Pinsel, Pinselbilder, Ansicht, Zeichenhilfe und Eingabe-Samples in Reihenfolge. Die Wiedergabe ist
// deterministisch (Seeds pro Strich, Zeitstempel für die Glättung) und Grundlage der Golden-Image-Tests.
//
// Version 1 enthält keine Ebenen-Befehle: Aufzeichnungen beziehen sich auf die Startebene.

#include <optional>
#include <string>
#include <vector>

#include "atelier/brush.h"
#include "atelier/guides.h"
#include "atelier/input.h"
#include "atelier/json.h"
#include "atelier/renderer.h"
#include "atelier/types.h"

namespace atelier {

struct RecordedEvent {
    enum class Kind { Samples, Brush, View, Image, Paper, Guide };
    Kind kind = Kind::Samples;
    SurfaceSize surface;                // Samples: Größe der Oberfläche, auf die sich die Koordinaten beziehen
    std::vector<InputSample> samples;  // Samples
    BrushParams brush;                  // Brush
    std::optional<ViewTransform> view;  // View: nullopt = eingepasst
    int32_t imageId = 0;                // Image
    BrushImage image;                   // Image (ungültig = entfernt)
    atelier::Paper paper;               // Paper
    GuideParams guide;                  // Guide
};

struct Recording {
    static constexpr int32_t kVersion = 1;
    static constexpr const char* kFormat = "atelier-stroke-recording";

    SurfaceSize canvas = kDefaultCanvasSize;
    /// Golden-Vergleich: erlaubte Abweichung je Kanal in 1/255.
    int32_t tolerance = 2;
    std::string description;
    std::vector<RecordedEvent> events;

    Json toJson() const;
    /// false bei falschem Format oder neuerer Version; error nennt den Grund.
    static bool fromJson(const Json& json, Recording& out, std::string* error = nullptr);
};

/// Pinselparameter als JSON-Objekt mit sprechenden Namen; fehlende Felder behalten beim Lesen ihre Standardwerte.
Json brushToJson(const BrushParams& brush);
BrushParams brushFromJson(const Json& json);

/// Zeichnet auf dem Render-Thread mit, was der Renderer übernimmt. Aufeinanderfolgende Samples zur selben
/// Oberflächengröße werden zu einem Ereignis zusammengefasst.
class StrokeRecorder {
public:
    /// Beginnt mit dem aktuellen Zustand des Renderers (Pinsel, Ansicht, Pinselbilder, Zeichenhilfe) als ersten Ereignissen.
    void start(const Renderer& renderer);
    bool active() const { return active_; }

    void samples(const InputSample* samples, size_t count, SurfaceSize surface);
    void brush(const BrushParams& brush);
    void view(const std::optional<ViewTransform>& view);
    void image(int32_t id, const BrushImage& image);
    void paper(const Paper& paper);
    void guide(const GuideParams& guide);

    /// Beendet die Aufzeichnung und gibt sie zurück.
    Recording stop();

private:
    bool active_ = false;
    Recording recording_;
};

/// Spielt eine Aufzeichnung ab. Der Renderer muss die Leinwandgröße der Aufzeichnung haben und mit device
/// initialisiert sein; nach jedem Samples-Ereignis wird ein Frame gezeichnet.
void replay(const Recording& recording, Renderer& renderer, rhi::Device& device);

}  // namespace atelier

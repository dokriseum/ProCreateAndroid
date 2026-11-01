#pragma once

// Pinsel und Dab-Resampling (Spec 03 §2, §3.1, §3.4–3.5). Reine CPU-Logik ohne GPU-Abhängigkeit.

#include <cstdint>
#include <vector>

#include "atelier/rhi/rhi.h"

namespace atelier {

/// Woran sich die Drehung der Form orientiert (Spec 03 §3.4 „Eingabestil").
enum class ShapeInput : int32_t {
    Touch = 0,    ///< Richtung des Strichs
    Azimuth = 1,  ///< Azimut der Stiftneigung; Drehung um die Stiftachse folgt mit Stiften, die sie melden
};

/// Wie die Körnung auf der Leinwand liegt (Spec 03 §3.5 „Modus").
enum class GrainMode : int32_t {
    Moving = 0,    ///< rollt mit dem Strich mit, pro Dab versetzt
    Textured = 1,  ///< fest auf der Leinwand wie Papier
};

/// Wie Dabs eines Strichs zusammenkommen (Spec 03 §4). Lasuren sammeln den Strich im Strich-Puffer und legen ihn
/// mit der Strich-Deckkraft auf die Ebene; Mischungen malen jeden Dab direkt auf die Ebene.
enum class RenderMode : int32_t {
    LightGlaze = 0,       ///< Puffer behält die höchste Deckung: überlappende Dabs bauen nicht auf, Grenze = Fluss
    UniformGlaze = 1,     ///< Dabs liegen „über" einander und bauen gleichmäßig bis 1 auf
    IntenseGlaze = 2,     ///< Deckungen addieren sich: schnellerer, kontrastreicherer Aufbau
    HeavyGlaze = 3,       ///< wie Intensiv, dazu härtere Deckung (Körnung) und gesättigtere Farbe
    UniformBlending = 4,  ///< direkt auf die Ebene, Aufbau innerhalb des Strichs (wie Airbrush)
    IntenseBlending = 5,  ///< direkt, mit härterer Deckung
};

/// Malt der Modus ohne Strich-Puffer direkt auf die Ebene?
inline bool paintsDirectly(RenderMode mode) {
    return mode == RenderMode::UniformBlending || mode == RenderMode::IntenseBlending;
}

/// Graustufenbild für Form oder Körnung: weiß = volle Farbe bzw. volle Wirkung. Zeile 0 oben, ohne Padding.
struct BrushImage {
    int32_t width = 0;
    int32_t height = 0;
    std::vector<uint8_t> gray;

    bool valid() const {
        return width > 0 && height > 0 && gray.size() == static_cast<size_t>(width) * static_cast<size_t>(height);
    }
};

/// Parameter eines Pinsels; Größen in Leinwandpixeln, Anteile 0..1 sofern nicht anders angegeben.
struct BrushParams {
    float maxDiameter = 24.0f;     ///< Durchmesser bei vollem Druck
    float minDiameterRatio = 0.15f;  ///< Durchmesser bei Druck 0 als Anteil von maxDiameter
    float spacing = 0.1f;          ///< Abstand zwischen Dabs als Anteil des aktuellen Durchmessers
    float hardness = 0.8f;         ///< nur runde Form: 0 = ganz weich, 1 = harte Kante (Kantenglättung bleibt)
    float flow = 1.0f;             ///< Deckkraft pro Dab
    float opacity = 1.0f;          ///< Deckkraft des ganzen Strichs (Seitenleiste); Dabs überdecken sich darin nicht
    rhi::Color color{0.08f, 0.08f, 0.10f, 1.0f};  ///< nicht premultiplied
    RenderMode renderMode = RenderMode::UniformGlaze;  ///< Rendering (§3.6, §4)

    // Strichpfad (§3.1)
    float spacingJitter = 0.0f;  ///< Abstand schwankt pro Dab um bis zu ± diesen Anteil
    float jitterLateral = 0.0f;  ///< Versatz quer zum Pfad, bis zu ± Anteil des Durchmessers
    float jitterLinear = 0.0f;   ///< Versatz entlang des Pfads, bis zu ± Anteil des Durchmessers

    // Form (§3.4)
    int32_t shape = 0;           ///< Id eines Bilds (Renderer::defineBrushImage); 0 = runde Form mit hardness
    bool invertShape = false;    ///< „Umkehren": schwarz statt weiß trägt die Farbe
    ShapeInput shapeInput = ShapeInput::Touch;
    float rotation = 0.0f;       ///< −1 (folgt Strich bzw. Azimut gegenläufig) … 0 (fest) … +1 (folgt)
    float scatter = 0.0f;        ///< Zufallsdrehung pro Dab; 1 = beliebig im vollen Kreis
    int32_t count = 1;           ///< Dabs pro Position, 1–16
    float countJitter = 0.0f;    ///< zieht pro Position zufällig bis zu diesen Anteil von count − 1 ab
    bool randomized = false;     ///< zufällige Startdrehung pro Strich
    bool flipX = false;
    bool flipY = false;
    float roundness = 1.0f;      ///< Stauchung quer zur Form; 1 = unverändert

    // Körnung (§3.5)
    int32_t grain = 0;           ///< Id eines kachelbaren Bilds; 0 = ohne Körnung
    GrainMode grainMode = GrainMode::Textured;
    float grainScale = 1.0f;     ///< Leinwandpixel pro Pixel des Körnungsbilds
    float grainMovement = 1.0f;  ///< nur Bewegend: 0 = Körnung bleibt an ihrer Stelle, 1 = wandert mit dem Dab
    float grainRotation = 0.0f;  ///< nur Bewegend: −1 … +1 folgt der Strichrichtung
    float grainDepth = 1.0f;     ///< Kontrast der Körnung: 0 = keine Wirkung, 1 = voll
    float grainDepthMin = 0.0f;  ///< Untergrenze der Tiefe nach dem Jitter
    float grainDepthJitter = 0.0f;  ///< Tiefe sinkt pro Dab zufällig um bis zu diesen Anteil
    float grainOffsetJitter = 0.0f;  ///< zufälliger Startpunkt der Körnung pro Strich

    /// Höchstzahl Dabs pro Position (Spec 03 §3.4).
    static constexpr int32_t kMaxCount = 16;
    /// Geringste Rundheit, damit die Form nicht zur Linie entartet.
    static constexpr float kMinRoundness = 0.01f;
};

/// Ein Abtastpunkt des Strichs in Leinwandpixeln.
struct StrokePoint {
    float x = 0.0f;
    float y = 0.0f;
    float pressure = 1.0f;  ///< 0..1, außerhalb wird begrenzt
    float azimuth = 0.0f;   ///< Bogenmaß im Uhrzeigersinn, 0 = Stift zeigt nach oben (in Leinwandrichtung)
};

/// Deterministischer Zufall pro Strich (Spec 03 §2): gleicher Seed ergibt dieselben Dabs.
class StrokeRandom {
public:
    explicit StrokeRandom(uint64_t seed = 0) : state_(seed) {}
    /// Gleichverteilt in [0, 1).
    float next();
    /// Gleichverteilt in [−1, 1).
    float nextSigned() { return next() * 2.0f - 1.0f; }

private:
    uint64_t state_;
};

/// Zerlegt einen Strich in Dabs und wertet dabei Form, Körnung und Jitter aus.
///
/// Der Abstand wird entlang des Pfads gemessen und über Segmentgrenzen fortgeführt: wie die Eingabe in Events
/// zerfällt, ändert die Dabs nicht – auch nicht die zufälligen Anteile, denn der Zufall wird nur pro Dab in fester
/// Reihenfolge gezogen. Zwischen zwei Punkten wird linear interpoliert (Position, Druck, Azimut);
/// Kurveninterpolation folgt mit der Glättung (M1-BR-04).
class StrokeBuilder {
public:
    /// Untergrenze des Dab-Abstands in Pixeln, damit winzige Pinsel nicht explodieren.
    static constexpr float kMinSpacingPx = 0.25f;
    /// Reichweite des zufälligen Körnungs-Startpunkts in Leinwandpixeln bei grainOffsetJitter = 1.
    static constexpr float kGrainOffsetRange = 1024.0f;

    explicit StrokeBuilder(BrushParams brush = {}) : brush_(brush) {}

    const BrushParams& brush() const { return brush_; }
    void setBrush(const BrushParams& brush) { brush_ = brush; }

    /// Startet einen Strich und setzt die ersten Dabs auf den Startpunkt (ein Tipp ergibt einen Punkt).
    void begin(StrokePoint point, std::vector<rhi::DabInstance>& out, uint64_t seed = 0);

    /// Verlängert den Strich bis point und hängt alle fälligen Dabs an.
    void moveTo(StrokePoint point, std::vector<rhi::DabInstance>& out);

    /// Zuletzt erreichter Punkt des Strichs.
    const StrokePoint& lastPoint() const { return last_; }

    void end() { active_ = false; }
    bool active() const { return active_; }

    float diameterFor(float pressure) const;
    float spacingFor(float pressure) const;

private:
    /// Hängt die Dabs einer Position an; direction = Strichrichtung (Bogenmaß).
    void emit(StrokePoint point, float direction, std::vector<rhi::DabInstance>& out);
    float nextSpacing(float pressure);

    BrushParams brush_;
    StrokePoint last_;
    StrokeRandom random_;
    float direction_ = 0.0f;   ///< Richtung des letzten Segments; vor der ersten Bewegung 0 (nach rechts)
    float startAngle_ = 0.0f;  ///< zufällige Startdrehung (randomized)
    float grainOffsetX_ = 0.0f;
    float grainOffsetY_ = 0.0f;
    float distanceToNext_ = 0.0f;
    bool active_ = false;
};

}  // namespace atelier

#pragma once

// Pinsel und Dab-Resampling (Spec 03 §2, §3.1, §3.4–3.5). Reine CPU-Logik ohne GPU-Abhängigkeit.

#include <cstdint>
#include <deque>
#include <memory>
#include <vector>

#include "atelier/modulation.h"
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

/// Was ein Strich mit der Ebene macht (Spec 03 §5–6). Alle drei nutzen Form, Körnung und Strichpfad des Pinsels.
enum class BrushTool : int32_t {
    Paint = 0,   ///< Farbe auftragen
    Smudge = 1,  ///< Wischen: zieht die Pixel unter dem vorigen Dab zum aktuellen; opacity = Wischstärke
    Erase = 2,   ///< Radieren: nimmt Deckung weg (Destination-out); opacity = wie viel entfernt wird
};

/// Graustufenbild für Form oder Körnung: weiß = volle Farbe bzw. volle Wirkung. Zeile 0 oben, ohne Padding.
struct BrushImage {
    int32_t width = 0;
    int32_t height = 0;
    std::vector<uint8_t> gray;

    bool valid() const {
        return width > 0 && height > 0 && gray.size() == static_cast<size_t>(width) * static_cast<size_t>(height);
    }
};

/// Glättung des Strichpfads (Spec 03 §3.2), Anteile 0..1; 0 = aus.
struct SmoothingParams {
    float streamLine = 0.0f;          ///< Nachzieh-Filter auf die Lage: der Strich „hängt" am Stift
    float streamLinePressure = 0.0f;  ///< dasselbe für den Druck: Druck baut sich weicher auf
    float stabilization = 0.0f;       ///< Mittel über ein Zeitfenster, wirkt bei schnellen Strichen stärker
    float motionFilter = 0.0f;        ///< Tiefpass gegen Zittern, unabhängig von der Geschwindigkeit
    float motionExpression = 0.0f;    ///< gibt einen Teil der gefilterten Bewegung zurück
};

/// Verjüngung an Anfang und Ende (Spec 03 §3.3), Anteile 0..1.
struct TaperParams {
    float start = 0.0f;    ///< Länge am Anfang; 1 = BrushParams::kTaperDiameters Pinseldurchmesser
    float end = 0.0f;      ///< Länge am Ende, ebenso
    float size = 1.0f;     ///< wie stark der Strich zur Spitze schmaler wird
    float opacity = 0.0f;  ///< wie durchsichtig die Spitze wird
    float tip = 0.0f;      ///< Dicke der Spitze: 0 = fein, 1 = so dick wie der Strich

    bool active() const { return start > 0.0f || end > 0.0f; }
};

/// Farbschwankung (Spec 03 §3.8), Anteile 0..1. Pro Dab (Stempel) bzw. einmal pro Strich.
struct ColorJitter {
    float hue = 0.0f;         ///< Farbton um bis zu ± halben Kreis
    float saturation = 0.0f;  ///< Sättigung sinkt um bis zu diesen Anteil
    float brightness = 0.0f;  ///< heller, bis Weiß
    float darkness = 0.0f;    ///< dunkler, bis Schwarz
    float secondary = 0.0f;   ///< pro Dab: Wahrscheinlichkeit der Sekundärfarbe; pro Strich: Mischung bis zu diesem Anteil

    bool active() const { return hue > 0.0f || saturation > 0.0f || brightness > 0.0f || darkness > 0.0f || secondary > 0.0f; }
    bool operator==(const ColorJitter&) const = default;
};

/// Farbe abhängig von einer Stifteingabe (Druck, Neigung, Drehung). Wirkung w = Anteil · q mit q = 1 − Druck bzw.
/// Neigung (0 senkrecht … 1 flach) bzw. (1 − cos Drehung)/2: Farbton verschiebt sich um w/2 Kreis (negativ
/// gegenläufig), Sättigung sinkt um w, Helligkeit sinkt um w, die Sekundärfarbe mischt sich zu w ein.
struct ColorResponse {
    float hue = 0.0f;  ///< −1..1
    float saturation = 0.0f;
    float brightness = 0.0f;
    float secondary = 0.0f;

    bool active() const { return hue != 0.0f || saturation > 0.0f || brightness > 0.0f || secondary > 0.0f; }
    bool operator==(const ColorResponse&) const = default;
};

/// Farbdynamik (Spec 03 §3.8).
struct ColorDynamics {
    ColorJitter stamp;
    ColorJitter stroke;
    ColorResponse pressure;
    ColorResponse tilt;
    ColorResponse roll;

    bool active() const { return stamp.active() || stroke.active() || pressure.active() || tilt.active() || roll.active(); }
    bool operator==(const ColorDynamics&) const = default;
};

/// Dynamik (Spec 03 §3.9). Geschwindigkeit −1..1: positiv = schnell kleiner/durchsichtiger bzw. größerer Abstand,
/// negativ = langsam. Jitter 0..1 pro Dab.
struct SpeedDynamics {
    float size = 0.0f;
    float opacity = 0.0f;
    float spacing = 0.0f;
    float jitterSize = 0.0f;
    float jitterOpacity = 0.0f;

    bool operator==(const SpeedDynamics&) const = default;
};

/// Nassmischung (Spec 03 §3.7), Anteile 0..1. Mit Zug, Ladung oder Unschärfe malt der Pinsel direkt und nimmt
/// dabei vorhandene Farbe mit wie beim Wischen.
struct WetMix {
    float dilution = 0.0f;  ///< Wasser: Dabs werden bis zu 90 % durchsichtiger
    float charge = 0.0f;    ///< Ladung: Farbe geht über (2 + 60 · charge) Durchmesser aus, danach wird nur noch gewischt; 0 = nie
    float attack = 1.0f;    ///< wie stark Farbe haftet (Deckung · attack)
    float pull = 0.0f;      ///< Anteil der mitgezogenen Leinwandfarbe
    float grade = 0.0f;     ///< Klumpigkeit der Deckung (rhi::DabStyle::grade)
    float blur = 0.0f;      ///< Weichzeichnung der mitgenommenen Farbe, bis zu einem halben Radius
    float blurJitter = 0.0f;     ///< Unschärfe schwankt pro Dab
    float wetnessJitter = 0.0f;  ///< Verdünnung und Zug schwanken pro Strich

    /// Nimmt der Pinsel Leinwandfarbe mit (malt dann direkt)?
    bool picksUp() const { return pull > 0.0f || charge > 0.0f || blur > 0.0f; }
    bool operator==(const WetMix&) const = default;
};

/// Flache Wertefolgen der Gruppen aus §3.7–3.9 für JNI und Aufzeichnungen; Reihenfolge wie die Felder,
/// bei der Farbdynamik stamp, stroke (je 5), pressure, tilt, roll (je 4). Änderungen nur paarweise mit BrushStyle.kt.
inline constexpr int32_t kColorDynamicsFloats = 22;
inline constexpr int32_t kSpeedDynamicsFloats = 5;
inline constexpr int32_t kWetMixFloats = 8;
void pack(const ColorDynamics& d, float* out);
void unpack(const float* in, ColorDynamics& d);
void pack(const SpeedDynamics& d, float* out);
void unpack(const float* in, SpeedDynamics& d);
void pack(const WetMix& w, float* out);
void unpack(const float* in, WetMix& w);

/// Lasso-Füllung (Spec 13 §3.1): der Strich füllt die umfahrene Fläche, statt Dabs zu setzen.
enum class LassoMode : int32_t {
    Off = 0,
    Area = 1,     ///< die Fläche wächst mit dem Strich
    Outline = 2,  ///< der Strich zeigt eine Linie, gefüllt wird beim Absetzen
};

/// Parameter eines Pinsels; Größen in Leinwandpixeln, Anteile 0..1 sofern nicht anders angegeben.
struct BrushParams {
    float maxDiameter = 24.0f;     ///< Durchmesser ohne Abschwächung durch Druck, Neigung oder Drehung
    float spacing = 0.1f;          ///< Abstand zwischen Dabs als Anteil des aktuellen Durchmessers
    float hardness = 0.8f;         ///< nur runde Form: 0 = ganz weich, 1 = harte Kante (Kantenglättung bleibt)
    float flow = 1.0f;             ///< Deckkraft pro Dab
    float opacity = 1.0f;          ///< Deckkraft des ganzen Strichs (Seitenleiste); Dabs überdecken sich darin nicht
    rhi::Color color{0.08f, 0.08f, 0.10f, 1.0f};  ///< nicht premultiplied
    RenderMode renderMode = RenderMode::UniformGlaze;  ///< Rendering (§3.6, §4); Wischen malt immer direkt
    BrushTool tool = BrushTool::Paint;  ///< Malen, Wischen oder Radieren (§5–6); Farbe zählt nur beim Malen
    SmoothingParams smoothing;  ///< Stabilisierung (§3.2)
    TaperParams pressureTaper;  ///< Verjüngung für Stifte (§3.3)
    TaperParams touchTaper;     ///< Verjüngung für Finger
    /// Kopplung an Druck, Neigung und Drehung (§3.0): Größe, Fluss, Rundheit, Körnungstiefe und Jitter sind
    /// jeweils Basiswert × Modulation::factor pro Dab.
    PenDynamics dynamics;

    // Strichpfad (§3.1)
    float spacingJitter = 0.0f;  ///< Abstand schwankt pro Dab um bis zu ± diesen Anteil
    float jitterLateral = 0.0f;  ///< Versatz quer zum Pfad, bis zu ± Anteil des Durchmessers
    float jitterLinear = 0.0f;   ///< Versatz entlang des Pfads, bis zu ± Anteil des Durchmessers
    /// Abfall: Deckkraft nimmt über die Strichlänge ab. 0 = aus; sonst ist der Strich nach
    /// (1 + kFallOffDiameters · (1 − fallOff)) Pinseldurchmessern ausgeblendet, linear.
    float fallOff = 0.0f;

    ColorDynamics colorDynamics;            ///< §3.8, nur beim Malen
    rhi::Color secondaryColor{1.0f, 1.0f, 1.0f, 1.0f};  ///< Sekundärfarbe (zweite Farbe des Farbpanels)
    SpeedDynamics speed;                    ///< §3.9
    WetMix wetMix;                          ///< §3.7
    LassoMode lasso = LassoMode::Off;       ///< nur beim Malen und Radieren
    bool paper = true;                      ///< nimmt das Papier der Leinwand an (Spec 13 §3.2); nur beim Malen

    /// Dual Brush (§3.14): zweiter Pinsel entlang desselben Pfads, mit combineMode auf den ersten gelegt. Größe,
    /// Deckkraft, Farben und Werkzeug kommen vom ersten (secondaryFor). Nur beim Malen.
    std::shared_ptr<const BrushParams> secondary;
    BlendMode combineMode = BlendMode::Normal;

    /// Ist das ein Dual Brush, der gerade malt?
    bool dual() const { return secondary != nullptr && tool == BrushTool::Paint; }

    /// Malt der Pinsel mit Nassmischung (nimmt Farbe der Ebene mit)?
    bool wetPaint() const { return tool == BrushTool::Paint && wetMix.picksUp() && secondary == nullptr; }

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
    /// Längste Verjüngung (TaperParams::start/end = 1) in Pinseldurchmessern.
    static constexpr float kTaperDiameters = 8.0f;
    /// Längster Abfall (fallOff knapp über 0) in Pinseldurchmessern.
    static constexpr float kFallOffDiameters = 64.0f;

    /// Kurzform der bisherigen Größenspanne: Durchmesser bei Druck 0 als Anteil, linear bis zum vollen Druck.
    void setMinDiameterRatio(float ratio) {
        dynamics.size.pressure = 1.0f - (ratio < 0.0f ? 0.0f : ratio > 1.0f ? 1.0f : ratio);
        dynamics.size.pressureCurve = {};
    }
};

/// Zweiter Teil eines Dual Brush mit den Werten des ersten (Größe, Deckkraft, Farben, Werkzeug).
BrushParams secondaryFor(const BrushParams& primary);

/// Pinsel eines Lasso-Strichs: Farbe, Deckkraft, Werkzeug und Glättung bleiben, gezeichnet wird nur noch eine dünne Linie
/// der Breite lineWidth (Leinwandpixel).
BrushParams lassoBrush(const BrushParams& brush, float lineWidth);

/// Ein Abtastpunkt des Strichs in Leinwandpixeln.
struct StrokePoint {
    float x = 0.0f;
    float y = 0.0f;
    float pressure = 1.0f;  ///< 0..1, außerhalb wird begrenzt
    float azimuth = 0.0f;   ///< Bogenmaß im Uhrzeigersinn, 0 = Stift zeigt nach oben (in Leinwandrichtung)
    float tilt = 0.0f;      ///< Neigung, Bogenmaß: 0 = senkrecht, π/2 = flach
    float roll = 0.0f;      ///< Drehung um die Stiftachse, Bogenmaß (0, wenn nicht gemeldet)
    float speed = 0.0f;     ///< Geschwindigkeit 0 (ruhig) … 1 (schnell), geglättet (StrokeFilter)

    PenInput pen() const { return {pressure, tilt, roll}; }
};

/// Punkt zwischen a und b: Lage, Druck und Neigung linear, Azimut und Drehung über den kürzeren Winkel.
StrokePoint interpolate(const StrokePoint& a, const StrokePoint& b, float t);
/// Übernimmt die Stift-Werte (alles außer der Lage).
inline void takePen(StrokePoint& target, const StrokePoint& source) {
    target.speed = source.speed;
    target.pressure = source.pressure;
    target.azimuth = source.azimuth;
    target.tilt = source.tilt;
    target.roll = source.roll;
}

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

/// Zerlegt einen Strich in Dabs und wertet dabei Form, Körnung, Jitter und Verjüngung aus.
///
/// Der Abstand wird entlang des Pfads gemessen und über Segmentgrenzen fortgeführt: wie die Eingabe in Events
/// zerfällt, ändert die Dabs nicht – auch nicht die zufälligen Anteile, denn der Zufall wird nur pro Dab in fester
/// Reihenfolge gezogen. Zwischen zwei Punkten wird linear interpoliert (Position, Druck, Azimut); Kurven liefert
/// der vorgeschaltete StrokeFilter.
///
/// Verjüngung am Ende braucht das Strichende: so viel Pfad, wie die End-Verjüngung lang ist, hält der Builder
/// zurück, bis finish aufgerufen wird. Bis dahin zeigt flushPreview (auf einer Kopie) den zurückgehaltenen Teil
/// unverjüngt an. Mit Verjüngung am Anfang wartet der erste Dab auf die erste Bewegung; ein Tipp ohne Bewegung
/// ergibt einen Punkt in voller Größe.
class StrokeBuilder {
public:
    /// Untergrenze des Dab-Abstands in Pixeln, damit winzige Pinsel nicht explodieren.
    static constexpr float kMinSpacingPx = 0.25f;
    /// Reichweite des zufälligen Körnungs-Startpunkts in Leinwandpixeln bei grainOffsetJitter = 1.
    static constexpr float kGrainOffsetRange = 1024.0f;

    explicit StrokeBuilder(BrushParams brush = {}) : brush_(brush) {}

    const BrushParams& brush() const { return brush_; }
    void setBrush(const BrushParams& brush) { brush_ = brush; }

    /// Startet einen Strich (touch: Finger, dann gilt touchTaper). Ohne Verjüngung landet der erste Dab sofort.
    void begin(StrokePoint point, std::vector<rhi::DabInstance>& out, uint64_t seed = 0, bool touch = false);

    /// Verlängert den Strich bis point und hängt alle fälligen Dabs an.
    void moveTo(StrokePoint point, std::vector<rhi::DabInstance>& out);

    /// Beendet den Strich: der zurückgehaltene Rest kommt mit End-Verjüngung.
    void finish(std::vector<rhi::DabInstance>& out);

    /// Gibt den zurückgehaltenen Rest ohne End-Verjüngung aus – zur Anzeige auf einer Kopie des Builders.
    void flushPreview(std::vector<rhi::DabInstance>& out);

    /// Zuletzt erhaltener Punkt des Strichs.
    const StrokePoint& lastPoint() const { return input_; }

    /// Bricht den Strich ab, ohne den Rest auszugeben.
    void end() {
        active_ = false;
        held_.clear();
    }
    bool active() const { return active_; }

    /// Durchmesser für die Stift-Werte (ohne Verjüngung).
    float diameterFor(const PenInput& pen) const;
    float diameterFor(float pressure) const { return diameterFor(PenInput{pressure}); }
    float spacingFor(float pressure) const;
    /// Länge einer Verjüngung in Leinwandpixeln.
    float taperLength(float amount) const { return amount * BrushParams::kTaperDiameters * brush_.maxDiameter; }

private:
    struct Held {
        StrokePoint point;
        float length;  ///< Pfadlänge vom Strichanfang bis hier
    };
    const TaperParams& taper() const { return touch_ ? brush_.touchTaper : brush_.pressureTaper; }
    /// Gibt den zurückgehaltenen Pfad bis zur Pfadlänge limit aus.
    void release(float limit, bool unmovedStart, std::vector<rhi::DabInstance>& out);
    void emitStart(std::vector<rhi::DabInstance>& out);
    /// Läuft von last_ geradlinig nach point und setzt die fälligen Dabs.
    void walkTo(StrokePoint point, std::vector<rhi::DabInstance>& out);
    /// Hängt die Dabs einer Position an (s = Pfadlänge); liefert den verwendeten Durchmesser.
    float emit(StrokePoint point, float direction, float s, std::vector<rhi::DabInstance>& out);
    float nextSpacing(float diameter, const StrokePoint& point);
    /// Farbe eines Dabs mit Farbdynamik (§3.8); zieht Zufall nur für aktive Schwankungen.
    rhi::Color dabColor(const StrokePoint& point);

    BrushParams brush_;
    StrokePoint last_;   ///< Ende des ausgegebenen Pfads
    StrokePoint input_;  ///< zuletzt erhaltener Punkt
    std::deque<Held> held_;
    StrokeRandom random_;
    float direction_ = 0.0f;   ///< Richtung des letzten Segments; vor der ersten Bewegung 0 (nach rechts)
    float startAngle_ = 0.0f;  ///< zufällige Startdrehung (randomized)
    float grainOffsetX_ = 0.0f;
    float grainOffsetY_ = 0.0f;
    rhi::Color strokeColor_;   ///< Pinselfarbe nach der Schwankung pro Strich (§3.8)
    float wetness_ = 1.0f;     ///< Nässe dieses Strichs (§3.7 Nässe-Jitter)
    float distanceToNext_ = 0.0f;
    float total_ = 0.0f;      ///< Pfadlänge bis input_
    float head_ = 0.0f;       ///< Pfadlänge bis last_
    float endLength_ = 0.0f;  ///< wirksame End-Verjüngung während finish
    bool touch_ = false;
    bool started_ = false;   ///< erster Dab gesetzt
    bool ending_ = false;
    bool fullSize_ = false;  ///< Tipp ohne Bewegung: ohne Verjüngung
    bool active_ = false;
};

}  // namespace atelier

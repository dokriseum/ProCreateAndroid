#pragma once

// QuickShape (Spec 08 §2): erkennt aus den Punkten eines Strichs eine Form und beschreibt sie über wenige Punkte,
// aus denen der Renderer den Strich neu zeichnet. Reine Geometrie ohne GPU, in Leinwandpixeln.

#include <cstddef>
#include <cstdint>
#include <vector>

namespace atelier {

struct ShapePoint {
    float x = 0.0f;
    float y = 0.0f;
};

/// Werte sind Teil der JNI-Grenze (app.atelier.engine.ShapeType).
enum class ShapeType : int32_t {
    None = 0,
    Line = 1,      ///< points: Anfang, Ende
    Arc = 2,       ///< points: Anfang, Punkt auf dem Bogen, Ende (Kreis durch die drei Punkte)
    Polyline = 3,  ///< points: Ecken der Reihe nach; closed = Linienzug schließt sich
    Ellipse = 4,   ///< points: Mitte, Mitte + u, Mitte + v (u ⟂ v, Halbachsen)
    Circle = 5,    ///< wie Ellipse mit |u| = |v|
    Triangle = 6,  ///< points: drei Ecken
    Quad = 7,      ///< points: vier Ecken
};

struct QuickShape {
    ShapeType type = ShapeType::None;
    std::vector<ShapePoint> points;
    bool closed = false;     ///< nur Polyline (Dreieck, Viereck und Ellipse sind immer geschlossen)
    float startAngle = 0.0f;  ///< Ellipse/Kreis: Parameter t des Startpunkts (Mitte + u·cos t + v·sin t)

    bool isClosed() const;
    explicit operator bool() const { return type != ShapeType::None; }
};

/// Erkennt die Form der Punkte (Douglas-Peucker für Ecken, Kreis-Fit nach Kåsa, Ellipsen-Fit nach Fitzgibbon in der
/// Variante von Halíř/Flusser). None, wenn der Strich zu kurz ist oder zu keiner Form passt.
QuickShape recognizeShape(const std::vector<ShapePoint>& points);

/// Gibt es eine „perfekte" Fassung (Linie in 15°-Schritten, Ellipse → Kreis, Dreieck → gleichseitig, Viereck →
/// Quadrat, Linienzug → Segmente in 15°-Schritten)?
bool hasPerfectShape(ShapeType type);
QuickShape perfectShape(const QuickShape& shape);

/// Punkt, um den Ziehen nach dem Einrasten dreht und skaliert: offene Formen um ihren Anfang (das Ende folgt dem
/// Finger), geschlossene um ihre Mitte.
ShapePoint shapeAnchor(const QuickShape& shape);
/// Ähnlichkeitsabbildung um anchor (Winkel im Bogenmaß).
QuickShape transformShape(const QuickShape& shape, ShapePoint anchor, float scale, float angle);
/// Mitte der Griffe (für gleichmäßiges Skalieren beim Bearbeiten).
ShapePoint shapeCenter(const QuickShape& shape);

/// Der Pfad zum Zeichnen: dicht abgetastet (höchstens step Pixel Abstand), Ecken exakt; geschlossene Formen enden
/// wieder am Anfang.
std::vector<ShapePoint> shapePath(const QuickShape& shape, float step);

/// Griffe zum Bearbeiten (Spec 08 §2 „Form bearbeiten"): Ecken, Bogenpunkte bzw. die vier Achsenenden.
std::vector<ShapePoint> shapeHandles(const QuickShape& shape);
/// Verschiebt Griff index nach to (Ellipse: Achse spiegelbildlich, Kreis: Radius).
QuickShape moveShapeHandle(const QuickShape& shape, size_t index, ShapePoint to);

}  // namespace atelier

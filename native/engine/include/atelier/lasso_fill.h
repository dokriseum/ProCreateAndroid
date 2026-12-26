#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <vector>

#include "atelier/guides.h"
#include "atelier/quickshape.h"
#include "atelier/rhi/rhi.h"
#include "atelier/types.h"

namespace atelier {

/// Fläche eines umfahrenen Wegs (Lasso-Füllung, Spec 13 §3.1), Punkt für Punkt wachsend.
///
/// Der Weg ist immer mit einer Geraden zum Anfang geschlossen. Kommt ein Punkt dazu, ändert sich die Fläche genau um
/// das Dreieck Anfang – voriger Punkt – neuer Punkt; nur dessen Pixel werden angefasst. Je Pixel steht die Umlaufzahl
/// mal Deckung in 1/kUnit, gerechnet in ganzen Zahlen: gemeinsame Kanten zweier Dreiecke heben sich exakt auf, und das
/// Ergebnis hängt nicht davon ab, in wie vielen Schritten der Weg kam. Innen ist, wo die Umlaufzahl nicht null ist.
///
/// Jede Symmetrie-Kopie zählt für sich, sonst höben sich gespiegelte Umläufe auf; gezeigt wird die Vereinigung.
/// Speicher entsteht nur in Zellen, die die Fläche berührt.
class LassoFill {
public:
    /// Deckung eines ganz umschlossenen Pixels bei Umlaufzahl 1; reicht in 16 Bit für 255 Umläufe.
    static constexpr int32_t kUnit = 128;
    /// Kantenlänge einer Zelle: kleinste Einheit für Speicher und Hochladen (teilt die Tile-Größe).
    static constexpr int32_t kCell = 64;

    /// Beginnt eine neue Fläche ohne Punkte.
    void begin(SurfaceSize canvas, std::vector<SymmetryCopy> copies = {}, float originX = 0.0f, float originY = 0.0f);
    /// Gibt allen Speicher frei.
    void end();

    /// Verlängert den Weg; der erste Punkt ist der Anfang. Ungültige Punkte zählen nicht.
    void add(ShapePoint point);
    void add(const std::vector<ShapePoint>& points) {
        for (const ShapePoint& p : points) add(p);
    }

    /// Geschätzte Arbeit für diese Punkte in Pixeln (für das Arbeitslimit je Bild).
    double cost(const std::vector<ShapePoint>& points) const;

    /// Deckung eines Leinwandpixels, 0..255.
    uint8_t coverage(int32_t x, int32_t y) const;
    /// Deckung eines Rechtecks, Zeile 0 oben, ohne Padding.
    void coverage(int32_t x, int32_t y, int32_t width, int32_t height, std::vector<uint8_t>& out) const;
    /// Liegt im Rechteck etwas von der Fläche?
    bool touches(const rhi::Rect& rect) const;

    /// Seit dem letzten Aufruf geänderte Bereiche: Zellen, nebeneinanderliegende zusammengefasst, an der Leinwand
    /// beschnitten.
    std::vector<rhi::Rect> takeDirty();

    /// Seit begin angefasste Pixel (Tests: der Aufwand folgt dem Zuwachs).
    uint64_t touchedPixels() const { return touched_; }

private:
    using Cell = std::array<int16_t, static_cast<size_t>(kCell) * kCell>;
    /// Punkt mit y in 1/kUnit: Zeilenanteile sind damit ganze Zahlen.
    struct Vertex {
        double x = 0.0;
        int32_t y = 0;
    };
    /// Fläche einer Kopie.
    struct Field {
        std::vector<std::unique_ptr<Cell>> cells;
        Vertex start;
        Vertex last;
    };

    static Vertex vertexOf(float x, float y);
    Vertex mapped(ShapePoint point, size_t field) const;
    void triangle(Field& field, const Vertex& a, const Vertex& b, const Vertex& c);
    /// Trägt den Rand der Kante a → b in Zeile row als Differenzen in row_ ein (links 0, rechts der volle Anteil).
    void edgeRow(const Vertex& a, const Vertex& b, int32_t row, int32_t left, int32_t right);
    /// Deckung 0..kUnit an einer Stelle.
    int32_t unitCoverage(size_t cell, size_t offset) const;

    SurfaceSize canvas_{};
    int32_t columns_ = 0;
    int32_t rows_ = 0;
    std::vector<SymmetryCopy> copies_;
    float originX_ = 0.0f, originY_ = 0.0f;
    std::vector<Field> fields_;  ///< 0 = der Weg selbst, dann die Kopien
    bool started_ = false;
    ShapePoint first_, previous_;  ///< für cost
    std::vector<bool> dirty_;      ///< je Zelle
    std::vector<size_t> dirtyList_;
    std::vector<int32_t> row_;  ///< Zwischenspeicher einer Zeile
    uint64_t touched_ = 0;
};

}  // namespace atelier

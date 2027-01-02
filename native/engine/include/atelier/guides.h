#pragma once

// Zeichenhilfen (Spec 08 §1): Assistiertes Zeichnen für Raster, Isometrisch und Perspektive (Strich auf eine Gerade
// projizieren) und Symmetrie (Dabs in Echtzeit vervielfältigen). Reine Geometrie in Leinwandpixeln.

#include <algorithm>
#include <cstdint>
#include <vector>

#include "atelier/quickshape.h"
#include "atelier/rhi/rhi.h"

namespace atelier {

/// Werte sind Teil der JNI-Grenze (app.atelier.core.document.GuideType / SymmetryMode).
enum class GuideType : int32_t { None = 0, Grid = 1, Isometric = 2, Perspective = 3, Symmetry = 4 };
enum class SymmetryMode : int32_t { Vertical = 0, Horizontal = 1, Quadrant = 2, Radial = 3 };

/// Radialsymmetrie (Spec 13 §7.1): erlaubte Zahl der Segmente.
constexpr int32_t kMinSectors = 2;
constexpr int32_t kMaxSectors = 32;
constexpr int32_t kDefaultSectors = 8;

struct GuideParams {
    GuideType type = GuideType::None;
    /// Assistiertes Zeichnen auf der aktiven Ebene; ohne zeichnet die Hilfe nur Linien (in Kotlin).
    bool assist = false;
    float originX = 0.0f;  ///< Raster bzw. Symmetrieachsen: Ursprung
    float originY = 0.0f;
    float rotation = 0.0f;  ///< Bogenmaß
    std::vector<ShapePoint> vanishing;  ///< Perspektive: 1–3 Fluchtpunkte
    SymmetryMode symmetry = SymmetryMode::Vertical;
    bool rotational = false;  ///< drehen statt spiegeln
    int32_t sectors = kDefaultSectors;  ///< Radial: Zahl der Segmente, siehe radialSectors()

    /// Projiziert die Hilfe Striche auf Geraden?
    bool projects() const {
        return assist && (type == GuideType::Grid || type == GuideType::Isometric ||
                          (type == GuideType::Perspective && !vanishing.empty()));
    }
    bool mirrors() const { return assist && type == GuideType::Symmetry; }
    /// Segmente, die wirklich gelten: in den Grenzen und beim Spiegeln gerade (sonst die nächste gerade Zahl), denn
    /// gespiegelte Segmente wechseln sich ab.
    int32_t radialSectors() const {
        const int32_t n = std::clamp(sectors, kMinSectors, kMaxSectors);
        return rotational ? n : n + n % 2;
    }
};

/// Eine Kopie der Symmetrie: lineare Abbildung um den Ursprung; gespiegelt dreht die Dab-Form gegenläufig.
struct SymmetryCopy {
    float a = 1.0f, b = 0.0f, c = 0.0f, d = 1.0f;  ///< x' = a·x + c·y, y' = b·x + d·y (relativ zum Ursprung)
    bool mirror = false;
    float angle = 0.0f;  ///< Drehung: Winkel + angle; Spiegelung an der Achse α: angle = 2α, Winkel' = angle − Winkel
};

/// Kopien ohne die Identität (Vertikal/Horizontal 1, Quadrant 3, Radial Segmente − 1).
std::vector<SymmetryCopy> symmetryCopies(const GuideParams& params);

/// Dab an der Kopie abbilden (Lage um den Ursprung, Drehung, Spiegelung über scaleY).
rhi::DabInstance mirrorDab(const rhi::DabInstance& dab, const SymmetryCopy& copy, float originX, float originY);

/// Richtungen, auf die der Strich einrasten kann, für einen Strich ab (x, y): Einheitsvektoren.
std::vector<ShapePoint> assistDirections(const GuideParams& params, float x, float y);

/// Assistiertes Zeichnen eines Strichs: die Richtung entscheidet das erste Stück (decideDistance), danach liegt jeder
/// Punkt auf der Geraden durch den Anfang.
class StrokeAssist {
public:
    void begin(const GuideParams& params, float x, float y, float decideDistance);
    void end() { active_ = false; }
    bool active() const { return active_; }
    bool decided() const { return decided_; }
    /// Projiziert (x, y). false, solange die Richtung noch offen ist (Punkt auslassen). Mit final entscheidet auch ein
    /// kürzeres Stück; ganz ohne Bewegung landet der Punkt auf dem Anfang.
    bool apply(float& x, float& y, bool final = false);
    /// Gewählte Richtung (nach decided()).
    ShapePoint direction() const { return dir_; }

private:
    bool active_ = false;
    bool decided_ = false;
    float startX_ = 0.0f, startY_ = 0.0f;
    float decide_ = 10.0f;
    std::vector<ShapePoint> candidates_;
    ShapePoint dir_{1.0f, 0.0f};
};

}  // namespace atelier

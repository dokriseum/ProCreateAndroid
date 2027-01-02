#pragma once

// Render Hardware Interface (Architektur §4.1): dünne Abstraktion über Vulkan und GLES.
// Alle Aufrufe erfolgen ausschließlich auf dem Render-Thread.

#include <cstddef>
#include <cstdint>
#include <memory>
#include <stdexcept>
#include <string>

#include "atelier/blend.h"
#include "atelier/rhi/backend.h"
#include "atelier/types.h"

namespace atelier {

/// Die GPU kann die Leinwand nicht mehr halten (kein Speicher, Inhalt nicht lesbar). Der Render-Thread der Engine
/// fängt sie ab und beendet die Sitzung; der gespeicherte Stand bleibt unberührt.
struct GpuFailure : std::runtime_error {
    using std::runtime_error::runtime_error;
};

}  // namespace atelier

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

    bool isEmpty() const { return width <= 0.0f || height <= 0.0f; }
    bool operator==(const Rect&) const = default;
};

/// Kleinstes Rechteck, das beide umfasst; leere Rechtecke zählen nicht.
inline Rect unite(const Rect& a, const Rect& b) {
    if (a.isEmpty()) return b;
    if (b.isEmpty()) return a;
    const float left = a.x < b.x ? a.x : b.x;
    const float top = a.y < b.y ? a.y : b.y;
    const float right = (a.x + a.width) > (b.x + b.width) ? (a.x + a.width) : (b.x + b.width);
    const float bottom = (a.y + a.height) > (b.y + b.height) ? (a.y + a.height) : (b.y + b.height);
    return {left, top, right - left, bottom - top};
}

/// Schnittmenge zweier Rechtecke (leer, wenn sie sich nicht überlappen).
inline Rect intersect(const Rect& a, const Rect& b) {
    const float left = a.x > b.x ? a.x : b.x;
    const float top = a.y > b.y ? a.y : b.y;
    const float right = (a.x + a.width) < (b.x + b.width) ? (a.x + a.width) : (b.x + b.width);
    const float bottom = (a.y + a.height) < (b.y + b.height) ? (a.y + a.height) : (b.y + b.height);
    if (right <= left || bottom <= top) return {};
    return {left, top, right - left, bottom - top};
}

enum class TextureFormat {
    RGBA8,    ///< 8 Bit pro Kanal, premultiplied
    RGBA16F,  ///< 16-Bit-Gleitkomma pro Kanal, premultiplied; als Zeichenziel nicht überall verfügbar
};

/// Bytes je Pixel im Speicherformat (readRegionNative/writeRegionNative).
inline constexpr size_t bytesPerPixel(TextureFormat format) { return format == TextureFormat::RGBA16F ? 8 : 4; }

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
    bool repeat = false;        ///< Quellausschnitte über die Textur hinaus wiederholen sie (z. B. Schachbrett)
    bool mipmaps = false;       ///< Verkleinerungsstufen erzeugen (Pinselformen und Körnung bei kleinen Dabs)
    /// Nur mit renderTarget: eigener Tiefenpuffer für drawMesh; clear setzt ihn mit zurück (3D-Ansicht, Spec 08 §8).
    bool depth = false;

    bool operator==(const TextureDesc&) const = default;
};

/// Ein Dab in Pixeln des aktuellen Zeichenziels: Form im Quadrat der Kantenlänge 2·radius um (x, y), um angle
/// gedreht (Bogenmaß, im Uhrzeigersinn bei Zeile 0 oben) und je Achse mit scaleX/scaleY skaliert (negativ =
/// gespiegelt). Körnung: ein Pixel p des Dabs liest die Körnung an grain + Drehung(grainAngle)·(p − Mitte), in
/// Leinwandpixeln; so liegt sie mit grain = Mitte fest auf der Leinwand und wandert mit grain = konstant mit.
/// Farbe: mit tinted > 0.5 trägt der Dab seine eigene Farbe (r, g, b, nicht premultiplied) statt DabStyle::color
/// (Farbdynamik); Alpha bleibt color.a. Wischen (DabAccumulate::Smudge): mix = Anteil der mitgenommenen Farbe am
/// Farbton, mixAlpha = Anteil ihrer Deckung (beide 1 = reines Wischen, Transparenz wird mitgezogen; Nassmischung
/// behält mit mixAlpha 0 die volle Deckung der Farbe), blur = Weichzeichnung der mitgenommenen Farbe in Pixeln der
/// Wisch-Quelle.
struct DabInstance {
    float x = 0.0f;
    float y = 0.0f;
    float radius = 0.0f;
    float opacity = 1.0f;
    float angle = 0.0f;
    float scaleX = 1.0f;
    float scaleY = 1.0f;
    float depth = 1.0f;  ///< Wirkung der Körnung 0..1
    float grainX = 0.0f;
    float grainY = 0.0f;
    float grainAngle = 0.0f;
    float blur = 0.0f;
    float r = 0.0f;
    float g = 0.0f;
    float b = 0.0f;
    float tinted = 0.0f;
    float mix = 1.0f;
    float mixAlpha = 1.0f;
    float reserved[2] = {0.0f, 0.0f};  ///< hält die Größe bei fünf vec4 für die Instanzattribute

    bool operator==(const DabInstance&) const = default;
};

class Texture;

/// Eingang von Device::drawComposite: Ausschnitt einer Textur; ohne Textur vollständig transparent.
/// Affine Abbildung x' = a·x + c·y + tx, y' = b·x + d·y + ty (Pixel, Ursprung oben links).
struct Transform2D {
    float a = 1.0f, b = 0.0f, c = 0.0f, d = 1.0f, tx = 0.0f, ty = 0.0f;

    float mapX(float x, float y) const { return a * x + c * y + tx; }
    float mapY(float x, float y) const { return b * x + d * y + ty; }
    /// Achsenparalleles Rechteck um das abgebildete Rechteck.
    Rect mapBounds(const Rect& r) const;
};

/// Wie ein Dab mit dem Inhalt des Ziels zusammenkommt.
enum class DabAccumulate {
    Over,  ///< premultiplied „über"
    Max,   ///< je Kanal das Maximum (Leichte Lasur)
    Add,   ///< Summe; auf Gleitkomma-Zielen über 1 hinaus, Leser begrenzen (siehe drawTexturedQuad)
    Erase,  ///< Destination-out: das Ziel verliert die Deckung des Dabs in allen Kanälen (Radieren); Farbe egal
    /// Wischen: Ziel = Ziel · (1 − k) + Quelle · k mit k = Deckung des Dabs und Quelle = DabStyle::smudge an
    /// DabStyle::toSmudge. Zwei Durchgänge pro Aufruf; überlappende Dabs daher einzeln zeichnen.
    Smudge,
};

/// Aussehen der Dabs eines Device::drawDabs-Aufrufs.
struct DabStyle {
    DabAccumulate accumulate = DabAccumulate::Over;
    bool harden = false;    ///< Deckung mit smoothstep härter machen (Schwere Lasur, Intensive Mischung)
    Color color;            ///< nicht premultiplied
    float hardness = 1.0f;  ///< nur runde Form: ab diesem Anteil des Radius fällt der Rand weich ab
    const Texture* shape = nullptr;  ///< Graustufen (Rotkanal) als Form, weiß = Farbe; nullptr = rund
    bool invertShape = false;
    const Texture* grain = nullptr;  ///< kachelbare Körnung (Rotkanal, mit repeat); nullptr = ohne
    float grainScale = 1.0f;         ///< Leinwandpixel pro Pixel der Körnung
    Transform2D toCanvas;  ///< Zielpixel → Leinwandpixel, in denen die Körnung liegt (Vorschau auf dem Bildschirm)
    const Texture* smudge = nullptr;  ///< nur Smudge: mitgenommene Pixel (premultiplied)
    Transform2D toSmudge;             ///< nur Smudge: Zielpixel → Pixel in smudge
    /// Abstufung (Nassmischung): Deckung über smoothstep(0.4·grade, 1 − 0.4·grade) klumpiger; 0 = aus.
    float grade = 0.0f;
    /// Papier (Spec 13 §3.2): Alpha je Leinwandpixel (repeat), schwächt die Deckung jedes Dabs ab; liegt über toCanvas
    /// fest auf der Leinwand. nullptr = ohne.
    const Texture* paper = nullptr;
};

struct CompositeInput {
    const Texture* texture = nullptr;
    Rect rect;              ///< Texturpixel, gleich groß wie das Ziel
    float opacity = 1.0f;  ///< nur overlay: Deckkraft, mit der es über source liegt (Strich-Deckkraft)
    bool erase = false;    ///< nur overlay: nimmt source seine Deckung weg, statt darüber zu liegen (Radieren)
};

/// Zusätze von Device::drawComposite für Masken, Clipping und Alpha-Sperre (Spec 04 §4). Alle wirken auf source
/// (nach overlay, vor opacity).
struct CompositeOptions {
    /// Ebenenmaske: source wird mit 1 − a + lum(rgb) des (premultiplied) Maskenpixels abgeschwächt – transparent und
    /// weiß zeigen, schwarz verbirgt.
    CompositeInput mask;
    /// Clipping: source wird mit dem Alpha dieses Eingangs abgeschwächt.
    CompositeInput clip;
    /// Alpha-Sperre beim direkten Malen: source behält seine Farbe, bekommt aber das Alpha von clip.
    bool clipReplacesAlpha = false;
    /// Alpha-Sperre beim Strich: overlay ändert nur die Farbe von source, nicht seine Deckung; Radieren wirkt nicht.
    bool overlayKeepsAlpha = false;
    /// Auswahl (Spec 06 §1): ihr Alpha schwächt overlay ab – gemalt wird nur, wo ausgewählt ist.
    CompositeInput selection;
    /// Mit selection: Ergebnis = backdrop + (source − backdrop) · Auswahl, ohne Füllmethode (Zurücksetzen außerhalb der
    /// Auswahl nach direktem Malen; backdrop ist dann der Stand davor).
    bool selectionBlend = false;
    /// Einfärben (Zwiebelhaut, Spec 08 §6): source bekommt nach Maske und Clipping die Farbe tint (nicht
    /// vormultipliziert), seine Deckung bleibt.
    bool tinted = false;
    float tint[3] = {0.0f, 0.0f, 0.0f};
    /// Filterebene (Spec 13 §5.2): statt source zu zeichnen, geht backdrop durch diese Anpassung (AdjustKind
    /// filterKind, Werte in filter, siehe filterTexels). Füllmethode, Maske und Deckkraft wirken auf das Ergebnis, die
    /// Deckung von backdrop bleibt; source und overlay entfallen.
    const Texture* filter = nullptr;
    int32_t filterKind = 0;
};

/// Ecke eines 3D-Netzes (Spec 08 §8): Lage und Normale in Weltkoordinaten, UV mit Ursprung oben links.
struct MeshVertex {
    float x = 0.0f, y = 0.0f, z = 0.0f;
    float nx = 0.0f, ny = 1.0f, nz = 0.0f;
    float u = 0.0f, v = 0.0f;
};

/// Netz auf der GPU (Ecken und Dreiecke als Indizes), angelegt mit Device::createMesh.
class Mesh {
public:
    virtual ~Mesh() = default;
    virtual size_t vertexCount() const = 0;
    virtual size_t indexCount() const = 0;
};

/// Breite der Lichttextur von Device::drawMesh: Spalten 0–3 Lichter, 4–6 Umgebung.
inline constexpr int32_t kMeshLightTexels = 8;

/// Ein Aufruf von Device::drawMesh: Dreiecke [firstIndex, firstIndex + indexCount) mit Tiefentest, ersetzend.
/// albedo ist die Farbtextur (premultiplied; transparente Stellen erscheinen hellgrau). lights ist eine RGBA8-Textur
/// kMeshLightTexels × 2: Spalte i < lightCount Zeile 0 = Richtung zum Licht (·0,5 + 0,5), Zeile 1 = Farbe ·
/// Intensität / 4; Spalten 4, 5, 6 Zeile 0 = Himmel, Horizont, Boden der Umgebung (/ 4). highlight 0..1 färbt blau
/// (gewähltes Netz). Zeichenziel muss einen Tiefenpuffer haben (TextureDesc::depth), sonst geschieht nichts.
struct MeshDraw {
    float viewProjection[16] = {};  ///< spaltenweise, OpenGL-Konvention (Tiefe −1..1, y nach oben)
    float camera[3] = {0.0f, 0.0f, 0.0f};
    float exposure = 1.0f;
    uint32_t firstIndex = 0;
    uint32_t indexCount = 0;
    float metallic = 0.0f;
    float roughness = 0.5f;
    float highlight = 0.0f;
    int32_t lightCount = 0;
    const Texture* albedo = nullptr;
    const Texture* lights = nullptr;
};

/// Ergebnis von Device::queryPresentTime.
enum class PresentStatus {
    Pending,      ///< noch nicht angezeigt oder Zeitstempel noch nicht bekannt
    Available,    ///< Anzeigezeitpunkt geliefert
    Unavailable,  ///< kommt nie (Frame verworfen, Kennung unbekannt oder keine Unterstützung)
};

class Texture {
public:
    virtual ~Texture() = default;
    virtual const TextureDesc& desc() const = 0;
};

class Device {
public:
    virtual ~Device() = default;

    /// Welches Backend dahintersteht (Anzeige im Latenz-Overlay, Protokolle).
    virtual Backend backend() const = 0;

    /// Name der GPU laut Treiber, nur für das lokale Protokoll; leer = unbekannt.
    virtual std::string gpuName() const { return {}; }

    /// true, sobald das Gerät ausgefallen ist (Treiber-Reset, Kontext verloren). Alle Inhalte sind dann weg, Lesen
    /// liefert nichts Brauchbares mehr; es hilft nur ein neues Gerät.
    virtual bool lost() const { return false; }

    /// Gemessene GPU-Zeit eines fertigen Frames (Spec 13 §1.3): frame zählt die endFrame-Aufrufe ab 1. Kommt mit
    /// Verzögerung, älteste zuerst, je Frame höchstens einmal; false, wenn nichts (mehr) vorliegt.
    virtual bool takeFrameTime(uint64_t& /* frame */, int64_t& /* nanos */) { return false; }

    /// Übergebene Frames, mit denen die GPU noch nicht fertig ist. 0 auch, wenn das Gerät es nicht weiß.
    virtual int framesInFlight() { return 0; }

    /// `pixels`: width × height Pixel im angegebenen Format, Zeilen ohne Padding; nullptr = uninitialisiert.
    virtual std::unique_ptr<Texture> createTexture(const TextureDesc& desc, const void* pixels) = 0;

    /// Beginnt einen Frame; `requested` ist die zuletzt gemeldete Oberflächengröße.
    /// Gibt die tatsächliche Größe des Zeichenpuffers zurück; leer = Frame überspringen (z. B. Oberfläche verloren).
    /// Nach einer Größenänderung kann der Puffer bis zum nächsten Präsentieren noch die alte Größe haben.
    virtual SurfaceSize beginFrame(SurfaceSize requested) = 0;

    /// true, wenn der Zeichenpuffer nach beginFrame noch den Inhalt des vorigen Frames enthält
    /// (Front-Buffer-Betrieb). Dann genügt es, geänderte Bereiche neu zu zeichnen; sonst ist der Inhalt undefiniert.
    virtual bool frameContentsPreserved() const = 0;

    /// Beschränkt clear und alle Zeichenbefehle auf ein Rechteck des aktuellen Ziels (Pixel, Ursprung oben links);
    /// nullptr hebt die Beschränkung auf. setRenderTarget und endFrame heben sie ebenfalls auf.
    virtual void setScissor(const Rect* rect) = 0;

    /// Ziel der folgenden Zeichenbefehle: eine Textur mit renderTarget = true oder nullptr für die Oberfläche.
    /// Nur innerhalb eines Frames; beginFrame und endFrame setzen auf die Oberfläche zurück.
    /// In Texturziele wird so gezeichnet, dass Pixelzeile 0 oben liegt – wie beim Hochladen.
    virtual void setRenderTarget(Texture* target) = 0;

    /// Füllt das aktuelle Ziel vollständig (ohne Mischen). Farbe premultiplied; ein Tiefenpuffer wird mit geleert.
    virtual void clear(Color color) = 0;
    /// Bildet die destination folgender drawTexturedQuad-Aufrufe ab (Zoom, Drehung, Verschieben der Ansicht);
    /// nearest = Texturen ohne Glättung abtasten (Pixel sichtbar bei starkem Zoom). nullptr hebt beides auf,
    /// ebenso setRenderTarget und endFrame. Gilt nicht für Dabs und Komposit-Aufrufe.
    virtual void setQuadTransform(const Transform2D* transform, bool nearest) = 0;

    /// Zeichnet den Ausschnitt source (Texturpixel) ins Rechteck destination des aktuellen Ziels
    /// (premultiplied „über", mit opacity 0..1 abgeschwächt). Gefiltert wird nur innerhalb von source: Nachbarn
    /// im Atlas bluten nicht ein – außer bei Texturen mit repeat, deren Ausschnitt größer sein darf. Texel mit
    /// Alpha über 1 (additiv gesammelte Gleitkomma-Puffer) werden auf Alpha 1 heruntergeteilt; ebenso das overlay
    /// von drawComposite.
    virtual void drawTexturedQuad(const Texture& texture, Rect destination, Rect source, float opacity) = 0;

    void drawTexturedQuad(const Texture& texture, Rect destination, Rect source) {
        drawTexturedQuad(texture, destination, source, 1.0f);
    }

    /// Ganze Textur als Quelle, volle Deckkraft.
    void drawTexturedQuad(const Texture& texture, Rect destination) {
        const TextureDesc& d = texture.desc();
        drawTexturedQuad(texture, destination, {0.0f, 0.0f, static_cast<float>(d.width), static_cast<float>(d.height)});
    }
    /// Dabs als instanzierte Quads in einem Aufruf (premultiplied „über"). Deckung = Form × Körnung-Tiefe ×
    /// opacity × color.a; die Körnung wirkt als mix(1, Körnung, depth).
    virtual void drawDabs(const DabInstance* dabs, size_t count, const DabStyle& style) = 0;

    /// Runde Dabs ohne Körnung; ab hardness (0..1 des Radius) fällt der Rand weich ab.
    void drawDabs(const DabInstance* dabs, size_t count, Color color, float hardness) {
        DabStyle style;
        style.color = color;
        style.hardness = hardness;
        drawDabs(dabs, count, style);
    }

    /// Legt source – vorher overlay normal darübergelegt (bzw. mit overlay.erase herausradiert), dann mit opacity abgeschwächt – per Füllmethode auf
    /// backdrop und schreibt das Ergebnis ersetzend (ohne Mischen mit dem Ziel) nach destination im aktuellen
    /// Ziel. Formeln wie atelier::composite (blend.h); Rechtecke 1:1 ohne Skalierung. Ziel darf keine der
    /// Eingangstexturen sein.
    virtual void drawComposite(Rect destination, CompositeInput source, CompositeInput backdrop, CompositeInput overlay,
                               BlendMode mode, float opacity, const CompositeOptions& options) = 0;

    void drawComposite(Rect destination, CompositeInput source, CompositeInput backdrop, CompositeInput overlay,
                       BlendMode mode, float opacity) {
        drawComposite(destination, source, backdrop, overlay, mode, opacity, CompositeOptions{});
    }

    /// Legt ein Netz an; nullptr bei Fehler (z. B. leer oder kein Speicher).
    virtual std::unique_ptr<Mesh> createMesh(const MeshVertex* vertices, size_t vertexCount, const uint32_t* indices,
                                             size_t indexCount) = 0;
    /// Zeichnet Dreiecke eines Netzes beleuchtet ins aktuelle Ziel (siehe MeshDraw).
    virtual void drawMesh(const Mesh& mesh, const MeshDraw& draw) = 0;

    /// Präsentiert den Frame.
    virtual void endFrame() = 0;

    /// Kennung des zuletzt mit endFrame übergebenen Frames für queryPresentTime; 0, wenn das Gerät
    /// keine Anzeigezeitpunkte liefert.
    virtual uint64_t lastFrameId() const = 0;

    /// Zeitpunkt (CLOCK_MONOTONIC, ns), zu dem der Frame tatsächlich auf dem Display erschien.
    /// Steht meist erst einige Frames später fest.
    virtual PresentStatus queryPresentTime(uint64_t frameId, int64_t& presentNanos) = 0;

    /// Liest einen Ausschnitt einer Render-Target-Textur als RGBA8 (Zeile 0 oben, ohne Padding). false bei Fehler.
    /// RGBA16F-Texturen werden dabei auf 8 Bit gerundet.
    virtual bool readRegion(const Texture& texture, Rect region, void* out) = 0;
    /// Schreibt RGBA8-Pixel (premultiplied, Zeile 0 oben) ersetzend in einen Ausschnitt der Textur (auch RGBA16F).
    virtual void writeRegion(Texture& texture, Rect region, const void* pixels) = 0;

    /// Wie readRegion, aber im Speicherformat der Textur (bytesPerPixel): RGBA16F als Halbfloat ohne Rundung auf
    /// 8 Bit (16-Bit-Leinwand: Speichern, Rückgängig, Export). Ohne eigene Umsetzung nur für RGBA8.
    virtual bool readRegionNative(const Texture& texture, Rect region, void* out) {
        return texture.desc().format == TextureFormat::RGBA8 && readRegion(texture, region, out);
    }
    /// Gegenstück zu readRegionNative.
    virtual void writeRegionNative(Texture& texture, Rect region, const void* pixels) {
        if (texture.desc().format == TextureFormat::RGBA8) writeRegion(texture, region, pixels);
    }

    /// Druckvorschau (Soft-Proof, Spec 05 §4) für folgende drawTexturedQuad: 0 = aus, sonst ein ColorProof-Modell
    /// (atelier/color_proof.h). Gilt bis zum nächsten Aufruf; ohne eigene Umsetzung ohne Wirkung.
    virtual void setColorProof(int32_t /*model*/) {}

    /// Werteansicht (Spec 13 §2.2) für folgende drawTexturedQuad: 0 = aus, sonst Helligkeit statt Farbe mit diesem
    /// Kontrast (atelier/value_view.h). Gilt bis zum nächsten Aufruf; ohne eigene Umsetzung ohne Wirkung.
    virtual void setValueView(float /*contrast*/) {}

    /// Liest eine Render-Target-Textur als RGBA8 zurück (Zeile 0 oben, ohne Padding), z. B. zur Sicherung
    /// vor einem Gerätewechsel. Auch außerhalb eines Frames erlaubt. false bei Fehler.
    virtual bool readTexture(const Texture& texture, void* out) = 0;
};

}  // namespace atelier::rhi

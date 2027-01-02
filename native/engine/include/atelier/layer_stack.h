#pragma once

// Ebenenstapel, wie ihn das Dokumentmodell in Kotlin vorgibt (Architektur §5, Spec 04).
// Kotlin hält die Metadaten; der Native-Kern gleicht seine Tile-Ebenen über die LayerId damit ab.

#include <array>
#include <cstdint>
#include <vector>

#include <memory>

#include "atelier/blend.h"
#include "atelier/tile_codec.h"
#include "atelier/adjust.h"
#include "atelier/rhi/rhi.h"
#include "atelier/tiles.h"

namespace atelier {

struct LayerDesc {
    int64_t id = 0;
    bool visible = true;
    float opacity = 1.0f;  ///< 0..1
    BlendMode blendMode = BlendMode::Normal;
    bool locked = false;  ///< gesperrt: nimmt keine Striche an
    LayerKind kind = LayerKind::Raster;
    /// Gruppe, in der die Ebene liegt (0 = oberste Ebene); bei einer Maske die Ebene, zu der sie gehört.
    int64_t parent = 0;
    bool alphaLock = false;
    bool clipping = false;
    bool reference = false;
    bool passThrough = false;  ///< nur Gruppen: Füllmethode „Durchreichen"
    /// Solo-Sichtbarkeit einer anderen Ebene blendet sie in der Anzeige aus; Export und Vorschaubild sehen sie.
    bool soloHidden = false;
    /// Private Ebene: fehlt im Vorschaubild der Galerie und im Zeitraffer, nicht im Export.
    bool privateLayer = false;
    /// Nur in der Anzeige (Zwiebelhaut, Spec 08 §6): trotz visible = false gezeigt; Export und Vorschaubild sehen sie nicht.
    bool viewShown = false;
    /// Nur in der Anzeige: Deckkraft mal diesen Faktor (Zwiebelhaut, Primärframe mischen).
    float viewOpacity = 1.0f;
    /// viewOpacity stammt vom Durchpausen (Spec 13 §2.2): die Pipette liest trotzdem die volle Farbe.
    bool faded = false;
    /// Nur in der Anzeige: Farbe der Ebene durch tint ersetzen, Deckung bleibt (Zwiebelhaut-Farben).
    bool tinted = false;
    std::array<float, 3> tint{0.0f, 0.0f, 0.0f};
    std::shared_ptr<const AdjustParams> filter;  ///< nur LayerKind::Filter; ohne wirkungslos

    bool operator==(const LayerDesc&) const = default;
};

struct LayerStack {
    /// Von unten nach oben, mindestens eine Ebene. Die Kinder einer Gruppe stehen in ihrer Reihenfolge irgendwo davor,
    /// eine Maske direkt nach ihrer Eigentümerin; zusammengesetzt wird nach parent (Spec 04 §2).
    std::vector<LayerDesc> layers;
    int64_t activeId = 0;
    rhi::Color background{1.0f, 1.0f, 1.0f, 1.0f};  ///< Hintergrundfarbe, nicht premultiplied
    bool backgroundVisible = true;                  ///< aus: Transparenz (Schachbrett)

    /// Eine weiße Leinwand mit einer leeren Ebene – der Zustand vor dem ersten Abgleich.
    static LayerStack initial() { return {{{1, true, 1.0f, BlendMode::Normal, false}}, 1, {1.0f, 1.0f, 1.0f, 1.0f}, true}; }
};

/// Änderung am Dokument, vom Main-Thread in Reihenfolge an den Render-Thread übergeben. Pixel-Operationen
/// beziehen sich auf den Stapel, wie er beim Ausführen gilt: z. B. erst MergeLayers, dann SyncLayers ohne die
/// zusammengeführten Ebenen.
/// Auswahl-Operation (Spec 06 §1) von DocumentCommand::Type::Select.
enum class SelectionOp : int32_t {
    Polygon = 0,    ///< points (Oberflächenkoordinaten, x/y abwechselnd) als geschlossene Fläche
    Flood = 1,      ///< zusammenhängende Fläche um (x, y) in der aktiven bzw. Referenz-Ebene, mit threshold
    Invert = 2,     ///< umkehren; ohne Auswahl wird alles ausgewählt
    Clear = 3,      ///< aufheben
    All = 4,        ///< alles
    Feather = 5,    ///< weiche Kante mit Radius amount (Leinwandpixel)
    FromLayer = 6,  ///< Deckung der Ebene target
    Load = 7,       ///< pixels: Maske in Leinwandgröße, 1 Byte je Pixel
};

/// Netz einer Transformation (Spec 06 §2): das Quellrechteck in cols × rows Felder geteilt, points = Zielpunkte der
/// (cols + 1) × (rows + 1) Knoten in Leinwandpixeln, zeilenweise, x/y abwechselnd. Affin, Perspektive und Verkrümmen
/// sind damit dasselbe.
struct TransformMesh {
    rhi::Rect source;
    int32_t cols = 1;
    int32_t rows = 1;
    std::vector<float> points;
    int32_t interpolation = 1;  ///< 0 nächster Nachbar, 1 bilinear, 2 bikubisch
};

/// Was die Füllung begrenzt (Spec 13 §4.1). Werte sind Teil der JNI-Grenze (app.atelier.core.document.FillBoundary).
enum class FillBoundary : int32_t {
    Layer = 0,      ///< die Ebene, in die gefüllt wird
    Reference = 1,  ///< die Referenz-Ebene; ohne eine wie Layer
    Visible = 2,    ///< alles Sichtbare samt Hintergrund, ohne Papier und Zwiebelhaut
};

struct FillOptions {
    FillBoundary boundary = FillBoundary::Reference;
    int32_t gap = 0;      ///< Lückenschluss in Leinwandpixeln, 0..kMaxFillGap
    bool mirror = false;  ///< mit Symmetrie auch die gespiegelten Stellen füllen
};

struct DocumentCommand {
    enum class Type {
        SyncLayers,   ///< stack übernehmen (Architektur §5)
        CopyLayer,    ///< Pixel von sources[0] nach target (beide müssen existieren, z. B. für Duplizieren)
        /// sources (Geschwister von unten nach oben, Gruppen samt Inhalt, mit Masken und Clipping) mit ihren
        /// Füllmethoden nach target zusammensetzen. Gruppe glätten: sources = ihre Kinder, target = die Gruppe.
        MergeLayers,
        ClearLayer,   ///< alle Pixel von target entfernen
        SwapPixels,   ///< Pixel-Eintrag record mit dem aktuellen Inhalt tauschen (Rückgängig = Wiederholen)
        RetainHistory,  ///< nur noch sources (Ebenen) und records erreichbar halten, den Rest freigeben
        /// ColorDrop (Spec 05 §3): Fläche um den Oberflächenpunkt (x, y) auf target mit color füllen – als Vorschau,
        /// die eine weitere FillPreview ersetzt (z. B. mit anderem threshold).
        FillPreview,
        FillCommit,  ///< Vorschau übernehmen; der vorige Inhalt wird unter record gesichert
        FillCancel,  ///< Vorschau verwerfen
        /// Gespeicherte Tiles in die Ebenen schreiben (Laden, Spec 09 §1); die Ebenen müssen abgeglichen sein.
        ImportTiles,
        /// Bild einfügen (Spec 09 §2): pixels (RGBA8 premultiplied in Leinwandgröße, Zeile 0 oben) ersetzen den
        /// Inhalt von target in allen Tiles, die das Bild berührt; leere Tiles bleiben unbelegt.
        PlaceImage,
        /// In die Maske target einfügen (Spec 13 §5.1): pixels wie bei PlaceImage, als Helligkeit über den vorhandenen
        /// Inhalt gelegt; vorher unter record sichern.
        PasteMask,
        /// Maske in ihre Eigentümerin target backen (Spec 04 §4: Anwenden); vorher unter record sichern.
        ApplyMask,
        /// Filterebene target rasterisieren (Spec 13 §5.2): das Bild darunter samt Filter wird ihr Pixelinhalt – vor dem
        /// Abgleich, der sie zur Rasterebene macht; vorher unter record sichern.
        RasterizeFilter,
        /// Farben von target umkehren (Spec 04 §6); bei einer Maske den Maskenwert.
        InvertLayer,
        /// target ganz mit color füllen (Ebene füllen); mit Alpha-Sperre nur die Farbe der vorhandenen Pixel.
        FillLayer,
        /// Auswahl ändern (selectionOp; subtract = Entfernen statt Hinzufügen). Befehle mit demselben record rechnen vom
        /// Stand vor dem ersten aus (Vorschau, z. B. Schwellwert ziehen); dieser Stand wird unter record gesichert.
        Select,
        /// Ausgewählte Pixel von sources[0] nach target kopieren (Kopieren & Einfügen); ohne Auswahl alles.
        CopySelection,
        /// Transformieren (Spec 06 §2) beginnen: Inhalt der Ebenen sources (in der Auswahl) als Original merken.
        TransformBegin,
        /// Vorschau: Original nach mesh neu abbilden (immer vom Original aus, keine wachsende Unschärfe).
        TransformUpdate,
        /// Übernehmen; den Stand davor (und die Auswahl davor) unter record sichern.
        TransformCommit,
        /// Verwerfen: Originale zurückschreiben.
        TransformCancel,
        /// Anpassung (Spec 07) auf target beginnen; subtract = Stift-Modus (Wirkung nur, wo gemalt wird).
        AdjustBegin,
        /// Parameter der Anpassung (adjust); Vorschau immer vom Original.
        AdjustSet,
        /// Stift-Modus: Punkte (Leinwandpixel, x/y abwechselnd) mit Radius amount und Deckkraft threshold auftragen.
        AdjustPaint,
        /// Vorschau: subtract = Original zeigen (Vorher), sonst das Ergebnis.
        AdjustPreview,
        /// Anwenden; den Stand davor unter record sichern.
        AdjustCommit,
        /// Verwerfen.
        AdjustCancel,
        /// QuickShape (Spec 08 §2): die zuletzt übernommene Form (Pixel-Eintrag record) bearbeiten und neu zeichnen.
        /// shapeOp 0: Griff index nach (x, y) in Leinwandpixeln; 1: um die Mitte mit Faktor amount skalieren;
        /// 2: perfekt (Ellipse ↔ Kreis, Linie 15°, Dreieck gleichseitig, Viereck Quadrat); 3: den letzten Strich nachträglich in eine Form umwandeln (record 0).
        ShapeEdit,
    };
    Type type = Type::SyncLayers;
    LayerStack stack;
    std::vector<int64_t> sources;
    int64_t target = 0;
    /// Pixel-Eintrag, unter dem MergeLayers/ClearLayer den vorigen Inhalt sichern (0 = nicht sichern).
    uint64_t record = 0;
    std::vector<uint64_t> records;  ///< nur RetainHistory
    /// Nur RetainHistory: jüngster Strich, von dem die Historie beim Absenden wissen konnte. Spätere bleiben erhalten,
    /// auch wenn sie in records fehlen (sie sind vielleicht schon übernommen, aber noch nicht gemeldet).
    uint64_t knownStroke = UINT64_MAX;
    float x = 0.0f;          ///< nur FillPreview: Oberflächenpunkt
    float y = 0.0f;
    float threshold = 0.0f;  ///< nur FillPreview: 0..1
    bool recolor = false;    ///< nur FillPreview: Umfärben (R03 §1.9) statt ColorDrop
    FillOptions fill;        ///< nur FillPreview: Grenze, Lückenschluss, Symmetrie
    rhi::Color color;        ///< nur FillPreview und FillLayer: nicht premultiplied
    std::shared_ptr<const std::vector<TileData>> tiles;  ///< nur ImportTiles
    std::shared_ptr<const std::vector<uint8_t>> pixels;  ///< nur PlaceImage, PasteMask und Select (Load)
    SelectionOp selectionOp = SelectionOp::Clear;        ///< nur Select
    bool subtract = false;                               ///< nur Select
    float amount = 0.0f;                                 ///< nur Select (Feather)
    std::shared_ptr<const std::vector<float>> points;    ///< nur Select (Polygon)
    std::shared_ptr<const TransformMesh> mesh;           ///< nur TransformUpdate
    std::shared_ptr<const AdjustParams> adjust;          ///< nur AdjustSet
    int32_t shapeOp = 0;                                 ///< nur ShapeEdit
    int32_t index = 0;                                   ///< nur ShapeEdit: Griff

    static DocumentCommand sync(LayerStack s) { return {Type::SyncLayers, std::move(s), {}, 0, 0, {}}; }
    static DocumentCommand copy(int64_t from, int64_t to) { return {Type::CopyLayer, {}, {from}, to, 0, {}}; }
    static DocumentCommand merge(std::vector<int64_t> from, int64_t to, uint64_t record = 0) {
        return {Type::MergeLayers, {}, std::move(from), to, record, {}};
    }
    static DocumentCommand clear(int64_t layer, uint64_t record = 0) {
        return {Type::ClearLayer, {}, {}, layer, record, {}};
    }
    static DocumentCommand swap(uint64_t record) { return {Type::SwapPixels, {}, {}, 0, record, {}}; }
    static DocumentCommand fillPreview(int64_t layer, float x, float y, rhi::Color color, float threshold,
                                       bool recolor = false, FillOptions options = {}) {
        DocumentCommand c;
        c.type = Type::FillPreview;
        c.recolor = recolor;
        c.fill = options;
        c.target = layer;
        c.x = x;
        c.y = y;
        c.color = color;
        c.threshold = threshold;
        return c;
    }
    static DocumentCommand importTiles(std::vector<TileData> data) {
        DocumentCommand c;
        c.type = Type::ImportTiles;
        c.tiles = std::make_shared<const std::vector<TileData>>(std::move(data));
        return c;
    }
    static DocumentCommand placeImage(int64_t layer, std::vector<uint8_t> canvasPixels) {
        DocumentCommand c;
        c.type = Type::PlaceImage;
        c.target = layer;
        c.pixels = std::make_shared<const std::vector<uint8_t>>(std::move(canvasPixels));
        return c;
    }
    static DocumentCommand pasteMask(int64_t mask, std::vector<uint8_t> canvasPixels, uint64_t record) {
        DocumentCommand c = placeImage(mask, std::move(canvasPixels));
        c.type = Type::PasteMask;
        c.record = record;
        return c;
    }
    static DocumentCommand fillCommit(uint64_t record) {
        DocumentCommand c;
        c.type = Type::FillCommit;
        c.record = record;
        return c;
    }
    /// record 0: laufende Vorschau verwerfen. Sonst die unter record übernommene Füllung: rechnet sie noch, endet sie
    /// ohne Wirkung; ist sie schon fertig, kehrt der Inhalt davor zurück.
    static DocumentCommand fillCancel(uint64_t record = 0) {
        DocumentCommand c;
        c.type = Type::FillCancel;
        c.record = record;
        return c;
    }
    static DocumentCommand applyMask(int64_t owner, uint64_t record) {
        DocumentCommand c;
        c.type = Type::ApplyMask;
        c.target = owner;
        c.record = record;
        return c;
    }
    static DocumentCommand rasterizeFilter(int64_t layer, uint64_t record) {
        DocumentCommand c;
        c.type = Type::RasterizeFilter;
        c.target = layer;
        c.record = record;
        return c;
    }
    static DocumentCommand invert(int64_t layer, uint64_t record) {
        DocumentCommand c;
        c.type = Type::InvertLayer;
        c.target = layer;
        c.record = record;
        return c;
    }
    static DocumentCommand fillLayer(int64_t layer, rhi::Color color, uint64_t record) {
        DocumentCommand c;
        c.type = Type::FillLayer;
        c.target = layer;
        c.color = color;
        c.record = record;
        return c;
    }
    static DocumentCommand select(SelectionOp op, uint64_t record) {
        DocumentCommand c;
        c.type = Type::Select;
        c.selectionOp = op;
        c.record = record;
        return c;
    }
    static DocumentCommand copySelection(int64_t from, int64_t to) {
        DocumentCommand c;
        c.type = Type::CopySelection;
        c.sources = {from};
        c.target = to;
        return c;
    }
    static DocumentCommand transformBegin(std::vector<int64_t> layers) {
        DocumentCommand c;
        c.type = Type::TransformBegin;
        c.sources = std::move(layers);
        return c;
    }
    static DocumentCommand transformUpdate(TransformMesh mesh) {
        DocumentCommand c;
        c.type = Type::TransformUpdate;
        c.mesh = std::make_shared<const TransformMesh>(std::move(mesh));
        return c;
    }
    static DocumentCommand transformCommit(uint64_t record) {
        DocumentCommand c;
        c.type = Type::TransformCommit;
        c.record = record;
        return c;
    }
    static DocumentCommand shapeEdit(uint64_t record, int32_t op, int32_t index, float x, float y, float amount) {
        DocumentCommand c;
        c.type = Type::ShapeEdit;
        c.record = record;
        c.shapeOp = op;
        c.index = index;
        c.x = x;
        c.y = y;
        c.amount = amount;
        return c;
    }
    static DocumentCommand transformCancel() {
        DocumentCommand c;
        c.type = Type::TransformCancel;
        return c;
    }
    static DocumentCommand adjustCommand(Type type) {
        DocumentCommand c;
        c.type = type;
        return c;
    }
    static DocumentCommand retain(std::vector<int64_t> layers, std::vector<uint64_t> records) {
        return {Type::RetainHistory, {}, std::move(layers), 0, 0, std::move(records)};
    }
};

}  // namespace atelier

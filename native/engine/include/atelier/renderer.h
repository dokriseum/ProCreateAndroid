#pragma once

#include <atomic>
#include <array>
#include <cstdint>
#include <deque>
#include <functional>
#include <limits>
#include <future>
#include <map>
#include <memory>
#include <optional>
#include <set>
#include <unordered_map>
#include <vector>

#include "atelier/brush.h"
#include "atelier/flood_fill.h"
#include "atelier/input.h"
#include "atelier/guides.h"
#include "atelier/lasso_fill.h"
#include "atelier/paper.h"
#include "atelier/layer_stack.h"
#include "atelier/model3d.h"
#include "atelier/quickshape.h"
#include "atelier/rhi/rhi.h"
#include "atelier/stroke_filter.h"
#include "atelier/tile_store.h"
#include "atelier/tiles.h"
#include "atelier/types.h"
#include "atelier/undo.h"

namespace atelier {

/// Deckkraft der Streifen über dem nicht Ausgewählten (Spec 06 §1) an Leinwandpixel (x, y) bei Auswahlwert
/// [selected] (255 = ausgewählt); [visibility] 0..1 aus Aktionen › Einstellungen (Spec 02 §4) skaliert sie.
float selectionShade(int32_t x, int32_t y, uint8_t selected, float visibility);

/// Hintergrundfarbe der Arbeitsfläche um die Leinwand (dunkle Oberfläche, Spec 02).
inline constexpr rhi::Color kWorkspaceColor{0.110f, 0.110f, 0.118f, 1.0f};

/// Ansicht der Leinwand, wie sie die Gesten setzen (Spec 02 §2): Leinwandpunkt (0, 0) liegt bei origin, gedreht
/// um rotation (Bogenmaß, im Uhrzeigersinn) und skaliert mit scale Bildschirmpixeln pro Leinwandpixel.
struct ViewTransform {
    float scale = 1.0f;
    float rotation = 0.0f;
    float originX = 0.0f;
    float originY = 0.0f;
    bool mirrored = false;  ///< waagerecht gespiegelt gezeigt (Spec 13 §2.2): erst spiegeln, dann drehen

    bool operator==(const ViewTransform&) const = default;
};

/// Ansichtshilfen nur für den Bildschirm (Spec 13 §2.2).
struct ViewAids {
    float values = 0.0f;      ///< Werteansicht: 0 = aus, sonst der Kontrast (1 = unverändert)
    bool smoothZoom = false;  ///< auch über kNearestZoom geglättet statt mit sichtbaren Pixeln

    bool operator==(const ViewAids&) const = default;
};

/// Abbildung zwischen Leinwand- und Bildschirmpixeln: eingepasst und zentriert oder nach einer ViewTransform.
struct CanvasLayout {
    rhi::Rect screenRect;  ///< achsenparalleles Rechteck um die Leinwand auf der Oberfläche
    float scale = 1.0f;    ///< Bildschirmpixel pro Leinwandpixel
    float rotation = 0.0f;
    float originX = 0.0f;  ///< Bildschirmlage des Leinwandpunkts (0, 0)
    float originY = 0.0f;
    bool mirrored = false;

    rhi::Transform2D transform() const;
    /// Umkehrung von transform(): Bildschirm- → Leinwandpixel.
    rhi::Transform2D inverse() const;
    StrokePoint toCanvas(float screenX, float screenY, float pressure) const;
    float screenX(float canvasX, float canvasY) const { return transform().mapX(canvasX, canvasY); }
    float screenY(float canvasX, float canvasY) const { return transform().mapY(canvasX, canvasY); }
};

/// Zeichnet die Leinwand und setzt Eingabe in Pinselstriche um.
///
/// Ebenen liegen dünn besetzt in 256²-Tiles eines GPU-Atlas (Architektur §4.3–4.4). Zusammengesetzt wird pro
/// Tile mit Füllmethoden (Spec 04 §5), die den tatsächlichen Hintergrund brauchen. Dafür gibt es drei
/// Tile-Caches:
/// - **unten** = Hintergrundfarbe ⊕ alle Ebenen unter der aktiven,
/// - **oben** = alle Ebenen über der aktiven, nur solange sie alle „Normal" sind (nur dann ist das Zusammenfassen
///   vorab erlaubt; sonst werden sie der Reihe nach über das aktuelle Bild gelegt),
/// - **fertig** = unten ⊕ (aktive Ebene ⊕ Strich, mit ihrer Füllmethode und Deckkraft) ⊕ oben – das zeigt der
///   Bildschirm. Während eines Strichs wird es für die Tiles unter neuen Dabs jedes Frame neu berechnet.
/// Alles wird tile-genau nur neu aufgebaut, wenn sich etwas ändert; Malen auf der aktiven Ebene berührt die
/// Caches unten und oben nicht.
///
/// Ablauf pro Strich (Spec 03 §2): Dabs landen im Strich-Puffer; erst beim Absetzen werden die berührten
/// Tiles der aktiven Ebene beschrieben. Ein verworfener Kontakt (InputPhase::Cancel) hinterlässt nichts.
/// Vorhergesagte Samples verlängern den Strich nur in der Anzeige und werden vom nächsten echten ersetzt.
/// Hält das Gerät den Frame-Inhalt (Front-Buffer), wird nur der geänderte Bereich neu gezeichnet.
/// Alle Methoden nur auf dem Render-Thread.
class Renderer {
public:
    /// deepColor: 16-Bit-Leinwand (Spec 01 §2) – Ebenen und Zwischenbilder als RGBA16F, sofern das Gerät
    /// Halbfloat-Zeichenziele kann (sonst RGBA8, siehe deepColor()).
    explicit Renderer(SurfaceSize canvasSize = kDefaultCanvasSize, bool deepColor = false);

    SurfaceSize canvasSize() const { return grid_.canvasSize(); }

    /// Liegen die Ebenen in 16 Bit? Vor dem ersten init der Wunsch, danach das Ergebnis.
    bool deepColor() const { return pageFormat_ == rhi::TextureFormat::RGBA16F; }
    /// Druckvorschau einer CMYK-Leinwand (ColorProof, atelier/color_proof.h); 0 = aus.
    void setColorProof(int32_t model);
    int32_t colorProof() const { return colorProof_; }
    /// Werteansicht und Glättung; wirken nur in der 2D-Anzeige, nie auf gelesene Bilder.
    void setViewAids(const ViewAids& aids);
    const ViewAids& viewAids() const { return viewAids_; }

    /// Mindestabstand der Leinwand zum Oberflächenrand in Pixeln.
    static constexpr float kCanvasMargin = 24.0f;

    /// Legt die GPU-Ressourcen an; bei release gesicherte Ebenen-Tiles werden wiederhergestellt.
    void init(rhi::Device& device);

    /// Gibt alle GPU-Ressourcen frei. Mit Gerät werden die Atlasseiten der Ebenen vorher zurückgelesen, damit
    /// das Bild einen Gerätewechsel (z. B. App-Wechsel) übersteht. Ein laufender Strich wird verworfen.
    void release(rhi::Device* device);

    /// Übernimmt Eingabe-Samples in Reihenfolge; Koordinaten beziehen sich auf eine Oberfläche der Größe surface.
    void applyInput(const InputSample* samples, size_t count, SurfaceSize surface);

    /// Zeichnet ausstehende Dabs und einen Frame im tatsächlichen Pufferformat; gibt dessen Größe zurück,
    /// leer = kein Frame (ausstehende Dabs bleiben dann für den nächsten erhalten).
    ///
    /// workLimit (Spec 13 §1.3): so viel Stricharbeit darf dieser Frame höchstens auslösen, in den Einheiten von
    /// FrameBudget. Was nicht mehr hineinpasst, folgt in den nächsten Frames (workPending); das fertige Bild ist
    /// dasselbe. Ein Schritt geht immer, damit es weitergeht.
    SurfaceSize renderFrame(rhi::Device& device, SurfaceSize requested, double workLimit = kUnlimitedWork);
    static constexpr double kUnlimitedWork = std::numeric_limits<double>::infinity();
    /// Wartet noch Stricharbeit auf die GPU, oder rechnet bzw. wächst eine Füllung?
    bool workPending() const { return !ops_.empty() || fillWorking(); }
    /// Stricharbeit des letzten Frames.
    double lastWork() const { return lastWork_; }
    /// Arbeitet alle wartenden Striche und eine laufende Füllung sofort ab (vor Lesen, Speichern und Dokument-Befehlen).
    void finishWork(rhi::Device& device);

    /// Leinwand eingepasst und zentriert auf einer Oberfläche der Größe surface.
    CanvasLayout layoutFor(SurfaceSize surface) const;
    static CanvasLayout fitCanvas(SurfaceSize canvas, SurfaceSize surface);
    static CanvasLayout layoutOf(SurfaceSize canvas, const ViewTransform& view);

    /// Ansicht aus den Gesten; nullptr = wieder einpassen. Gilt auch für die Zuordnung folgender Eingabe.
    void setView(const ViewTransform* view);
    const std::optional<ViewTransform>& view() const { return view_; }
    /// Ab diesem Zoom werden Pixel ohne Glättung gezeigt (Spec 02 §2: über 400 %).
    static constexpr float kNearestZoom = 4.0f;

    // --- Ebenen ---

    /// Gleicht Ebenen und Hintergrund mit dem Dokumentmodell ab (Architektur §5). Ebenen werden über ihre Id
    /// wiedererkannt: neue entstehen leer, entfernte geben ihre Tiles frei. Ändern sich Reihenfolge oder aktive
    /// Ebene, wird alles neu zusammengesetzt, sonst nur die Tiles der Ebenen mit geänderten Eigenschaften.
    /// Ein laufender Strich wird bei einer Änderung von Reihenfolge oder aktiver Ebene verworfen.
    void syncLayers(const LayerStack& stack);

    /// Führt eine Dokument-Änderung aus. Pixel-Operationen brauchen die GPU: ohne Gerät (device == nullptr oder
    /// noch nicht initialisiert) warten sie bis zum nächsten Frame, und alle späteren Befehle warten mit, damit die
    /// Reihenfolge erhalten bleibt.
    void submit(DocumentCommand command, rhi::Device* device);
    size_t pendingCommandCount() const { return pendingCommands_.size(); }

    /// Kantenlänge der Ebenen-Vorschaubilder (quadratischer Rahmen, Seitenverhältnis der Leinwand).
    static constexpr int32_t kThumbnailSize = 128;
    /// Wird auf dem Render-Thread mit einem neuen Vorschaubild aufgerufen (RGBA8 premultiplied, Zeile 0 oben).
    using ThumbnailSink = std::function<void(int64_t layerId, const uint8_t* rgba, int32_t width, int32_t height)>;
    void setThumbnailSink(ThumbnailSink sink) { thumbnailSink_ = std::move(sink); }
    /// Vorschaubilder pro Frame höchstens neu rechnen (jedes kostet ein Zurücklesen).
    static constexpr size_t kThumbnailsPerFrame = 2;
    /// Noch offene Vorschaubilder: dann folgt ein weiterer Frame, auch ohne neue Eingabe (viele Seiten auf einmal).
    bool thumbnailsPending() const { return strokeTexture_ && thumbnailSink_ && !thumbnailsDirty_.empty(); }

    /// Wird auf dem Render-Thread nach jedem übernommenen Strich aufgerufen: Pixel-Eintrag und Ebene.
    /// Die Historie in Kotlin macht daraus einen Rückgängig-Schritt.
    using StrokeSink = std::function<void(uint64_t record, int64_t layerId)>;
    void setStrokeSink(StrokeSink sink) { strokeSink_ = std::move(sink); }
    /// Striche nummerieren ihre Pixel-Einträge ab 1; Kotlin vergibt eigene Nummern ab kFirstDocumentRecord.
    static constexpr uint64_t kFirstDocumentRecord = 1ull << 40;

    /// QuickShape (Spec 08 §2): eine Form wurde übernommen oder bearbeitet. record ist der Pixel-Eintrag des Strichs
    /// (derselbe wie im StrokeSink; Bearbeiten ersetzt ihn, statt einen neuen anzulegen), handles in Leinwandpixeln.
    struct ShapeEvent {
        uint64_t record = 0;
        int64_t layerId = 0;
        ShapeType type = ShapeType::None;
        std::vector<ShapePoint> handles;
        bool canPerfect = false;  ///< Banner-Knopf: Kreis, Ellipse (zurück), 15°, gleichseitig, Quadrat
    };
    using ShapeSink = std::function<void(const ShapeEvent&)>;
    void setShapeSink(ShapeSink sink) { shapeSink_ = std::move(sink); }
    /// Läuft gerade eine eingerastete Form (Zeiger liegt noch)?
    bool shapeActive() const { return shape_.has_value(); }
    /// Ist die zuletzt übernommene Form noch bearbeitbar? (Pixel-Eintrag, 0 = nein)
    uint64_t editableShape() const { return lastShape_ && lastShape_->current ? lastShape_->record : 0; }
    /// Abtastung des Formpfads in Leinwandpixeln.
    static constexpr float kShapeStep = 2.0f;

    /// Speicher der Undo-Snapshots in Bytes (für das Budget der Historie).
    size_t historyBytes() const { return records_.bytes(); }
    size_t historyRecords() const { return records_.count(); }
    /// Index der Einheit der aktiven Ebene und Anzahl der Einheiten (Diagnose und Tests).
    size_t activeUnit() const { return activeUnit_; }
    size_t unitCount() const { return units_.size(); }
    /// Ebenen, die entfernt wurden, deren Pixel die Historie aber noch wiederbeleben kann.
    size_t removedLayerCount() const { return removed_.size(); }

    /// Liegen noch Undo-Kopien auf der GPU, die zurückgelesen werden sollten?
    bool hasGpuSnapshots() const { return gpuSnapshots_ > 0; }
    /// Der Stift ruht lange genug, um Undo-Kopien ohne spürbares Hängen zurückzulesen.
    bool idleForSpill() const;
    /// Ruhezeit nach der letzten Eingabe, bevor zurückgelesen wird.
    static constexpr int64_t kSpillIdleMillis = 300;
    /// So viele zuletzt benutzte Tiles bleiben beim Auslagern liegen (mehr, als ein Zeichenaufruf Quellen hat).
    static constexpr uint64_t kPinnedUses = 64;
    /// Liest bis zu maxTiles Undo-Kopien von der GPU zurück und komprimiert sie; liefert, wie viele übrig sind.
    size_t spillSnapshots(rhi::Device& device, size_t maxTiles);

    /// Diagnose und Tests: RGBA8 des Tiles einer Ebene (leer, wenn nicht belegt).
    std::vector<uint8_t> readLayerTile(rhi::Device& device, int64_t layerId, size_t tile);
    /// Pipette (Spec 05 §2): Mittelwert von size × size Leinwandpixeln um (canvasX, canvasY), premultiplied 0..1 –
    /// aus dem fertigen Bild (mit Hintergrund) oder nur aus der aktiven Ebene. Außerhalb der Leinwand nullopt;
    /// Pixel außerhalb zählen nicht mit. Durchpausen verfälscht die Farbe nicht.
    std::optional<rhi::Color> sampleColor(rhi::Device& device, float canvasX, float canvasY, bool activeLayerOnly,
                                          int32_t size);
    /// Speichern (Spec 09 §1): Tiles der Ebenen des Dokuments, die sich seit dem letzten Aufruf geändert haben, und
    /// alle belegten Tiles der Ebenen in fullLayers. Leere data = Tile ist jetzt leer. Ohne Gerät aus der
    /// Ablage. Lässt sich etwas nicht lesen, ist das Ergebnis leer, *ok false und alles bleibt vorgemerkt.
    std::vector<TileData> exportTiles(rhi::Device* device, const std::vector<int64_t>& fullLayers, bool* ok = nullptr);
    /// Welche Sichtbarkeit ein gelesenes Bild hat (Spec 04 Ergänzungen: Solo-Sichtbarkeit, private Ebenen).
    enum class CanvasView {
        Display,   ///< wie angezeigt (mit Solo)
        Document,  ///< Export: Sichtbarkeit vor Solo
        Preview,   ///< Galerie-Vorschaubild und Zeitraffer: wie Document, ohne private Ebenen
        Boundary,  ///< Grenze der Füllung: was gerade zu sehen ist (mit Solo), ohne Zwiebelhaut und Papier
        Plain,     ///< Export ohne Papier: wie Document, der Hintergrund einfarbig
    };
    /// Vorschaubild für die Galerie: das fertige Bild, flächengemittelt verkleinert auf höchstens maxSide (lange
    /// Kante), RGBA8 premultiplied, Zeile 0 oben.
    std::vector<uint8_t> readThumbnail(rhi::Device& device, int32_t maxSide, int32_t& width, int32_t& height,
                                       CanvasView view = CanvasView::Display);
    /// Seit Beginn der laufenden Lasso-Fläche angefasste Pixel (Tests).
    uint64_t lassoPixelsTouched() const { return lasso_.touchedPixels(); }
    /// Breite der Lasso-Linie in Bildschirmpixeln.
    static constexpr float kLassoLinePx = 2.5f;
    /// Tiles mit Änderungen seit dem letzten exportTiles (Diagnose und Tests).
    size_t unsavedTileCount() const;
    /// Das fertig zusammengesetzte Bild der ganzen Leinwand als RGBA8 premultiplied, Zeile 0 oben (Golden-Tests).
    std::vector<uint8_t> readCanvas(rhi::Device& device);
    /// Wie readCanvas, aber mit der Sichtbarkeit von view. Weicht sie von der Anzeige ab, wird einmal mit ihr und
    /// danach wieder wie angezeigt zusammengesetzt.
    std::vector<uint8_t> readCanvas(rhi::Device& device, CanvasView view);
    /// Wie readCanvas(view), aber im Speicherformat der Ebenen: auf einer 16-Bit-Leinwand RGBA16F (8 Byte je Pixel,
    /// Halbfloat), sonst RGBA8 (16-Bit-Export, Spec 09 §2).
    std::vector<uint8_t> readCanvasNative(rhi::Device& device, CanvasView view);
    /// Kopieren (Spec 02 §6): Pixel einer Ebene in Leinwandgröße, RGBA8 premultiplied, Zeile 0 oben; leer, wenn es
    /// die Ebene nicht gibt.
    std::vector<uint8_t> readLayer(rhi::Device& device, int64_t layerId);
    /// Für Formate ohne Filterebenen (Spec 13 §5.2): bei einer Filterebene das Bild bis einschließlich ihr (in ihrer
    /// Gruppe bzw. samt Hintergrund; ist sie auf eine Ebene beschnitten, deren gefilterte Pixel), bei einer Rasterebene
    /// ihre Pixel durch die auf sie beschnittenen Filter. RGBA8 wie readLayer, Sichtbarkeit laut Dokument.
    std::vector<uint8_t> readFiltered(rhi::Device& device, int64_t layerId);

    size_t layerCount() const { return layers_.size(); }
    size_t activeLayer() const { return active_; }
    int64_t activeLayerId() const { return layers_[active_].id; }
    const TileLayer& layer(size_t index) const { return layers_[index]; }
    /// Index der Ebene mit dieser Id, layerCount() ohne Treffer.
    size_t layerIndex(int64_t id) const;
    bool backgroundVisible() const { return backgroundVisible_; }

    const TileGrid& grid() const { return grid_; }
    const BrushParams& brush() const { return brush_; }
    /// Pinsel für den nächsten Strich (ein laufender Strich behält seinen); Cursor-Größe gilt sofort.
    void setBrush(const BrushParams& brush);
    bool strokeActive() const { return stroke_.active(); }
    /// Zeichenhilfe (Spec 08 §1) für folgende Striche; ein laufender Strich behält seine.
    void setGuide(GuideParams guide) { guide_ = std::move(guide); }
    const GuideParams& guide() const { return guide_; }
    /// Abstand in Bildschirmpixeln, nach dem das Assistierte Zeichnen die Richtung wählt (Spec 08 §1: 10 px).
    static constexpr float kAssistDecidePx = 10.0f;

    /// Hinterlegt ein Form- oder Körnungsbild unter id (> 0), auf das BrushParams::shape und ::grain verweisen; ein
    /// ungültiges Bild entfernt die Id. Das Bild bleibt auf der CPU und übersteht so Gerätewechsel; auf die GPU kommt
    /// es erst, wenn ein Strich es braucht. Pinsel mit unbekannter Id malen rund bzw. ohne Körnung.
    void defineBrushImage(int32_t id, BrushImage image);
    /// Papier der Leinwand (Spec 13 §3.2) für folgende Striche und die Anzeige unter dem Bild; schon Gemaltes bleibt.
    /// Ohne hinterlegtes Bild und auf 3D-Modellen wirkt es nicht.
    void setPaper(const Paper& paper);
    const Paper& paper() const { return paper_; }
    size_t brushImageCount() const { return brushImages_.size(); }
    /// Hinterlegte Bild-Ids, aufsteigend; brushImage liefert nullptr für unbekannte Ids.
    std::vector<int32_t> brushImageIds() const;
    const BrushImage* brushImage(int32_t id) const;
    /// Seed des zuletzt begonnenen Strichs (Spec 03 §2: Zeitraffer und Wiederholung reproduzierbar).
    uint64_t lastStrokeSeed() const { return strokeSeed_; }
    /// Transformieren (Spec 06 §2): Rahmen des Inhalts bei TransformBegin (leer ohne Inhalt oder Sitzung).
    rhi::Rect transformBounds() const { return transform_ ? transform_->bounds : rhi::Rect{}; }
    bool transformActive() const { return transform_.has_value(); }
    /// Läuft eine Anpassung (Spec 07)?
    bool adjustActive() const { return adjust_.has_value(); }
    /// Auswahl (Spec 06 §1): Maske in Leinwandgröße, 1 Byte je Pixel (255 = ausgewählt); leer = keine Auswahl.
    const std::vector<uint8_t>& selectionMask() const { return selection_; }
    bool hasSelection() const { return !selection_.empty(); }
    /// Sichtbarkeit der Auswahlmaske 0..1 (Spec 02 §4); baut die Streifen-Anzeige beim nächsten Frame neu.
    void setSelectionVisibility(float visibility);
    /// Geschwindigkeit in Leinwandpixeln pro Sekunde, die als 100 % gilt; gilt ab dem nächsten Strich.
    void setSpeedDistance(float pxPerSecond) { filter_.setFastSpeed(pxPerSecond); }
    float selectionVisibility() const { return selectionVisibility_; }
    /// Farbe der Arbeitsfläche um die Leinwand (Spec 13 §8.1); gilt ab dem nächsten Frame.
    void setWorkspaceColor(rhi::Color color);
    /// Läuft eine ColorDrop-Vorschau?
    bool fillPreviewActive() const { return fill_.has_value(); }
    /// Rechnet die Füllung noch, oder breitet sie sich gerade aus?
    bool fillWorking() const { return fill_ && (fill_->job || fill_->next || !fill_->open.empty()); }
    /// Eine schon übernommene Füllung ist noch nicht fertig (die Oberfläche bietet dann Abbrechen an).
    bool fillCommitting() const { return fill_ && fill_->committed; }
    /// So lange breitet sich eine neue Füllung vom Tropfen her aus, bis sie distance Leinwandpixel weit reicht.
    static int64_t fillSpreadMillis(float distance);
    /// Seitenlänge der Wisch-Textur (0 = noch nicht angelegt).
    int32_t smudgeTextureSize() const { return smudgeTexture_ ? smudgeTexture_->desc().width : 0; }
    /// Strich-Puffer in 16-Bit-Gleitkomma (sonst RGBA8, wenn das Gerät nicht in Gleitkomma zeichnen kann).
    bool strokeBufferIsFloat() const {
        return strokeTexture_ && strokeTexture_->desc().format == rhi::TextureFormat::RGBA16F;
    }

    // --- 3D-Malen (Spec 08 §8) ---

    /// Modell der 3D-Ansicht (nullptr entfernt es); seine UVs zeigen in die Leinwand (0..1, oben links).
    void setModel(std::shared_ptr<const Model3D> model);
    const std::shared_ptr<const Model3D>& model() const { return model_; }
    /// Ansicht und Licht. Mit active zeigt der Bildschirm das Modell, und Eingaben malen über den Strahltest auf die
    /// getroffene Stelle der Textur; ein laufender Strich endet.
    void setScene(const Scene3D& scene);
    const Scene3D& scene() const { return scene_; }
    bool view3DActive() const { return scene_.active && model_ != nullptr; }
    /// Bildpunkt einer Ansicht surface → Leinwandpixel über den Strahltest (nur der gewählte Teil zählt).
    static std::optional<Model3D::Hit> pick3D(const Model3D& model, const Scene3D& scene, SurfaceSize surface,
                                             float x, float y);
    /// Bild der 3D-Ansicht mit scene in width × height, RGBA8 premultiplied, Zeile 0 oben; leer ohne Modell.
    std::vector<uint8_t> readView3D(rhi::Device& device, const Scene3D& scene, int32_t width, int32_t height);
    /// Gezeichnete Netz-Aufrufe seit Erzeugung (Tests).
    size_t meshDrawCount() const { return meshDraws_; }

    // --- Diagnose und Tests ---

    /// Noch nicht auf die GPU übertragene Dabs.
    size_t pendingDabCount() const { return dabs_.size(); }
    /// Dabs der aktuellen Vorhersage (Leinwandkoordinaten).
    const std::vector<rhi::DabInstance>& predictionDabs() const { return predictionDabs_; }
    /// Im letzten Frame neu gezeichneter Bildschirmbereich (ganzer Frame ohne Front-Buffer).
    rhi::Rect lastDirty() const { return lastDirty_; }
    const TileLayer& belowCache() const { return below_; }
    const TileLayer& aboveCache() const { return above_; }
    const TileLayer& finalCache() const { return final_; }
    /// Seit Erzeugung neu aufgebaute Tiles der Caches unten und oben.
    size_t cacheTilesRebuilt() const { return cacheTilesRebuilt_; }
    /// Seit Erzeugung neu zusammengesetzte Tiles des fertigen Bilds.
    size_t finalTilesComposed() const { return finalTilesComposed_; }
    int32_t layerPageCount() const { return layerAtlas_.pageCount(); }
    /// Ebenen-Tiles, die gerade einen Atlasplatz haben.
    size_t residentTiles() const { return layerAtlas_.usedSlots(); }
    const TileStore& tileStore() const { return store_; }

    // Speicher (Spec 13 §1.1)
    /// gpuBytes: Budget für Ebenen-Tiles auf der GPU (0 = unbegrenzt); darüber wandert am längsten Unbenutztes in die
    /// Ablage, die aktive Ebene nie. storeBytes und directory: siehe TileStore::configure.
    void setMemoryBudget(size_t gpuBytes, size_t storeBytes, const std::string& directory);
    /// Speicherdruck: Moderate halbiert den Bestand auf der GPU, Critical lagert alles aus, was geht, auch aus dem
    /// Arbeitsspeicher in die Datei. Nicht mitten in einem Zeichenaufruf aufrufen.
    enum class Pressure { Moderate, Critical };
    void trimMemory(rhi::Device* device, Pressure pressure);
    /// true, wenn Pixel einer Ebene mit dem Gerät verloren gingen: ab dann nichts mehr speichern.
    bool contentLost() const { return contentLost_; }

private:
    /// ShapeRestore: Tiles des Eintrags record auf den Stand davor zurücksetzen (Form neu zeichnen).
    /// Lasso: Weg der Lasso-Füllung verlängern.
    enum class OpType { BeginStroke, Dabs, SecondaryDabs, Lasso, CommitStroke, CancelStroke, ShapeRestore };
    struct Op {
        OpType type;
        size_t first = 0;  ///< nur Dabs und SecondaryDabs (Dual Brush): Bereich in dabs_
        size_t count = 0;
        BrushParams brush;  ///< nur BeginStroke: Pinsel des Strichs
        uint64_t record = 0;  ///< ShapeRestore; CommitStroke: diesen Eintrag ersetzen (0 = neuer Eintrag)
        std::vector<ShapePoint> path;  ///< nur Lasso: neue Punkte des Wegs
        std::vector<SymmetryCopy> copies;  ///< nur BeginStroke mit Lasso: Symmetrie um origin
        ShapePoint origin;
    };
    using Pages = std::vector<std::unique_ptr<rhi::Texture>>;
    using Flags = std::vector<bool>;

    rhi::TextureDesc pageDesc() const;
    rhi::TextureDesc scratchDesc() const;
    size_t pixelBytes() const { return rhi::bytesPerPixel(pageFormat_); }
    size_t pageBytes() const;

    /// Sorgt dafür, dass ein belegtes Tile einen Atlasplatz hat (lädt es sonst aus der Ablage). Ändert weder Ziel noch
    /// Scissor. Vor jedem Zugriff über slot() auf eine Ebene aufrufen; layerInput tut es selbst.
    void ensureResident(const TileLayer& layer, size_t tile);
    /// Platz zum Beschreiben: legt bei Bedarf ein leeres Tile an und verwirft die dann veraltete Kopie in der Ablage.
    void prepareWrite(rhi::Device& device, TileLayer& layer, size_t tile);
    /// Leert ein Tile (Platz und Kopie).
    void dropTile(TileLayer& layer, size_t tile);
    /// Nimmt ein Tile von der GPU; ohne gültige Kopie wird es vorher zurückgelesen.
    void evict(rhi::Device& device, TileLayer& layer, size_t tile);
    /// Lagert aus, bis höchstens targetTiles übrig sind (soweit möglich).
    void evictTo(rhi::Device& device, size_t targetTiles, bool includeActive);
    /// Budget einhalten; nur zwischen Zeichenschritten, nie während Texturen für einen Aufruf gesammelt werden.
    void trimLayers(rhi::Device& device);
    /// Alle Ebenen-Tiles in die Ablage (vor dem Freigeben des Geräts); false, wenn etwas nicht lesbar war.
    bool storeAll(rhi::Device& device);
    void storeTile(TileLayer& layer, size_t tile, const uint8_t* pixels);
    template <typename F>
    void forEachLayer(F f) {
        for (TileLayer& layer : layers_) f(layer);
        for (auto& [id, layer] : removed_) f(layer);
    }
    void retireEmptyPages(TileAtlas& atlas, Pages& pages);
    /// Platz samt Textur der Seite; ist die GPU voll, wird ausgelagert, sonst GpuFailure.
    TileSlot claimSlot(rhi::Device& device, TileAtlas& atlas, Pages& pages);
    /// Tile-Ausschnitt im Speicherformat lesen bzw. schreiben (RGBA8 oder RGBA16F).
    bool readNative(rhi::Device& device, const rhi::Texture& page, rhi::Rect region, std::vector<uint8_t>& out);
    void writeNative(rhi::Device& device, rhi::Texture& page, rhi::Rect region, const std::vector<uint8_t>& pixels);
    std::vector<uint8_t> readCanvasImpl(rhi::Device& device, bool native);
    std::vector<uint8_t> readCanvasNativeOr8(rhi::Device& device, CanvasView view, bool native);

    bool needsDevice(const DocumentCommand& command) const;
    void execute(const DocumentCommand& command, rhi::Device* device);
    void flushCommands(rhi::Device& device);
    void copyLayer(rhi::Device& device, int64_t from, int64_t to);
    void mergeLayers(rhi::Device& device, const std::vector<int64_t>& sources, int64_t target, uint64_t record);
    void applyMask(rhi::Device& device, int64_t owner, uint64_t record);
    void rasterizeFilter(rhi::Device& device, int64_t layer, uint64_t record);
    void invertLayer(rhi::Device& device, int64_t layer, uint64_t record);
    void fillLayer(rhi::Device& device, int64_t layer, rhi::Color color, uint64_t record);
    void select(rhi::Device* device, const DocumentCommand& command);
    void transformBegin(rhi::Device& device, const std::vector<int64_t>& layers);
    void transformUpdate(rhi::Device& device, const TransformMesh& mesh);
    void transformCommit(uint64_t record);
    void transformCancel(rhi::Device& device);
    void adjustBegin(rhi::Device& device, int64_t layer, bool pen);
    void adjustSet(rhi::Device& device, const AdjustParams& params);
    void adjustPaint(rhi::Device& device, const std::vector<float>& points, float radius, float opacity);
    void adjustPreview(rhi::Device& device, bool showOriginal);
    /// Ergebnis (Original, Gefiltertes, Maske, Auswahl) im Bereich area in die Ebene schreiben.
    void adjustWrite(rhi::Device& device, const rhi::Rect& area);
    void adjustCommit(uint64_t record);
    void adjustCancel(rhi::Device& device);
    /// Verflüssigen: Feld entlang der Punkte ändern (Modus und Druck aus den Parametern der Sitzung).
    void liquifyPaint(rhi::Device& device, const std::vector<float>& points, float radius);
    /// Verflüssigt im Bereich area aus dem Feld neu rechnen (mit der Menge aus den Parametern).
    void liquifyRender(const rhi::Rect& area);
    void copySelection(rhi::Device& device, int64_t from, int64_t to);
    /// Auswahl als Fläche eines Polygons in Leinwandpixeln (geglättet, 4 Teilzeilen je Pixel).
    std::vector<uint8_t> rasterizePolygon(const std::vector<float>& canvasPoints) const;
    /// Auswahlwert 0..1 an einem Leinwandpixel (1 ohne Auswahl).
    float selectionAt(size_t x, size_t y) const {
        return selection_.empty() ? 1.0f : static_cast<float>(selection_[y * static_cast<size_t>(canvasSize().width) + x]) / 255.0f;
    }
    /// Hat das Tile ausgewählte Pixel (immer ohne Auswahl)?
    bool selectionTouches(size_t tile) const;
    /// Auswahl-Texturen (Maske und Streifen-Anzeige) nach einer Änderung neu hochladen.
    void uploadSelection(rhi::Device& device);
    void markSelectionChanged();
    rhi::CompositeInput selectionInput(size_t tile) const;
    /// Was den Strich im Strich-Puffer begrenzt: Auswahl mal Papier. Zeichnet dafür in limitScratch_, also vor
    /// setRenderTarget des Verbrauchers rufen.
    rhi::CompositeInput strokeLimit(rhi::Device& device, size_t tile);
    /// Papiertexturen bei Bedarf rechnen; nullptr ohne Papier.
    const rhi::Texture* paperTexture(rhi::Device& device);
    const rhi::Texture* paperView(rhi::Device& device);
    /// Nimmt ein Strich mit brush das Papier an?
    bool paperApplies(const BrushParams& brush) const;
    /// Ausschnitt der Papierkachel für ein Tile.
    rhi::Rect paperRect(const rhi::Texture& texture, size_t tile) const;
    void markPaperChanged();
    /// Tiles vor einer Pixel-Operation unter record sichern (record 0: nichts).
    void recordTiles(rhi::Device& device, TileLayer& layer, const std::vector<size_t>& tiles, uint64_t record);
    /// Alpha-Sperre beim direkten Malen: Deckung des Tiles auf den Stand vor dem Strich zurücksetzen.
    void restoreAlpha(rhi::Device& device, TileLayer& layer, size_t tile);
    void clearLayer(rhi::Device* device, int64_t layer, uint64_t record);
    void swapRecord(rhi::Device& device, uint64_t record);
    /// ColorDrop: Vorschau rechnen und in die Tiles schreiben; Übernehmen sichert den Inhalt davor.
    void fillPreview(rhi::Device& device, const DocumentCommand& command);
    void fillCommit(uint64_t record);
    void fillCancel(rhi::Device& device, uint64_t record = 0);
    void startFillJob();
    /// Übernimmt fertige Ergebnisse und schreibt die Tiles, die die Ausbreitung erreicht hat; mit finish alles sofort.
    void advanceFill(rhi::Device& device, bool finish);
    void adoptFill(FillMask mask, const DocumentCommand& command, std::vector<FillSeed> seeds);
    /// Tile aus Inhalt davor und Maske, soweit sie höchstens radius vom Tropfen weg ist.
    void writeFillTile(rhi::Device& device, size_t layerIndex, size_t tile, float radius);
    /// Übernommene Füllung ist geschrieben: Inhalt davor sichern, Zustand freigeben.
    void finishFill();
    void finishStrokes(rhi::Device& device);
    /// Schreibt tilePixels_ in das Tile; ganz leere werden frei.
    void writeTilePixels(rhi::Device& device, size_t layerIndex, size_t tile);
    /// RGBA8 der ganzen Leinwand aus den Tiles einer Ebene; empty markiert je Tile, ob es unbelegt war.
    void readLayerCanvas(rhi::Device& device, const TileLayer& layer, std::vector<uint8_t>& out,
                         std::vector<bool>* empty);
    /// Schreibt RGBA8 der ganzen Leinwand (canvas) für ein Tile in die Ebene; ganz leer = Tile freigeben.
    void writeCanvasTile(rhi::Device& device, size_t layerIndex, size_t tile, const std::vector<uint8_t>& canvas);
    /// Dasselbe in voller Tiefe für 16-Bit-Leinwände (Halbfloat, 4 Kanäle je Pixel).
    void readLayerCanvas(rhi::Device& device, const TileLayer& layer, std::vector<uint16_t>& out, std::vector<bool>* empty);
    void writeCanvasTile(rhi::Device& device, size_t layerIndex, size_t tile, const std::vector<uint16_t>& canvas);
    void importTiles(const std::vector<TileData>& tiles);
    void placeImage(rhi::Device& device, int64_t layer, const std::vector<uint8_t>& canvasPixels);
    void pasteMask(rhi::Device& device, int64_t mask, const std::vector<uint8_t>& canvasPixels, uint64_t record);
    /// Zeigt ein Bild in Leinwandgröße (RGBA8) in diesem Tile etwas?
    bool showsInTile(const std::vector<uint8_t>& canvasPixels, size_t tile) const;
    /// Merkt ein Tile einer Ebene zum Speichern vor.
    void markUnsaved(int64_t layer, size_t tile) { unsaved_[layer].insert(tile); }
    void retainHistory(const std::vector<int64_t>& layers, const std::vector<uint64_t>& records, uint64_t knownStroke);
    /// Ebene per Id, auch unter den entfernten; nullptr ohne Treffer. index = layerCount() bei entfernten.
    TileLayer* findLayer(int64_t id, size_t& index);
    TileSnapshot snapshotTile(rhi::Device& device, TileLayer& layer, size_t tile);
    void restoreTile(rhi::Device& device, TileLayer& layer, size_t tile, const TileSnapshot& snapshot);
    void markLayerChanged(size_t index, size_t tile);
    void releaseGpuSnapshot(TileSnapshot& snapshot);
    void renderThumbnails(rhi::Device& device);
    SurfaceSize thumbnailSize() const;

    void appendDabs(size_t firstNewDab, OpType type = OpType::Dabs);
    /// Anzeige des noch offenen Strichendes: Kurvenstück, zurückgehaltene Verjüngungsstrecke und Vorhersage.
    void updatePreview(const StrokePoint* predicted, int64_t timestampNanos);
    /// Mischungen: Dabs [first, first + count) direkt in die Tiles der Strich-Ebene, vorher je Tile ein Snapshot.
    void drawDirect(rhi::Device& device, size_t first, size_t count, const rhi::DabStyle& style);
    void commitDirect();
    void cancelDirect(rhi::Device& device);
    /// Wischen: pro Dab die Pixel um den vorigen Dab mitnehmen und am aktuellen einmischen (Spec 03 §5).
    void drawSmudge(rhi::Device& device, size_t first, size_t count, const rhi::DabStyle& style);
    /// Kopiert den Ausschnitt source (ganze Leinwandpixel) der Ebene nach smudgeTexture_ (0, 0).
    void pickUp(rhi::Device& device, const TileLayer& layer, const rhi::Rect& source);
    /// Radieren mit Strich-Puffer: nimmt den Tiles der aktiven Ebene die Deckung des Puffers.
    void commitErase(rhi::Device& device);
    /// Arbeitet wartende Schritte ab, bis limit erreicht ist (mindestens einen); liefert die ausgelöste Arbeit.
    double executeOps(rhi::Device& device, double limit = kUnlimitedWork);
    void executeStep(rhi::Device& device, const Op& op);
    /// Geschätzte Arbeit eines Dabs mit dem gezeichneten Pinsel bzw. eines Schritts ohne Dabs.
    double dabCost(const rhi::DabInstance& dab, const BrushParams& brush, bool shaped) const;
    static bool shapedDabs(const Op& op, const BrushParams& brush);
    double stepCost(const Op& op) const;
    /// Entfernt wartende Schritte des offenen (nicht abgesetzten) Strichs: er wird verworfen oder neu gezeichnet.
    void dropOpenOps();
    /// Muss vor diesem Befehl alles gezeichnet sein, was vorher eingegeben wurde?
    static bool needsFinishedWork(const DocumentCommand& command);
    void commitStroke(rhi::Device& device);
    void cancelStroke();
    /// Pixel-Eintrag eines übernommenen Strichs anlegen (oder replaceRecord_ ersetzen) und melden.
    void storeStrokeRecord(std::vector<TileSnapshot> before, int64_t layerId);

    // QuickShape (Spec 08 §2)
    struct ShapeSession {
        QuickShape base;     ///< erkannt (ggf. perfekt), vor dem Ziehen
        QuickShape current;  ///< so wird gezeichnet; leer = freier Strich
        QuickShape ellipse;  ///< Ellipse vor „Kreis" (Zurückschalten beim Bearbeiten)
        ShapePoint hold;     ///< Lage beim Einrasten
        ShapePoint finger;   ///< aktuelle Lage des Zeigers
        ShapePoint anchor;   ///< Drehpunkt beim Ziehen
        bool perfect = false;
        std::vector<StrokePoint> profile;  ///< Punkte des Originalstrichs: Druck und Neigung entlang des Pfads
        std::vector<float> profileLength;
        BrushParams brush;
        uint64_t seed = 0;
        bool touch = false;
        bool stale = false;   ///< beim Übernehmen nicht mehr bearbeitbar (ein neuer Strich begann schon)
        uint64_t record = 0;  ///< nach dem Übernehmen
        int64_t layerId = 0;
    };
    /// Erkennt die Form des laufenden Strichs; ohne Treffer läuft der Strich normal weiter.
    void beginShape(bool perfect);
    /// Ziehen nach dem Einrasten: Form um den Anker drehen und skalieren (perfekt: Drehung in 15°-Schritten).
    void dragShape();
    /// Strich aus der Form neu aufbauen; replace != 0: übernommenen Strich unter diesem Eintrag ersetzen.
    void emitShapeStroke(const ShapeSession& shape, uint64_t replace);
    void editShape(const DocumentCommand& command);
    /// Den letzten Strich nachträglich in eine Form umwandeln (derselbe Rückgängig-Schritt). Geht es nicht, meldet der
    /// ShapeSink ein Ereignis mit ShapeType::None.
    void shapeLastStroke(rhi::Device* device);
    /// Strichpunkte, Pinsel und Seed des laufenden Strichs, noch ohne Form.
    ShapeSession strokeSession() const;
    static QuickShape recognizeProfile(const std::vector<StrokePoint>& profile);
    void publishShape(const ShapeSession& shape);

    // Zusammensetzen. Der Ebenenbaum (Spec 04 §2) zerfällt oben in Einheiten: eine Ebene samt den auf sie beschnittenen
    // Ebenen oder eine Gruppe samt Inhalt. Die Caches unten und oben fassen die Einheiten unter bzw. über der Einheit
    // der aktiven Ebene zusammen.
    struct ComposeNode {
        size_t layer = 0;                  ///< Index in layers_
        std::vector<size_t> clips;         ///< darauf beschnittene Ebenen, von unten nach oben
        std::vector<ComposeNode> children;  ///< nur Gruppen
    };
    struct ComposeCtx {
        bool includeHidden = false;  ///< Zusammenführen: auch ausgeblendete Ebenen (kein Inhalt geht verloren)
        bool stroke = false;         ///< laufenden Strich auf der aktiven Ebene bzw. Maske zeigen
    };
    /// Solange es lebt, gelten Deckkraft und Farbe laut Dokument statt der angezeigten; fadedOnly = nur wo Durchpausen
    /// die Deckkraft senkt.
    class TrueLayers {
    public:
        TrueLayers(std::vector<TileLayer>& layers, bool fadedOnly);
        ~TrueLayers();
        TrueLayers(const TrueLayers&) = delete;
        TrueLayers& operator=(const TrueLayers&) = delete;
        bool changed() const { return !shown_.empty(); }

    private:
        struct Shown {
            size_t index;
            float opacity;
            bool tinted;
        };
        std::vector<TileLayer>& layers_;
        std::vector<Shown> shown_;
    };
    /// Ziel des Zusammensetzens: Ping-Pong-Paar einer Ebene der Gruppen-Schachtelung. external = das Bild liegt noch im
    /// Eingang backdrop (z. B. Cache unten); der erste Zeichenaufruf liest von dort.
    struct Target {
        int level = 0;
        int current = 0;
        bool external = false;
        rhi::CompositeInput backdrop;
    };
    static constexpr size_t kNone = SIZE_MAX;
    void markAll(Flags& flags);
    void markTiles(Flags& flags, const rhi::Rect& canvasRect);
    void markLayerTiles(Flags& flags, size_t layer);
    bool contributes(const TileLayer& layer, size_t tile) const;
    bool shown(const TileLayer& layer, const ComposeCtx& ctx) const;
    std::vector<ComposeNode> buildNodes(int64_t parent, const std::set<int64_t>* only) const;
    void buildUnits();
    /// Darf auf die Ebene gemalt werden (sichtbar, nicht gesperrt, keine Gruppe, Eltern ebenso)?
    bool paintable(size_t index) const;
    /// Tile einer Ebene geändert: im zuständigen Cache und im fertigen Bild neu.
    void markRegion(size_t index, size_t tile);
    /// Alle belegten Tiles der Ebene, ihrer Maske und (bei Gruppen) ihres Inhalts neu.
    void markSubtree(size_t index);
    bool strokeHits(size_t tile) const;
    bool nodeHasContent(const ComposeNode& node, size_t tile, const ComposeCtx& ctx) const;
    bool unitsHaveContent(size_t tile, size_t first, size_t end, const ComposeCtx& ctx) const;
    bool normalNode(const ComposeNode& node) const;
    /// Hat die Ebene gerade Wirkung als Filterebene?
    bool filters(const TileLayer& layer, const ComposeCtx& ctx) const;
    /// Gruppe als Ganzes zusammensetzen: nicht durchreichend, abgeschwächt, eingefärbt oder mit einer Filterebene
    /// darin, die nur auf den Inhalt der Gruppe wirkt.
    bool isolated(const ComposeNode& node, const ComposeCtx& ctx) const;
    const rhi::Texture* filterTexture(rhi::Device& device, const TileLayer& layer);
    void drawFilter(rhi::Device& device, size_t tile, size_t index, Target& target, const ComposeCtx& ctx);
    /// Pixel der Ebene samt laufendem Strich durch die auf sie beschnittenen Filter; ohne solche leer.
    rhi::CompositeInput filteredBase(rhi::Device& device, size_t tile, const ComposeNode& node, const ComposeCtx& ctx);
    /// Siehe readFiltered: das Bild eines Tiles in scratch_[Rückgabe]; −1 = leer.
    int composeFiltered(rhi::Device& device, size_t tile, size_t index, const std::vector<ComposeNode>& siblings);
    bool aboveAllNormal() const;
    rhi::CompositeInput strokeInput(size_t tile) const;
    /// Maske der Ebene owner für das Tile (mit laufendem Strich, wenn auf ihr gemalt wird); leer = keine Wirkung.
    rhi::CompositeInput maskInput(rhi::Device& device, size_t tile, size_t owner, const ComposeCtx& ctx);
    void draw(rhi::Device& device, size_t tile, Target& target, rhi::CompositeInput source, rhi::CompositeInput overlay,
              BlendMode mode, float opacity, const rhi::CompositeOptions& options);
    static void applyTint(const TileLayer& layer, rhi::CompositeOptions& options);
    void drawLayer(rhi::Device& device, size_t tile, size_t index, rhi::CompositeInput clip, rhi::CompositeInput filtered,
                   Target& target,                   const ComposeCtx& ctx);
    void composeNode(rhi::Device& device, size_t tile, const ComposeNode& node, Target& target, const ComposeCtx& ctx);
    void composeUnits(rhi::Device& device, size_t tile, size_t first, size_t end, Target& target,
                      const ComposeCtx& ctx);
    rhi::Texture* scratchAt(int level, int index) const;
    void ensureLevel(rhi::Device& device, int level);
    void compose(rhi::Device& device);
    /// Füllt zoomTexture_ und zoomArea_, wenn geglättet über kNearestZoom gezeigt wird.
    void gatherZoom(rhi::Device& device, const CanvasLayout& layout, SurfaceSize surface);
    void rebuildBelow(rhi::Device& device, size_t tile);
    void rebuildAbove(rhi::Device& device, size_t tile);
    void composeFinal(rhi::Device& device, size_t tile);
    /// Kopiert scratch_[current] ersetzend in den Platz des Tiles einer Ebene (legt ihn an).
    void storeScratchInLayer(rhi::Device& device, TileLayer& layer, size_t tile, int current);
    /// Schreibt scratch_[current] in den Cache-Platz des Tiles (legt ihn an) oder gibt den Platz frei.
    void storeScratch(rhi::Device& device, TileLayer& cache, size_t tile, int current, bool hasContent);
    rhi::CompositeInput layerInput(const TileLayer& layer, Pages& pages, size_t tile);
    rhi::Rect scratchRect(size_t tile) const;

    TileSlot allocateSlot(rhi::Device& device, TileAtlas& atlas, Pages& pages);
    /// Genutzter Teil des Atlasplatzes für ein (evtl. zugeschnittenes) Randtile.
    rhi::Rect slotRegion(TileSlot slot, size_t tile) const;

    // Anzeige
    void drawScene(rhi::Device& device, const CanvasLayout& layout);
    rhi::Rect overlayBounds(const CanvasLayout& layout) const;
    float hoverRadius(const CanvasLayout& layout) const;
    /// shaped: Formbild statt Kreis; das gedrehte Quadrat reicht dann bis zur Diagonale.
    static rhi::Rect dabBounds(const rhi::DabInstance& dab, bool shaped = false);
    /// Aussehen der Dabs eines Pinsels; Bilder werden bei Bedarf auf die GPU geladen.
    rhi::DabStyle dabStyle(rhi::Device& device, const BrushParams& brush);
    /// Hängt gefilterte Punkte als Lasso-Schritt an.
    void appendLasso(const std::vector<StrokePoint>& points);
    /// Überträgt geänderte Teile der Lasso-Fläche in den Strich-Puffer.
    void flushLasso(rhi::Device& device);
    /// Dual Brush: kombiniert beide Teile in den Tiles unter bounds neu in strokeTexture_.
    void combineDual(rhi::Device& device, const rhi::Rect& bounds);
    /// Quellrechteck der Wisch-Textur für einen Dab (um die Verschiebung seit prev zurück); legt die Textur bei
    /// Bedarf größer an. false, wenn der Dab neben der Leinwand liegt.
    bool smudgeSource(rhi::Device& device, const rhi::DabInstance& dab, const rhi::DabInstance& prev, bool shaped,
                      rhi::Rect& source);
    /// Nassmischung: Dabs mischen mit der Ebenenfarbe und landen im Strich-Puffer.
    void drawWet(rhi::Device& device, size_t first, size_t count, const rhi::DabStyle& style);
    /// Eigene Dab-Farbe wie bei der Schweren Lasur sättigen.
    static void saturateTint(rhi::DabInstance& dab);
    const rhi::Texture* brushTexture(rhi::Device& device, int32_t id, bool grain);
    static rhi::Rect toScreen(const rhi::Rect& canvas, const CanvasLayout& layout);

    TileGrid grid_;
    StrokeBuilder stroke_;
    StrokeBuilder secondaryStroke_;  ///< zweiter Teil eines Dual Brush, entlang derselben Punkte
    StrokeFilter filter_;
    std::vector<StrokePoint> filtered_;  ///< wiederverwendeter Zwischenspeicher
    std::optional<ViewTransform> view_;
    BrushParams brush_;        ///< zuletzt gesetzter Pinsel (für den nächsten Strich)
    BrushParams drawnBrush_;  ///< Pinsel des Strichs, dessen Ops gerade auf der GPU ausgeführt werden
    int32_t strokePointer_ = -1;
    std::vector<StrokePoint> strokePath_;  ///< gefilterte Punkte des laufenden Strichs (QuickShape)
    GuideParams guide_;
    StrokeAssist assist_;                     ///< Raster, Isometrisch, Perspektive: Strich auf eine Gerade
    std::vector<SymmetryCopy> strokeCopies_;  ///< Symmetrie des laufenden Strichs (leer = keine)
    float symmetryX_ = 0.0f, symmetryY_ = 0.0f;
    /// Hängt die Symmetrie-Kopien der Dabs [first, dabs_.size()) an dabs_ an.
    void mirrorDabs(std::vector<rhi::DabInstance>& dabs, size_t first) const;
    LassoFill lasso_;  ///< Fläche des Strichs, dessen Ops gerade ausgeführt werden
    std::vector<uint8_t> lassoCoverage_, lassoPixels_;  ///< wiederverwendete Zwischenspeicher
    bool strokeTouch_ = false;
    std::optional<ShapeSession> shape_;            ///< eingerastet, Zeiger liegt noch
    /// Abgesetzte Striche, die auf das Übernehmen in executeOps warten: einer je CommitStroke ohne record.
    std::deque<ShapeSession> committing_;
    /// Zuletzt übernommener Strich: als Form bearbeitbar oder (current leer) noch in eine umwandelbar.
    std::optional<ShapeSession> lastShape_;
    bool shapeDirty_ = false;
    uint64_t replaceRecord_ = 0;  ///< beim Übernehmen: diesen Eintrag ersetzen
    std::vector<rhi::DabInstance> dabs_;
    std::vector<Op> ops_;  ///< wartende Schritte, älteste zuerst; ihre Bereiche zeigen in dabs_
    double lastWork_ = 0.0;
    std::vector<rhi::DabInstance> predictionDabs_;
    std::vector<rhi::DabInstance> screenDabs_;  ///< wiederverwendeter Zwischenspeicher
    uint64_t strokeSeed_ = 0;
    bool dual_ = false;       ///< der Strich, dessen Ops gerade ausgeführt werden, ist ein Dual Brush
    bool direct_ = false;     ///< der Strich, dessen Ops gerade ausgeführt werden, malt direkt (Mischung)
    int64_t directLayer_ = 0;
    std::map<size_t, TileSnapshot> directSnapshots_;  ///< Tile → Stand vor dem ersten direkten Dab
    std::vector<rhi::DabInstance> tileDabs_;          ///< wiederverwendeter Zwischenspeicher
    std::optional<rhi::DabInstance> smudgePrev_;      ///< Wischen: voriger Dab des Strichs
    /// Flächensuche in einem eigenen Thread. Verwerfen bricht sie ab und wartet kurz auf ihr Ende.
    struct FillJob {
        FillJob() = default;
        FillJob(FillJob&&) = default;
        FillJob& operator=(FillJob&&) = delete;
        ~FillJob() {
            if (cancel) cancel->store(true, std::memory_order_relaxed);
        }
        std::shared_ptr<std::atomic<bool>> cancel;
        DocumentCommand command;
        std::vector<FillSeed> seeds;
        std::future<FillMask> mask;  ///< zuletzt angelegt, also zuerst zerstört: nach cancel
    };
    /// ColorDrop: Ebene, ihr Inhalt davor (RGBA8 der ganzen Leinwand) und die gezeigte Maske. Tiles entstehen erst beim
    /// Schreiben aus Inhalt und Maske.
    struct FillState {
        int64_t layer = 0;
        std::shared_ptr<const std::vector<uint8_t>> base;
        std::vector<bool> baseEmpty;  ///< je Tile: vorher nicht belegt
        /// Bild, dessen Linien die Fläche begrenzen; ohne eigene Grenze dasselbe wie base.
        std::shared_ptr<const std::vector<uint8_t>> source;
        std::optional<FillJob> job;
        std::optional<DocumentCommand> next;  ///< jüngste Vorschau, die auf den Thread wartet
        // Gezeigte Füllung
        FillMask mask;
        rhi::Color color;
        bool recolor = false;
        std::vector<FillSeed> seeds;
        std::set<size_t> open;     ///< Tiles, die der Maske noch nicht (ganz) entsprechen
        std::set<size_t> written;  ///< je beschriebene Tiles
        bool shown = false;        ///< es gab schon ein Ergebnis: weitere erscheinen ohne Ausbreitung
        int64_t spreadStart = 0;   ///< Beginn der Ausbreitung, 0 = keine
        float spreadEnd = 0.0f;    ///< Entfernung des fernsten Pixels vom Tropfen
        bool committed = false;    ///< übernommen; endet, sobald alles geschrieben ist
        uint64_t record = 0;
    };
    std::optional<FillState> fill_;
    std::unordered_map<int64_t, std::set<size_t>> unsaved_;  ///< Ebene → seit dem letzten Speichern geänderte Tiles
    std::unique_ptr<rhi::Texture> smudgeTexture_;     ///< Wischen: mitgenommene Pixel, wächst bei Bedarf
    uint64_t strokeCount_ = 0;  ///< Striche seit Erzeugung; daraus der Seed

    struct BrushTexture {
        BrushImage image;
        std::unique_ptr<rhi::Texture> shape;  ///< am Rand begrenzt
        std::unique_ptr<rhi::Texture> grain;  ///< kachelnd
    };
    std::unordered_map<int32_t, BrushTexture> brushImages_;

    Paper paper_;
    bool paperHidden_ = false;       ///< Export ohne Papier (CanvasView::Plain)
    BrushImage paperHeights_;        ///< Höhenkarte in Leinwandauflösung; leer = neu rechnen
    std::unique_ptr<rhi::Texture> paperTexture_;  ///< Alpha = angenommener Anteil der Farbe
    std::unique_ptr<rhi::Texture> paperView_;     ///< Schattierung unter dem Bild
    bool lassoLine_ = false;         ///< Lasso zeigt gerade nur seine Linie: die bleibt ohne Papier

    struct Hover {
        bool visible = false;
        float x = 0.0f;
        float y = 0.0f;
    } hover_;

    rhi::Color background_{1.0f, 1.0f, 1.0f, 1.0f};
    bool backgroundVisible_ = true;

    // Ebenen und Caches; getrennte Atlanten. Zusammengesetzt wird immer in scratch_, dann in den Cache kopiert:
    // so liest kein Zeichenaufruf aus der Textur, in die er schreibt.
    TileAtlas layerAtlas_;
    TileAtlas cacheAtlas_;
    std::vector<TileLayer> layers_;
    size_t active_ = 0;
    std::vector<ComposeNode> units_;  ///< Einheiten der obersten Ebene, von unten nach oben
    std::vector<size_t> unitOf_;      ///< je Ebene: ihre Einheit (units_.size() = keine)
    std::vector<size_t> maskOf_;      ///< je Ebene: Index ihrer Maske oder kNone
    size_t activeUnit_ = 0;
    /// Zwischenziele für isolierte Gruppen, je Schachtelungstiefe ab 1.
    std::vector<std::array<std::unique_ptr<rhi::Texture>, 2>> groupScratch_;
    std::unique_ptr<rhi::Texture> maskScratch_;  ///< Maske mit laufendem Strich
    std::unique_ptr<rhi::Texture> limitScratch_;  ///< Auswahl mal Papier (strokeLimit)
    std::unique_ptr<rhi::Texture> clipScratch_;  ///< Deckung der Clipping-Basis
    std::array<std::unique_ptr<rhi::Texture>, 2> filterScratch_;  ///< Basis durch beschnittene Filter (Stufe −1)
    struct FilterTexture {
        std::shared_ptr<const AdjustParams> params;
        std::unique_ptr<rhi::Texture> texture;
    };
    std::map<int64_t, FilterTexture> filterTextures_;  ///< je Filterebene, neu bei anderen Werten
    // Auswahl (Spec 06 §1): auf der CPU maßgeblich, auf der GPU als Maske (Alpha) und als Streifen-Anzeige.
    std::vector<uint8_t> selection_;
    std::vector<uint8_t> selectionBase_;  ///< Stand vor der laufenden Änderung (selectionRecord_)
    uint64_t selectionRecord_ = 0;
    std::unordered_map<uint64_t, std::vector<uint8_t>> selectionRecords_;  ///< Rückgängig: Stand davor, komprimiert
    std::unique_ptr<rhi::Texture> selectionTexture_;
    std::unique_ptr<rhi::Texture> selectionOverlay_;
    bool selectionDirty_ = false;
    float selectionVisibility_ = 1.0f;
    // Transformieren: Originale der Ebenen (RGBA8 der ganzen Leinwand) und die Auswahl davor.
    struct TransformSession {
        struct Target {
            int64_t id = 0;
            std::vector<uint8_t> original;
            std::vector<bool> empty;  ///< je Tile: vorher unbelegt
        };
        std::vector<Target> targets;
        std::vector<uint8_t> selection;
        rhi::Rect bounds;
        std::set<size_t> written;
        bool updated = false;
    };
    std::optional<TransformSession> transform_;
    struct Offset2 {
        float x = 0.0f;
        float y = 0.0f;
    };
    // Anpassung: Original und gefiltertes Bild der Ebene (RGBA der ganzen Leinwand in deren Tiefe), im Stift-Modus die Maske.
    struct AdjustSession {
        int64_t layer = 0;
        bool pen = false;
        bool showOriginal = false;
        bool updated = false;
        bool half = false;  ///< 16-Bit-Leinwand: original16/filtered16 (Halbfloat) statt original/filtered
        std::vector<uint8_t> original;
        std::vector<uint8_t> filtered;
        std::vector<uint16_t> original16;
        std::vector<uint16_t> filtered16;
        /// f(Original, Gefiltertes) mit dem Paar in der Tiefe der Leinwand.
        template <typename F>
        decltype(auto) pixels(F f) { return half ? f(original16, filtered16) : f(original, filtered); }
        std::vector<uint8_t> mask;  ///< 1 Byte je Pixel, nur Stift-Modus
        std::vector<bool> empty;
        rhi::Rect content;
        rhi::Rect region;  ///< zuletzt gerechneter Bereich
        AdjustParams params;
        /// Verflüssigen: Verschiebungsfeld in halber Auflösung (Ausgabe(p) = Original(p + Feld(p)), Pixel), Bereich mit Wirkung.
        std::vector<float> fieldX;
        std::vector<float> fieldY;
        int32_t fieldWidth = 0;
        int32_t fieldHeight = 0;
        rhi::Rect fieldBounds;
        Offset2 lastLiquify{-1e9f, -1e9f};
        std::set<size_t> written;
    };
    std::optional<AdjustSession> adjust_;
    TileLayer below_;
    TileLayer above_;
    TileLayer final_;
    Flags belowDirty_;
    Flags aboveDirty_;
    Flags finalDirty_;
    size_t cacheTilesRebuilt_ = 0;
    size_t finalTilesComposed_ = 0;

    std::unique_ptr<rhi::Texture> strokeTexture_;
    /// Dual Brush: beide Teile sammeln getrennt; strokeTexture_ hält ihre Kombination (combineMode).
    std::unique_ptr<rhi::Texture> dualPrimary_;
    std::unique_ptr<rhi::Texture> dualSecondary_;
    std::unique_ptr<rhi::Texture> checkerTexture_;   ///< Schachbrett für den ausgeblendeten Hintergrund
    std::unique_ptr<rhi::Texture> scratch_[2];       ///< 256²-Zwischenziele für das Zusammensetzen (Ping-Pong)
    std::unique_ptr<rhi::Texture> thumbnailTexture_;
    std::vector<uint8_t> thumbnailPixels_;
    std::set<int64_t> thumbnailsDirty_;
    ThumbnailSink thumbnailSink_;
    std::deque<DocumentCommand> pendingCommands_;

    // Rückgängig/Wiederholen
    PixelRecords records_;
    std::unordered_map<int64_t, TileLayer> removed_;  ///< entfernte Ebenen mit Pixeln, solange die Historie sie braucht
    uint64_t nextStrokeRecord_ = 1;
    StrokeSink strokeSink_;
    ShapeSink shapeSink_;
    std::vector<uint8_t> tilePixels_;  ///< Zwischenspeicher für ein Tile (RGBA8)
    TileAtlas undoAtlas_;              ///< GPU-Kopien von Tiles für Rückgängig, bis sie zurückgelesen sind
    Pages undoPages_;
    size_t gpuSnapshots_ = 0;
    int64_t lastInputMillis_ = 0;
    Pages layerPages_;
    Pages cachePages_;
    rhi::Device* device_ = nullptr;     ///< zwischen init und release: für das Nachladen ausgelagerter Tiles
    TileStore store_;                   ///< Ebenen-Tiles außerhalb der GPU
    uint64_t useClock_ = 0;
    size_t budgetTiles_ = 0;            ///< 0 = unbegrenzt
    size_t storeBudget_ = 0;
    bool contentLost_ = false;
    std::vector<uint8_t> storedBytes_;  ///< Zwischenspeicher beim Laden und Auslagern
    std::vector<uint8_t> loadPixels_;   ///< getrennt von tilePixels_: geladen wird auch mitten in deren Benutzung
    rhi::TextureFormat pageFormat_ = rhi::TextureFormat::RGBA8;   ///< Format der Ebenen- und Zwischenseiten
    bool formatChosen_ = false;  ///< pageFormat_ beim ersten init festgelegt
    int32_t colorProof_ = 0;
    ViewAids viewAids_;
    std::unique_ptr<rhi::Texture> zoomTexture_;  ///< sichtbarer Ausschnitt 1:1 für geglätteten starken Zoom
    rhi::Rect zoomArea_;                         ///< Leinwandbereich in zoomTexture_; leer = nicht benutzt
    bool strokeVisible_ = false;  ///< Strich-Puffer hat Inhalt des laufenden Strichs

    // Bereichsweises Neuzeichnen im Front-Buffer-Betrieb
    rhi::Rect dirtyCanvas_;   ///< seit dem letzten Frame geänderte Leinwandfläche
    rhi::Rect strokeBounds_;  ///< Fläche des laufenden Strichs (für Übernahme und Verwerfen)
    rhi::Rect lastOverlay_;   ///< Vorhersage und Cursor im letzten Frame (Bildschirm)
    rhi::Rect lastDirty_;
    SurfaceSize lastFrameSize_;
    SurfaceSize lastSurface_;  ///< zuletzt gemeldete Oberflächengröße (für Punkte aus Dokument-Befehlen)
    bool lastFramePreserved_ = false;
    bool fullRedraw_ = true;
    rhi::Color workspaceColor_ = kWorkspaceColor;

    // 3D-Malen
    /// Abbildung der Eingabe auf die Textur: Bildschirm → Leinwand über den Strahltest. Fehlschüsse und Sprünge über
    /// UV-Nähte beenden den Strich (synthetisches Absetzen) und beginnen ihn danach neu.
    void mapInput3D(const InputSample* samples, size_t count, SurfaceSize surface);
    void updateAlbedo(rhi::Device& device);
    void updateLights3D(rhi::Device& device, const Scene3D& scene);
    /// Zeichnet das Modell mit scene ins aktuelle Ziel (mit Tiefe) der Größe size.
    void drawModel(rhi::Device& device, const Scene3D& scene, SurfaceSize size);
    void drawScene3D(rhi::Device& device, SurfaceSize size);
    std::shared_ptr<const Model3D> model_;
    Scene3D scene_;
    std::unique_ptr<rhi::Mesh> mesh_;
    std::unique_ptr<rhi::Texture> albedo_;    ///< fertiges Bild in Leinwandgröße (Textur des Modells)
    std::unique_ptr<rhi::Texture> view3D_;    ///< 3D-Ansicht mit Tiefe in Oberflächengröße
    std::unique_ptr<rhi::Texture> lights3D_;  ///< Lichttextur (rhi::kMeshLightTexels × 2)
    size_t albedoStamp_ = SIZE_MAX;
    std::vector<InputSample> mapped3D_;
    struct Contact3D {
        int32_t pointer = -1;
        bool down = false;  ///< Strich läuft auf dem Modell
        float x = 0.0f, y = 0.0f;
    };
    Contact3D contact3D_;
    bool mapping3D_ = false;  ///< applyInput bekommt Leinwandpixel aus mapInput3D
    size_t meshDraws_ = 0;
};

}  // namespace atelier

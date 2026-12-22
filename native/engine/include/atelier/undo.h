#pragma once

// Pixel-Snapshots für Rückgängig/Wiederholen (Architektur §6, Spec 10 §3).
//
// Ein Eintrag (PixelRecord) hält die berührten Tiles einer Änderung. Rückgängig und Wiederholen sind dieselbe
// Operation: gespeicherten und aktuellen Tile-Inhalt tauschen. So liegt pro Änderung nur eine Kopie im Speicher.
// Leere Tiles werden ohne Daten vermerkt.
//
// Zwei Stufen: beim Übernehmen eines Strichs wird nur auf der GPU kopiert (in einen eigenen Undo-Atlas, ohne
// Warten auf die GPU). Erst wenn der Stift ruht, liest der Renderer diese Kopien zurück und legt sie LZ4-komprimiert
// im Arbeitsspeicher ab. Ein Synchron-Zurücklesen beim Absetzen würde den Strich spürbar hängen lassen.

#include <cstddef>
#include <cstdint>
#include <set>
#include <unordered_map>
#include <vector>

namespace atelier {

struct TileSnapshot {
    int64_t layerId = 0;
    size_t tile = 0;
    bool empty = true;          ///< Tile war nicht belegt (vollständig transparent)
    std::vector<uint8_t> data;  ///< LZ4-komprimiertes RGBA8 des genutzten Tile-Ausschnitts (im Arbeitsspeicher)
    bool half = false;          ///< data ist RGBA16F (zurückgelesen von einer 16-Bit-Leinwand)
    int32_t gpuPage = -1;       ///< Platz im Undo-Atlas, solange die Kopie noch auf der GPU liegt
    int32_t gpuIndex = 0;

    bool onGpu() const { return gpuPage >= 0; }
};

/// Größe einer GPU-Kopie im Speicherbudget (unkomprimiertes 256²-Tile).
inline constexpr size_t kGpuSnapshotBytes = 256u * 256u * 4u;

class PixelRecords {
public:
    void put(uint64_t id, std::vector<TileSnapshot> tiles);
    /// nullptr, wenn es den Eintrag (nicht mehr) gibt.
    std::vector<TileSnapshot>* find(uint64_t id);
    /// Nach dem Tauschen: Bytezähler an geänderte Snapshots anpassen.
    void recount(uint64_t id);
    /// Verwirft alle Einträge, die nicht in ids stehen (die Historie erreicht sie nicht mehr). Liefert deren
    /// Snapshots, die noch auf der GPU liegen, damit der Renderer die Plätze freigibt.
    std::vector<TileSnapshot> retainOnly(const std::set<uint64_t>& ids);

    /// Alle Snapshots aller Einträge besuchen (f liefert false zum Abbrechen); danach Größen neu zählen.
    template <typename F>
    void forEach(F f) {
        for (auto& [id, tiles] : records_) {
            bool stop = false;
            for (auto& tile : tiles) {
                if (!f(id, tile)) {
                    stop = true;
                    break;
                }
            }
            recount(id);
            if (stop) return;
        }
    }

    size_t count() const { return records_.size(); }
    /// Belegter Speicher aller Snapshots in Bytes (komprimiert, plus Verwaltung).
    size_t bytes() const { return bytes_; }

    static std::vector<uint8_t> compress(const uint8_t* rgba, size_t size);
    /// false, wenn die Daten beschädigt sind oder nicht genau size Bytes ergeben.
    static bool decompress(const std::vector<uint8_t>& in, uint8_t* out, size_t size);

private:
    static size_t sizeOf(const std::vector<TileSnapshot>& tiles);

    std::unordered_map<uint64_t, std::vector<TileSnapshot>> records_;
    std::unordered_map<uint64_t, size_t> sizes_;
    size_t bytes_ = 0;
};

}  // namespace atelier

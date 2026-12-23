#pragma once

// Ablage für Ebenen-Tiles, die gerade nicht auf der GPU liegen (Architektur §4.4): komprimiert im Arbeitsspeicher,
// über dem Budget in einer Auslagerungsdatei. Reine Bytes, das Format kennt nur der Renderer (tile_codec.h).

#include <cstddef>
#include <cstdint>
#include <list>
#include <map>
#include <string>
#include <unordered_map>
#include <vector>

namespace atelier {

class TileStore {
public:
    TileStore() = default;
    ~TileStore();
    TileStore(const TileStore&) = delete;
    TileStore& operator=(const TileStore&) = delete;

    /// ramBytes: so viel darf im Arbeitsspeicher liegen (0 = unbegrenzt); der Rest wandert in eine Datei in directory.
    /// Ohne Verzeichnis oder bei vollem Gerät bleibt alles im Arbeitsspeicher: Pixel gehen nie verloren.
    void configure(size_t ramBytes, const std::string& directory);

    /// Legt Daten ab; Kennung > 0.
    int64_t put(std::vector<uint8_t> data);
    /// false, wenn es die Kennung nicht gibt oder die Datei nicht lesbar ist.
    bool get(int64_t id, std::vector<uint8_t>& out);
    /// Gibt den Platz frei; 0 ist wirkungslos.
    void drop(int64_t id);

    /// Lagert am längsten Unbenutztes aus, bis höchstens ramBytes im Arbeitsspeicher liegen.
    void spill(size_t ramBytes);

    size_t count() const { return entries_.size(); }
    size_t ramBytes() const { return ram_; }
    size_t diskBytes() const { return disk_; }
    /// Größe der Auslagerungsdatei samt freier Stellen.
    int64_t fileSize() const { return fileEnd_; }

private:
    struct Entry {
        std::vector<uint8_t> data;  ///< leer, solange der Inhalt in der Datei liegt
        int64_t offset = -1;
        size_t size = 0;
        std::list<int64_t>::iterator order;  ///< nur im Arbeitsspeicher gültig
    };

    bool openFile();
    int64_t reserve(size_t size);
    void releaseExtent(int64_t offset, size_t size);

    std::unordered_map<int64_t, Entry> entries_;
    std::list<int64_t> order_;           ///< im Arbeitsspeicher, zuletzt benutzt hinten
    std::map<int64_t, int64_t> free_;    ///< freie Stellen der Datei: Anfang → Länge
    std::string directory_;
    size_t budget_ = 0;
    size_t ram_ = 0;
    size_t disk_ = 0;
    int64_t fileEnd_ = 0;
    int64_t next_ = 1;
    int file_ = -1;
    bool fileFailed_ = false;
};

}  // namespace atelier

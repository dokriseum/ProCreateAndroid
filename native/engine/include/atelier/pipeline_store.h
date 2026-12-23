#pragma once

#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

namespace atelier {

/// Ablage für kompilierte Pipelines zwischen Starts (Spec 13 §1.3). Eine Datei im App-Speicher, gültig nur für genau
/// einen Schlüssel (GPU, Treiberstand, App-Version). Solange ein Treiber mit geladenen Daten arbeitet, die sich noch
/// nicht bewährt haben, liegt eine Merkdatei daneben: findet der nächste Start sie vor, endete der letzte genau dort,
/// und die Ablage wird verworfen.
///
/// Mehrere Geräte eines Prozesses (Leinwand, Pinselvorschau) teilen sich eine Ablage; alle Methoden sind threadsicher.
class PipelineStore {
public:
    /// Ordner setzen, bevor das erste Gerät entsteht; leer = nichts ablegen.
    void setDirectory(std::string directory);

    /// Abgelegte Daten für key, leer ohne passende. Nicht leer heißt: proven() aufrufen, sobald das Gerät damit
    /// erfolgreich gezeichnet hat oder zerstört ist.
    std::vector<uint8_t> load(const std::string& key);
    void proven();

    /// Legt data ab, wenn es sich vom Abgelegten unterscheidet. Schreibt erst daneben und benennt dann um.
    void save(const std::string& key, const std::vector<uint8_t>& data);

    static constexpr const char* kFileName = "pipelines.bin";
    static constexpr const char* kMarkerName = "pipelines.inuse";
    /// Größere Dateien stammen nicht von uns oder sind kaputt.
    static constexpr size_t kMaxBytes = size_t{32} << 20;

private:
    std::string path(const char* name) const;

    std::mutex mutex_;
    std::string directory_;
    bool checked_ = false;   ///< Merkdatei des vorigen Starts schon geprüft
    int unproven_ = 0;       ///< Geräte, die gerade mit geladenen Daten arbeiten
    uint64_t savedHash_ = 0;  ///< Inhalt der Datei, 0 = keiner bekannt
};

/// Die Ablage dieses Prozesses.
PipelineStore& pipelineStore();

}  // namespace atelier

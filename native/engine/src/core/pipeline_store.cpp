#include "atelier/pipeline_store.h"

#include <cstdio>
#include <cstring>
#include <memory>

namespace atelier {

namespace {

constexpr uint32_t kMagic = 0x314C5041;  // "APL1"

struct Header {
    uint32_t magic = kMagic;
    uint32_t size = 0;
    uint64_t key = 0;
    uint64_t check = 0;
};

uint64_t fnv1a(const void* data, size_t size) {
    const auto* p = static_cast<const uint8_t*>(data);
    uint64_t h = 0xcbf29ce484222325ull;
    for (size_t i = 0; i < size; ++i) h = (h ^ p[i]) * 0x100000001b3ull;
    return h;
}

struct Close {
    void operator()(std::FILE* f) const { std::fclose(f); }
};
using File = std::unique_ptr<std::FILE, Close>;

}  // namespace

std::string PipelineStore::path(const char* name) const { return directory_ + "/" + name; }

void PipelineStore::setDirectory(std::string directory) {
    std::lock_guard lock(mutex_);
    if (directory == directory_) return;
    directory_ = std::move(directory);
    checked_ = false;
    unproven_ = 0;
    savedHash_ = 0;
}

std::vector<uint8_t> PipelineStore::load(const std::string& key) {
    std::lock_guard lock(mutex_);
    if (directory_.empty()) return {};
    const std::string file = path(kFileName);
    const std::string marker = path(kMarkerName);
    if (!checked_) {
        checked_ = true;
        if (File(std::fopen(marker.c_str(), "rb"))) {
            // Der letzte Start endete mit unbewährten Daten: vermutlich ihretwegen.
            std::remove(file.c_str());
            std::remove(marker.c_str());
        }
    }
    File f(std::fopen(file.c_str(), "rb"));
    if (!f) return {};
    Header header;
    if (std::fread(&header, sizeof(header), 1, f.get()) != 1 || header.magic != kMagic || header.size == 0 ||
        header.size > kMaxBytes || header.key != fnv1a(key.data(), key.size())) {
        return {};
    }
    // Erst die tatsächliche Länge prüfen, dann Speicher holen: der Kopf könnte lügen.
    if (std::fseek(f.get(), 0, SEEK_END) != 0 ||
        std::ftell(f.get()) != static_cast<long>(sizeof(header) + header.size) ||
        std::fseek(f.get(), sizeof(header), SEEK_SET) != 0) {
        return {};
    }
    std::vector<uint8_t> data(header.size);
    if (std::fread(data.data(), 1, data.size(), f.get()) != data.size() || fnv1a(data.data(), data.size()) != header.check) {
        return {};
    }
    // Ohne Merkdatei kein Laden: ein Absturz ließe sich sonst nicht erkennen und käme bei jedem Start wieder.
    if (unproven_ == 0 && !File(std::fopen(marker.c_str(), "wb"))) return {};
    ++unproven_;
    savedHash_ = header.check;
    return data;
}

void PipelineStore::proven() {
    std::lock_guard lock(mutex_);
    if (unproven_ > 0 && --unproven_ == 0) std::remove(path(kMarkerName).c_str());
}

void PipelineStore::save(const std::string& key, const std::vector<uint8_t>& data) {
    std::lock_guard lock(mutex_);
    if (directory_.empty() || data.empty() || data.size() > kMaxBytes) return;
    Header header;
    header.size = static_cast<uint32_t>(data.size());
    header.key = fnv1a(key.data(), key.size());
    header.check = fnv1a(data.data(), data.size());
    if (header.check == savedHash_) return;
    const std::string temp = path(kFileName) + ".tmp";
    {
        File f(std::fopen(temp.c_str(), "wb"));
        const bool written = f && std::fwrite(&header, sizeof(header), 1, f.get()) == 1 &&
                             std::fwrite(data.data(), 1, data.size(), f.get()) == data.size() &&
                             std::fflush(f.get()) == 0;
        if (!written) {
            f.reset();
            std::remove(temp.c_str());  // voller Speicher: dann eben ohne Ablage
            return;
        }
    }
    if (std::rename(temp.c_str(), path(kFileName).c_str()) == 0) {
        savedHash_ = header.check;
    } else {
        std::remove(temp.c_str());
    }
}

PipelineStore& pipelineStore() {
    static PipelineStore store;
    return store;
}

}  // namespace atelier

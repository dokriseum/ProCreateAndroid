#include "atelier/undo.h"

#include <lz4.h>

namespace atelier {

namespace {

/// Verwaltungsaufwand je Snapshot, damit auch viele leere Tiles im Budget auftauchen.
constexpr size_t kSnapshotOverhead = sizeof(TileSnapshot);

}  // namespace

size_t PixelRecords::sizeOf(const std::vector<TileSnapshot>& tiles) {
    size_t size = 0;
    for (const auto& t : tiles) size += (t.onGpu() ? kGpuSnapshotBytes : t.data.size()) + kSnapshotOverhead;
    return size;
}

void PixelRecords::put(uint64_t id, std::vector<TileSnapshot> tiles) {
    const size_t size = sizeOf(tiles);
    auto it = sizes_.find(id);
    if (it != sizes_.end()) bytes_ -= it->second;
    records_[id] = std::move(tiles);
    sizes_[id] = size;
    bytes_ += size;
}

std::vector<TileSnapshot>* PixelRecords::find(uint64_t id) {
    auto it = records_.find(id);
    return it == records_.end() ? nullptr : &it->second;
}

void PixelRecords::recount(uint64_t id) {
    auto it = records_.find(id);
    if (it == records_.end()) return;
    const size_t size = sizeOf(it->second);
    bytes_ = bytes_ - sizes_[id] + size;
    sizes_[id] = size;
}

std::vector<TileSnapshot> PixelRecords::retainOnly(const std::set<uint64_t>& ids) {
    std::vector<TileSnapshot> onGpu;
    for (auto it = records_.begin(); it != records_.end();) {
        if (ids.count(it->first) == 0) {
            for (auto& t : it->second) {
                if (t.onGpu()) onGpu.push_back(std::move(t));
            }
            bytes_ -= sizes_[it->first];
            sizes_.erase(it->first);
            it = records_.erase(it);
        } else {
            ++it;
        }
    }
    return onGpu;
}

std::vector<uint8_t> PixelRecords::compress(const uint8_t* rgba, size_t size) {
    std::vector<uint8_t> out(static_cast<size_t>(LZ4_compressBound(static_cast<int>(size))));
    const int written = LZ4_compress_default(reinterpret_cast<const char*>(rgba), reinterpret_cast<char*>(out.data()),
                                             static_cast<int>(size), static_cast<int>(out.size()));
    out.resize(written > 0 ? static_cast<size_t>(written) : 0);
    out.shrink_to_fit();
    return out;
}

bool PixelRecords::decompress(const std::vector<uint8_t>& in, uint8_t* out, size_t size) {
    if (in.empty()) return false;
    const int read = LZ4_decompress_safe(reinterpret_cast<const char*>(in.data()), reinterpret_cast<char*>(out),
                                         static_cast<int>(in.size()), static_cast<int>(size));
    return read == static_cast<int>(size);
}

}  // namespace atelier

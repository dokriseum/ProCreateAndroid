#include "atelier/tile_store.h"

#include <algorithm>
#include <iterator>
#include <utility>

#if !defined(_WIN32)
#include <cerrno>
#include <cstdlib>
#include <unistd.h>
#endif

namespace atelier {

namespace {

#if !defined(_WIN32)
bool writeAll(int file, const uint8_t* data, size_t size, int64_t offset) {
    while (size > 0) {
        const ssize_t n = ::pwrite(file, data, size, static_cast<off_t>(offset));
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return false;
        data += n;
        offset += n;
        size -= static_cast<size_t>(n);
    }
    return true;
}

bool readAll(int file, uint8_t* data, size_t size, int64_t offset) {
    while (size > 0) {
        const ssize_t n = ::pread(file, data, size, static_cast<off_t>(offset));
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return false;
        data += n;
        offset += n;
        size -= static_cast<size_t>(n);
    }
    return true;
}
#endif

}  // namespace

TileStore::~TileStore() {
#if !defined(_WIN32)
    if (file_ >= 0) ::close(file_);
#endif
}

void TileStore::configure(size_t ramBytes, const std::string& directory) {
    budget_ = ramBytes;
    if (file_ < 0) {
        directory_ = directory;
        fileFailed_ = false;
    }
    if (budget_ > 0) spill(budget_);
}

int64_t TileStore::put(std::vector<uint8_t> data) {
    const int64_t id = next_++;
    Entry entry;
    entry.size = data.size();
    entry.data = std::move(data);
    entry.order = order_.insert(order_.end(), id);
    ram_ += entry.size;
    entries_.emplace(id, std::move(entry));
    if (budget_ > 0 && ram_ > budget_) spill(budget_);
    return id;
}

bool TileStore::get(int64_t id, std::vector<uint8_t>& out) {
    const auto it = entries_.find(id);
    if (it == entries_.end()) return false;
    Entry& entry = it->second;
    if (entry.offset < 0) {
        order_.splice(order_.end(), order_, entry.order);
        out = entry.data;
        return true;
    }
#if !defined(_WIN32)
    out.resize(entry.size);
    return readAll(file_, out.data(), out.size(), entry.offset);
#else
    return false;
#endif
}

void TileStore::drop(int64_t id) {
    const auto it = entries_.find(id);
    if (it == entries_.end()) return;
    if (it->second.offset < 0) {
        order_.erase(it->second.order);
        ram_ -= it->second.size;
    } else {
        releaseExtent(it->second.offset, it->second.size);
        disk_ -= it->second.size;
    }
    entries_.erase(it);
}

void TileStore::spill(size_t ramBytes) {
#if !defined(_WIN32)
    while (ram_ > ramBytes && !order_.empty()) {
        if (!openFile()) return;
        Entry& entry = entries_.at(order_.front());
        const int64_t offset = reserve(entry.size);
        if (!writeAll(file_, entry.data.data(), entry.size, offset)) {
            // Gerät voll: hier bleibt es im Arbeitsspeicher; der nächste Aufruf versucht es wieder.
            releaseExtent(offset, entry.size);
            return;
        }
        order_.pop_front();
        std::vector<uint8_t>().swap(entry.data);
        entry.offset = offset;
        ram_ -= entry.size;
        disk_ += entry.size;
    }
#else
    (void)ramBytes;
#endif
}

bool TileStore::openFile() {
#if !defined(_WIN32)
    if (file_ >= 0) return true;
    if (fileFailed_ || directory_.empty()) return false;
    std::string name = directory_ + "/tiles-XXXXXX";
    file_ = ::mkstemp(name.data());
    if (file_ < 0) {
        fileFailed_ = true;
        return false;
    }
    // Der Name verschwindet sofort: der Platz ist frei, sobald der Prozess endet, auch nach einem Absturz.
    ::unlink(name.c_str());
    return true;
#else
    return false;
#endif
}

int64_t TileStore::reserve(size_t size) {
    const auto need = static_cast<int64_t>(size);
    for (auto it = free_.begin(); it != free_.end(); ++it) {
        if (it->second < need) continue;
        const int64_t offset = it->first;
        const int64_t rest = it->second - need;
        free_.erase(it);
        if (rest > 0) free_.emplace(offset + need, rest);
        return offset;
    }
    const int64_t offset = fileEnd_;
    fileEnd_ += need;
    return offset;
}

void TileStore::releaseExtent(int64_t offset, size_t size) {
    if (size == 0) return;
    auto length = static_cast<int64_t>(size);
    // Mit den Nachbarn verschmelzen, sonst zerfällt die Datei in zu kleine Stellen.
    auto next = free_.lower_bound(offset);
    if (next != free_.end() && offset + length == next->first) {
        length += next->second;
        next = free_.erase(next);
    }
    if (next != free_.begin()) {
        const auto before = std::prev(next);
        if (before->first + before->second == offset) {
            offset = before->first;
            length += before->second;
            free_.erase(before);
        }
    }
    if (offset + length == fileEnd_) {
        fileEnd_ = offset;
#if !defined(_WIN32)
        if (::ftruncate(file_, static_cast<off_t>(fileEnd_)) != 0) return;  // nur Platz, kein Inhalt
#endif
        return;
    }
    free_.emplace(offset, length);
}

}  // namespace atelier

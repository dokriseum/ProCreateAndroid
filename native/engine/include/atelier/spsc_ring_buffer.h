#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstddef>
#include <type_traits>

namespace atelier {

/// Lock-freier Ringpuffer für genau einen Erzeuger- und einen Verbraucher-Thread.
///
/// Der Erzeuger (Main-Thread) darf nie blockieren: ist der Puffer voll, wird nicht geschrieben
/// und der Aufrufer erfährt, wie viele Elemente angenommen wurden. Capacity muss eine Zweierpotenz sein.
template <typename T, size_t Capacity>
class SpscRingBuffer {
    static_assert(Capacity > 0 && (Capacity & (Capacity - 1)) == 0, "Capacity muss eine Zweierpotenz sein");
    static_assert(std::is_trivially_copyable_v<T>);

public:
    static constexpr size_t capacity() { return Capacity; }

    /// Nur Erzeuger: schreibt so viele Elemente wie Platz ist, in Reihenfolge. Gibt die Anzahl zurück.
    size_t push(const T* items, size_t count) {
        const size_t head = head_.load(std::memory_order_relaxed);
        const size_t tail = tail_.load(std::memory_order_acquire);
        const size_t n = std::min(count, Capacity - (head - tail));
        for (size_t i = 0; i < n; ++i) {
            slots_[(head + i) & kMask] = items[i];
        }
        head_.store(head + n, std::memory_order_release);
        return n;
    }

    /// Nur Verbraucher: liest bis zu maxCount Elemente in Reihenfolge. Gibt die Anzahl zurück.
    size_t pop(T* out, size_t maxCount) {
        const size_t tail = tail_.load(std::memory_order_relaxed);
        const size_t head = head_.load(std::memory_order_acquire);
        const size_t n = std::min(maxCount, head - tail);
        for (size_t i = 0; i < n; ++i) {
            out[i] = slots_[(tail + i) & kMask];
        }
        tail_.store(tail + n, std::memory_order_release);
        return n;
    }

    /// Momentaufnahme; von beiden Seiten aufrufbar, aber nur als Hinweis gültig.
    size_t size() const {
        return head_.load(std::memory_order_acquire) - tail_.load(std::memory_order_acquire);
    }

private:
    static constexpr size_t kMask = Capacity - 1;

    // Getrennte Cache-Zeilen, damit Erzeuger und Verbraucher sich nicht gegenseitig ausbremsen.
    alignas(64) std::atomic<size_t> head_{0};
    alignas(64) std::atomic<size_t> tail_{0};
    alignas(64) std::array<T, Capacity> slots_{};
};

}  // namespace atelier

#include "atelier/latency.h"

#include <algorithm>

namespace atelier {

namespace {

constexpr double kNanosPerMilli = 1e6;

}  // namespace

void LatencyTracker::Window::add(double ms) {
    values_[next_] = ms;
    next_ = (next_ + 1) % kWindow;
    count_ = std::min(count_ + 1, kWindow);
    last_ = ms;
}

LatencySummary LatencyTracker::Window::summary() const {
    LatencySummary s;
    s.count = static_cast<uint32_t>(count_);
    if (count_ == 0) {
        return s;
    }
    double sum = 0.0;
    for (size_t i = 0; i < count_; ++i) {
        sum += values_[i];
        s.maxMs = std::max(s.maxMs, values_[i]);
    }
    s.meanMs = sum / static_cast<double>(count_);
    s.lastMs = last_;
    return s;
}

void LatencyTracker::frameSubmitted(uint64_t frameId, int64_t inputNanos, int64_t swapNanos) {
    if (inputNanos <= 0) {
        return;
    }
    std::lock_guard lock(mutex_);
    toSwap_.add(static_cast<double>(swapNanos - inputNanos) / kNanosPerMilli);
    if (frameId != 0) {
        pending_.push_back({frameId, inputNanos});
        if (pending_.size() > kMaxPending) {
            pending_.pop_front();
        }
    }
}

void LatencyTracker::pollPresent(rhi::Device& device) {
    std::lock_guard lock(mutex_);
    // Frames werden in Reihenfolge angezeigt: steht der älteste noch aus, gilt das auch für die jüngeren.
    while (!pending_.empty()) {
        int64_t presentNanos = 0;
        const rhi::PresentStatus status = device.queryPresentTime(pending_.front().frameId, presentNanos);
        if (status == rhi::PresentStatus::Pending) {
            break;
        }
        if (status == rhi::PresentStatus::Available) {
            toPresent_.add(static_cast<double>(presentNanos - pending_.front().inputNanos) / kNanosPerMilli);
            presentSupported_ = true;
        }
        pending_.pop_front();  // auch Unavailable: z. B. Frame übersprungen
    }
}

void LatencyTracker::dropPending() {
    std::lock_guard lock(mutex_);
    pending_.clear();
}

LatencyStats LatencyTracker::stats() const {
    std::lock_guard lock(mutex_);
    return {toSwap_.summary(), toPresent_.summary(), presentSupported_};
}

size_t LatencyTracker::pendingCount() const {
    std::lock_guard lock(mutex_);
    return pending_.size();
}

}  // namespace atelier

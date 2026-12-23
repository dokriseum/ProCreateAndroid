#include <gtest/gtest.h>

#include <algorithm>

#include "atelier/frame_budget.h"

using atelier::FrameBudget;

namespace {

constexpr double kTarget = FrameBudget::kTargetNanos;

/// Spielt Bilder auf einer GPU mit Grundlast base (ns) und perUnit (ns je Arbeitseinheit); Arbeit ist immer genug da und
/// kommt in Stücken von dab, mindestens einem. Liefert die Zeit des letzten vollen Bilds.
double settle(FrameBudget& budget, double base, double perUnit, int frames, double dab = 1.0) {
    double last = 0.0;
    for (int i = 0; i < frames; ++i) {
        const double share = i % 5 == 4 ? 0.6 : 1.0;  // der Rest eines Strichs füllt nicht jedes Bild
        const double cost = std::max(1.0, static_cast<double>(static_cast<int64_t>(budget.limit() * share / dab))) * dab;
        const double nanos = base + perUnit * cost;
        budget.add(cost, static_cast<int64_t>(nanos));
        if (share == 1.0) last = nanos;
    }
    return last;
}

}  // namespace

TEST(FrameBudget, StartetMitFestemLimitUndIgnoriertBilderOhneArbeit) {
    FrameBudget budget;
    EXPECT_EQ(budget.limit(), FrameBudget::kInitialLimit);
    budget.add(0.0, 40'000'000);
    budget.add(1e6, 0);
    EXPECT_EQ(budget.limit(), FrameBudget::kInitialLimit);
}

TEST(FrameBudget, LangsameGpuBekommtSofortWenigerArbeit) {
    FrameBudget budget;
    budget.add(FrameBudget::kInitialLimit, 400'000'000);
    EXPECT_LT(budget.limit(), FrameBudget::kInitialLimit / 8);
    EXPECT_NEAR(settle(budget, 2e6, 50.0, 60), kTarget, kTarget * 0.15);
}

TEST(FrameBudget, SchnelleGpuDarfSchrittweiseMehr) {
    FrameBudget budget;
    budget.add(FrameBudget::kInitialLimit, 1'000'000);
    EXPECT_EQ(budget.limit(), FrameBudget::kInitialLimit * FrameBudget::kMaxGrowth);
    EXPECT_NEAR(settle(budget, 1e6, 0.1, 60), kTarget, kTarget * 0.15);
}

TEST(FrameBudget, BilderImRahmenSenkenDasLimitNie) {
    FrameBudget budget;
    for (int i = 1; i <= 40; ++i) {
        const double before = budget.limit();
        budget.add(1000.0 * i, 900'000 * i % 33'000'000);
        EXPECT_GE(budget.limit(), before);
    }
}

TEST(FrameBudget, HoheGrundlastLaesstDasLimitNichtVerhungern) {
    // Das Zusammensetzen allein kostet mehr als das Ziel: der Strich bekommt trotzdem seinen Anteil.
    FrameBudget budget;
    const double nanos = settle(budget, 40e6, 5.0, 100);
    EXPECT_GE(nanos, 40e6 + kTarget * FrameBudget::kMinWorkShare * 0.9);
    EXPECT_LE(nanos, 70e6);
}

TEST(FrameBudget, GrosseDabsBleibenNichtBeiEinemJeBildHaengen) {
    // Grundlast 20 ms, ein Dab 1 ms: in das Ziel passen dreizehn, auch wenn das erste Bild das Limit unter einen drückt.
    FrameBudget budget;
    constexpr double kDab = 1e6;
    budget.add(kDab, 600'000'000);
    ASSERT_LT(budget.limit(), kDab);
    EXPECT_GE(settle(budget, 20e6, 1.0, 60, kDab), 28e6);
    EXPECT_LE(settle(budget, 20e6, 1.0, 60, kDab), 50e6);
}

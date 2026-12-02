#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

// A/B heuristic, not a calibrated CPU model. Keep the existing 32px
// eligibility test and clipping math. Estimate the extra mask pixels from
// wider bands against the cost of each LVGL task / mask setup / dispatch.
// Candidates are multiples of the reference band height. No allocation,
// geometry simplification, changed endpoints, or changes to AA.
namespace moto_road_band {
constexpr int kReference = 32;
constexpr float kSetupEquivalentPixels = 4096.0F;

inline float estimated_cost(int rows, int cols, float abs_slope,
                            float padding, int height) noexcept {
    if(rows <= 0 || cols <= 0 || height <= 0) return 0.0F;
    const auto cost_for_rows = [&](int n) {
        const float width = std::min(static_cast<float>(cols),
            abs_slope * (static_cast<float>(n - 1) + 2.0F * padding)
            + 2.0F * padding + 2.0F);
        return kSetupEquivalentPixels + width * static_cast<float>(n);
    };
    const int full = rows / height;
    const int tail = rows % height;
    return static_cast<float>(full) * cost_for_rows(height)
         + (tail ? cost_for_rows(tail) : 0.0F);
}

inline int choose(int rows, int cols, float slope, float padding) noexcept {
    if(rows <= kReference || cols <= 0 || !std::isfinite(slope) ||
       !std::isfinite(padding) || padding < 0.0F) return kReference;
    const float abs_slope = std::abs(slope);
    int best = kReference;
    float best_cost = estimated_cost(rows, cols, abs_slope, padding, best);
    for(const int candidate : {64, 96}) {
        // If a smaller candidate already covers all rows there is nothing
        // to gain by selecting an even larger band.
        if(best >= rows) break;
        const float cost = estimated_cost(rows, cols, abs_slope, padding, candidate);
        if(cost < best_cost) { best = candidate; best_cost = cost; }
    }
    return best;
}
} // namespace moto_road_band

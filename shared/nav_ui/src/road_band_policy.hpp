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
// Isolated short-diagonal experiment. Only previously unsplit gray-road
// segments use this optimistic cost heuristic; long-band policy unchanged.
// Pixels are candidate bounding-box work, not actual opaque pixels.
constexpr int kShortHeight = 16;
constexpr int kShortMaxExtent = 96;
constexpr int kShortSetupEquivalentPixels = 256;

inline bool prefer_short(float x1, float y1, float x2, float y2,
                         int left, int top, int right, int bottom,
                         float padding) noexcept {
    const int rows = bottom - top + 1;
    const int cols = right - left + 1;
    if(rows <= kShortHeight || rows > kShortMaxExtent ||
       cols <= kShortHeight || cols > kShortMaxExtent ||
       !std::isfinite(x1) || !std::isfinite(x2) ||
       !std::isfinite(y1) || !std::isfinite(y2) ||
       !std::isfinite(padding) || padding < 0.0F) return false;
    const float dx = x2 - x1;
    const float dy = y2 - y1;
    if(std::abs(dx) <= kShortHeight || std::abs(dy) <= kShortHeight) return false;
    const float slope = dx / dy;
    const float minimum_y = std::min(y1, y2);
    const float maximum_y = std::max(y1, y2);
    // Same conservative band rectangle as draw_map_line, retaining the
    // endpoints and padding. At most six candidate bands, no allocations.
    int band_pixels = 0;
    int tasks = 0;
    for(int y = top; y <= bottom; y += kShortHeight) {
        const int last = std::min(y + kShortHeight - 1, bottom);
        const float low = std::clamp(static_cast<float>(y) - padding,
                                     minimum_y, maximum_y);
        const float high = std::clamp(static_cast<float>(last) + padding,
                                      minimum_y, maximum_y);
        const float a = x1 + slope * (low - y1);
        const float b = x1 + slope * (high - y1);
        const int l = std::max(left, static_cast<int>(std::floor(std::min(a, b) - padding)));
        const int r = std::min(right, static_cast<int>(std::ceil(std::max(a, b) + padding)));
        if(l > r) continue;
        band_pixels += (r - l + 1) * (last - y + 1);
        ++tasks;
    }
    return tasks >= 2 &&
           band_pixels + (tasks - 1) * kShortSetupEquivalentPixels < rows * cols;
}
} // namespace moto_road_band

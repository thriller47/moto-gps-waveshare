#pragma once
#include <cstdint>

namespace moto_dirty_tiles {
// Bounded, allocation-free planner. Rectangles cover whole dirty cells.
// The reference keeps its 12-of-16 fallback. The fine policy uses actual
// cell area (including uneven edge cells) plus a conservative per-rectangle
// overhead estimate; the estimate is intentionally tunable, not measured.
constexpr int kMaxRects = 8;
struct Rect { int c1, c2, r1, r2; };
struct Plan {
    Rect rects[kMaxRects]{};
    int count = 0;
    int tiles = 0;
    bool full = false;
};

inline std::uint64_t mark_box(int grid, int width, int height,
                              int x1, int y1, int x2, int y2) {
    if((grid != 4 && grid != 8) || width <= 0 || height <= 0 ||
       x1 > x2 || y1 > y2 || x2 < 0 || y2 < 0 || x1 >= width || y1 >= height)
        return 0;
    if(x1 < 0) x1 = 0;
    if(y1 < 0) y1 = 0;
    if(x2 >= width) x2 = width - 1;
    if(y2 >= height) y2 = height - 1;
    // floor(n*dimension/grid) cell boundaries: inverse must include boundary pixels.
    const int c1 = ((x1 + 1) * grid - 1) / width;
    const int c2 = ((x2 + 1) * grid - 1) / width;
    const int r1 = ((y1 + 1) * grid - 1) / height;
    const int r2 = ((y2 + 1) * grid - 1) / height;
    const auto run = ((std::uint64_t{1} << (c2 - c1 + 1)) - 1) << c1;
    std::uint64_t bits = 0;
    for(int row = r1; row <= r2; ++row) bits |= run << (row * grid);
    return bits;
}

inline Plan plan(std::uint64_t bits, int grid, int width, int height) {
    Plan out{};
    if((grid != 4 && grid != 8) || width <= 0 || height <= 0) {
        out.full = bits != 0;
        return out;
    }
    if(grid == 4) bits &= 0xffffU;
    for(auto remaining = bits; remaining; remaining &= remaining - 1) ++out.tiles;
    if(!bits) return out;
    if(grid == 4 && out.tiles >= 12) { out.full = true; return out; }
    for(int row = 0; row < grid; ++row) {
        int col = 0;
        while(col < grid) {
            if(!(bits & (std::uint64_t{1} << (row * grid + col)))) {
                ++col;
                continue;
            }
            const int first = col;
            while(col < grid && (bits & (std::uint64_t{1} << (row * grid + col)))) ++col;
            const int last = col - 1;
            int match = -1;
            for(int j = 0; j < out.count; ++j) {
                if(out.rects[j].r2 == row - 1 &&
                   out.rects[j].c1 == first && out.rects[j].c2 == last) {
                    match = j;
                    break;
                }
            }
            if(match >= 0) out.rects[match].r2 = row;
            else if(out.count < kMaxRects) out.rects[out.count++] = {first, last, row, row};
            else { out.full = true; out.count = 0; return out; }
        }
    }
    if(grid == 8) {
        std::uint64_t pixels = 0;
        for(int j = 0; j < out.count; ++j) {
            const auto &r = out.rects[j];
            const int w = (r.c2 + 1) * width / grid - r.c1 * width / grid;
            const int h = (r.r2 + 1) * height / grid - r.r1 * height / grid;
            pixels += static_cast<std::uint64_t>(w) * h;
        }
        const auto total = static_cast<std::uint64_t>(width) * height;
        // Full-map fallback at 85% effective coverage. Estimate the overhead
        // of each extra invalidation as 1.5% of the map; no extra flush assumed.
        if(pixels * 200 + total * 3 * (out.count - 1) >= total * 170) {
            out.full = true;
            out.count = 0;
        }
    }
    return out;
}

// Fine-grained detection followed by conservative rectangle compaction.
// Up to four disjoint runs per row, eight rows: 32 temporary rectangles.
// No heap allocation, bounded work, and deterministic pair selection.
// Pixel coordinates of the grid boundaries are precomputed once.
inline Plan plan_compact(std::uint64_t bits, int width, int height) {
    Plan out{};
    if(width <= 0 || height <= 0) { out.full = bits != 0; return out; }
    for(auto remaining = bits; remaining; remaining &= remaining - 1) ++out.tiles;
    if(!bits) return out;
    int x[9]{}, y[9]{};
    for(int k = 0; k <= 8; ++k) { x[k] = k * width / 8; y[k] = k * height / 8; }
    const auto area = [&](const Rect &r) -> std::int64_t {
        return static_cast<std::int64_t>(x[r.c2 + 1] - x[r.c1]) *
               (y[r.r2 + 1] - y[r.r1]);
    };
    const auto total = static_cast<std::int64_t>(width) * height;
    Rect work[32]{};
    int count = 0;
    for(int row = 0; row < 8; ++row) {
        int col = 0;
        while(col < 8) {
            if(!(bits & (std::uint64_t{1} << (row * 8 + col)))) { ++col; continue; }
            const int first = col;
            while(col < 8 && (bits & (std::uint64_t{1} << (row * 8 + col)))) ++col;
            const int last = col - 1;
            int match = -1;
            for(int j = 0; j < count; ++j) {
                if(work[j].r2 == row - 1 && work[j].c1 == first && work[j].c2 == last) {
                    match = j;
                    break;
                }
            }
            if(match >= 0) work[match].r2 = row;
            else work[count++] = {first, last, row, row};
        }
    }
    std::int64_t pixels = 0;
    for(int j = 0; j < count; ++j) pixels += area(work[j]);
    // The dirty union alone is already too large; merging cannot remove it.
    if(pixels * 200 >= total * 170) { out.full = true; return out; }
    while(count > 1) {
        int best_a = 0, best_b = 1;
        Rect best{};
        std::int64_t best_delta = total * 2;
        for(int a = 0; a < count - 1; ++a) {
            const auto &p = work[a];
            const auto p_area = area(p);
            for(int b = a + 1; b < count; ++b) {
                const auto &q = work[b];
                const Rect merged{p.c1 < q.c1 ? p.c1 : q.c1,
                                  p.c2 > q.c2 ? p.c2 : q.c2,
                                  p.r1 < q.r1 ? p.r1 : q.r1,
                                  p.r2 > q.r2 ? p.r2 : q.r2};
                // Estimate total submitted area, including possible overlap.
                const auto delta = area(merged) - p_area - area(q);
                if(delta < best_delta) {
                    best_delta = delta; best_a = a; best_b = b; best = merged;
                }
            }
        }
        // Once within the cap, merge only when the estimated cost improves.
        if(count <= 3 && best_delta * 200 > total * 3) break;
        work[best_a] = best;
        work[best_b] = work[--count];
        pixels += best_delta;
    }
    // Same 85% cost heuristic as the 8x8 adaptive reference. Overlapping
    // rectangles are charged twice, conservatively favouring full redraw.
    if(pixels * 200 + total * 3 * (count - 1) >= total * 170) {
        out.full = true;
        return out;
    }
    out.count = count;
    for(int j = 0; j < count; ++j) out.rects[j] = work[j];
    return out;
}
} // namespace moto_dirty_tiles

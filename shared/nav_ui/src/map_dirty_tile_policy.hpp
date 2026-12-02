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
} // namespace moto_dirty_tiles

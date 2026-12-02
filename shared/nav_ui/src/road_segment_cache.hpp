#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include "lvgl.h"
#include "moto_nav_ui.h"

// The retained road scene has a bounded number of points. Cache exactly
// the RDP chain and the old clipping arithmetic, in absolute LVGL coordinates.
// Cache invalidation belongs to the UI worker, not to the BLE producer.
namespace moto_road_cache {
constexpr int kBandHeight = 32;
constexpr float kBandMinDx = 64.0F;

struct PreparedSegment {
    lv_point_precise_t p1{}, p2{};
    float min_x = 0, max_x = 0, min_y = 0, max_y = 0;
    lv_area_t draw_bounds{};
    float slope = 0;
    bool band_candidate = false;

    bool intersects(const lv_area_t &clip) const noexcept {
        return max_x >= clip.x1 && min_x <= clip.x2 &&
               max_y >= clip.y1 && min_y <= clip.y2;
    }
};

inline PreparedSegment prepare(const lv_point_precise_t &a,
                               const lv_point_precise_t &b,
                               std::int32_t x, std::int32_t y,
                               std::int32_t width) noexcept {
    PreparedSegment out{};
    // Match road_segment_clip.hpp exactly: cast local coordinates BEFORE
    // offset and padding. Do not shift the clip instead (float rounding).
    const float pad = static_cast<float>(width + 2);
    out.min_x = std::min(static_cast<float>(a.x), static_cast<float>(b.x)) + x - pad;
    out.max_x = std::max(static_cast<float>(a.x), static_cast<float>(b.x)) + x + pad;
    out.min_y = std::min(static_cast<float>(a.y), static_cast<float>(b.y)) + y - pad;
    out.max_y = std::max(static_cast<float>(a.y), static_cast<float>(b.y)) + y + pad;
    out.p1 = a; out.p2 = b;
    out.p1.x += x; out.p2.x += x;
    out.p1.y += y; out.p2.y += y;
    // Keep the original integer truncation, not floor/ceil: these bounds
    // are used only by the existing draw_map_line algorithm.
    out.draw_bounds = {
        static_cast<std::int32_t>(std::min(out.p1.x, out.p2.x) - width),
        static_cast<std::int32_t>(std::min(out.p1.y, out.p2.y) - width),
        static_cast<std::int32_t>(std::max(out.p1.x, out.p2.x) + width),
        static_cast<std::int32_t>(std::max(out.p1.y, out.p2.y) + width),
    };
    const float dx = static_cast<float>(out.p2.x - out.p1.x);
    const float dy = static_cast<float>(out.p2.y - out.p1.y);
    out.band_candidate = std::abs(dy) > kBandHeight && std::abs(dx) > kBandMinDx;
    if(out.band_candidate) out.slope = dx / dy;
    return out;
}

struct Range { std::uint16_t first = 0, count = 0; };

struct Cache {
    PreparedSegment segments[MOTO_UI_ROAD_POINT_CAPACITY]{};
    Range ranges[MOTO_UI_ROAD_POLYLINE_CAPACITY]{};
    std::uint16_t count = 0;
    bool valid = false;
    std::int32_t origin_x = 0, origin_y = 0;

    void begin(std::int32_t x, std::int32_t y) noexcept {
        count = 0; valid = true; origin_x = x; origin_y = y;
    }
    void invalidate() noexcept { valid = false; }
    bool matches(std::int32_t x, std::int32_t y) const noexcept {
        return valid && origin_x == x && origin_y == y;
    }
    // Append after ALL RDP masks are built, preserving even the legacy
    // semantics of overlapping spans. Oversized/malformed input falls back
    // to the original renderer instead of silently dropping any geometry.
    void append(unsigned span, const lv_point_precise_t *points,
                const std::uint8_t *keep, unsigned first, unsigned length,
                std::int32_t width) noexcept {
        if(!valid) return;
        if(span >= MOTO_UI_ROAD_POLYLINE_CAPACITY || length < 2 ||
           first >= MOTO_UI_ROAD_POINT_CAPACITY ||
           length > MOTO_UI_ROAD_POINT_CAPACITY - first) {
            invalidate();
            return;
        }
        auto &range = ranges[span];
        range = {count, 0};
        unsigned previous = first;
        for(unsigned j = first + 1; j < first + length; ++j) {
            if(!keep[j]) continue;
            if(count >= MOTO_UI_ROAD_POINT_CAPACITY) { invalidate(); return; }
            segments[count++] = prepare(points[previous], points[j], origin_x, origin_y, width);
            ++range.count;
            previous = j;
        }
    }
};
static_assert(sizeof(Cache) <= 16 * 1024, "bounded road cache memory");
} // namespace moto_road_cache

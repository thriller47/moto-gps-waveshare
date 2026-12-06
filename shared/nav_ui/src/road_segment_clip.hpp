#pragma once

#include <algorithm>
#include <cstdint>

#include "lvgl.h"

// Conservative fast rejection for gray road edges. Deliberately does NOT
// truncate the line: LVGL's existing draw_map_line logic still clips/bands
// accepted edges and preserves endcaps/antialiasing.
namespace moto_road_segment_clip {

inline bool intersects(const lv_point_precise_t &a,
                       const lv_point_precise_t &b,
                       std::int32_t offset_x, std::int32_t offset_y,
                       std::int32_t stroke_width, const lv_area_t &clip) {
    // +2 ensures the fast test is strictly more permissive than the original
    // draw_map_line test (which expands by stroke_width and truncates to int).
    const float pad = static_cast<float>(stroke_width + 2);
    const float min_x = std::min(static_cast<float>(a.x),
                                 static_cast<float>(b.x)) + offset_x - pad;
    const float max_x = std::max(static_cast<float>(a.x),
                                 static_cast<float>(b.x)) + offset_x + pad;
    const float min_y = std::min(static_cast<float>(a.y),
                                 static_cast<float>(b.y)) + offset_y - pad;
    const float max_y = std::max(static_cast<float>(a.y),
                                 static_cast<float>(b.y)) + offset_y + pad;
    return max_x >= clip.x1 && min_x <= clip.x2 &&
           max_y >= clip.y1 && min_y <= clip.y2;
}

// Physical 466x466 round panel. Use a deliberately oversized disk:
// radius 240 rather than 233, including panel centering/pixel margin.
// Add the full stroke width + 4px for caps, LVGL integer rounding and AA.
// Do NOT use the smaller map object's height as the panel diameter.
// Reject only whole segments; never modify endpoints or bands.
constexpr float kPanelCenter = 232.5F;
constexpr float kProtectedRadius = 240.0F;

inline bool outside_round_panel(const lv_point_precise_t &a,
                                const lv_point_precise_t &b,
                                std::int32_t stroke_width) noexcept {
    const float ax = static_cast<float>(a.x) - kPanelCenter;
    const float ay = static_cast<float>(a.y) - kPanelCenter;
    const float bx = static_cast<float>(b.x) - kPanelCenter;
    const float by = static_cast<float>(b.y) - kPanelCenter;
    // Fail open for unusual/nonfinite coordinates. The normal projected
    // input is bounded by the signed 16-bit wire coordinates; a wide limit
    // also keeps squared-distance floating-point error below the margin.
    const auto bounded = [](float v) { return v >= -32768.0F && v <= 32768.0F; };
    if(!bounded(ax) || !bounded(ay) || !bounded(bx) || !bounded(by) ||
       stroke_width < 1 || stroke_width > 64) return false;
    const float r = kProtectedRadius + static_cast<float>(stroke_width) + 4.0F;
    const float rr = r * r;
    // Cheap early accept when either endpoint is inside the padded disk.
    const float aa = ax * ax + ay * ay;
    const float bb = bx * bx + by * by;
    if(aa <= rr || bb <= rr) return false;
    const float dx = bx - ax, dy = by - ay;
    const float len2 = dx * dx + dy * dy;
    const float projection = -(ax * dx + ay * dy);
    // Closest point lies at an endpoint (also handles zero length).
    if(projection <= 0.0F || projection >= len2) return true;
    // Closest point lies in the interior: squared perpendicular distance
    // compared without division or sqrt. Strict rejection preserves tangent.
    const float cross = ax * dy - ay * dx;
    // Extra relative slack for float arithmetic at large coordinates.
    return cross * cross > rr * len2 * 1.001F;
}

}  // namespace moto_road_segment_clip

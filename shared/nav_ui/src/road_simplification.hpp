#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>
#include <cstdint>

#include "moto_nav_ui.h"

// Display-space Douglas-Peucker simplification for gray context roads only.
// Each span is independent: its first and last point are always retained.
// Reference: short spans and sharp local turns are retained. The isolated
// short-span experiment collapses only an entire nearly straight, strictly
// forward span. Existing long-span maximum deviation remains 1.25 pixels.
// Recomputed only when snapped/interpolated screen pixels change.
namespace moto_road_simplification {
template <typename Point>
void retain(const Point* points, unsigned count, std::uint8_t* keep,
            bool simplify_short = false) {
  if(count == 0 || count > MOTO_UI_ROAD_POINT_CAPACITY) return;
  std::fill_n(keep, count, static_cast<std::uint8_t>(0));
  if(count <= 8) {
    std::fill_n(keep, count, static_cast<std::uint8_t>(1));
    if(!simplify_short || count < 3) return;
    // Keep all points on any doubt. No new scratch array or square root.
    const float ax = static_cast<float>(points[0].x);
    const float ay = static_cast<float>(points[0].y);
    const float dx = static_cast<float>(points[count - 1].x) - ax;
    const float dy = static_cast<float>(points[count - 1].y) - ay;
    const float length2 = dx * dx + dy * dy;
    if(!(length2 >= 64.0F)) return;  // ring or short chord: preserve
    constexpr float tolerance2 = 0.125F * 0.125F;
    float previous = 0.0F;
    for(unsigned i = 1; i + 1 < count; ++i) {
      const float px = static_cast<float>(points[i].x) - ax;
      const float py = static_cast<float>(points[i].y) - ay;
      const float projection = px * dx + py * dy;
      const float cross = px * dy - py * dx;
      if(!(projection > previous && projection < length2) ||
         !(cross * cross <= tolerance2 * length2)) return;
      previous = projection;
    }
    std::fill_n(keep + 1, count - 2, static_cast<std::uint8_t>(0));
    return;
  }
  keep[0] = keep[count - 1] = 1;
  for(unsigned i = 1; i + 1 < count; ++i) {
    const float ax = static_cast<float>(points[i].x - points[i - 1].x);
    const float ay = static_cast<float>(points[i].y - points[i - 1].y);
    const float bx = static_cast<float>(points[i + 1].x - points[i].x);
    const float by = static_cast<float>(points[i + 1].y - points[i].y);
    const float a2 = ax * ax + ay * ay;
    const float b2 = bx * bx + by * by;
    // Keep sharp bends when both legs are substantial (>=3 screen pixels).
    if(a2 >= 9.0F && b2 >= 9.0F &&
       ax * bx + ay * by < 0.819152F * std::sqrt(a2 * b2)) {
      keep[i] = 1;
    }
  }
  struct Range { unsigned first, last; };
  std::array<Range, MOTO_UI_ROAD_POINT_CAPACITY> stack{};
  unsigned top = 0;
  unsigned from = 0;
  // Mandatory corners split the RDP search; never discard these vertices.
  for(unsigned to = 1; to < count; ++to) {
    if(!keep[to]) continue;
    if(to > from + 1 && top < stack.size()) stack[top++] = {from, to};
    from = to;
  }
  constexpr float kToleranceSquared = 1.25F * 1.25F;
  while(top > 0) {
    const Range range = stack[--top];
    const float ax = static_cast<float>(points[range.first].x);
    const float ay = static_cast<float>(points[range.first].y);
    const float bx = static_cast<float>(points[range.last].x);
    const float by = static_cast<float>(points[range.last].y);
    const float dx = bx - ax, dy = by - ay;
    const float length2 = dx * dx + dy * dy;
    float max_distance2 = 0.0F;
    unsigned farthest = range.first;
    for(unsigned i = range.first + 1; i < range.last; ++i) {
      const float px = static_cast<float>(points[i].x) - ax;
      const float py = static_cast<float>(points[i].y) - ay;
      const float t = length2 > 0.0F
          ? std::clamp((px * dx + py * dy) / length2, 0.0F, 1.0F) : 0.0F;
      const float ex = px - t * dx, ey = py - t * dy;
      const float distance2 = ex * ex + ey * ey;
      if(distance2 > max_distance2) {
        max_distance2 = distance2;
        farthest = i;
      }
    }
    if(max_distance2 > kToleranceSquared && farthest > range.first) {
      keep[farthest] = 1;
      // At most count-1 ranges can exist on the stack; guard defensively.
      if(farthest + 1 < range.last && top < stack.size()) stack[top++] = {farthest, range.last};
      if(range.first + 1 < farthest && top < stack.size()) stack[top++] = {range.first, farthest};
    }
  }
}
} // namespace moto_road_simplification

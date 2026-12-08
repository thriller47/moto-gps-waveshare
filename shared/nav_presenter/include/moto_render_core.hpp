#pragma once

#include <algorithm>
#include <cmath>

namespace moto::render {

// Platform-independent projection. Units and anchor are provided by the
// caller: legacy display pixels on ESP32/WASM, metres on Android.
inline constexpr double kEarthRadiusM = 6371000.0;
inline constexpr double kPi = 3.14159265358979323846;
inline constexpr double kMetresPerDegree = kPi / 180.0 * kEarthRadiusM;

struct Point { float x; float y; };
struct Transform {
  double origin_latitude_deg;
  double origin_longitude_deg;
  double longitude_units_per_degree;
  double latitude_units_per_degree;
  float sin_heading;
  float cos_heading;
  float anchor_x;
  float anchor_y;
};

inline Transform make_transform(double lat, double lon, double heading_deg,
                                double units_per_metre, double zoom,
                                float anchor_x, float anchor_y) noexcept {
  const double heading = (std::isfinite(heading_deg) ? heading_deg : 0.0)
      * (kPi / 180.0);
  const double scale = kMetresPerDegree * units_per_metre * zoom;
  return {lat, lon, std::cos(lat * (kPi / 180.0)) * scale, scale,
          static_cast<float>(std::sin(heading)),
          static_cast<float>(std::cos(heading)), anchor_x, anchor_y};
}

inline Point project(const Transform& t, double lat, double lon) noexcept {
  // Subtract doubles before narrowing; retain the S3 single-precision
  // rotation and the original evaluation order for legacy display pixels.
  const float east = static_cast<float>((lon-t.origin_longitude_deg)
                                        * t.longitude_units_per_degree);
  const float north = static_cast<float>((lat-t.origin_latitude_deg)
                                         * t.latitude_units_per_degree);
  const float right = east*t.cos_heading - north*t.sin_heading;
  const float forward = east*t.sin_heading + north*t.cos_heading;
  return {t.anchor_x+right, t.anchor_y-forward};
}

struct Rect { double left, top, right, bottom; };

// Liang-Barsky. A segment crossing the viewport is retained even when both
// endpoints are outside. Disconnected segments remain disconnected.
inline bool clip_segment(Point a, Point b, const Rect& rect,
                         Point& out_a, Point& out_b) noexcept {
  const double dx = double(b.x)-a.x, dy = double(b.y)-a.y;
  double t0=0.0, t1=1.0;
  const auto edge = [&](double p, double q) {
    if (p == 0.0) return q >= 0.0;
    const double t = q/p;
    if (p < 0.0) t0 = std::max(t0,t);
    else t1 = std::min(t1,t);
    return t0 <= t1;
  };
  if (!edge(-dx,a.x-rect.left) || !edge(dx,rect.right-a.x) ||
      !edge(-dy,a.y-rect.top) || !edge(dy,rect.bottom-a.y)) return false;
  out_a = {float(a.x+t0*dx),float(a.y+t0*dy)};
  out_b = {float(a.x+t1*dx),float(a.y+t1*dy)};
  return true;
}

} // namespace moto::render

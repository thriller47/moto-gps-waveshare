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
      * kPi / 180.0;
  const double scale = kMetresPerDegree * units_per_metre * zoom;
  return {lat, lon, std::cos(lat * kPi / 180.0) * scale, scale,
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

// Road-only homography recovered from display-perspective-3d.
// y is downward, relative to the rider. The rectangular phone viewport
// stretches the vertical optics only as needed to keep the horizon ahead.
// The caller clips the plane before the denominator can fall below 0.55.
struct Perspective {
  float depth = 0.0f;
  float vertical = 1.0f;
  float max_behind = 0.0f;
};
inline Perspective perspective(float short_side, float anchor_y, float height,
                               unsigned percent) noexcept {
  if (percent == 0 || short_side <= 0 || height <= 0) return {};
  const float strength = static_cast<float>(std::min(percent,250U))/100.0f;
  const float depth = 0.55f*strength/short_side;
  const float vertical = std::max(1.0f-0.22f*strength,
      depth*std::max(0.0f,anchor_y-height*0.08f));
  return {depth,vertical,0.45f/depth};
}
inline Point perspective_point(Point p, const Perspective& optics) noexcept {
  const float w = std::max(0.55f,1.0f-optics.depth*p.y);
  return {p.x/w,p.y*optics.vertical/w};
}

// Screen-space segment projection for animated 2.5D paths. Clip the
// ground plane BEFORE dividing by w, not just the Canvas output. A clip
// applied after a projective Canvas matrix cannot repair a segment that
// crosses the pole (or its stroked outline).
struct ScreenCamera {
  float dx, dy, sine, cosine, pixels_per_metre;
  float anchor_x, anchor_y;
  Rect screen_relative;
  Perspective optics;
};

inline bool screen_segment(Point a, Point b, const ScreenCamera& camera,
                           Point& out_a, Point& out_b,
                           float& width_factor) noexcept {
  const auto local = [&](Point p) -> Point {
    const float x=(p.x-camera.dx)*camera.pixels_per_metre;
    const float y=(p.y-camera.dy)*camera.pixels_per_metre;
    return {x*camera.cosine-y*camera.sine,x*camera.sine+y*camera.cosine};
  };
  a=local(a);
  b=local(b);
  if (!std::isfinite(a.x) || !std::isfinite(a.y) ||
      !std::isfinite(b.x) || !std::isfinite(b.y)) return false;
  const auto& optics=camera.optics;
  if (optics.depth>0.0f) {
    const float limit=optics.max_behind;
    if (a.y>limit && b.y>limit) return false;
    const auto trim = [limit](Point outside, Point inside) -> Point {
      const double t=(double(limit)-inside.y)/(double(outside.y)-inside.y);
      return {float(inside.x+t*(double(outside.x)-inside.x)),limit};
    };
    if (a.y>limit) a=trim(a,b);
    else if (b.y>limit) b=trim(b,a);
    a=perspective_point(a,optics);
    b=perspective_point(b,optics);
  }
  if (!clip_segment(a,b,camera.screen_relative,out_a,out_b)) return false;
  const float mid_y=(out_a.y+out_b.y)*0.5f;
  width_factor=optics.depth>0.0f ?
      std::clamp(1.0f+optics.depth*mid_y/optics.vertical,0.18f,1.35f) : 1.0f;
  out_a.x+=camera.anchor_x; out_a.y+=camera.anchor_y;
  out_b.x+=camera.anchor_x; out_b.y+=camera.anchor_y;
  return true;
}

} // namespace moto::render

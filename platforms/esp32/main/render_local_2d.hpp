#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include "moto/ble_protocol/ble_protocol.hpp"
#include "moto_nav_ui.h"

namespace moto::offload {

// These proofs belong to the eventual bridge integration, not the wire
// payload. A local projection alone cannot establish navigation parity.
struct LocalRenderProof {
  bool coverage=false;
  bool progress=false;
  bool waypoints=false;
  bool alert=false;
  // Separate proof: a 2D envelope does not cover the compressed far field.
  bool perspective_coverage=false;
};

// Camera basis uses east/south quantized at 1/8 m, heading clockwise
// from north. Single-precision math on S3, two trig calls per frame.
class LocalTransform2D {
 public:
  explicit LocalTransform2D(const ble::RenderCamera& c) noexcept
      : center_(c.center), ax_(c.anchor_x_q4/16.0F),
        ay_(c.anchor_y_q4/16.0F) {
    constexpr float radians_per_cdeg=3.14159265358979323846F/18000.0F;
    const float h=c.heading_cdeg*radians_per_cdeg;
    const float scale=c.scale_q12/32768.0F;
    cosine_=std::cos(h)*scale;
    sine_=std::sin(h)*scale;
  }
  struct Point {float x,y;};
  Point project(ble::RenderPoint p) const noexcept {
    const float x=static_cast<float>(static_cast<int>(p.x)-center_.x);
    const float y=static_cast<float>(static_cast<int>(p.y)-center_.y);
    return {ax_+x*cosine_+y*sine_,ay_-x*sine_+y*cosine_};
  }
  // Match existing presenter pixel bounds and rounding. LVGL retains
  // its existing viewport/round-panel clipping and raster policies.
  static Point bounded(Point p) noexcept {
    return {std::clamp(p.x,-2000.0F,2000.0F),
            std::clamp(p.y,-2000.0F,2000.0F)};
  }
  static moto_ui_point_t round(Point p) noexcept {
    return {static_cast<std::int16_t>(std::lround(p.x)),
            static_cast<std::int16_t>(std::lround(p.y))};
  }
 private:
  ble::RenderPoint center_;
  float ax_,ay_,cosine_,sine_;
};

inline std::uint32_t local_scene_signature(const ble::RenderIdentity& id) noexcept {
  // Camera-independent identity. Route and road invalidation remains
  // conservative on a scene replacement; no per-vertex hashing per frame.
  std::uint32_t hash=2166136261U;
  for (auto v:{id.session_id,id.stream_epoch,id.scene_revision,id.route_token,id.route_generation})
    for(unsigned b=0;b<4;++b) {hash^=(v>>(b*8))&255U;hash*=16777619U;}
  return hash ? hash : 1U;
}

// Caller supplies an authoritative HUD-only state from NavPresenter and a
// fresh cache View; actual freshness/connection/identity checked again at
// publication. No dynamic allocation, no geographic projection, no LVGL
// calls, no local zoom policy. On false the caller must use legacy state;
// output stays unchanged. Production integration is deliberately absent.
inline bool valid_local_scene(const ble::RenderScene& s,
                             const ble::RenderCamera& c,
                             std::uint32_t live_token,
                             std::uint32_t live_generation,
                             const LocalRenderProof& proof,
                             const moto_ui_state_t& out) noexcept {
  if (!proof.coverage || !proof.progress || !(s.identity==c.identity) ||
      s.mode!=1 || !s.identity.session_id || !s.identity.stream_epoch ||
      !s.identity.scene_revision || !live_token ||
      s.identity.route_token!=live_token || s.identity.route_generation!=live_generation ||
      out.mode!=MOTO_UI_NAVIGATING || !out.has_destination ||
      out.route_request_in_flight || out.route_generation!=live_generation ||
      !c.camera_serial || c.fix_age_ms>1500 ||
      (c.flags!=1 && c.flags!=3) || c.heading_cdeg>=36000 ||
      c.scale_q12==0 || c.scale_q12>16384 ||
      c.anchor_x_q4>7440 || c.anchor_y_q4>7440 ||
      s.min_x>=s.max_x || s.min_y>=s.max_y ||
      c.center.x<s.min_x || c.center.x>s.max_x ||
      c.center.y<s.min_y || c.center.y>s.max_y ||
      s.route.size()<2 || s.route.size()>MOTO_UI_ROUTE_POINT_CAPACITY ||
      s.roads.size()>MOTO_UI_ROAD_POINT_CAPACITY ||
      s.spans.size()>MOTO_UI_ROAD_POLYLINE_CAPACITY ||
      s.waypoints.size()>MOTO_UI_WAYPOINT_MARKER_CAPACITY || s.alerts.size()>1 ||
      !proof.waypoints ||
      (bool(out.has_speed_alert)!=!s.alerts.empty()) ||
      (!s.alerts.empty() && !proof.alert)) return false;
  std::size_t covered=0;
  for(const auto& span:s.spans) {
    if(span.first!=covered || span.count<2 || span.road_class>5 ||
       covered+span.count>s.roads.size()) return false;
    covered+=span.count;
  }
  if(covered!=s.roads.size()) return false;
  unsigned seen=0;
  for(const auto& marker:s.waypoints) {
    if(marker.index>=MOTO_UI_WAYPOINT_MARKER_CAPACITY ||
       (seen&(1U<<marker.index))) return false;
    seen|=1U<<marker.index;
  }

  return true;
}

inline bool project_local_2d(const ble::RenderScene& s,
                             const ble::RenderCamera& c,
                             std::uint32_t live_token,
                             std::uint32_t live_generation,
                             const LocalRenderProof& proof,
                             moto_ui_state_t& out) noexcept {
  if (c.perspective_percent!=0 ||
      !valid_local_scene(s,c,live_token,live_generation,proof,out)) return false;
  const LocalTransform2D transform(c);
  out.route_geometry_signature=local_scene_signature(s.identity);
  out.map_scene_revision=out.route_geometry_signature;
  out.maneuver_map_zoom_active=(c.flags&2U) ? 1U : 0U;
  out.heading_deg=static_cast<std::uint16_t>(((c.heading_cdeg+50U)/100U)%360U);
  out.route_point_count=static_cast<std::uint8_t>(s.route.size());
  for(std::size_t i=0;i<s.route.size();++i) {
    const auto p=LocalTransform2D::bounded(transform.project(s.route[i]));
    out.route_points[i]=LocalTransform2D::round(p);
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
    out.web_route_points[i]={p.x,p.y};
#endif
  }
  out.road_point_count=static_cast<std::uint8_t>(s.roads.size());
  for(std::size_t i=0;i<s.roads.size();++i) {
    const auto p=LocalTransform2D::bounded(transform.project(s.roads[i]));
    out.road_points[i]=LocalTransform2D::round(p);
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
    out.web_road_points[i]={p.x,p.y};
#endif
  }
  out.road_polyline_count=static_cast<std::uint8_t>(s.spans.size());
  for(std::size_t i=0;i<s.spans.size();++i) {
    const auto& span=s.spans[i];
    out.road_polylines[i]={span.first,span.count,span.road_class};
  }
  out.waypoint_marker_count=static_cast<std::uint8_t>(s.waypoints.size());
  for(std::size_t i=0;i<s.waypoints.size();++i) {
    out.waypoint_markers[i]=LocalTransform2D::round(
        LocalTransform2D::bounded(transform.project(s.waypoints[i].point)));
    out.waypoint_marker_indices[i]=s.waypoints[i].index;
  }
  out.has_speed_alert_marker=0;
  if(!s.alerts.empty()) {
    // Match legacy snap-to-green-line policy; authoritative HUD distance
    // stays untouched. Caller must have verified the exact alert identity.
    const auto p=LocalTransform2D::bounded(transform.project(s.alerts[0]));
    float best=36.0F;
    for(std::size_t i=1;i<s.route.size();++i) {
      const auto a=out.route_points[i-1], b=out.route_points[i];
      const float dx=b.x-a.x,dy=b.y-a.y,sq=dx*dx+dy*dy;
      if(sq<1.0F) continue;
      const float t=std::clamp(((p.x-a.x)*dx+(p.y-a.y)*dy)/sq,0.0F,1.0F);
      const float x=a.x+t*dx,y=a.y+t*dy;
      const float ex=p.x-x,ey=p.y-y,d=ex*ex+ey*ey;
      if(d<=best) {
        best=d;out.speed_alert_marker=LocalTransform2D::round({x,y});
        out.has_speed_alert_marker=1;
      }
    }
  }
  return true;
}
} // namespace moto::offload

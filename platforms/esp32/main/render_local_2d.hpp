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
inline bool valid_local_structure(const ble::RenderScene& s,
                             const ble::RenderCamera& c,
                             std::uint32_t live_token,
                             std::uint32_t live_generation,
                             const moto_ui_state_t& out) noexcept {
  if (!(s.identity==c.identity) ||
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
      (bool(out.has_speed_alert)!=!s.alerts.empty())) return false;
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

inline bool valid_local_scene(const ble::RenderScene& s,
                             const ble::RenderCamera& c,
                             std::uint32_t live_token,
                             std::uint32_t live_generation,
                             const LocalRenderProof& proof,
                             const moto_ui_state_t& out) noexcept {
  return proof.coverage && proof.progress && proof.waypoints &&
      (s.alerts.empty() || proof.alert) &&
      valid_local_structure(s,c,live_token,live_generation,out);
}

namespace detail {
// Internal projection only. Neither this function nor pixel parity alone
// constitutes an independent geographic coverage proof.
inline bool project_local_geometry(const ble::RenderScene& s,
                             const ble::RenderCamera& c,
                             std::uint32_t live_token,
                             std::uint32_t live_generation,
                             moto_ui_state_t& out,bool preserve_legacy_overlays=false) noexcept {
  if (c.perspective_percent!=0 ||
      !valid_local_structure(s,c,live_token,live_generation,out)) return false;
  if (preserve_legacy_overlays &&
      (out.waypoint_marker_count!=s.waypoints.size() ||
       (out.has_speed_alert && out.route_point_count!=s.route.size()))) return false;
  const LocalTransform2D transform(c);
  out.route_geometry_signature=local_scene_signature(s.identity);
  out.map_scene_revision=out.route_geometry_signature;
  out.maneuver_map_zoom_active=(c.flags&2U) ? 1U : 0U;
  out.heading_deg=static_cast<std::uint16_t>(((c.heading_cdeg+50U)/100U)%360U);
  if (!preserve_legacy_overlays || !out.has_speed_alert) {
    out.route_point_count=static_cast<std::uint8_t>(s.route.size());
    for(std::size_t i=0;i<s.route.size();++i) {
      const auto p=LocalTransform2D::bounded(transform.project(s.route[i]));
      out.route_points[i]=LocalTransform2D::round(p);
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
      out.web_route_points[i]={p.x,p.y};
#endif
    }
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
  if (preserve_legacy_overlays) return true;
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
 } // namespace detail

inline bool project_local_2d(const ble::RenderScene& s,
                             const ble::RenderCamera& c,
                             std::uint32_t live_token,
                             std::uint32_t live_generation,
                             const LocalRenderProof& proof,
                             moto_ui_state_t& out) noexcept {
  if (!valid_local_scene(s,c,live_token,live_generation,proof,out)) return false;
  return detail::project_local_geometry(s,c,live_token,live_generation,out);
}

// LiveProtected hybrid only: the caller independently verified overlays
// and projected them using the authoritative legacy transform. Keep the
// exact legacy route when it owns the alert snap; project context locally.
inline bool project_local_2d_with_legacy_overlays(const ble::RenderScene& s,
                             const ble::RenderCamera& c,
                             std::uint32_t live_token,
                             std::uint32_t live_generation,
                             const LocalRenderProof& proof,
                             moto_ui_state_t& out) noexcept {
  if (!valid_local_scene(s,c,live_token,live_generation,proof,out)) return false;
  return detail::project_local_geometry(s,c,live_token,live_generation,out,true);
}

// E-INT2 parity trial: compare ALL map primitives to the independently
// projected, currently authoritative legacy state. This is intentionally
// stricter than a viewport-only comparison: even offscreen vertex counts,
// order, span classes, waypoint indices and alert visibility must agree.
// No trial pose is published on mismatch. The ordinary live proof API
// above remains mandatory for future autonomous offload.
enum class ParityResult : std::uint8_t {
  Ok, Invalid, Counts, Route, Roads, Spans, Waypoints, Alert, Zoom
};
inline ParityResult prepare_parity_trial(const ble::RenderScene& scene,
    const ble::RenderCamera& camera,std::uint32_t token,std::uint32_t generation,
    const moto_ui_state_t& legacy,moto_ui_state_t& candidate) noexcept {
  if (&legacy==&candidate || legacy.route_point_count<2 ||
      legacy.route_point_count>MOTO_UI_ROUTE_POINT_CAPACITY ||
      legacy.road_point_count>MOTO_UI_ROAD_POINT_CAPACITY ||
      legacy.road_polyline_count>MOTO_UI_ROAD_POLYLINE_CAPACITY ||
      legacy.waypoint_marker_count>MOTO_UI_WAYPOINT_MARKER_CAPACITY)
    return ParityResult::Invalid;
  candidate=legacy;
  if (!detail::project_local_geometry(scene,camera,token,generation,candidate))
    return ParityResult::Invalid;
  if (legacy.maneuver_map_zoom_active!=candidate.maneuver_map_zoom_active)
    return ParityResult::Zoom;
  if (legacy.route_point_count!=candidate.route_point_count ||
      legacy.road_point_count!=candidate.road_point_count ||
      legacy.road_polyline_count!=candidate.road_polyline_count ||
      legacy.waypoint_marker_count!=candidate.waypoint_marker_count)
    return ParityResult::Counts;
  // Initial tolerance: at most one integer pixel per axis. In a fractional
  // raster build require <=0.5 px as well. Never compare only a hash.
  const auto same=[](moto_ui_point_t a,moto_ui_point_t b) {
    return std::abs(int(a.x)-b.x)<=1 && std::abs(int(a.y)-b.y)<=1;
  };
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
  const auto precise=[](moto_ui_web_precise_point_t a,moto_ui_web_precise_point_t b) {
    return std::isfinite(a.x) && std::isfinite(a.y) &&
        std::isfinite(b.x) && std::isfinite(b.y) &&
        std::abs(a.x-b.x)<=0.5F && std::abs(a.y-b.y)<=0.5F;
  };
#endif
  for(std::size_t i=0;i<legacy.route_point_count;++i) {
    if(!same(legacy.route_points[i],candidate.route_points[i]))
      return ParityResult::Route;
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
    if(!precise(legacy.web_route_points[i],candidate.web_route_points[i]))
      return ParityResult::Route;
#endif
  }
  for(std::size_t i=0;i<legacy.road_point_count;++i) {
    if(!same(legacy.road_points[i],candidate.road_points[i]))
      return ParityResult::Roads;
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
    if(!precise(legacy.web_road_points[i],candidate.web_road_points[i]))
      return ParityResult::Roads;
#endif
  }
  for(std::size_t i=0;i<legacy.road_polyline_count;++i) {
    const auto a=legacy.road_polylines[i],b=candidate.road_polylines[i];
    if(a.first_point_index!=b.first_point_index || a.point_count!=b.point_count ||
       a.road_class!=b.road_class) return ParityResult::Spans;
  }
  for(std::size_t i=0;i<legacy.waypoint_marker_count;++i)
    if(legacy.waypoint_marker_indices[i]!=candidate.waypoint_marker_indices[i] ||
       !same(legacy.waypoint_markers[i],candidate.waypoint_markers[i]))
      return ParityResult::Waypoints;
  if(legacy.has_speed_alert!=candidate.has_speed_alert ||
     legacy.has_speed_alert_marker!=candidate.has_speed_alert_marker ||
     (legacy.has_speed_alert_marker &&
      !same(legacy.speed_alert_marker,candidate.speed_alert_marker)))
    return ParityResult::Alert;
  // Preserve all authoritative metadata and HUD (including cache signatures
  // and heading). Only the proven pixel geometry changes.
  candidate.route_geometry_signature=legacy.route_geometry_signature;
  candidate.map_scene_revision=legacy.map_scene_revision;
  candidate.heading_deg=legacy.heading_deg;
  return ParityResult::Ok;
}
} // namespace moto::offload

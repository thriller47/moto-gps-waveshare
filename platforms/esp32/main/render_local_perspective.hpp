#pragma once

#include <array>
#include "render_local_2d.hpp"
#include "moto_render_core.hpp"

namespace moto::offload {

// Independent clipped segments, not a polyline reconstructed from pixels.
// Keep width_factor in the shared Android optics convention for the future
// LVGL segment adapter. Caller owns reusable scratch (not a large stack
// temporary at each motion tick). No heap allocation or geographic math.
struct PerspectiveSegment {
  render::Point a{}, b{};
  float width_factor=1.0F;
  std::uint8_t road_class=0;
};
struct PerspectiveMarker {
  render::Point point{};
  std::uint8_t index=0;
};
struct PerspectiveFrame {
  std::array<PerspectiveSegment,MOTO_UI_ROUTE_POINT_CAPACITY-1> route{};
  std::array<PerspectiveSegment,MOTO_UI_ROAD_POINT_CAPACITY-1> roads{};
  std::array<PerspectiveMarker,MOTO_UI_WAYPOINT_MARKER_CAPACITY> waypoints{};
  std::size_t route_count=0,road_count=0,waypoint_count=0;
  bool has_alert_marker=false;
  render::Point alert_marker{};
  std::uint32_t signature=0;
  std::uint8_t percent=0;
  void clear() noexcept {
    route_count=road_count=waypoint_count=0;
    has_alert_marker=false;signature=0;percent=0;
  }
};

class LocalPerspective {
 public:
  explicit LocalPerspective(const ble::RenderCamera& c) noexcept
      : camera_(make_camera(c)) {}
  bool segment(ble::RenderPoint a,ble::RenderPoint b,std::uint8_t cls,
               PerspectiveSegment& out) const noexcept {
    float width=1.0F;
    render::Point x{},y{};
    if (!render::screen_segment({float(a.x),float(a.y)},
          {float(b.x),float(b.y)},camera_,x,y,width)) return false;
    if (x.x==y.x && x.y==y.y) return false;
    out={x,y,width,cls};
    return true;
  }
  bool marker(ble::RenderPoint p,render::Point& out) const noexcept {
    const float x=(p.x-camera_.dx)*camera_.pixels_per_metre;
    const float y=(p.y-camera_.dy)*camera_.pixels_per_metre;
    const render::Point ground{x*camera_.cosine-y*camera_.sine,
                               x*camera_.sine+y*camera_.cosine};
    if (ground.y>camera_.optics.max_behind) return false;
    const auto q=render::perspective_point(ground,camera_.optics);
    const auto& r=camera_.screen_relative;
    if (q.x<r.left || q.x>r.right || q.y<r.top || q.y>r.bottom) return false;
    out={q.x+camera_.anchor_x,q.y+camera_.anchor_y};
    return true;
  }
 private:
  static render::ScreenCamera make_camera(const ble::RenderCamera& c) noexcept {
    constexpr float radians_per_cdeg=3.14159265358979323846F/18000.0F;
    const float h=c.heading_cdeg*radians_per_cdeg;
    const float ax=c.anchor_x_q4/16.0F,ay=c.anchor_y_q4/16.0F;
    // 12 px guard for the legacy route/road stroke. Final round-panel
    // clipping remains with LVGL. Shared homography clips w before divide.
    constexpr float margin=12.0F;
    return {float(c.center.x),float(c.center.y),-std::sin(h),std::cos(h),
        c.scale_q12/32768.0F,ax,ay,
        {-ax-margin,-ay-margin,MOTO_UI_CANVAS_WIDTH-ax+margin,
         MOTO_UI_CANVAS_HEIGHT-ay+margin},
        render::perspective(MOTO_UI_CANVAS_WIDTH,ay,MOTO_UI_CANVAS_HEIGHT,
                            c.perspective_percent)};
  }
  render::ScreenCamera camera_;
};

// Scratch result is empty on rejection. No HUD mutation. A route with no
// visible segment falls back rather than publishing an empty green line.
// Caller must still check cache freshness/epoch at final LVGL publication.
inline bool project_local_perspective(const ble::RenderScene& s,
    const ble::RenderCamera& c,std::uint32_t live_token,
    std::uint32_t live_generation,const LocalRenderProof& proof,
    const moto_ui_state_t& hud,PerspectiveFrame& out) noexcept {
  out.clear();
  if ((c.perspective_percent!=200 && c.perspective_percent!=250) ||
      !proof.perspective_coverage ||
      !valid_local_scene(s,c,live_token,live_generation,proof,hud)) return false;
  const LocalPerspective t(c);
  for(std::size_t i=1;i<s.route.size();++i) {
    PerspectiveSegment edge;
    if(t.segment(s.route[i-1],s.route[i],0,edge))
      out.route[out.route_count++]=edge;
  }
  if(!out.route_count) return false;
  // Each wire edge contributes at most one clipped segment; caps checked
  // by valid_local_scene. No extra vertices can overflow packed buffers.
  for(const auto& span:s.spans) {
    const std::size_t first=span.first,end=first+span.count;
    for(std::size_t i=first+1;i<end;++i) {
      PerspectiveSegment edge;
      if(t.segment(s.roads[i-1],s.roads[i],span.road_class,edge))
        out.roads[out.road_count++]=edge;
    }
  }
  for(const auto& m:s.waypoints) {
    render::Point p{};
    if(t.marker(m.point,p)) out.waypoints[out.waypoint_count++]={p,m.index};
  }
  if(!s.alerts.empty()) {
    render::Point p{};
    if(t.marker(s.alerts[0],p)) {
      float best=36.0F;
      // Snap only to actual visible route segments. Never bridge gaps.
      for(std::size_t i=0;i<out.route_count;++i) {
        const auto& edge=out.route[i];
        const float dx=edge.b.x-edge.a.x,dy=edge.b.y-edge.a.y;
        const float sq=dx*dx+dy*dy;
        if(sq<1.0F) continue;
        const float f=std::clamp(((p.x-edge.a.x)*dx+(p.y-edge.a.y)*dy)/sq,0.0F,1.0F);
        const render::Point q{edge.a.x+f*dx,edge.a.y+f*dy};
        const float ex=p.x-q.x,ey=p.y-q.y,d=ex*ex+ey*ey;
        if(d<=best) {best=d;out.alert_marker=q;out.has_alert_marker=true;}
      }
    }
  }
  out.percent=c.perspective_percent;
  // Same scene at a different perspective must invalidate raster caches.
  out.signature=local_scene_signature(s.identity)^
      (std::uint32_t(c.perspective_percent)*16777619U);
  if(!out.signature) out.signature=1;
  return true;
}
} // namespace moto::offload

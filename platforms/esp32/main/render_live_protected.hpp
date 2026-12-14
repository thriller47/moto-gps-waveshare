#pragma once
#include "render_scene_cache.hpp"
#include "render_parity_diagnostics.hpp"

namespace moto::offload {
// Experimental LIVE qualification relative to the independently received
// legacy route and map windows. No authorization for a wider geographic
// area, missing geometry, markers, 2.5D or a future unverified scene.
// Render-task owned; immutable view and serials are checked again at handoff.
class LiveRenderProtection {
 public:
  enum class Result : unsigned {
    Other=0, Fast=1, Audit=2, NoView=3, Geometry=4, Unsupported=5,
    Envelope=6, AuditMismatch=7, Projection=8, Late=9
  };
  static bool candidate(Result r) noexcept {return r==Result::Fast || r==Result::Audit;}
  static bool has_legacy(Result r) noexcept {return r!=Result::Fast;}
  void clear() noexcept {scene_.reset();}
  bool audit_current(std::uint64_t now) const noexcept {
    return scene_ && now>=last_audit_ && now-last_audit_<500U;
  }
  static bool supported(const nav::NavSnapshot& s,const ble::RenderScene& scene) noexcept {
    return !s.has_speed_alert && !s.waypoint_marker_count &&
        scene.alerts.empty() && scene.waypoints.empty();
  }
  // Conservative bound on the difference between the two 2D transforms:
  // 1/8 m point AND centre quantization, latitude-dependent east scale,
  // heading and Q12 scale rounding, anchor quantization and FP margin.
  // Cache a maximum absolute coordinate over all verified vertices, not
  // merely the declared scene bounds. Fail closed near the tolerance.
  static bool within_envelope(const nav::NavSnapshot& s,const LegacyMapBasis& basis,
      const ble::RenderCamera& c,double zoom,int extent) noexcept {
    constexpr double rad=moto::render::kPi/180.0;
    constexpr double ppm=0.44*MOTO_UI_CANVAS_WIDTH/360.0;
    if (!std::isfinite(s.heading_deg) || std::abs(s.heading_deg)>360.0 ||
        !std::isfinite(zoom) || zoom<1.0 || zoom>4.0 || extent<0 || extent>32768)
      return false;
    const double bcos=std::cos(basis.origin.latitude_e6/1e6*rad);
    const double pcos=std::cos(s.route_view_origin.latitude_deg*rad);
    const double scale=ppm*zoom;
    const double local=c.scale_q12/4096.0;
    const double dx=(extent+std::abs(int(c.center.x)))/8.0+0.12500001;
    const double dy=(extent+std::abs(int(c.center.y)))/8.0+0.12500001;
    const double radius=std::hypot(dx,dy);
    const double ratio=std::abs(pcos/bcos-1.0);
    const double anchor=std::hypot(c.anchor_x_q4/16.0-MOTO_UI_CANVAS_WIDTH/2.0,
        c.anchor_y_q4/16.0-196.0*MOTO_UI_CANVAS_WIDTH/360.0);
    // Norm bound; 0.02 px reserve for the float operations (coordinates
    // are int16 Q3, scale <= 4x, bounded angles). Audit is still mandatory.
    const double error=scale*(0.17677672+dx*ratio)+
        radius*(std::abs(local-scale)+scale*(0.0050001*rad))+anchor+0.02;
    return std::isfinite(error) && bcos>0.08 && error<0.49;
  }
  Result render(const std::optional<RenderSceneCache::View>& view,
      const AlignedProbe& probe,const nav::NavSnapshot& s,const LegacyMapBasis& basis,
      std::uint64_t route_serial,std::uint64_t map_serial,std::uint32_t token,
      std::uint32_t generation,std::uint64_t now,nav::NavPresenter& presenter,
      moto_ui_state_t& out,ParityResult& audit_result) {
    auto fallback=[&](Result r) {
      clear();presenter.project_current_geometry(s);return r;
    };
    if (!view) return fallback(Result::NoView);
    if (!supported(s,*view->scene)) return fallback(Result::Unsupported);
    if (!probe.camera || probe.route!=RawRouteMatch::Match ||
        probe.status!=AlignedProbeStatus::Compared)
      return fallback(Result::Geometry);
    const auto& c=*probe.camera;
    const bool zoom_active=presenter.ui_state().maneuver_map_zoom_active!=0;
    const bool changed=scene_!=view->scene || connection_!=view->connection_generation ||
        route_serial_!=route_serial || map_serial_!=map_serial ||
        basis_.revision!=basis.revision || basis_.origin.latitude_e6!=basis.origin.latitude_e6 ||
        basis_.origin.longitude_e6!=basis.origin.longitude_e6 || zoom_active_!=zoom_active;
    if (changed) {
      extent_=0;
      const auto count=[&](const auto& points) {
        for (const auto& p:points)
          extent_=std::max({extent_,std::abs(int(p.x)),std::abs(int(p.y))});
      };
      count(view->scene->route);count(view->scene->roads);
    }
    if (!within_envelope(s,basis,c,presenter.applied_zoom_factor(),extent_))
      return fallback(Result::Envelope);
    if (changed || !audit_current(now)) {
      presenter.project_current_geometry(s);
      audit_result=prepare_parity_trial(*view->scene,c,token,generation,presenter.ui_state(),out);
      if (audit_result!=ParityResult::Ok) {clear();return Result::AuditMismatch;}
      scene_=view->scene;connection_=view->connection_generation;
      route_serial_=route_serial;map_serial_=map_serial;basis_=basis;
      zoom_active_=zoom_active;last_audit_=now;
      return Result::Audit;
    }
    // Coverage/progress here mean equality to the verified legacy windows,
    // not completeness of the world map. Markers explicitly absent on both.
    const LocalRenderProof proof{true,true,true,true,false};
    presenter.prepare_geometry_metadata(s);
    out=presenter.ui_state();
    if (!project_local_2d(*view->scene,c,token,generation,proof,out))
      return fallback(Result::Projection);
    out.route_geometry_signature=presenter.ui_state().route_geometry_signature;
    out.map_scene_revision=presenter.ui_state().map_scene_revision;
    out.heading_deg=presenter.ui_state().heading_deg;
    return Result::Fast;
  }
 private:
  std::shared_ptr<const ble::RenderScene> scene_;
  std::uint64_t connection_=0,route_serial_=0,map_serial_=0,last_audit_=0;
  LegacyMapBasis basis_{};
  int extent_=0;
  bool zoom_active_=false;
};
} // namespace moto::offload

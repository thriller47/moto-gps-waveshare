#pragma once
#include "render_parity_diagnostics.hpp"
#include "render_local_motion.hpp"

namespace moto::offload {

// Replay V1 contains outgoing legacy windows, phone snapshots and fix events,
// NOT actual offload messages, MapScene origin, marker/alert payloads or gyro.
// This isolated producer reconstructs a bounded local scene at a synthetic
// stable basis per map revision. No GATT or simulated ACK; display use is
// restricted to explicitly selected private bench modes.
// Keep its cache separate from the live negotiated cache.
class ReplayParityAdapter {
 public:
  ReplayParityAdapter() { zoom_.set_experimental_curve_zoom_enabled(true); }
  struct Sample {
    bool compared=false;
    int normal=-1, aligned=-1;
    AlignedProbeStatus aligned_status=AlignedProbeStatus::NoView;
    RawRouteMatch raw_route=RawRouteMatch::Unknown;
    RenderSceneCache::ViewStatus view_status=RenderSceneCache::ViewStatus::Disabled;
  };

  void offer(const nav::NavSnapshot& s,std::uint32_t token,
      std::uint16_t recorded_fix_age,std::uint64_t now,
      std::uint64_t route_serial,std::uint64_t map_serial) {
    if (s.state!=nav::NavState::Navigating || !s.has_destination ||
        !s.has_route_view || !s.has_usable_fix || s.gnss_stale || s.off_route ||
        s.route_request_in_flight || !token || !s.route_generation ||
        s.route_view_point_count<2 || s.route_view_point_count>24) {
      clear();return;
    }
    if (!active_ || token!=token_ || s.route_generation!=generation_) {
      clear();
      token_=token;generation_=s.route_generation;active_=true;
      cache_.connect(1,true,true);
      ble::NavigationSnapshot wire_nav;
      wire_nav.state=ble::NavigationState::Navigating;
      wire_nav.flags=ble::NavigationHasDestination|ble::NavigationHasFix|ble::NavigationHasRouteView;
      wire_nav.route_token=token_;wire_nav.route_generation=generation_;
      cache_.navigation(wire_nav);
      cache_.reset({1,1,3});
      // Force zoom state reset across logical routes/lifecycle.
      zoom_.update_hud_only(nav::NavSnapshot{});
    }
    const bool changed=!offered_ || route_serial!=offered_route_serial_ || map_serial!=offered_map_serial_;
    if (!changed && now>=last_offer_ && now-last_offer_<200) return;
    offered_=true;last_offer_=now;offered_route_serial_=route_serial;offered_map_serial_=map_serial;
    // Recorded fix-event age is a proxy, not the original BLE fix_age_ms.
    // Unknown age (65535) and stale poses are never fabricated as fresh.
    if (!s.now_ms || now<s.now_ms || recorded_fix_age>1500 ||
        now-s.now_ms>1500U-recorded_fix_age) return;
    const auto age=recorded_fix_age+now-s.now_ms;
    if (!s.map_scene_revision || !s.has_road_context ||
        s.road_context_point_count<2 || !s.road_context_polyline_count ||
        s.road_context_point_count>192 || s.road_context_polyline_count>24) return;
    if (!basis_.revision || basis_.revision!=s.map_scene_revision) {
      // Replay v1 has no MapScene origin. Choose the recorded route anchor
      // at first observation of this revision, never invent a road vertex.
      const auto& p=s.route_view_origin;
      if (!std::isfinite(p.latitude_deg) || !std::isfinite(p.longitude_deg) ||
          std::abs(p.latitude_deg)>85 || std::abs(p.longitude_deg)>180) return;
      basis_={s.map_scene_revision,{static_cast<std::int32_t>(std::lround(p.latitude_deg*1e6)),
          static_cast<std::int32_t>(std::lround(p.longitude_deg*1e6))}};
    }
    ble::RenderScene candidate;
    candidate.identity={1,1,scene_ ? scene_->identity.scene_revision : 1,token_,generation_};
    candidate.min_x=candidate.min_y=-960;
    candidate.max_x=candidate.max_y=960;
    for (std::size_t i=0;i<s.route_view_point_count;++i) {
      const auto p=quantize_in_map_basis(basis_.origin,s.route_view_points[i]);
      if (!p) return;
      candidate.route.push_back(*p);
    }
    for (std::size_t i=0;i<s.road_context_point_count;++i) {
      const auto p=quantize_in_map_basis(basis_.origin,s.road_context_points[i]);
      if (!p) return;
      candidate.roads.push_back(*p);
    }
    for (std::size_t i=0;i<s.road_context_polyline_count;++i) {
      const auto& span=s.road_context_polylines[i];
      candidate.spans.push_back({span.first_point_index,span.point_count,
          static_cast<std::uint8_t>(span.road_class)});
    }
    // Same 120 m nominal motion envelope as the diagnostic phone stream.
    // Camera centre comes from recorded phone position, not predicted legacy.
    const auto center=quantize_in_map_basis(basis_.origin,
        {s.position.latitude_deg,s.position.longitude_deg});
    if (!center || center->x<-960 || center->x>960 || center->y<-960 || center->y>960 ||
        !std::isfinite(s.heading_deg)) return;
    if (!scene_ || !(candidate==*scene_) || scene_basis_revision_!=basis_.revision) {
      candidate.identity.scene_revision=++revision_;
      if (cache_.scene(candidate)!=ble::AckStatus::Ok) return;
      scene_=std::move(candidate);scene_basis_revision_=basis_.revision;committed_basis_=basis_;
      ++scenes_built_;
    }
    zoom_.update_zoom_only(s);
    const auto factor=zoom_.applied_zoom_factor();
    if (!std::isfinite(factor) || factor<1 || factor>4) return;
    auto heading=std::fmod(static_cast<double>(s.heading_deg),360.0);
    if (heading<0) heading+=360;
    ble::RenderCamera camera{scene_->identity,++serial_,
        static_cast<std::uint16_t>(age),*center,
        static_cast<std::uint16_t>(std::lround(heading*100)%36000),
        static_cast<std::uint16_t>(std::lround(0.44*MOTO_UI_CANVAS_WIDTH/360.0*factor*4096)),
        static_cast<std::uint16_t>(MOTO_UI_CANVAS_WIDTH*8),
        static_cast<std::uint16_t>(std::lround(196.0*MOTO_UI_CANVAS_WIDTH/360.0*16)),
        0,static_cast<std::uint8_t>(zoom_.ui_state().maneuver_map_zoom_active ? 3 : 1)};
    if (cache_.camera(camera,now)==ble::AckStatus::Ok) {
      ++cameras_built_;
    }
  }

  Sample compare(const nav::NavSnapshot& predicted,const nav::NavPresenter& legacy,
      std::uint64_t now,bool aligned_sample,std::uint64_t route_serial,std::uint64_t map_serial) {
    Sample sample;
    if (predicted.state!=nav::NavState::Navigating || !predicted.has_route_view) return sample;
    ++frames_;
    sample.compared=true;
    const auto view=cache_.view(now,&sample.view_status);
    if (!view) {geometry_memo_.clear();++missing_;return sample;}
    const auto probe=geometry_memo_.align(view->scene,view->camera,predicted,
        committed_basis_,route_serial,map_serial,token_,generation_,legacy.applied_zoom_factor(),
        legacy.ui_state().maneuver_map_zoom_active!=0);
    sample.aligned_status=probe.status;sample.raw_route=probe.route;
    if (probe.camera && probe.route==RawRouteMatch::Match) {
      sample.normal=static_cast<int>(prepare_parity_trial(*view->scene,*probe.camera,
          token_,generation_,legacy.ui_state(),scratch_));
    } else if (probe.route==RawRouteMatch::Counts) {
      sample.normal=static_cast<int>(ParityResult::Counts);
    } else if (probe.route==RawRouteMatch::Points) {
      sample.normal=static_cast<int>(ParityResult::Route);
    } else {
      sample.normal=static_cast<int>(ParityResult::Invalid);
    }
    if (sample.normal==0) ++matched_;
    else ++mismatched_;
    if (aligned_sample && probe.camera && probe.route==RawRouteMatch::Match) {
      sample.aligned=sample.normal;
      ++aligned_tested_;
      if (sample.aligned==0) ++aligned_matched_;
    }
    return sample;
  }
  // Bench-only reconstructed scene: retain raw geometry checks and age,
  // skip the legacy pixel oracle. This is NOT a live coverage proof.
  bool render_only(const nav::NavSnapshot& predicted,const nav::NavPresenter& zoom,
      std::uint64_t now,std::uint64_t route_serial,std::uint64_t map_serial,
      moto_ui_state_t& out) {
    out=zoom.ui_state();
    only_view_.reset();
    const auto view=cache_.view(now);
    if (!view) {geometry_memo_.clear();return false;}
    // Replay v1 does not contain marker/alert payloads; do not fabricate them.
    if (predicted.has_speed_alert || predicted.waypoint_marker_count) return false;
    const auto probe=geometry_memo_.align(view->scene,view->camera,predicted,
        committed_basis_,route_serial,map_serial,token_,generation_,zoom.applied_zoom_factor(),
        zoom.ui_state().maneuver_map_zoom_active!=0);
    if (!probe.camera || probe.route!=RawRouteMatch::Match) return false;
    if (!detail::project_local_geometry(*view->scene,*probe.camera,token_,generation_,out)) return false;
    only_view_=view;
    return true;
  }
  // 5g: private replay experiment only. A successful audit qualifies this
  // immutable scene + authoritative geometry serials, not arbitrary future
  // poses. Recheck raw geometry and bounded pose on EVERY candidate; compare
  // all projected primitives on new geometry/zoom-mode or every 500 ms.
  // Never claim a geographic provenance proof for the live BLE stream.
  enum class ProtectedResult : unsigned {
    Other=0, Fast=1, AuditMatch=2, NoView=3, Geometry=4,
    Unsupported=5, Projection=6, AuditMismatch=7, Late=8
  };
  static bool protected_local(ProtectedResult r) noexcept {
    return r==ProtectedResult::Fast || r==ProtectedResult::AuditMatch;
  }
  // AuditMatch already contains the authoritative legacy projection for
  // this very snapshot in presenter_. Fast contains HUD/metadata only.
  static bool protected_has_legacy(ProtectedResult r) noexcept {
    return r==ProtectedResult::AuditMatch;
  }
  // Match the live parity diagnostic reason numbering. First failed guard
  // wins; the caller checks state mutex ownership before reading live state.
  enum class HandoffReason : unsigned {
    Ready=0, LockBusy=1, NavigationInvalid=3, RouteIdentity=4,
    RouteContent=5, MapRevision=6, MapGeometry=7, PendingNavigation=8,
    AnchorRefresh=9, CacheInvalid=11, SceneChanged=12, CameraChanged=13,
    ClockInvalid=14, Expired=15
  };
  struct HandoffVersions {
    std::uint64_t route_content,anchor,map_geometry;
  };
  static HandoffReason protected_snapshot_reason(const nav::NavSnapshot& live,
      const nav::NavSnapshot& rendered,HandoffVersions current,
      HandoffVersions captured,bool navigation_pending) noexcept {
    using H=HandoffReason;
    if (!(live.state==nav::NavState::Navigating && live.has_destination &&
        live.has_usable_fix && live.has_route_view && !live.gnss_stale &&
        !live.off_route && !live.route_request_in_flight)) return H::NavigationInvalid;
    if (live.route_id!=rendered.route_id || live.route_generation!=rendered.route_generation)
      return H::RouteIdentity;
    if (current.route_content!=captured.route_content) return H::RouteContent;
    if (current.anchor!=captured.anchor) return H::AnchorRefresh;
    if (live.map_scene_revision!=rendered.map_scene_revision) return H::MapRevision;
    if (current.map_geometry!=captured.map_geometry) return H::MapGeometry;
    if (navigation_pending) return H::PendingNavigation;
    return H::Ready;
  }
  void invalidate_protection() noexcept {
    qualified_scene_.reset();only_view_.reset();
  }
  ProtectedResult render_protected(const nav::NavSnapshot& predicted,
      nav::NavPresenter& presenter,std::uint64_t now,std::uint64_t route_serial,
      std::uint64_t map_serial,moto_ui_state_t& out) {
    using R=ProtectedResult;
    only_view_.reset();
    // Caller has advanced the single zoom/HUD state exactly once.
    const auto fallback=[&](R reason) {
      invalidate_protection();
      presenter.project_current_geometry(predicted);
      out=presenter.ui_state();
      return reason;
    };
    if (predicted.state!=nav::NavState::Navigating) return fallback(R::Other);
    if (predicted.has_speed_alert || predicted.waypoint_marker_count)
      return fallback(R::Unsupported);
    const auto view=cache_.view(now);
    if (!view) {geometry_memo_.clear();return fallback(R::NoView);}
    const auto probe=geometry_memo_.align(view->scene,view->camera,predicted,
        committed_basis_,route_serial,map_serial,token_,generation_,
        presenter.applied_zoom_factor(),presenter.ui_state().maneuver_map_zoom_active!=0);
    if (!probe.camera || probe.route!=RawRouteMatch::Match) return fallback(R::Geometry);
    const bool zoom_active=presenter.ui_state().maneuver_map_zoom_active!=0;
    const bool audit=qualified_scene_!=view->scene ||
        qualified_connection_!=view->connection_generation ||
        qualified_route_serial_!=route_serial || qualified_map_serial_!=map_serial ||
        qualified_zoom_active_!=zoom_active ||
        now<last_audit_ms_ || now-last_audit_ms_>=500U;
    if (audit) {
      presenter.project_current_geometry(predicted);
      const auto result=prepare_parity_trial(*view->scene,*probe.camera,
          token_,generation_,presenter.ui_state(),out);
      if (result!=ParityResult::Ok) {
        invalidate_protection();
        out=presenter.ui_state();
        return R::AuditMismatch;
      }
      qualified_scene_=view->scene;
      qualified_connection_=view->connection_generation;
      qualified_route_serial_=route_serial;qualified_map_serial_=map_serial;
      qualified_zoom_active_=zoom_active;last_audit_ms_=now;
      only_view_=view;
      return R::AuditMatch;
    }
    // Preserve legacy metadata/cache identity and authoritative heading.
    presenter.prepare_geometry_metadata(predicted);
    out=presenter.ui_state();
    if (!detail::project_local_geometry(*view->scene,*probe.camera,token_,generation_,out))
      return fallback(R::Projection);
    out.route_geometry_signature=presenter.ui_state().route_geometry_signature;
    out.map_scene_revision=presenter.ui_state().map_scene_revision;
    out.heading_deg=presenter.ui_state().heading_deg;
    only_view_=view;
    return R::Fast;
  }
  HandoffReason only_current_reason(std::uint64_t now) {
    using H=HandoffReason;
    using C=RenderSceneCache::CurrentStatus;
    if (!only_view_) return H::CacheInvalid;
    switch (cache_.current_status(*only_view_,now)) {
      case C::Ready:return H::Ready;
      case C::Invalid:return H::CacheInvalid;
      case C::SceneChanged:return H::SceneChanged;
      case C::CameraChanged:return H::CameraChanged;
      case C::ClockInvalid:return H::ClockInvalid;
      case C::Expired:return H::Expired;
    }
    return H::CacheInvalid;
  }
  bool only_current(std::uint64_t now) {
    return only_current_reason(now)==HandoffReason::Ready;
  }
  std::uint32_t geometry_checks() const {return geometry_memo_.checks();}
  std::uint32_t geometry_hits() const {return geometry_memo_.hits();}
  std::uint32_t frames() const {return frames_;}
  std::uint32_t matched() const {return matched_;}
  std::uint32_t mismatched() const {return mismatched_;}
  std::uint32_t missing() const {return missing_;}
  std::uint32_t aligned_tested() const {return aligned_tested_;}
  std::uint32_t aligned_matched() const {return aligned_matched_;}
  std::uint32_t scenes_built() const {return scenes_built_;}
  std::uint32_t cameras_built() const {return cameras_built_;}
 private:
  void clear() {
    if (!active_) return;
    active_=false;offered_=false;
    invalidate_protection();
    cache_.disconnect();scene_.reset();basis_={};geometry_memo_.clear();
    revision_=serial_=scene_basis_revision_=0;
  }
  RenderSceneCache cache_;
  std::optional<RenderSceneCache::View> only_view_;
  AlignedGeometryMemo geometry_memo_;
  std::shared_ptr<const ble::RenderScene> qualified_scene_;
  std::uint64_t qualified_connection_=0,qualified_route_serial_=0,qualified_map_serial_=0,last_audit_ms_=0;
  bool qualified_zoom_active_=false;
  nav::NavPresenter zoom_;
  moto_ui_state_t scratch_{};
  LegacyMapBasis basis_{},committed_basis_{};
  std::optional<ble::RenderScene> scene_;
  bool active_=false,offered_=false;
  std::uint64_t last_offer_=0,offered_route_serial_=0,offered_map_serial_=0;
  std::uint32_t token_=0,generation_=0,revision_=0,serial_=0,scene_basis_revision_=0;
  std::uint32_t frames_=0,matched_=0,mismatched_=0,missing_=0,
      aligned_tested_=0,aligned_matched_=0,scenes_built_=0,cameras_built_=0;
};

} // namespace moto::offload

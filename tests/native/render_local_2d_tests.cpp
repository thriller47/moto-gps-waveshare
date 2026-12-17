#include "render_local_2d.hpp"
#include "render_parity_diagnostics.hpp"
#include "render_replay_parity.hpp"
#include "render_live_protected.hpp"
#include "moto_render_core.hpp"
#include "moto_nav_presenter.hpp"
#include <cstdlib>
#include <iostream>
using namespace moto::ble;
using namespace moto::offload;
#define CHECK(x) do { if(!(x)) {std::cerr<<__LINE__<<": " #x "\n";std::exit(1);} } while(false)

void test_aligned_diagnostic_separates_pose_from_scene() {
  using namespace moto::nav;
  NavSnapshot nav{};
  nav.state=NavState::Navigating;
  nav.network=moto::nav::NetworkState::Online;
  nav.has_destination=nav.has_usable_fix=nav.has_route_view=nav.has_road_context=true;
  nav.gnss_stale=false;
  nav.route_id="ble-00000004";nav.route_generation=5;
  nav.map_scene_revision=11;
  nav.route_view_origin={44.00005,7.00004};
  nav.heading_deg=75.0F;
  nav.route_view_point_count=2;
  nav.route_view_points[0]={44.0,7.0};
  nav.route_view_points[1]={44.0004,7.0001};
  nav.road_context_point_count=2;
  nav.road_context_polyline_count=1;
  nav.road_context_points[0]={44.0,7.0};
  nav.road_context_points[1]={44.0002,7.0003};
  nav.road_context_polylines[0]={0,2,RoadContextClass::Residential};
  LegacyMapBasis basis{11,{44000000,7000000}};
  RenderScene scene;
  scene.identity={7,1,1,4,5};
  scene.min_x=scene.min_y=-960;scene.max_x=scene.max_y=960;
  for(std::size_t i=0;i<2;++i) {
    scene.route.push_back(*quantize_in_map_basis(basis.origin,nav.route_view_points[i]));
    scene.roads.push_back(*quantize_in_map_basis(basis.origin,nav.road_context_points[i]));
  }
  scene.spans={{0,2,3}};
  RenderCamera received{scene.identity,1,100,{0,0},0,2333,3728,4059,0,1};
  NavPresenter presenter;
  presenter.update(nav);
  const auto& legacy=presenter.ui_state();
  moto_ui_state_t scratch{};
  CHECK(prepare_parity_trial(scene,received,4,5,legacy,scratch)==ParityResult::Route);
  auto probe=align_probe_to_legacy(scene,received,nav,basis,4,5,1.0,false);
  CHECK(probe.status==AlignedProbeStatus::Compared && probe.route==RawRouteMatch::Match);
  CHECK(probe.camera && probe.camera->heading_cdeg==7500);
  CHECK(prepare_parity_trial(scene,*probe.camera,4,5,legacy,scratch)==ParityResult::Ok);
  CHECK(received.center.x==0 && received.heading_cdeg==0); // received untouched
  auto changed=scene;
  changed.route[1].x+=80;
  probe=align_probe_to_legacy(changed,received,nav,basis,4,5,1.0,false);
  CHECK(probe.route==RawRouteMatch::Points && probe.camera);
  CHECK(prepare_parity_trial(changed,*probe.camera,4,5,legacy,scratch)==ParityResult::Route);
  changed=scene;changed.route.push_back({2,3});
  probe=align_probe_to_legacy(changed,received,nav,basis,4,5,1.0,false);
  CHECK(probe.route==RawRouteMatch::Counts && probe.camera);
  changed=scene;changed.roads[1].x+=2;
  probe=align_probe_to_legacy(changed,received,nav,basis,4,5,1.0,false);
  CHECK(probe.status==AlignedProbeStatus::RoadPointsMismatch && !probe.camera);
  changed=scene;changed.spans[0].road_class=2;
  CHECK(align_probe_to_legacy(changed,received,nav,basis,4,5,1.0,false).status==
      AlignedProbeStatus::RoadLayoutMismatch);
  auto wrong_basis=basis;wrong_basis.revision++;
  CHECK(align_probe_to_legacy(scene,received,nav,wrong_basis,4,5,1.0,false).status==
      AlignedProbeStatus::MissingBasis);
  wrong_basis=basis;wrong_basis.origin.longitude_e6+=100;
  CHECK(align_probe_to_legacy(scene,received,nav,wrong_basis,4,5,1.0,false).status==
      AlignedProbeStatus::RoadPointsMismatch);
  AlignedGeometryMemo memo;
  const auto immutable=std::make_shared<const RenderScene>(scene);
  auto cached=[&](std::uint64_t route_serial,std::uint64_t map_serial) {
    return memo.align(immutable,received,nav,basis,route_serial,map_serial,4,5,1.0,false);
  };
  CHECK(cached(1,1).route==RawRouteMatch::Match);
  nav.heading_deg=80;
  CHECK(cached(1,1).camera->heading_cdeg==8000);
  CHECK(memo.checks()==1 && memo.hits()==1);
  nav.route_view_points[1].latitude_deg+=0.0001;
  CHECK(cached(2,1).route==RawRouteMatch::Points);
  nav.route_view_points[1].latitude_deg=44.0004;
  CHECK(cached(3,1).route==RawRouteMatch::Match);
  nav.road_context_points[1].latitude_deg+=0.0001;
  CHECK(cached(3,2).status==AlignedProbeStatus::RoadPointsMismatch);
  nav.road_context_points[1].latitude_deg=44.0002;
  CHECK(cached(3,3).route==RawRouteMatch::Match);
  auto replacement=std::make_shared<const RenderScene>(changed);
  CHECK(memo.align(replacement,received,nav,basis,3,3,4,5,1.0,false).status==
      AlignedProbeStatus::RoadLayoutMismatch);
  CHECK(cached(3,3).route==RawRouteMatch::Match);
  nav.gnss_stale=true;
  CHECK(!cached(3,3).camera);
  nav.gnss_stale=false;
  memo.clear();
  CHECK(cached(3,3).camera);
  nav.route_view_origin.latitude_deg=44.002;
  CHECK(cached(3,3).status==AlignedProbeStatus::PoseOutOfRange);
  CHECK(align_probe_to_legacy(scene,received,nav,basis,4,5,1.0,false).status==
      AlignedProbeStatus::PoseOutOfRange);
  nav.gnss_stale=true;
  CHECK(align_probe_to_legacy(scene,received,nav,basis,4,5,1.0,false).status==
      AlignedProbeStatus::InvalidNavigation);
}

void test_replay_parity_adapter() {
  using namespace moto::nav;
  NavSnapshot s{};
  s.state=NavState::Navigating;s.network=moto::nav::NetworkState::Online;
  s.has_destination=s.has_usable_fix=s.has_route_view=s.has_road_context=true;
  s.gnss_stale=false;s.route_id="ble-00000004";s.route_generation=5;
  s.map_scene_revision=1;s.route_view_origin={44.0,7.0};s.position={44.0,7.0};
  s.route_view_point_count=2;s.route_view_points[0]={44.0,7.0};
  s.route_view_points[1]={44.0004,7.0};
  s.road_context_point_count=2;s.road_context_polyline_count=1;
  s.road_context_points[0]={44.0,7.0};s.road_context_points[1]={44.0,7.0004};
  s.road_context_polylines[0]={0,2,RoadContextClass::Residential};
  s.now_ms=1000;
  NavPresenter legacy;
  ReplayParityAdapter adapter;
  legacy.update(s);
  adapter.offer(s,4,50,1000,1,1);
  auto sample=adapter.compare(s,legacy,1000,true,1,1);
  CHECK(sample.normal==0 && sample.aligned==0);
  CHECK(adapter.matched()==1 && adapter.scenes_built()==1 && adapter.cameras_built()==1);
  NavPresenter zoom_only;
  zoom_only.update_zoom_only(s);
  CHECK(zoom_only.ui_state().route_point_count==0 && zoom_only.ui_state().road_point_count==0);
  CHECK(zoom_only.applied_zoom_factor()==legacy.applied_zoom_factor());
  moto_ui_state_t local{};
  CHECK(adapter.render_only(s,zoom_only,1000,1,1,local));
  CHECK(local.route_point_count==2 && local.road_point_count==2 && adapter.only_current(1000));
  auto changed=s;changed.route_view_points[1].latitude_deg+=0.0001;
  CHECK(!adapter.render_only(changed,zoom_only,1000,2,1,local));
  CHECK(local.route_point_count==0 && local.road_point_count==0);
  CHECK(adapter.render_only(s,zoom_only,1000,1,1,local));
  CHECK(!adapter.only_current(2501));
  adapter.offer(s,4,50,1100,1,1);
  CHECK(adapter.cameras_built()==1);
  adapter.offer(s,4,50,1200,1,1);
  CHECK(adapter.scenes_built()==1 && adapter.cameras_built()==2);
  s.route_view_point_count=3;s.route_view_points[2]={44.0005,7.0};
  legacy.update(s);
  adapter.offer(s,4,50,1250,2,1);
  CHECK(adapter.scenes_built()==2 && adapter.cameras_built()==3);
  sample=adapter.compare(s,legacy,1250,true,2,1);
  CHECK(sample.normal==0 && sample.aligned==0);
  sample=adapter.compare(s,legacy,2500,true,2,1);
  CHECK(sample.normal==-1 && sample.view_status==RenderSceneCache::ViewStatus::Expired);
  CHECK(adapter.frames()==3 && adapter.matched()==2 && adapter.missing()==1);
  s.route_generation=6;
  adapter.offer(s,4,65535,2600,2,1); // unknown fix age is not a camera
  legacy.update(s);
  sample=adapter.compare(s,legacy,2600,true,2,1);
  CHECK(sample.normal==-1 && adapter.cameras_built()==3);
}

void test_replay_protected() {
  using namespace moto::nav;
  using R=ReplayParityAdapter::ProtectedResult;
  NavSnapshot s{};
  s.state=NavState::Navigating;s.network=moto::nav::NetworkState::Online;
  s.has_destination=s.has_usable_fix=s.has_route_view=s.has_road_context=true;
  s.gnss_stale=false;s.route_id="ble-00000004";s.route_generation=5;
  s.map_scene_revision=1;s.route_view_origin={44.0,7.0};s.position={44.0,7.0};
  s.route_view_point_count=2;s.route_view_points[0]={44.0,7.0};
  s.route_view_points[1]={44.0004,7.0};
  s.road_context_point_count=2;s.road_context_polyline_count=1;
  s.road_context_points[0]={44.0,7.0};s.road_context_points[1]={44.0,7.0004};
  s.road_context_polylines[0]={0,2,RoadContextClass::Residential};
  s.now_ms=1000;
  NavPresenter presenter,legacy;
  ReplayParityAdapter adapter;
  moto_ui_state_t out{};
  auto render=[&](std::uint64_t now,std::uint64_t route_serial,std::uint64_t map_serial) {
    presenter.update_zoom_only(s);
    return adapter.render_protected(s,presenter,now,route_serial,map_serial,out);
  };
  CHECK(render(1000,1,1)==R::NoView && out.route_point_count==2);
  adapter.offer(s,4,50,1000,1,1);
  CHECK(render(1000,1,1)==R::AuditMatch && adapter.only_current(1000));
  CHECK(ReplayParityAdapter::protected_has_legacy(R::AuditMatch));
  CHECK(presenter.ui_state().route_point_count==2);
  CHECK(adapter.only_current_reason(999)==ReplayParityAdapter::HandoffReason::ClockInvalid);
  CHECK(adapter.only_current_reason(2451)==ReplayParityAdapter::HandoffReason::Expired);
  legacy.update(s);
  CHECK(out.route_geometry_signature==legacy.ui_state().route_geometry_signature);
  CHECK(out.map_scene_revision==legacy.ui_state().map_scene_revision);
  s.heading_deg=30;
  CHECK(render(1016,1,1)==R::Fast && adapter.only_current(1016));
  CHECK(!ReplayParityAdapter::protected_has_legacy(R::Fast));
  CHECK(presenter.ui_state().route_point_count==0 && out.route_point_count==2);
  legacy.update(s);
  CHECK(out.heading_deg==legacy.ui_state().heading_deg);
  CHECK(out.route_geometry_signature==legacy.ui_state().route_geometry_signature);
  CHECK(render(1500,1,1)==R::AuditMatch);
  // A late rejected audit can publish the already-projected legacy state.
  // Revoking qualification does not erase it or advance zoom again.
  const auto signature=presenter.ui_state().route_geometry_signature;
  adapter.invalidate_protection();
  CHECK(presenter.ui_state().route_point_count==2 &&
        presenter.ui_state().route_geometry_signature==signature);
  CHECK(adapter.only_current_reason(1500)==ReplayParityAdapter::HandoffReason::CacheInvalid);
  CHECK(render(1501,1,1)==R::AuditMatch);
  s.route_view_points[1].latitude_deg+=0.0001;
  CHECK(render(1516,2,1)==R::Geometry && out.route_point_count==2);
  CHECK(!adapter.only_current(1516));
  adapter.offer(s,4,50,1516,2,1);
  CHECK(render(1516,2,1)==R::AuditMatch);
  s.has_speed_alert=true;
  CHECK(render(1532,2,1)==R::Unsupported && out.route_point_count==2);
  CHECK(!adapter.only_current(1532));
  s.has_speed_alert=false;
  CHECK(render(1548,2,1)==R::AuditMatch);
  s.route_view_origin.latitude_deg=44.002;
  CHECK(render(1564,2,1)==R::Geometry && out.route_point_count==2);
  s.route_view_origin.latitude_deg=44.0;
  CHECK(render(1580,2,1)==R::AuditMatch);
  CHECK(!adapter.only_current(2501));
  CHECK(render(2501,2,1)==R::NoView && out.route_point_count==2);
  s.route_generation=6;
  adapter.offer(s,4,65535,2600,3,1);
  CHECK(render(2600,3,1)==R::NoView);
  CHECK(!ReplayParityAdapter::protected_local(R::Late));
}

void test_protected_handoff_reasons() {
  using namespace moto::nav;
  using A=ReplayParityAdapter;
  using H=A::HandoffReason;
  NavSnapshot captured{};
  captured.state=NavState::Navigating;
  captured.has_destination=captured.has_usable_fix=captured.has_route_view=true;
  captured.gnss_stale=false;
  captured.route_id="ble-00000004";captured.route_generation=5;captured.map_scene_revision=9;
  auto live=captured;
  const A::HandoffVersions original{10,20,30};
  auto reason=[&](A::HandoffVersions versions,bool pending=false) {
    return A::protected_snapshot_reason(live,captured,versions,original,pending);
  };
  CHECK(reason(original)==H::Ready);
  CHECK(reason(original,true)==H::PendingNavigation);
  CHECK(reason({11,21,31},true)==H::RouteContent);
  CHECK(reason({10,21,31},true)==H::AnchorRefresh);
  CHECK(reason({10,20,31},true)==H::MapGeometry);
  live.map_scene_revision++;
  CHECK(reason({10,20,31})==H::MapRevision);
  live.route_generation++;
  CHECK(reason({11,21,31})==H::RouteIdentity);
  live.gnss_stale=true;
  CHECK(reason({11,21,31})==H::NavigationInvalid);
}

void test_live_protected() {
  using namespace moto::nav;
  using R=LiveRenderProtection::Result;
  NavSnapshot s{};
  s.state=NavState::Navigating;s.network=moto::nav::NetworkState::Online;
  s.has_destination=s.has_usable_fix=s.has_route_view=s.has_road_context=true;
  s.gnss_stale=false;s.route_id="ble-00000004";s.route_generation=5;
  s.map_scene_revision=1;s.route_view_origin={44.0,7.0};s.position={44.0,7.0};
  s.route_view_point_count=2;s.route_view_points[0]={44.0,7.0};
  s.route_view_points[1]={44.0004,7.0};
  s.road_context_point_count=2;s.road_context_polyline_count=1;
  s.road_context_points[0]={44.0,7.0};s.road_context_points[1]={44.0,7.0004};
  s.road_context_polylines[0]={0,2,RoadContextClass::Residential};
  LegacyMapBasis basis{1,{44000000,7000000}};
  auto scene=std::make_shared<RenderScene>();
  scene->identity={7,1,1,4,5};scene->mode=1;
  scene->min_x=scene->min_y=-1000;scene->max_x=scene->max_y=1000;
  for (std::size_t i=0;i<2;++i) {
    scene->route.push_back(*quantize_in_map_basis(basis.origin,s.route_view_points[i]));
    scene->roads.push_back(*quantize_in_map_basis(basis.origin,s.road_context_points[i]));
  }
  scene->spans={{0,2,static_cast<std::uint8_t>(RoadContextClass::Residential)}};
  RenderCamera c{scene->identity,1,50,{0,0},0,4096,3728,4059,0,1};
  std::optional<RenderSceneCache::View> view=RenderSceneCache::View{scene,c,1000,1};
  LiveRenderProtection live;AlignedGeometryMemo memo;
  NavPresenter presenter,oracle;moto_ui_state_t out{};
  ParityResult parity=ParityResult::Invalid;
  auto frame=[&](std::uint64_t now,std::uint64_t serial=1) {
    presenter.update_zoom_only(s);
    AlignedProbe probe;
    if (view) probe=memo.align(view->scene,view->camera,s,basis,serial,1,4,5,
        presenter.applied_zoom_factor(),presenter.ui_state().maneuver_map_zoom_active!=0);
    return live.render(view,probe,s,basis,serial,1,4,5,now,presenter,out,parity);
  };
  CHECK(frame(1000)==R::Audit);
  CHECK(live.audit_current(1499) && !live.audit_current(1500) && !live.audit_current(999));
  CHECK(frame(1016)==R::Fast && !LiveRenderProtection::has_legacy(R::Fast));
  oracle.update(s);
  CHECK(out.route_geometry_signature==oracle.ui_state().route_geometry_signature);
  CHECK(out.map_scene_revision==oracle.ui_state().map_scene_revision);
  CHECK(frame(1500)==R::Audit);
  view->connection_generation++;
  CHECK(frame(1516)==R::Audit);
  s.has_speed_alert=true;
  CHECK(frame(1532)==R::Unsupported && presenter.ui_state().route_point_count==2);
  s.has_speed_alert=false;s.waypoint_marker_count=1;
  CHECK(frame(1548)==R::Unsupported);
  s.waypoint_marker_count=0;
  CHECK(frame(1564)==R::Audit);
  s.route_view_points[1].latitude_deg+=0.0001;
  CHECK(frame(1580,2)==R::Geometry && presenter.ui_state().route_point_count==2);
  s.route_view_points[1].latitude_deg-=0.0001;
  CHECK(frame(1596,3)==R::Audit);
  // Replace rather than mutate the owned immutable scene. Marker identity
  // includes destination=0, ordered stop index and quantized E6 position.
  auto replace_scene=[&](RenderScene replacement) {
    replacement.identity.scene_revision=view->scene->identity.scene_revision+1;
    auto next=std::make_shared<const RenderScene>(std::move(replacement));
    view->scene=next;view->camera.identity=next->identity;
  };
  s.waypoint_marker_count=2;
  s.waypoint_marker_indices[0]=1;s.waypoint_marker_indices[1]=0;
  s.waypoint_markers[0]={44.0002,7.0};s.waypoint_markers[1]={44.0004,7.0};
  auto with_markers=*view->scene;
  for(std::size_t i=0;i<2;++i)
    with_markers.waypoints.push_back({s.waypoint_marker_indices[i],
        *quantize_in_map_basis(basis.origin,s.waypoint_markers[i])});
  replace_scene(with_markers);
  CHECK(frame(1600,4)==R::Audit);
  auto equal_overlays=[&]() {
    oracle.update(s);
    const auto& expected=oracle.ui_state();
    CHECK(out.waypoint_marker_count==expected.waypoint_marker_count);
    for(std::size_t i=0;i<out.waypoint_marker_count;++i) {
      CHECK(out.waypoint_marker_indices[i]==expected.waypoint_marker_indices[i]);
      CHECK(out.waypoint_markers[i].x==expected.waypoint_markers[i].x);
      CHECK(out.waypoint_markers[i].y==expected.waypoint_markers[i].y);
    }
    CHECK(out.has_speed_alert==expected.has_speed_alert);
    CHECK(out.has_speed_alert_marker==expected.has_speed_alert_marker);
    CHECK(out.speed_alert_distance_m==expected.speed_alert_distance_m);
    if(out.has_speed_alert) {
      CHECK(out.speed_alert_marker.x==expected.speed_alert_marker.x);
      CHECK(out.speed_alert_marker.y==expected.speed_alert_marker.y);
      CHECK(out.route_point_count==expected.route_point_count);
      for(std::size_t i=0;i<out.route_point_count;++i)
        CHECK(out.route_points[i].x==expected.route_points[i].x &&
            out.route_points[i].y==expected.route_points[i].y);
    }
  };
  equal_overlays();
  s.heading_deg=37.42F;
  CHECK(frame(1608,4)==R::Fast);equal_overlays();
  CHECK(presenter.ui_state().road_point_count==0 && out.road_point_count==2);
  auto wrong=*view->scene;std::swap(wrong.waypoints[0],wrong.waypoints[1]);
  replace_scene(wrong);
  CHECK(frame(1616,4)==R::Unsupported);
  replace_scene(with_markers);
  s.has_speed_alert=true;s.speed_alert_distance_m=50;
  s.speed_alert_point={44.0002,7.0};
  CHECK(frame(1624,4)==R::Unsupported); // no alert in current scene
  auto with_alert=*view->scene;
  with_alert.alerts.push_back(*quantize_in_map_basis(basis.origin,s.speed_alert_point));
  replace_scene(with_alert);
  CHECK(frame(1632,4)==R::Audit);equal_overlays();
  CHECK(out.has_speed_alert_marker);
  const auto before=s;
  s.speed_alert_distance_m=34;s.heading_deg=82.7F;
  CHECK(!LiveRenderProtection::same_overlays(s,before)); // raced HUD distance
  CHECK(frame(1640,4)==R::Fast);equal_overlays();
  CHECK(presenter.ui_state().road_point_count==0 && out.road_point_count==2);
  CHECK(LiveRenderProtection::same_overlays(s,s));
  auto raced=s;raced.waypoint_markers[0].latitude_deg+=0.00001;
  CHECK(!LiveRenderProtection::same_overlays(s,raced));
  raced=s;raced.speed_alert_point.latitude_deg+=0.00001;
  CHECK(!LiveRenderProtection::same_overlays(s,raced));
  // Alert replacement can race without any route/map serial change.
  s.speed_alert_point.latitude_deg+=0.0001;
  CHECK(frame(1648,4)==R::Unsupported);
  s.speed_alert_point=before.speed_alert_point;
  CHECK(frame(1656,4)==R::Audit);equal_overlays();
  s.speed_alert_distance_m=551;
  CHECK(frame(1664,4)==R::Unsupported);
  s.speed_alert_distance_m=34;
  s.has_speed_alert=false;
  CHECK(frame(1672,4)==R::Unsupported);
  replace_scene(with_markers);
  CHECK(frame(1680,4)==R::Audit);equal_overlays();
  CHECK(frame(1688,4)==R::Fast);equal_overlays();
  s.waypoint_marker_count=0;
  CHECK(frame(1696,5)==R::Unsupported);
  replace_scene(*scene);
  CHECK(frame(1704,5)==R::Audit);equal_overlays();
  // A far extent at maximum scale can exceed the numerical safety budget.
  c.scale_q12=9332;
  CHECK(!LiveRenderProtection::within_envelope(s,basis,c,4.0,32767));
  view.reset();
  CHECK(frame(1712,5)==R::NoView && presenter.ui_state().route_point_count==2);
  CHECK(!live.audit_current(1712));
}

int main() {
  test_live_protected();
  test_protected_handoff_reasons();
  test_replay_protected();
  test_aligned_diagnostic_separates_pose_from_scene();
  test_replay_parity_adapter();
  RenderScene s;
  s.identity={7,1,1,4,5};s.min_x=s.min_y=-1000;s.max_x=s.max_y=1000;
  s.route={{0,0},{0,-800},{800,-800}};
  s.roads={{0,0},{0,-800},{-800,0},{800,0}};
  s.spans={{0,2,1},{2,2,3}};
  s.waypoints={{0,{800,-800}}};s.alerts={{0,-400}};
  RenderCamera c{s.identity,1,100,{0,0},0,4096,3728,4059,0,1};
  moto_ui_state_t hud{};
  hud.mode=MOTO_UI_NAVIGATING;hud.has_destination=1;hud.route_generation=5;
  hud.remaining_distance_m=1234;hud.has_speed_alert=1;hud.speed_alert_distance_m=50;
  LocalRenderProof proof{true,true,true,true};
  auto out=hud;
  CHECK(!project_local_2d(s,c,4,5,{},out));
  CHECK(out.route_point_count==0 && out.remaining_distance_m==1234);
  CHECK(project_local_2d(s,c,4,5,proof,out));
  CHECK(out.route_points[0].x==233 && out.route_points[0].y==254);
  CHECK(out.route_points[1].x==233 && out.route_points[1].y==154);
  CHECK(out.road_points[1].x==out.route_points[1].x);
  CHECK(out.road_polyline_count==2 && out.road_polylines[1].first_point_index==2);
  CHECK(out.waypoint_marker_count==1 && out.waypoint_marker_indices[0]==0);
  CHECK(out.has_speed_alert_marker && out.speed_alert_marker.y==204);
  CHECK(out.remaining_distance_m==1234 && out.speed_alert_distance_m==50);
  // Parity trial only compares against the authoritative projected frame.
  // The actual live proof API must still refuse absent semantic proofs.
  auto legacy=out;
  legacy.route_geometry_signature=987;
  legacy.map_scene_revision=654;
  legacy.heading_deg=12;
  moto_ui_state_t candidate{};
  CHECK(prepare_parity_trial(s,c,4,5,legacy,candidate)==ParityResult::Ok);
  CHECK(candidate.route_geometry_signature==987 && candidate.map_scene_revision==654);
  CHECK(candidate.heading_deg==12 && candidate.remaining_distance_m==1234);
  CHECK(!project_local_2d(s,c,4,5,{},candidate));
  CHECK(prepare_parity_trial(s,c,4,6,legacy,candidate)==ParityResult::Invalid);
  auto mismatch=legacy;mismatch.route_points[0].x+=2;
  CHECK(prepare_parity_trial(s,c,4,5,mismatch,candidate)==ParityResult::Route);
  mismatch=legacy;mismatch.road_points[0].y+=2;
  CHECK(prepare_parity_trial(s,c,4,5,mismatch,candidate)==ParityResult::Roads);
  mismatch=legacy;--mismatch.road_point_count;
  CHECK(prepare_parity_trial(s,c,4,5,mismatch,candidate)==ParityResult::Counts);
  mismatch=legacy;mismatch.road_polylines[0].road_class=5;
  CHECK(prepare_parity_trial(s,c,4,5,mismatch,candidate)==ParityResult::Spans);
  mismatch=legacy;mismatch.waypoint_marker_indices[0]=1;
  CHECK(prepare_parity_trial(s,c,4,5,mismatch,candidate)==ParityResult::Waypoints);
  mismatch=legacy;mismatch.has_speed_alert_marker=0;
  CHECK(prepare_parity_trial(s,c,4,5,mismatch,candidate)==ParityResult::Alert);
  mismatch=legacy;mismatch.maneuver_map_zoom_active=1;
  CHECK(prepare_parity_trial(s,c,4,5,mismatch,candidate)==ParityResult::Zoom);
  CHECK(prepare_parity_trial(s,c,4,5,legacy,legacy)==ParityResult::Invalid);
  const auto signature=out.route_geometry_signature;
  c.heading_cdeg=9000;
  CHECK(project_local_2d(s,c,4,5,proof,out));
  CHECK(out.route_points[1].x==133 && out.route_points[1].y==254);
  CHECK(out.route_geometry_signature==signature);
  c.center={0,-400};c.scale_q12=8192;c.flags=3;
  CHECK(project_local_2d(s,c,4,5,proof,out));
  CHECK(out.speed_alert_marker.x==233 && out.speed_alert_marker.y==254);
  CHECK(out.maneuver_map_zoom_active==1);
  c.perspective_percent=250;
  CHECK(!project_local_2d(s,c,4,5,proof,out));
  c.perspective_percent=0;
  CHECK(!project_local_2d(s,c,4,6,proof,out));
  proof.alert=false;
  CHECK(!project_local_2d(s,c,4,5,proof,out));
  proof.alert=true;
  s.spans[1].first=1;
  CHECK(!project_local_2d(s,c,4,5,proof,out));

  // Independent parity comparison to the shared geographic transform
  // at identical origin, anchor, scale and heading, before integer rounding.
  for(const auto heading:{0U,4500U,9000U,18000U,27000U,35999U}) {
    c.heading_cdeg=static_cast<std::uint16_t>(heading);
    c.center={0,0};c.scale_q12=9331;
    const LocalTransform2D transform(c);
    const auto legacy=moto::render::make_transform(44.0,7.0,heading/100.0,
        c.scale_q12/4096.0,1.0,c.anchor_x_q4/16.0F,c.anchor_y_q4/16.0F);
    for(const auto p:{RenderPoint{800,-1200},RenderPoint{-1000,500},RenderPoint{0,0}}) {
      const double lat=44.0-p.y/8.0/moto::render::kMetresPerDegree;
      const double lon=7.0+p.x/8.0/(moto::render::kMetresPerDegree*std::cos(44.0*moto::render::kPi/180.0));
      const auto a=transform.project(p);const auto b=moto::render::project(legacy,lat,lon);
      CHECK(std::abs(a.x-b.x)<0.002F && std::abs(a.y-b.y)<0.002F);
    }
  }
  moto::nav::NavPresenter presenter;
  moto::nav::NavSnapshot snapshot;
  presenter.update_hud_only(snapshot);
  CHECK(presenter.ui_state().route_point_count==0 && presenter.ui_state().road_point_count==0);
  presenter.update(snapshot);
  CHECK(presenter.ui_state().route_point_count==0);
  std::cout<<"Local 2D projection checks passed\n";
}

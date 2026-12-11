#include "render_local_2d.hpp"
#include "moto_render_core.hpp"
#include "moto_nav_presenter.hpp"
#include <cstdlib>
#include <iostream>
using namespace moto::ble;
using namespace moto::offload;
#define CHECK(x) do { if(!(x)) {std::cerr<<__LINE__<<": " #x "\n";std::exit(1);} } while(false)

int main() {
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

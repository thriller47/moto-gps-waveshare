#include "render_local_perspective.hpp"
#include <cstdlib>
#include <iostream>

using namespace moto::ble;
using namespace moto::offload;
#define CHECK(x) do { if(!(x)) {std::cerr<<__LINE__<<": " #x "\n";std::exit(1);} } while(false)

int main() {
  RenderScene s;
  s.identity={7,1,1,4,5};
  s.min_x=s.min_y=-1000;s.max_x=s.max_y=1000;
  s.route={{0,0},{0,-800},{0,-32000}};
  s.roads={{0,0},{0,-800},{-800,0},{800,0}};
  s.spans={{0,2,1},{2,2,3}};
  s.waypoints={{0,{0,-32000}}};s.alerts={{0,-400}};
  RenderCamera c{s.identity,1,100,{0,0},0,4096,3728,4059,200,1};
  moto_ui_state_t hud{};
  hud.mode=MOTO_UI_NAVIGATING;hud.has_destination=1;hud.route_generation=5;
  hud.remaining_distance_m=1234;hud.has_speed_alert=1;hud.speed_alert_distance_m=50;
  LocalRenderProof proof{true,true,true,true,true};
  PerspectiveFrame frame;
  auto incomplete=proof;incomplete.perspective_coverage=false;
  CHECK(!project_local_perspective(s,c,4,5,incomplete,hud,frame));
  CHECK(frame.route_count==0 && frame.road_count==0);
  CHECK(project_local_perspective(s,c,4,5,proof,hud,frame));
  CHECK(frame.route_count==2 && frame.road_count==2);
  CHECK(frame.waypoint_count==1 && frame.waypoints[0].index==0);
  CHECK(frame.has_alert_marker);
  CHECK(hud.remaining_distance_m==1234 && hud.speed_alert_distance_m==50);
  CHECK(std::abs(frame.route[0].a.x-233.0F)<0.001F);
  CHECK(std::abs(frame.route[0].a.y-4059/16.0F)<0.001F);
  CHECK(std::abs(frame.route[0].b.y-frame.roads[0].b.y)<0.001F);
  CHECK(frame.roads[1].road_class==3);
  const float y200=frame.route[0].b.y;
  const auto signature=frame.signature;
  c.perspective_percent=250;
  CHECK(project_local_perspective(s,c,4,5,proof,hud,frame));
  CHECK(frame.signature!=signature && frame.percent==250);
  CHECK(frame.route[0].b.y!=y200);
  CHECK(frame.route[1].width_factor<1.0F);

  // Reference parity with the Android/shared metric projection at translated
  // and rotated camera poses. Compare visible segments and width factors.
  for(const auto percent:{200U,250U}) for(const auto heading:{0U,4500U,9000U,18000U,27000U,35999U}) {
    c.perspective_percent=static_cast<std::uint8_t>(percent);
    c.heading_cdeg=static_cast<std::uint16_t>(heading);
    c.center={100,-200};c.scale_q12=8192;
    const float h=heading*3.14159265358979323846F/18000.0F;
    const float ax=c.anchor_x_q4/16.0F,ay=c.anchor_y_q4/16.0F;
    const moto::render::ScreenCamera reference{
        c.center.x/8.0F,c.center.y/8.0F,-std::sin(h),std::cos(h),
        c.scale_q12/4096.0F,ax,ay,
        {-ax-12,-ay-12,466-ax+12,466-ay+12},
        moto::render::perspective(466,ay,466,percent)};
    const LocalPerspective local(c);
    for(const auto end:{RenderPoint{800,-1200},RenderPoint{-1000,500},RenderPoint{0,8000}}) {
      PerspectiveSegment result;
      moto::render::Point a{},b{};float weight=0;
      const bool expected=moto::render::screen_segment({0,0},
          {end.x/8.0F,end.y/8.0F},reference,a,b,weight);
      const bool visible=local.segment({0,0},end,2,result);
      CHECK(visible==expected);
      if(visible) {
        CHECK(std::abs(a.x-result.a.x)<0.002F && std::abs(a.y-result.a.y)<0.002F);
        CHECK(std::abs(b.x-result.b.x)<0.002F && std::abs(b.y-result.b.y)<0.002F);
        CHECK(std::abs(weight-result.width_factor)<0.0001F);
      }
    }
  }

  // Crossing the behind-camera plane must never join unrelated visible ends.
  c.heading_cdeg=0;c.center={0,0};c.scale_q12=4096;c.perspective_percent=250;
  s.route={{-800,-800},{-800,2400},{800,2400},{800,-800}};
  s.alerts.clear();s.waypoints={{0,{0,2400}}};hud.has_speed_alert=0;
  CHECK(project_local_perspective(s,c,4,5,proof,hud,frame));
  CHECK(frame.route_count==2 && frame.waypoint_count==0);
  CHECK(frame.route[0].b.x<233 && frame.route[1].a.x>233);
  for(std::size_t i=0;i<frame.route_count;++i) {
    CHECK(std::isfinite(frame.route[i].a.x) && std::isfinite(frame.route[i].b.y));
    CHECK(frame.route[i].a.y<=478.001F && frame.route[i].b.y<=478.001F);
  }
  s.route={{-800,2400},{800,2400}};
  CHECK(!project_local_perspective(s,c,4,5,proof,hud,frame));
  CHECK(frame.route_count==0 && frame.road_count==0 && !frame.has_alert_marker);

  // Full geometry capacity: no extra generated vertices or heap buffers.
  s.route.clear();s.roads.clear();s.spans={{0,192,3}};s.waypoints.clear();
  for(unsigned i=0;i<24;++i) s.route.push_back({static_cast<std::int16_t>(i%2?80:-80),-80});
  for(unsigned i=0;i<192;++i) s.roads.push_back({static_cast<std::int16_t>(i%2?80:-80),80});
  CHECK(project_local_perspective(s,c,4,5,proof,hud,frame));
  CHECK(frame.route_count==23 && frame.road_count==191);
  c.perspective_percent=0;
  CHECK(!project_local_perspective(s,c,4,5,proof,hud,frame));
  CHECK(frame.signature==0 && frame.route_count==0);
  std::cout<<"Local perspective checks passed\n";
}

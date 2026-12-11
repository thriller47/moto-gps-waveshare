#include "render_scene_cache.hpp"
#include <cstdlib>
#include <iostream>
using namespace moto::ble;
using moto::offload::RenderSceneCache;
#define CHECK(x) do { if (!(x)) { std::cerr << __LINE__ << ": " #x "\n"; std::exit(1); } } while(false)

int main() {
  RenderSceneCache cache;
  NavigationSnapshot nav;
  nav.state=NavigationState::Navigating;
  nav.flags=NavigationHasDestination|NavigationHasFix|NavigationHasRouteView;
  nav.route_token=4;nav.route_generation=5;
  RenderScene s;
  s.identity={7,1,1,4,5};
  s.min_x=s.min_y=-100;s.max_x=s.max_y=100;
  s.route={{0,0},{10,20}};
  RenderCamera c{s.identity,1,250,{0,0},0,4096,3728,4059,0,1};
  RenderReset reset{7,1,3};
  cache.connect(7,false,true);
  CHECK(cache.reset(reset)==AckStatus::Unsupported);
  cache.connect(7,true,true);
  cache.navigation(nav);
  CHECK(cache.scene(s)==AckStatus::InvalidState);
  CHECK(cache.reset(reset)==AckStatus::Ok);
  CHECK(cache.reset(reset)==AckStatus::Ok);
  CHECK(cache.camera(c,100)==AckStatus::InvalidState);
  CHECK(cache.scene(s)==AckStatus::Ok);
  CHECK(!cache.view(100));
  CHECK(cache.camera(c,100)==AckStatus::Ok);
  CHECK(cache.view(1350));
  CHECK(!cache.view(1351));
  CHECK(cache.camera(c,1400)==AckStatus::InvalidState);
  c.camera_serial=2;
  CHECK(cache.camera(c,1400)==AckStatus::Ok);
  CHECK(cache.scene(s)==AckStatus::Ok); // retry must preserve valid camera
  CHECK(cache.view(1400));
  const auto same_a=cache.view(1400), same_b=cache.view(1400);
  CHECK(same_a->scene.get()==same_b->scene.get());
  auto conflict=s;conflict.route[0].x=1;
  CHECK(cache.scene(conflict)==AckStatus::InvalidState);
  CHECK(cache.reset(reset)==AckStatus::InvalidState);
  auto old_view=cache.view(1400);
  s.identity.scene_revision=2;
  CHECK(cache.scene(s)==AckStatus::Ok);
  CHECK(!cache.view(1400));
  CHECK(old_view->scene->identity.scene_revision==1);
  CHECK(!cache.current(*old_view,1400));
  CHECK(cache.camera(c,1400)==AckStatus::InvalidState);
  c.identity=s.identity;c.camera_serial=3;
  CHECK(cache.camera(c,1400)==AckStatus::Ok);
  c.camera_serial=4;c.center.x=101;
  CHECK(cache.camera(c,1401)==AckStatus::InvalidState);
  CHECK(!cache.view(1401));
  c.center.x=0;c.camera_serial=5;c.perspective_percent=250;
  CHECK(cache.camera(c,1402)==AckStatus::InvalidState);
  c.perspective_percent=0;c.camera_serial=6;
  CHECK(cache.camera(c,1403)==AckStatus::Ok);
  c.camera_serial=7;c.fix_age_ms=1501;
  CHECK(cache.camera(c,1404)==AckStatus::InvalidState);
  CHECK(!cache.view(1404));
  c.camera_serial=8;c.fix_age_ms=250;
  CHECK(cache.camera(c,1405)==AckStatus::Ok);
  nav.flags|=NavigationGnssStale;cache.navigation(nav);
  CHECK(!cache.view(1403));
  nav.flags&=~NavigationGnssStale;cache.navigation(nav);
  CHECK(cache.scene(s)==AckStatus::InvalidState);
  reset.stream_epoch=2;CHECK(cache.reset(reset)==AckStatus::Ok);
  s.identity.stream_epoch=2;s.identity.scene_revision=1;
  CHECK(cache.scene(s)==AckStatus::Ok);
  c.identity=s.identity;c.camera_serial=1;
  CHECK(cache.camera(c,1500)==AckStatus::Ok);
  nav.route_generation=6;cache.navigation(nav);
  CHECK(!cache.view(1500));
  CHECK(cache.scene(s)==AckStatus::InvalidState);
  reset.stream_epoch=3;reset.reason=0;
  CHECK(cache.reset(reset)==AckStatus::Ok);
  CHECK(cache.reset(reset)==AckStatus::Ok);
  s.identity.stream_epoch=3;s.identity.route_generation=6;
  CHECK(cache.scene(s)==AckStatus::InvalidState);
  cache.disconnect();CHECK(!cache.view(1500));
  cache.connect(8,true,true);cache.navigation(nav);
  CHECK(cache.reset(reset)==AckStatus::InvalidState);
  std::cout << "Render scene cache checks passed\n";
}

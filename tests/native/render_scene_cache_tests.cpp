#include "render_scene_cache.hpp"
#include <cstdlib>
#include <iostream>
using namespace moto::ble;
using moto::offload::RenderSceneCache;
#define CHECK(x) do { if (!(x)) { std::cerr << __LINE__ << ": " #x "\n"; std::exit(1); } } while(false)

int main() {
  RenderSceneCache cache;
  using VS=RenderSceneCache::ViewStatus;
  VS view_status=VS::Ready;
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
  CHECK(!cache.view(100,&view_status) && view_status==VS::Disabled);
  cache.connect(7,true,true);
  CHECK(!cache.view(100,&view_status) && view_status==VS::NavigationInvalid);
  cache.navigation(nav);
  CHECK(!cache.view(100,&view_status) && view_status==VS::EpochUnarmed);
  CHECK(cache.scene(s)==AckStatus::InvalidState);
  CHECK(cache.reset(reset)==AckStatus::Ok);
  CHECK(cache.reset(reset)==AckStatus::Ok);
  CHECK(cache.camera(c,100)==AckStatus::InvalidState);
  CHECK(!cache.view(100,&view_status) && view_status==VS::NoScene);
  CHECK(cache.scene(s)==AckStatus::Ok);
  CHECK(!cache.view(100,&view_status) && view_status==VS::AwaitingCamera);
  CHECK(cache.camera(c,100)==AckStatus::Ok);
  CHECK(cache.view(1350,&view_status) && view_status==VS::Ready);
  CHECK(!cache.view(1351,&view_status) && view_status==VS::Expired);
  CHECK(!cache.view(1352,&view_status) && view_status==VS::Expired);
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
  CHECK(!cache.view(1400,&view_status) && view_status==VS::AwaitingCamera);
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
  // Explicit experimental perspective permission is per connection.
  nav.route_generation=5;
  cache.connect(7,true,true,true);cache.navigation(nav);
  CHECK(cache.reset({7,1,3})==AckStatus::Ok);
  s.identity={7,1,1,4,5};
  CHECK(cache.scene(s)==AckStatus::Ok);
  c.identity=s.identity;c.camera_serial=1;c.perspective_percent=200;
  CHECK(cache.camera(c,2000)==AckStatus::Ok);
  c.camera_serial=2;c.perspective_percent=250;
  CHECK(cache.camera(c,2100)==AckStatus::Ok);
  CHECK(cache.view(2100)->camera.perspective_percent==250);
  c.camera_serial=3;c.perspective_percent=100;
  CHECK(cache.camera(c,2200)==AckStatus::InvalidState);
  CHECK(!cache.view(2200));
  cache.connect(7,true,true);cache.navigation(nav);
  CHECK(cache.reset({7,1,3})==AckStatus::Ok);
  CHECK(cache.scene(s)==AckStatus::Ok);
  c.camera_serial=1;c.perspective_percent=250;
  CHECK(cache.camera(c,2300)==AckStatus::InvalidState);
  // Route-only update: no road data on wire, full owned view after commit.
  cache.connect(7,true,true,false,true);cache.navigation(nav);
  CHECK(cache.reset({7,1,3})==AckStatus::Ok);
  s.identity={7,1,1,4,5};
  s.roads={{0,0},{10,20}};s.spans={{0,2,3}};
  auto delta=s;delta.mode=3;delta.roads.clear();delta.spans.clear();
  delta.identity.scene_revision=2;delta.route[0].x=2;
  CHECK(cache.scene(delta)==AckStatus::InvalidState); // no base
  CHECK(cache.scene(s)==AckStatus::Ok);
  auto gap=delta;gap.identity.scene_revision=3;
  CHECK(cache.scene(gap)==AckStatus::InvalidState);
  auto bounds=delta;bounds.min_x--;
  CHECK(cache.scene(bounds)==AckStatus::InvalidState);
  // The old complete pair stays readable while the compact scene is staged.
  c.identity=s.identity;c.camera_serial=1;c.perspective_percent=0;
  CHECK(cache.camera(c,2350)==AckStatus::Ok);
  auto before_stage=cache.view(2350);
  CHECK(before_stage);
  CHECK(cache.scene(delta)==AckStatus::Ok);
  CHECK(cache.view(2390)->scene->identity.scene_revision==1);
  CHECK(cache.current(*before_stage,2390));
  CHECK(cache.camera(c,2390)==AckStatus::InvalidState); // old revision cannot refresh
  c.identity=delta.identity;c.camera_serial=2;c.perspective_percent=0;
  CHECK(cache.camera(c,2400)==AckStatus::Ok);
  auto merged=cache.view(2400);
  CHECK(merged && merged->scene->mode==1 && merged->scene->roads==s.roads &&
        merged->scene->spans==s.spans && merged->scene->route==delta.route);
  CHECK(!cache.current(*before_stage,2400));
  CHECK(cache.scene(delta)==AckStatus::Ok && cache.view(2400)); // ACK retry
  auto different=delta;different.route[0].x=3;
  CHECK(cache.scene(different)==AckStatus::InvalidState);
  // Staging must not refresh old age; invalid camera or reset clears view.
  auto third=delta;third.identity.scene_revision=3;
  CHECK(cache.scene(third)==AckStatus::Ok);
  CHECK(cache.view(3650));
  CHECK(!cache.view(3651,&view_status) && view_status==VS::Expired);
  c.identity=third.identity;c.camera_serial=3;c.center.x=101;
  CHECK(cache.camera(c,3700)==AckStatus::InvalidState);
  CHECK(!cache.view(3700));
  c.camera_serial=4;c.center.x=0;
  CHECK(cache.camera(c,3701)==AckStatus::Ok);
  CHECK(cache.reset({7,2,3})==AckStatus::Ok);
  CHECK(!cache.view(3701));
  cache.connect(7,true,true);cache.navigation(nav);
  CHECK(cache.reset({7,1,3})==AckStatus::Ok);
  CHECK(cache.scene(s)==AckStatus::Ok);
  CHECK(cache.scene(delta)==AckStatus::InvalidState); // not negotiated
  std::cout << "Render scene cache checks passed\n";
}

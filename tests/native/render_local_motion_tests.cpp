#include "render_local_motion.hpp"
#include <cstdlib>
#include <iostream>
using namespace moto::ble;
using namespace moto::offload;
#define CHECK(x) do { if(!(x)) {std::cerr<<__LINE__<<": " #x "\n";std::exit(1);} } while(false)

int main() {
  RenderSceneCache cache;
  cache.connect(7,true,true);
  NavigationSnapshot n;
  n.state=NavigationState::Navigating;
  n.flags=NavigationHasDestination|NavigationHasFix|NavigationHasRouteView;
  n.route_token=4;n.route_generation=5;
  cache.navigation(n);
  CHECK(cache.reset({7,1,3})==AckStatus::Ok);
  RenderScene s;
  s.identity={7,1,1,4,5};
  s.min_x=s.min_y=-1000;s.max_x=s.max_y=1000;
  s.route={{0,0},{0,-800}};
  CHECK(cache.scene(s)==AckStatus::Ok);
  RenderCamera c{s.identity,1,100,{0,0},35900,4096,3728,4059,0,1};
  CHECK(cache.camera(c,1000)==AckStatus::Ok);
  LocalCameraMotion motion;
  LocalCameraMotion::MotionInput input;
  input.speed_mps=10;input.speed_received_ms=1000;
  auto v=cache.view(1000);
  CHECK(v);
  auto a=motion.advance(cache,*v,input,1000);
  CHECK(a && a->center==c.center && a->heading_cdeg==35900);
  // Relative IMU rotation crosses north without taking the long path.
  input.reference_camera_serial=1;
  input.reference_connection_generation=v->connection_generation;
  input.at_receipt=LocalCameraMotion::HeadingSample{359,1000,9};
  input.latest=LocalCameraMotion::HeadingSample{1,1050,9};
  a=motion.advance(cache,*v,input,1050);
  CHECK(a && a->heading_cdeg==100);
  input.latest->anchor_generation=10;
  a=motion.advance(cache,*v,input,1060);
  CHECK(a && a->heading_cdeg==35900);
  input.latest->anchor_generation=9;
  a=motion.advance(cache,*v,input,1211);
  CHECK(a && a->heading_cdeg==35900); // stale gyro sample
  input.at_receipt.reset();input.latest.reset();

  // Two real, aligned anchors permit a bounded, nonaccumulating prediction.
  c.camera_serial=2;c.center={0,-80};c.heading_cdeg=0;
  CHECK(cache.camera(c,1300)==AckStatus::Ok);
  CHECK(!motion.advance(cache,*v,input,1300)); // old cache view invalid
  // Re-establish a measured anchor after that invalidation.
  v=cache.view(1300);
  CHECK(motion.advance(cache,*v,input,1300));
  c.camera_serial=3;c.center={0,-96};
  CHECK(cache.camera(c,1500)==AckStatus::Ok);
  v=cache.view(1500);input.speed_received_ms=1500;
  a=motion.advance(cache,*v,input,1500);
  CHECK(a && a->center.y<-96 && a->center.y>=-124);
  a=motion.advance(cache,*v,input,1800);
  CHECK(a && a->center.y>=-124);
  a=motion.advance(cache,*v,input,2000);
  CHECK(a && a->center.y>=-124);
  // Stop: no new extrapolation, position converges to the real anchor.
  input.speed_mps=0;input.speed_received_ms=2000;
  a=motion.advance(cache,*v,input,2250);
  CHECK(a && a->center.y>=-102);
  CHECK(!motion.advance(cache,*v,input,2901));

  // New scene means new basis; never interpolate unrelated coordinates.
  s.identity.scene_revision=2;CHECK(cache.scene(s)==AckStatus::Ok);
  c.identity=s.identity;c.camera_serial=4;c.center={500,500};
  c.heading_cdeg=9000;c.scale_q12=8192;c.flags=3;
  CHECK(cache.camera(c,3000)==AckStatus::Ok);
  v=cache.view(3000);input.speed_received_ms=3000;
  a=motion.advance(cache,*v,input,3000);
  CHECK(a && a->center==c.center && a->heading_cdeg==9000 && a->scale_q12==8192);
  // Scene-boundary guard prevents an extrapolated pose outside the envelope.
  c.camera_serial=5;c.center={980,500};c.flags=1;
  CHECK(cache.camera(c,3200)==AckStatus::Ok);
  v=cache.view(3200);input.speed_mps=20;input.speed_received_ms=3200;
  CHECK(motion.advance(cache,*v,input,3200)); // large correction resets
  c.camera_serial=6;c.center={995,500};CHECK(cache.camera(c,3400)==AckStatus::Ok);
  v=cache.view(3400);
  CHECK(!motion.advance(cache,*v,input,3400));
  CHECK(!motion.advance(cache,*v,input,3410)); // no oscillating fallback
  c.camera_serial=7;c.center={995,500};c.flags=3;
  CHECK(cache.camera(c,3500)==AckStatus::Ok);
  v=cache.view(3500);
  CHECK(motion.advance(cache,*v,input,3500));
  n.flags|=NavigationGnssStale;cache.navigation(n);
  CHECK(!motion.advance(cache,*v,input,3501));
  cache.disconnect();
  CHECK(!motion.advance(cache,*v,input,3502));
  std::cout<<"Local camera motion checks passed\n";
}

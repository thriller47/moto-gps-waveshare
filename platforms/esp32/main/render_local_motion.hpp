#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <optional>
#include "render_scene_cache.hpp"

namespace moto::offload {

// E2c: render-task owned motion, independent of BLE callbacks and LVGL.
// The bridge must capture the fused heading at camera receipt and supply
// the most recent fused sample, both with the SAME phone-course anchor
// generation. Never feed an already extrapolated camera back as input.
class LocalCameraMotion {
 public:
  struct HeadingSample {
    float degrees=0.0F;
    std::uint64_t sample_ms=0;
    std::uint64_t anchor_generation=0;
  };
  struct MotionInput {
    float speed_mps=0.0F;
    std::uint64_t speed_received_ms=0;
    std::uint32_t reference_camera_serial=0;
    std::uint64_t reference_connection_generation=0;
    std::optional<HeadingSample> at_receipt;
    std::optional<HeadingSample> latest;
  };

  void reset() noexcept { initialized_=false; straight_=false; blocked_=false; }

  // This is a display-only pose. Identity/serial and fix age belong to the
  // received camera, NOT to a newly measured GPS position. The original
  // View must be checked again when publishing to LVGL. No new fix/anchor
  // or route-progress update is produced by this function.
  std::optional<ble::RenderCamera> advance(
      RenderSceneCache& cache, const RenderSceneCache::View& view,
      const MotionInput& motion, std::uint64_t now_ms) noexcept {
    if (!cache.current(view,now_ms)) { reset(); return std::nullopt; }
    const auto& c=view.camera;
    const auto& s=*view.scene;
    if (blocked_ && blocked_connection_==view.connection_generation &&
        blocked_identity_==c.identity && blocked_serial_==c.camera_serial)
      return std::nullopt;
    blocked_=false;
    const float measured_x=c.center.x, measured_y=c.center.y;
    const float phone_heading=c.heading_cdeg/100.0F;
    const float speed=motion.speed_mps;
    const bool speed_fresh=motion.speed_received_ms!=0 &&
        now_ms>=motion.speed_received_ms &&
        now_ms-motion.speed_received_ms<=1500 &&
        std::isfinite(speed) && speed>=0.0F && speed<=35.0F;
    const bool moving=speed_fresh && speed>=1.5F;
    const bool new_basis=!initialized_ ||
        connection_generation_!=view.connection_generation ||
        !(identity_==c.identity);
    const bool discontinuity=new_basis || now_ms<last_tick_ms_ ||
        now_ms-last_tick_ms_>1000;
    if (discontinuity) {
      initialized_=true;
      connection_generation_=view.connection_generation;
      identity_=c.identity;
      serial_=c.camera_serial;
      measured_x_=x_=measured_x; measured_y_=y_=measured_y;
      phone_heading_=heading_=phone_heading;
      scale_=c.scale_q12;
      straight_=false;
      last_tick_ms_=now_ms;
    } else if (serial_!=c.camera_serial) {
      const float dx=measured_x-measured_x_,dy=measured_y-measured_y_;
      const float distance_sq=dx*dx+dy*dy;
      const float turn=std::abs(delta(phone_heading,phone_heading_));
      // Position prediction requires two distinct, aligned measured poses.
      // No chord-cutting on a bend, reverse, stationary or ambiguous fix.
      straight_=false;
      if (moving && turn<=15.0F && !(c.flags&2U) &&
          distance_sq>=4.0F && distance_sq<=440.0F*440.0F) {
        const float h=phone_heading*kRadians;
        const float forward=dx*std::sin(h)-dy*std::cos(h);
        const float lateral=dx*std::cos(h)+dy*std::sin(h);
        straight_=forward>0 && std::abs(lateral)<=std::max(8.0F,forward*0.25F);
      }
      if (distance_sq>440.0F*440.0F) {
        // A 55 m GPS correction is a new pose, not a long animation.
        x_=measured_x;y_=measured_y;heading_=phone_heading;
        scale_=c.scale_q12;
      }
      serial_=c.camera_serial;
      measured_x_=measured_x; measured_y_=measured_y;
      phone_heading_=phone_heading;
    }
    const auto elapsed=now_ms-last_tick_ms_;
    last_tick_ms_=now_ms;
    const float dt=static_cast<float>(elapsed);
    float relative=0.0F;
    bool turn_uncertain=false;
    if (speed_fresh && speed>=0.6F && (motion.at_receipt || motion.latest)) {
      if (!motion.at_receipt || !motion.latest ||
          motion.reference_camera_serial!=c.camera_serial ||
          motion.reference_connection_generation!=view.connection_generation) {
        turn_uncertain=true;
      } else {
        const auto& a=*motion.at_receipt;
        const auto& b=*motion.latest;
        if (a.anchor_generation!=0 && a.anchor_generation==b.anchor_generation &&
            a.sample_ms!=0 && a.sample_ms<=view.received_ms &&
            view.received_ms-a.sample_ms<=160 &&
            b.sample_ms>=a.sample_ms && b.sample_ms<=now_ms &&
            now_ms-b.sample_ms<=160 &&
            valid_heading(a.degrees) && valid_heading(b.degrees)) {
          const float turn=delta(b.degrees,a.degrees);
          // Beyond the bounded relative correction, wait for a new camera
          // anchor rather than guessing a new absolute heading.
          if (std::abs(turn)<=45.0F) relative=turn;
          else turn_uncertain=true;
        } else turn_uncertain=true;
      }
    }

    // Once motion evidence disappears, wait for a new measured pair before
    // predicting again; a speed restart cannot revive an old straight leg.
    if (!moving || turn_uncertain || std::abs(relative)>8.0F || (c.flags&2U))
      straight_=false;
    float target_x=measured_x, target_y=measured_y;
    // The existing freshness gate includes age at phone send + local
    // elapsed since receipt; no clock synchronization is assumed.
    // Prediction is absolute from the real anchor, never accumulated.
    const auto age=static_cast<std::uint64_t>(c.fix_age_ms)+now_ms-view.received_ms;
    if (straight_ && moving && !(c.flags&2U) &&
        !turn_uncertain && std::abs(relative)<=8.0F && age<=1500) {
      const float seconds=static_cast<float>(std::min<std::uint64_t>(age,350))/1000.0F;
      const float step=std::min(7.0F,speed*seconds)*8.0F;
      const float h=phone_heading*kRadians;
      target_x+=step*std::sin(h);target_y-=step*std::cos(h);
    }
    // Never invent a position outside the producer's safe envelope.
    if (!inside(s,target_x,target_y)) return boundary_failure(view);
    // Rational first-order followers avoid exp() at display cadence.
    // The fast position response and slower course/zoom follow are
    // deliberate initial tuning, not measured parity with legacy yet.
    const float ap=dt/(55.0F+dt);
    const float ah=dt/(160.0F+dt);
    const float az=dt/((c.scale_q12>scale_ ? 300.0F : 450.0F)+dt);
    x_+=(target_x-x_)*ap;
    y_+=(target_y-y_)*ap;
    // Gyro is already filtered; apply its relative correction without
    // a second low-pass delay. Smooth only the phone course component.
    heading_=normalize(heading_+delta(phone_heading,heading_)*ah);
    scale_+=(c.scale_q12-scale_)*az;
    if (!inside(s,x_,y_)) return boundary_failure(view);

    auto result=c;
    result.center={static_cast<std::int16_t>(std::lround(x_)),
                   static_cast<std::int16_t>(std::lround(y_))};
    const float displayed=normalize(heading_+relative);
    result.heading_cdeg=static_cast<std::uint16_t>(
        static_cast<unsigned>(std::lround(displayed*100.0F))%36000U);
    result.scale_q12=static_cast<std::uint16_t>(std::lround(scale_));
    result.fix_age_ms=static_cast<std::uint16_t>(age);
    return result;
  }

 private:
  static constexpr float kRadians=3.14159265358979323846F/180.0F;
  static bool valid_heading(float h) noexcept {
    return std::isfinite(h) && h>=0 && h<360;
  }
  static float normalize(float h) noexcept {
    // All inputs are bounded; one adjustment is sufficient.
    if(h<0) h+=360.0F;
    else if(h>=360.0F) h-=360.0F;
    return h;
  }
  static float delta(float target,float current) noexcept {
    float d=target-current;
    if(d>180.0F) d-=360.0F;
    else if(d<-180.0F) d+=360.0F;
    return d;
  }
  static bool inside(const ble::RenderScene& s,float x,float y) noexcept {
    return x>=s.min_x && x<=s.max_x && y>=s.min_y && y<=s.max_y;
  }
  std::optional<ble::RenderCamera> boundary_failure(const RenderSceneCache::View& v) noexcept {
    reset();blocked_=true;blocked_connection_=v.connection_generation;
    blocked_identity_=v.camera.identity;blocked_serial_=v.camera.camera_serial;
    return std::nullopt;
  }
  bool initialized_=false,straight_=false,blocked_=false;
  std::uint64_t blocked_connection_=0;
  std::uint32_t blocked_serial_=0;
  ble::RenderIdentity blocked_identity_{};
  ble::RenderIdentity identity_{};
  std::uint64_t connection_generation_=0,last_tick_ms_=0;
  std::uint32_t serial_=0;
  float x_=0,y_=0,heading_=0,scale_=0;
  float measured_x_=0,measured_y_=0,phone_heading_=0;
};
} // namespace moto::offload

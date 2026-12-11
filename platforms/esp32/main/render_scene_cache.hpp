#pragma once

#include <memory>
#include <mutex>
#include <optional>
#include <utility>
#include "moto/ble_protocol/ble_protocol.hpp"

// E2a isolated receiver. Not registered with PhoneNavBridge yet.
// One mutex protects publication and lifecycle. Renderer obtains an owned
// snapshot, never references into a mutable receive buffer. No LVGL or BLE
// callback under this lock. All timestamps are device monotonic milliseconds.
namespace moto::offload {
class RenderSceneCache {
 public:
  using Ack = ble::AckStatus;
  struct View {
    std::shared_ptr<const ble::RenderScene> scene;
    ble::RenderCamera camera;
    std::uint64_t received_ms;
    std::uint64_t connection_generation;
  };

  void connect(std::uint32_t session, bool negotiated, bool enabled,
               bool perspective_enabled=false) {
    std::lock_guard<std::mutex> lock(mutex_);
    clear_locked();
    ++connection_generation_;
    session_=session;
    enabled_=session!=0 && negotiated && enabled;
    perspective_enabled_=enabled_ && perspective_enabled;
  }

  void disconnect() { connect(0,false,false); }

  // Called on every authoritative legacy navigation update, even if no
  // offload packet arrives. Invalidating does not rewind epoch/serial.
  void navigation(const ble::NavigationSnapshot& s) {
    std::lock_guard<std::mutex> lock(mutex_);
    const bool usable=s.state==ble::NavigationState::Navigating &&
        (s.flags & ble::NavigationHasDestination) &&
        (s.flags & ble::NavigationHasFix) &&
        (s.flags & ble::NavigationHasRouteView) &&
        !(s.flags & (ble::NavigationGnssStale | ble::NavigationOffRoute |
                     ble::NavigationRouteRequestInFlight)) &&
        s.route_token!=0;
    if (!usable || !nav_valid_ || token_!=s.route_token ||
        generation_!=s.route_generation) {
      scene_.reset();
      camera_.reset();
      // Require a new epoch after route/lifecycle invalidation, even if
      // the same route identity later becomes valid again.
      epoch_armed_=false;
    }
    nav_valid_=usable;
    token_=s.route_token;
    generation_=s.route_generation;
  }

  Ack reset(const ble::RenderReset& r) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!enabled_) return Ack::Unsupported;
    if (r.session_id!=session_ || !r.stream_epoch || r.reason>4)
      return Ack::InvalidState;
    if (r.stream_epoch==epoch_) {
      return (epoch_armed_ || r.reason==0) && !revision_ && last_reset_ && *last_reset_==r
          ? Ack::Ok : Ack::InvalidState;
    }
    if (r.stream_epoch<epoch_) return Ack::InvalidState;
    epoch_=r.stream_epoch;
    revision_=0; serial_=0; epoch_armed_=nav_valid_ && r.reason!=0;
    last_reset_=r;
    scene_.reset(); camera_.reset();
    return Ack::Ok;
  }

  // Input comes from the fully decoded message. Revalidate at this public
  // boundary so direct native callers cannot bypass structural limits.
  // Move staging vectors into the cache; no partial scene becomes visible.
  Ack scene(ble::RenderScene value) {
    if (!ble::encode_message(ble::Message{value}).ok()) return Ack::Failed;
    std::lock_guard<std::mutex> lock(mutex_);
    if (!enabled_) return Ack::Unsupported;
    if (!matches_locked(value.identity) || value.mode!=1 ||
        value.route.size()<2) return Ack::InvalidState;
    const auto rev=value.identity.scene_revision;
    if (rev<=revision_) {
      return rev==revision_ && scene_ && *scene_==value
          ? Ack::Ok : Ack::InvalidState;
    }
    revision_=rev;
    scene_=std::make_shared<const ble::RenderScene>(std::move(value));
    camera_.reset();
    return Ack::Ok;
  }

  Ack camera(const ble::RenderCamera& value, std::uint64_t now_ms) {
    const bool valid=value.identity.scene_revision!=0 && value.camera_serial!=0 &&
        value.fix_age_ms<=1500 && value.heading_cdeg<36000 && value.scale_q12>0 &&
        value.scale_q12<=16384 && value.anchor_x_q4<=7440 && value.anchor_y_q4<=7440 &&
        (value.flags==1 || value.flags==3);
    std::lock_guard<std::mutex> lock(mutex_);
    if (!enabled_) return Ack::Unsupported;
    if (!matches_locked(value.identity) || !scene_ ||
        !(scene_->identity==value.identity) || value.camera_serial<=serial_)
      return Ack::InvalidState;
    // A newer matching but unsupported/outside camera must not leave the
    // old scene visible. Reserve its serial against delayed packets.
    serial_=value.camera_serial;
    const bool perspective_ok=value.perspective_percent==0 ||
        (perspective_enabled_ && (value.perspective_percent==200 || value.perspective_percent==250));
    if (!valid || !perspective_ok || value.center.x<scene_->min_x ||
        value.center.x>scene_->max_x || value.center.y<scene_->min_y ||
        value.center.y>scene_->max_y) {
      camera_.reset();
      return Ack::InvalidState;
    }
    camera_=value;
    received_ms_=now_ms;
    return Ack::Ok;
  }

  // Retain immutable shared ownership; no per-frame vector copies.
  // Caller must still validate publication at LVGL handoff.
  std::optional<View> view(std::uint64_t now_ms) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!enabled_ || !scene_ || !camera_ || !matches_locked(scene_->identity))
      return std::nullopt;
    if (now_ms<received_ms_ ||
        now_ms-received_ms_>1500U-camera_->fix_age_ms) {
      camera_.reset();
      return std::nullopt;
    }
    return View{scene_,*camera_,received_ms_,connection_generation_};
  }

  // Lightweight recheck for an owned render candidate. Integration must
  // serialize final publication with lifecycle invalidations; this alone
  // is not a lock spanning LVGL application.
  bool current(const View& v, std::uint64_t now_ms) {
    std::lock_guard<std::mutex> lock(mutex_);
    return enabled_ && scene_ && camera_ && matches_locked(scene_->identity) &&
        scene_==v.scene && connection_generation_==v.connection_generation &&
        *camera_==v.camera &&
        received_ms_==v.received_ms && now_ms>=received_ms_ &&
        now_ms-received_ms_<=1500U-camera_->fix_age_ms;
  }

 private:
  bool matches_locked(const ble::RenderIdentity& i) const {
    return enabled_ && nav_valid_ && epoch_armed_ &&
        i.session_id==session_ && i.stream_epoch==epoch_ &&
        i.route_token==token_ && i.route_generation==generation_;
  }
  void clear_locked() {
    enabled_=false;perspective_enabled_=false;nav_valid_=false;epoch_armed_=false;
    session_=epoch_=revision_=serial_=token_=generation_=0;
    received_ms_=0;
    scene_.reset();camera_.reset();last_reset_.reset();
  }
  std::mutex mutex_;
  bool enabled_=false,perspective_enabled_=false,nav_valid_=false,epoch_armed_=false;
  std::uint32_t session_=0,epoch_=0,revision_=0,serial_=0,token_=0,generation_=0;
  std::uint64_t received_ms_=0;
  std::optional<ble::RenderReset> last_reset_;
  std::shared_ptr<const ble::RenderScene> scene_;
  std::uint64_t connection_generation_=0;
  std::optional<ble::RenderCamera> camera_;
};
} // namespace moto::offload

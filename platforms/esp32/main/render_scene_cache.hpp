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
  // Diagnostic distinction only; no relaxation of the freshness gate.
  enum class ViewStatus : std::int32_t {
    Ready=0, Disabled=1, NavigationInvalid=2, EpochUnarmed=3,
    NoScene=4, AwaitingCamera=5, Expired=6, ClockInvalid=7
  };
  struct View {
    std::shared_ptr<const ble::RenderScene> scene;
    ble::RenderCamera camera;
    std::uint64_t received_ms;
    std::uint64_t connection_generation;
  };

  void connect(std::uint32_t session, bool negotiated, bool enabled,
               bool perspective_enabled=false, bool road_reuse=false) {
    std::lock_guard<std::mutex> lock(mutex_);
    clear_locked();
    ++connection_generation_;
    session_=session;
    enabled_=session!=0 && negotiated && enabled;
    perspective_enabled_=enabled_ && perspective_enabled;
    road_reuse_=enabled_ && road_reuse;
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
      published_scene_.reset();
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
    scene_.reset(); published_scene_.reset(); camera_.reset();
    return Ack::Ok;
  }

  // Input comes from the fully decoded message. Revalidate at this public
  // boundary so direct native callers cannot bypass structural limits.
  // Move staging vectors into the cache; no partial scene becomes visible.
  Ack scene(ble::RenderScene value) {
    if (!ble::encode_message(ble::Message{value}).ok()) return Ack::Failed;
    std::lock_guard<std::mutex> lock(mutex_);
    if (!enabled_) return Ack::Unsupported;
    if (!matches_locked(value.identity) || value.route.size()<2) return Ack::InvalidState;
    const auto rev=value.identity.scene_revision;
    if (value.mode==3) {
      // Implicit base is exactly revision N-1; a retry of N is allowed
      // only if its reconstructed full content equals the committed N.
      if (!road_reuse_ || !scene_ || scene_->roads.empty() ||
          !(rev==revision_ || (rev>revision_ && rev-revision_==1)) ||
          value.min_x!=scene_->min_x || value.min_y!=scene_->min_y ||
          value.max_x!=scene_->max_x || value.max_y!=scene_->max_y)
        return Ack::InvalidState;
      value.mode=1;
      value.roads=scene_->roads; value.spans=scene_->spans;
    } else if (value.mode!=1) return Ack::InvalidState;
    if (rev<=revision_) {
      return rev==revision_ && scene_ && *scene_==value
          ? Ack::Ok : Ack::InvalidState;
    }
    revision_=rev;
    scene_=std::make_shared<const ble::RenderScene>(std::move(value));
    // In the negotiated parity/road-reuse stream, accepting a scene only
    // stages the new revision. Publish it together with its first valid
    // camera. The old pair may still be compared against legacy until then;
    // its original freshness budget is never extended by scene reception.
    if (!road_reuse_) {
      published_scene_.reset();camera_.reset();
      camera_absent_reason_=ViewStatus::AwaitingCamera;
    } else if (!camera_) {
      camera_absent_reason_=ViewStatus::AwaitingCamera;
    }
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
      camera_.reset();published_scene_.reset();
      camera_absent_reason_=ViewStatus::AwaitingCamera;
      return Ack::InvalidState;
    }
    published_scene_=scene_;
    camera_=value;
    camera_absent_reason_=ViewStatus::AwaitingCamera;
    received_ms_=now_ms;
    return Ack::Ok;
  }

  // Retain immutable shared ownership; no per-frame vector copies.
  // Caller must still validate publication at LVGL handoff.
  std::optional<View> view(std::uint64_t now_ms, ViewStatus* status=nullptr) {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto unavailable=[&](ViewStatus why) -> std::optional<View> {
      if (status) *status=why;
      return std::nullopt;
    };
    if (!enabled_) return unavailable(ViewStatus::Disabled);
    if (!nav_valid_) return unavailable(ViewStatus::NavigationInvalid);
    if (!epoch_armed_) return unavailable(ViewStatus::EpochUnarmed);
    if (!scene_ || !matches_locked(scene_->identity)) return unavailable(ViewStatus::NoScene);
    if (!camera_ || !published_scene_ || !matches_locked(published_scene_->identity) ||
        !(published_scene_->identity==camera_->identity)) return unavailable(camera_absent_reason_);
    if (now_ms<received_ms_ ||
        now_ms-received_ms_>1500U-camera_->fix_age_ms) {
      camera_absent_reason_=now_ms<received_ms_ ? ViewStatus::ClockInvalid : ViewStatus::Expired;
      camera_.reset();published_scene_.reset();
      return unavailable(camera_absent_reason_);
    }
    if (status) *status=ViewStatus::Ready;
    return View{published_scene_,*camera_,received_ms_,connection_generation_};
  }

  // Lightweight recheck for an owned render candidate. Integration must
  // serialize final publication with lifecycle invalidations; this alone
  // is not a lock spanning LVGL application.
  enum class CurrentStatus : std::int32_t {
    Ready=0, Invalid=11, SceneChanged=12, CameraChanged=13,
    ClockInvalid=14, Expired=15
  };
  CurrentStatus current_status(const View& v, std::uint64_t now_ms) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!enabled_ || !published_scene_ || !camera_ ||
        !matches_locked(published_scene_->identity) || !(published_scene_->identity==camera_->identity))
      return CurrentStatus::Invalid;
    if (published_scene_!=v.scene || connection_generation_!=v.connection_generation)
      return CurrentStatus::SceneChanged;
    if (!(*camera_==v.camera) || received_ms_!=v.received_ms)
      return CurrentStatus::CameraChanged;
    if (now_ms<received_ms_) return CurrentStatus::ClockInvalid;
    if (now_ms-received_ms_>1500U-camera_->fix_age_ms)
      return CurrentStatus::Expired;
    return CurrentStatus::Ready;
  }
  bool current(const View& v, std::uint64_t now_ms) {
    return current_status(v,now_ms)==CurrentStatus::Ready;
  }

 private:
  bool matches_locked(const ble::RenderIdentity& i) const {
    return enabled_ && nav_valid_ && epoch_armed_ &&
        i.session_id==session_ && i.stream_epoch==epoch_ &&
        i.route_token==token_ && i.route_generation==generation_;
  }
  void clear_locked() {
    enabled_=false;perspective_enabled_=false;road_reuse_=false;nav_valid_=false;epoch_armed_=false;
    session_=epoch_=revision_=serial_=token_=generation_=0;
    received_ms_=0;
    camera_absent_reason_=ViewStatus::AwaitingCamera;
    scene_.reset();published_scene_.reset();camera_.reset();last_reset_.reset();
  }
  std::mutex mutex_;
  bool enabled_=false,perspective_enabled_=false,road_reuse_=false,nav_valid_=false,epoch_armed_=false;
  std::uint32_t session_=0,epoch_=0,revision_=0,serial_=0,token_=0,generation_=0;
  std::uint64_t received_ms_=0;
  std::optional<ble::RenderReset> last_reset_;
  // Accepted scene is the ACK/reuse base; published scene is the immutable
  // geometry paired with the current camera. At most two cache-owned scenes.
  std::shared_ptr<const ble::RenderScene> scene_,published_scene_;
  std::uint64_t connection_generation_=0;
  std::optional<ble::RenderCamera> camera_;
  ViewStatus camera_absent_reason_=ViewStatus::AwaitingCamera;
};
} // namespace moto::offload

#pragma once

#include <array>
#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>

#include "moto/ble_protocol/ble_protocol.hpp"
#include "moto_nav_presenter.hpp"
#include "motion_heading_fusion.hpp"
#include "map_origin_predictor.hpp"
#include "turn_assist_heading_policy.hpp"
#if defined(MOTO_ESP_RENDER_SHADOW)
#include "render_scene_cache.hpp"
#include "render_local_motion.hpp"
#include "render_local_2d.hpp"
#include "render_parity_diagnostics.hpp"
#if defined(MOTO_ESP_LIVE_PROTECTED)
#include "render_live_protected.hpp"
#endif
#ifdef ESP_PLATFORM
#if defined(MOTO_ESP_REPLAY_PARITY)
#include "render_replay_parity.hpp"
#endif
#endif
#endif

#ifdef ESP_PLATFORM
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#endif

class PhoneNavBridge {
 public:
  using SendCallback = bool (*)(const moto::ble::Message& message,
                                std::uint8_t frame_flags,
                                void* context);

  explicit PhoneNavBridge(moto::nav::NavPresenter& presenter);

  void set_sender(SendCallback callback, void* context) noexcept;
  void install_ui_callbacks();
  // Starts the sole background owner of NavPresenter and all LVGL writes.
  // BLE/IMU callbacks only retain state and signal this low-priority task.
  bool start_renderer();
#ifndef ESP_PLATFORM
  // Deterministic pump for native tests. Production firmware always uses the
  // task created by start_renderer().
  bool render_pending_for_test();
#if defined(MOTO_ESP_RENDER_SHADOW)
  bool parity_applied_for_test() const noexcept { return render_trial_applied_; }
  std::uint64_t route_content_serial_for_test() const noexcept { return route_content_serial_; }
  std::uint32_t geometry_sequence_for_test() const noexcept { return geometry_sequence_; }
#endif
#endif
  void on_link_state(bool active);
  bool has_ever_connected() const noexcept {
    return power_ever_connected_.load(std::memory_order_relaxed);
  }
  bool phone_connected() const noexcept {
    return power_connected_.load(std::memory_order_acquire);
  }
  std::uint8_t coffee_timeout_minutes() const noexcept {
    return coffee_timeout_minutes_.load(std::memory_order_relaxed);
  }
  bool voluntary_close() const noexcept {
    return power_voluntary_close_.load(std::memory_order_relaxed);
  }
  bool phone_arrived() const noexcept {
    return power_arrived_.load(std::memory_order_relaxed);
  }
  void on_imu_sample(float heading_rate_dps, std::uint64_t sample_ms);
  void update_motion_tick();
  void service_diagnostics(std::uint64_t now_ms);
  moto::ble::AckStatus on_message(
      const moto::ble::ReassembledMessage& message);

 private:
  struct GeometryAssembly {
    bool active = false;
    bool complete = false;
    std::uint32_t route_token = 0;
    std::uint32_t route_generation = 0;
    std::uint16_t chunk_count = 0;
    std::uint16_t next_chunk = 0;
    std::uint16_t total_point_count = 0;
    std::uint16_t point_count = 0;
    std::uint8_t waypoint_marker_count = 0;
    std::array<moto::nav::Gcj02Point, moto::nav::kWaypointMarkerCapacity> waypoint_markers{};
    std::array<std::uint8_t, moto::nav::kWaypointMarkerCapacity> waypoint_marker_indices{};
    moto::ble::GeoPointE6 origin_e6{};
    moto::nav::Gcj02Point origin{};
    std::array<moto::nav::Gcj02Point,
               moto::nav::kRouteViewPointCapacity>
        points{};
  };

  static void waypoint_skip_command(void* context);

  void consume_navigation(const moto::ble::NavigationSnapshot& input);
  moto::ble::AckStatus consume_geometry(
      const moto::ble::RouteGeometry& input);
  void consume_traffic(const moto::ble::TrafficDeviation& input);
  moto::ble::AckStatus consume_speed_alert(const moto::ble::SpeedAlert& input);
  moto::ble::AckStatus consume_map_scene(const moto::ble::MapScene& input);
  // Requires state_mutex_. This helper never calls LVGL or the BLE sender.
  void apply_geometry_locked(moto::nav::NavSnapshot& target);
  moto::nav::NavSnapshot& phone_snapshot_locked() noexcept;
  void present_navigation();
  void present_motion();
  void request_render(std::uint32_t flags) noexcept;
  // True only when a pending map update actually reached LVGL.
  bool render_pending();
#ifdef ESP_PLATFORM
  static void render_task(void* context);
  void run_renderer();
#endif
  void send_device_command(moto::ble::DeviceCommand command);

  moto::nav::NavPresenter& presenter_;
  moto::nav::NavSnapshot snapshot_{};
  // Only the render task writes these retained copies. They let state_mutex_
  // be released before waiting for LVGL or running the relatively expensive
  // road/building projection.
  moto::nav::NavSnapshot render_snapshot_{};
  GeometryAssembly geometry_{};
#if defined(MOTO_ESP_RENDER_SHADOW)
  // Last completed ordered route content, independent of GPS anchor refresh.
  GeometryAssembly geometry_content_{};
  std::uint64_t route_content_serial_=0,render_route_content_serial_=0;
  void update_route_content_locked();
#endif
  // Geometry arrivals are sparse GPS anchors; the renderer interpolates
  // position at IMU/display cadence without sending extra BLE frames.
  std::uint32_t geometry_sequence_ = 0;
  std::uint32_t render_geometry_sequence_ = 0;
  MapOriginPredictor map_origin_predictor_{};
  TurnAssistHeadingPolicy turn_assist_policy_{};
  std::string turn_assist_route_id_{};
  std::uint32_t turn_assist_route_generation_ = 0;
  SendCallback sender_ = nullptr;
  void* sender_context_ = nullptr;
  // BLE decoding runs on moto_ble_rx while touch callbacks run on the LVGL
  // worker. Protect every access to the shared navigation/session/command
  // state, and release this mutex before calling LVGL or the BLE sender.
  mutable std::mutex state_mutex_;
  std::uint32_t phone_session_id_ = 0;
#if defined(MOTO_ESP_RENDER_SHADOW)
  // Shadow bit19 never feeds LVGL. Separately negotiated bit20 allows
  // a frame-by-frame parity trial, not autonomous offload. State mutex
  // precedes cache mutex, never the reverse.
  moto::offload::RenderSceneCache render_shadow_;
  bool render_shadow_starting_=false,render_shadow_ready_=false;
  bool render_trial_starting_=false,render_trial_ready_=false;
  bool render_road_reuse_starting_=false;
  // Render-task owned scratch. Strings retain presenter's lifetime.
  moto_ui_state_t render_trial_ui_{};
  bool render_trial_applied_=false;
#ifdef ESP_PLATFORM
  std::uint64_t render_trial_log_ms_=0;
  unsigned render_trial_accepted_=0,render_trial_fallback_=0;
#endif
  // MapScene basis is captured under state_mutex_ with its revision, then
  // copied alongside the render snapshot. Never transmitted or logged.
  moto::offload::LegacyMapBasis legacy_map_basis_{},render_map_basis_{};
  std::uint64_t map_geometry_serial_=0,render_map_geometry_serial_=0;
  moto::offload::AlignedGeometryMemo render_geometry_memo_;
#if defined(MOTO_ESP_LIVE_PROTECTED)
  moto::offload::LiveRenderProtection live_protection_;
#endif
  std::uint64_t render_shadow_log_ms_=0;
  // References guarded by state_mutex_; motion follower and telemetry are
  // owned by the renderer only, not the RX or IMU tasks.
  moto::offload::LocalCameraMotion::MotionInput render_shadow_input_{};
  std::uint64_t render_shadow_anchor_generation_=0;
  moto::offload::LocalCameraMotion render_shadow_motion_{};
#ifdef ESP_PLATFORM
  std::uint64_t render_shadow_probe_start_=0,render_shadow_probe_total_=0;
  unsigned render_shadow_probe_frames_=0;
  std::uint32_t render_shadow_probe_checksum_=0;
#endif
#endif
  std::uint64_t speed_alert_received_ms_ = 0;
  std::uint16_t next_command_id_ = 1;
  std::atomic<bool> display_profile_query_pending_{false};
  bool link_active_ = false;
  std::atomic<bool> power_ever_connected_{false};
  std::atomic<bool> power_connected_{false};
  std::atomic<bool> power_arrived_{false};
  std::atomic<bool> power_voluntary_close_{false};
  std::atomic<std::uint8_t> coffee_timeout_minutes_{10};
  moto_ui_phone_connection_t ui_phone_connection_ = MOTO_UI_PHONE_OFFLINE;
  moto_ui_phone_connection_t render_phone_connection_ =
      MOTO_UI_PHONE_OFFLINE;
  // BLE instruction control marker, copied to the single LVGL render task.
  std::uint8_t waypoint_seen_index_ = 0;
  std::uint8_t waypoint_pending_index_ = 0;
  std::uint8_t waypoint_pending_total_ = 0;
  bool waypoint_clear_pending_ = false;
  std::uint8_t render_waypoint_index_ = 0;
  std::uint8_t render_waypoint_total_ = 0;
  bool render_waypoint_clear_ = false;
  enum RenderFlag : std::uint32_t {
    RenderNavigation = 1U << 0U,
    RenderMotion = 1U << 1U,
  };
  std::atomic<std::uint32_t> pending_render_flags_{0};
#ifdef ESP_PLATFORM
  std::atomic<TaskHandle_t> render_task_handle_{nullptr};
  // Motion clock owns phase time; state_mutex_ protects phase and snapshot.
  int auto_bench_phase_ = -1;
  std::uint64_t auto_bench_start_ms_ = 0;
  void update_auto_benchmark();
#if defined(MOTO_ESP_BENCH_REPLAY)
  void update_replay_benchmark();
  std::uint32_t replay_cursor_ = 0;
  std::uint32_t replay_max_late_ms_ = 0;
  std::uint32_t replay_late_over_100_ = 0;
  std::uint32_t replay_max_batch_ = 0;
#if defined(MOTO_ESP_REPLAY_PARITY)
  // Playback task writes recorded age under state_mutex_; renderer owns adapter.
  std::uint16_t replay_fix_age_=65535,render_replay_fix_age_=65535;
  std::uint32_t render_replay_token_=0;
  moto::offload::ReplayParityAdapter replay_parity_{};
  std::uint64_t replay_parity_log_ms_=0;
#endif
#endif
#endif
  MotionHeadingFusion heading_fusion_;
  float last_anchored_phone_heading_deg_ = -1.0F;
  std::uint64_t last_phone_anchor_ms_ = 0;
  std::uint64_t last_motion_present_ms_ = 0;
  std::uint64_t last_diagnostic_send_ms_ = 0;
  moto::ble::DiagnosticBatch pending_diagnostic_batch_{};
  std::uint32_t diagnostic_generation_=0,diagnostic_sent_=0,diagnostic_deferred_=0;
  std::uint64_t last_diagnostic_report_ms_=0;
};

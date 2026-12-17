#include "phone_nav_bridge.h"
#include "motion_render_pacing.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <type_traits>
#include <utility>

#include "board_port.h"
#include "esp_log.h"
#include "moto_diagnostics.h"
#include "esp_timer.h"
#ifdef ESP_PLATFORM
#include "esp_heap_caps.h"
#include "esp_system.h"
#include "auto_benchmark_policy.hpp"
#if defined(MOTO_ESP_BENCH_REPLAY)
#include "moto_replay.generated.hpp"
#endif
#include "freertos/idf_additions.h"
#include "sdkconfig.h"
#endif
#include "moto_nav_ui.h"

namespace {
constexpr char kTag[] = "phone_nav";
void clear_road_context(moto::nav::NavSnapshot& output) {
  output.has_road_context = false;
  output.road_context_point_count = 0;
  output.road_context_polyline_count = 0;
}

void clear_map_context(moto::nav::NavSnapshot& output) {
  clear_road_context(output);
  output.map_scene_revision = 0;
}

moto::nav::RoadContextClass map_road_class(
    moto::ble::MapRoadClass road_class) {
  return static_cast<moto::nav::RoadContextClass>(road_class);
}

moto::nav::NavState map_state(moto::ble::NavigationState state) {
  using In = moto::ble::NavigationState;
  using Out = moto::nav::NavState;
  switch (state) {
    case In::Idle: return Out::Idle;
    case In::Acquiring: return Out::Acquiring;
    case In::Planning: return Out::Planning;
    case In::Navigating: return Out::Navigating;
    case In::Rerouting: return Out::Rerouting;
    case In::Arrived: return Out::Arrived;
  }
  return Out::Idle;
}

moto::nav::NetworkState map_network(moto::ble::NetworkState state) {
  using In = moto::ble::NetworkState;
  using Out = moto::nav::NetworkState;
  switch (state) {
    case In::Offline: return Out::Offline;
    case In::Connecting: return Out::Connecting;
    case In::Online: return Out::Online;
  }
  return Out::Offline;
}

moto::nav::ManeuverType map_maneuver(moto::ble::Maneuver maneuver) {
  using In = moto::ble::Maneuver;
  using Out = moto::nav::ManeuverType;
  switch (maneuver) {
    case In::Continue: return Out::Continue;
    case In::SlightLeft: return Out::SlightLeft;
    case In::Left: return Out::Left;
    case In::SharpLeft: return Out::SharpLeft;
    case In::UTurnLeft: return Out::UTurnLeft;
    case In::SlightRight: return Out::SlightRight;
    case In::Right: return Out::Right;
    case In::SharpRight: return Out::SharpRight;
    case In::UTurnRight: return Out::UTurnRight;
    case In::Roundabout: return Out::Roundabout;
    case In::Exit: return Out::Exit;
    case In::Arrive: return Out::Arrive;
    case In::Unknown: return Out::Unknown;
  }
  return Out::Unknown;
}

moto::nav::TrafficLevel map_traffic(moto::ble::TrafficLevel level) {
  using In = moto::ble::TrafficLevel;
  using Out = moto::nav::TrafficLevel;
  switch (level) {
    case In::FreeFlow: return Out::FreeFlow;
    case In::Slow: return Out::Slow;
    case In::Congested: return Out::Congested;
    case In::Severe: return Out::Severe;
    case In::Unknown: return Out::Unknown;
  }
  return Out::Unknown;
}

std::uint64_t monotonic_ms() {
  return static_cast<std::uint64_t>(esp_timer_get_time()) / 1'000U;
}

bool has_flag(std::uint16_t flags, moto::ble::NavigationFlag flag) {
  return (flags & static_cast<std::uint16_t>(flag)) != 0U;
}
}  // namespace

PhoneNavBridge::PhoneNavBridge(moto::nav::NavPresenter& presenter)
    : presenter_(presenter) {}

void PhoneNavBridge::set_sender(SendCallback callback,
                                void* context) noexcept {
  const std::lock_guard<std::mutex> lock(state_mutex_);
  sender_ = callback;
  sender_context_ = context;
}

void PhoneNavBridge::install_ui_callbacks() {
  moto_nav_ui_set_waypoint_skip_callback(waypoint_skip_command, this);
}

bool PhoneNavBridge::start_renderer() {
#ifdef ESP_PLATFORM
  if (render_task_handle_.load(std::memory_order_acquire) != nullptr) {
    return true;
  }
  TaskHandle_t created = nullptr;
  ESP_LOGI(kTag, "Before renderer: internal free=%lu largest=%lu",
           static_cast<unsigned long>(heap_caps_get_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)),
           static_cast<unsigned long>(heap_caps_get_largest_free_block(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)));
  // L5B: affinity only. Alternate (non-dual-core) profiles stay unpinned.
#ifndef MOTO_ESP_NAV_PRODUCER_CORE
#define MOTO_ESP_NAV_PRODUCER_CORE 0
#endif
  static_assert(MOTO_ESP_NAV_PRODUCER_CORE == 0 || MOTO_ESP_NAV_PRODUCER_CORE == 1,
                "supported NAV producer core");
  const BaseType_t render_core = board_port_display_profile_dual_core()
      ? MOTO_ESP_NAV_PRODUCER_CORE : tskNO_AFFINITY;
#if CONFIG_FREERTOS_TASK_CREATE_ALLOW_EXT_MEM
  const BaseType_t created_ok = xTaskCreatePinnedToCoreWithCaps(
      render_task, "moto_ui_render", 8'192, this, 2, &created, render_core,
      MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
#else
  const BaseType_t created_ok = xTaskCreatePinnedToCore(
      render_task, "moto_ui_render", 8'192, this, 2, &created, render_core);
#endif
  if (created_ok != pdPASS) {
    ESP_LOGE(kTag,
             "could not start coalescing UI renderer: internal free=%lu largest=%lu; "
             "PSRAM free=%lu largest=%lu; external task stacks=%d",
             static_cast<unsigned long>(heap_caps_get_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)),
             static_cast<unsigned long>(heap_caps_get_largest_free_block(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)),
             static_cast<unsigned long>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)),
             static_cast<unsigned long>(heap_caps_get_largest_free_block(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)),
             static_cast<int>(CONFIG_FREERTOS_TASK_CREATE_ALLOW_EXT_MEM));
    return false;
  }
  ESP_LOGI(kTag, "UI renderer task created (%s stack)",
#if CONFIG_FREERTOS_TASK_CREATE_ALLOW_EXT_MEM
           "PSRAM"
#else
           "internal"
#endif
  );
  ESP_LOGI(kTag, "NAV_RENDER_AFFINITY requested_core=%d dual_core=%d priority=2",
           static_cast<int>(render_core), board_port_display_profile_dual_core());
  render_task_handle_.store(created, std::memory_order_release);
  // Also covers a render request submitted between task creation and handle
  // publication.
  xTaskNotifyGive(created);
#endif
  return true;
}

#ifndef ESP_PLATFORM
bool PhoneNavBridge::render_pending_for_test() {
  return render_pending();
}
#endif

void PhoneNavBridge::on_link_state(bool active) {
#ifdef ESP_PLATFORM
  if (board_port_display_profile_auto_bench()) return;
#endif
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    if (link_active_ == active) {
      return;
    }
    link_active_ = active;
    // A physical link or partial handshake is not a resumed phone session.
    // Preserve the departure/Closing countdown until an actual Ready arrives.
    if (!active) {
      power_connected_.store(false, std::memory_order_release);
      power_arrived_.store(false, std::memory_order_relaxed);
    }
    if (!active) moto_diag_set_mode(0);
    ui_phone_connection_ = active ? MOTO_UI_PHONE_CONNECTING
                                  : MOTO_UI_PHONE_OFFLINE;
    auto& phone_snapshot = phone_snapshot_locked();
    if (active) {
      phone_snapshot.network = moto::nav::NetworkState::Connecting;
    } else {
      phone_session_id_ = 0;
#if defined(MOTO_ESP_RENDER_SHADOW)
      render_shadow_.disconnect();
      render_shadow_starting_=render_shadow_ready_=false;
      render_trial_starting_=render_trial_ready_=false;
      render_shadow_log_ms_=0;
      legacy_map_basis_={};
      ++map_geometry_serial_;
      render_shadow_input_={};
      ++render_shadow_anchor_generation_;
#endif
      phone_snapshot.has_speed_alert = false;
      speed_alert_received_ms_ = 0;
      waypoint_seen_index_ = 0;
      waypoint_pending_index_ = 0;
      waypoint_pending_total_ = 0;
      waypoint_clear_pending_ = true;
      // A lost BLE session must not leave a previous turn instruction active.
      // Reconnecting will populate a fresh navigation snapshot and geometry.
      phone_snapshot.state = moto::nav::NavState::Idle;
      phone_snapshot.network = moto::nav::NetworkState::Offline;
      phone_snapshot.has_destination = false;
      phone_snapshot.route_id.clear();
      phone_snapshot.route_generation = 0;
      phone_snapshot.route_progress_m = 0.0;
      phone_snapshot.total_distance_m = 0.0;
      phone_snapshot.remaining_distance_m = 0.0;
      phone_snapshot.remaining_duration_s = 0;
      phone_snapshot.has_next_maneuver = false;
      phone_snapshot.next_maneuver = {};
      phone_snapshot.distance_to_next_maneuver_m = 0.0;
      phone_snapshot.gnss_stale = true;
      phone_snapshot.has_usable_fix = false;
      phone_snapshot.last_fix_ms = 0;
      phone_snapshot.off_route = false;
      phone_snapshot.route_request_in_flight = false;
      phone_snapshot.traffic_request_in_flight = false;
      phone_snapshot.speed_mps = 0.0F;
      geometry_ = {};
#if defined(MOTO_ESP_RENDER_SHADOW)
      geometry_content_={}; ++route_content_serial_;
#endif
      phone_snapshot.has_route_view = false;
      phone_snapshot.route_view_point_count = 0;
      phone_snapshot.waypoint_marker_count = 0;
      phone_snapshot.has_pending_waypoints = false;
      clear_map_context(phone_snapshot);
      heading_fusion_.reset();
      last_phone_anchor_ms_ = 0;
      last_anchored_phone_heading_deg_ = -1.0F;
      last_motion_present_ms_ = 0;
    }
  }
#ifdef ESP_PLATFORM
  moto_diag_event(MotoDiagEvent::Link, active ? 1 : 0);
#endif
  // Disconnect only updates the navigation lifecycle.
  request_render(RenderNavigation);
}

void PhoneNavBridge::on_imu_sample(float heading_rate_dps,
                                   std::uint64_t sample_ms) {
#ifdef ESP_PLATFORM
  if (board_port_display_profile_auto_bench()) return;
#endif
  bool should_present = false;
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    bool stationary_bench = false;
#ifdef ESP_PLATFORM
    stationary_bench = board_port_display_profile_stationary_bench() &&
        snapshot_.state == moto::nav::NavState::Navigating;
#endif
    const bool heading_changed=heading_fusion_.integrate(heading_rate_dps,sample_ms,stationary_bench);
#if defined(MOTO_ESP_RENDER_SHADOW)
    if (render_shadow_ready_ && heading_fusion_.initialized() && std::isfinite(heading_rate_dps)) {
      const auto& prev=render_shadow_input_.latest;
      if (!prev || sample_ms>prev->sample_ms) {
        if (!prev || sample_ms-prev->sample_ms>160U) ++render_shadow_anchor_generation_;
        render_shadow_input_.latest=moto::offload::LocalCameraMotion::HeadingSample{
            heading_fusion_.heading_deg(),sample_ms,render_shadow_anchor_generation_};
      }
    }
#endif
    if (!heading_changed) return;
    snapshot_.heading_deg = heading_fusion_.heading_deg();
    // Keep QMI8658 at 125 Hz; only the presentation request cadence changes.
    // Preserve the nominal phase rather than rounding each interval to an
    // integer number of IMU samples. Pending requests still coalesce.
    constexpr auto period_ms = moto::nav::kMovingMotionPeriodMs;
    if (sample_ms >= last_motion_present_ms_ &&
        sample_ms - last_motion_present_ms_ >= period_ms &&
        snapshot_.has_route_view) {
      last_motion_present_ms_ +=
          ((sample_ms - last_motion_present_ms_) / period_ms) * period_ms;
      should_present = true;
    }
  }
  if (should_present) present_motion();
}

#ifdef ESP_PLATFORM
#if defined(MOTO_ESP_BENCH_REPLAY)
void PhoneNavBridge::update_replay_benchmark() {
  using namespace moto_road_replay;
  using namespace moto::nav;
  // Same one-shot boot token, motion task, display metrics and renderer as
  // Dense. No live IMU/BLE input; no JSON parse or serial I/O in measurement.
  constexpr int done_phase = moto_auto_benchmark::kPhaseCount;
  static_assert(events_count > 0 && duration_ms > 0 && duration_ms <= 1800000,
                "Invalid replay fixture duration");
  static_assert(sizeof(points) + sizeof(spans) + sizeof(routes) + sizeof(scenes) +
                sizeof(snapshots) + sizeof(events) <= 1024U * 1024U,
                "Replay fixture exceeds XIP memory budget");
  const auto now = monotonic_ms();
  if (auto_bench_phase_ == done_phase) {
    if (now - auto_bench_start_ms_ >= 1500U) {
      ESP_LOGI(kTag, "BENCH_DONE phases=1 replay=1; rebooting normal profile");
      esp_restart();
    }
    return;
  }
  if (auto_bench_phase_ < 0) {
    if (!board_port_lock(250)) return;
    board_port_benchmark_phase(0);
    board_port_unlock();
    ESP_LOGI(kTag, "REPLAY_BEGIN mode=%s hash=%s source_start_ms=%lu duration_ms=%lu events=%lu snapshots=%lu routes=%lu scenes=%lu fixture_bytes=%u",
        mode, hash, static_cast<unsigned long>(source_start_ms),
        static_cast<unsigned long>(duration_ms), static_cast<unsigned long>(events_count),
        static_cast<unsigned long>(snapshots_count), static_cast<unsigned long>(routes_count),
        static_cast<unsigned long>(scenes_count),
        static_cast<unsigned>(sizeof(points) + sizeof(spans) + sizeof(routes) +
                              sizeof(scenes) + sizeof(snapshots) + sizeof(events)));
#if defined(MOTO_ESP_REPLAY_PARITY)
    ESP_LOGI(kTag,"REPLAY_PARITY_BEGIN source=reconstructed pose=shared_esp32 imu=absent ble=absent basis=synthetic display=legacy");
#endif
    auto_bench_start_ms_ = monotonic_ms();
    {
      const std::lock_guard<std::mutex> lock(state_mutex_);
      auto_bench_phase_ = 0;
      ui_phone_connection_ = MOTO_UI_PHONE_ONLINE;
    }
  }
  const auto elapsed = monotonic_ms() - auto_bench_start_ms_;
  const auto due_ms = std::min<std::uint64_t>(elapsed, duration_ms);
  bool navigation = false;
  bool motion = false;
  std::uint32_t batch = 0;
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    auto& target = snapshot_;
    while (replay_cursor_ < events_count && events[replay_cursor_].ms <= due_ms) {
      const auto& e = events[replay_cursor_++];
      ++batch;
      const auto late = static_cast<std::uint32_t>(elapsed - e.ms);
      replay_max_late_ms_ = std::max(replay_max_late_ms_, late);
      if (late > 100) ++replay_late_over_100_;
      if (e.kind == 0) {
        const auto& r = routes[e.index];
        // Atomic completed route window, equivalent to the geometry assembly
        // result. Preserve the recorded origin (not raw GPS lat/lon).
        geometry_.complete = true;
        geometry_.active = false;
        geometry_.route_token = r.token;
        geometry_.route_generation = r.generation;
        geometry_.point_count = static_cast<std::uint16_t>(r.count);
        geometry_.waypoint_marker_count = 0; // not in replay-v1 route events
        geometry_.origin = {r.lat / 1000000.0, r.lon / 1000000.0};
        for (std::uint32_t i = 0; i < r.count; ++i) {
          const auto& p = points[r.first + i];
          geometry_.points[i] = {p.lat / 1000000.0, p.lon / 1000000.0};
        }
        ++geometry_sequence_;
#if defined(MOTO_ESP_RENDER_SHADOW)
        update_route_content_locked();
#endif
        apply_geometry_locked(target);
        // Production geometry waits for its matching snapshot to redraw.
      } else if (e.kind == 1) {
        const auto& s = scenes[e.index];
        for (std::uint32_t i = 0; i < s.points; ++i) {
          const auto& p = points[s.first_point + i];
          target.road_context_points[i] = {p.lat / 1000000.0, p.lon / 1000000.0};
        }
        for (std::uint32_t i = 0; i < s.spans; ++i) {
          const auto& p = spans[s.first_span + i];
          target.road_context_polylines[i] = {
              p.first, p.count, static_cast<RoadContextClass>(p.road_class)};
        }
        target.road_context_point_count = static_cast<std::uint8_t>(s.points);
        target.road_context_polyline_count = static_cast<std::uint8_t>(s.spans);
        target.has_road_context = s.spans != 0;
        target.map_scene_revision = s.revision;
#if defined(MOTO_ESP_REPLAY_PARITY)
        ++map_geometry_serial_;
#endif
        navigation = true;
      } else if (e.kind == 2) {
        const auto& s = snapshots[e.index];
        target.state = static_cast<NavState>(s.state);
        target.network = static_cast<NetworkState>(s.network);
        target.has_destination = target.state != NavState::Idle &&
                                 target.state != NavState::Acquiring;
        // v1 records accepted GPS coordinates but not the complete BLE flags.
        target.has_usable_fix = true;
        target.gnss_stale = false;
        target.position = {s.lat, s.lon};
        target.heading_deg = s.heading; // recorded phone heading, not live gyro
        target.speed_mps = s.speed;
        target.horizontal_accuracy_m = s.accuracy;
        target.speed_limit_kph = s.limit;
        target.remaining_distance_m = s.remaining;
        target.total_distance_m = s.total;
        target.route_progress_m = s.progress;
        target.remaining_duration_s = s.duration;
        target.has_next_maneuver = s.has_turn != 0;
        target.next_maneuver = {};
        target.next_maneuver.type = static_cast<ManeuverType>(s.maneuver);
        target.next_maneuver.roundabout_exit = s.exit;
        target.next_maneuver.route_offset_m = static_cast<double>(s.progress) + s.turn;
        target.distance_to_next_maneuver_m = target.has_next_maneuver ? s.turn : 0;
        target.now_ms = monotonic_ms();
        target.last_fix_ms = target.now_ms;
#if defined(MOTO_ESP_REPLAY_PARITY)
        replay_fix_age_=s.fix_age_ms;
#endif
        char id[20]{};
        std::snprintf(id, sizeof(id), "ble-%08lx", static_cast<unsigned long>(s.token));
        target.route_id = id;
        target.route_generation = s.generation;
        apply_geometry_locked(target);
        if (target.state == NavState::Idle || target.state == NavState::Arrived) {
          waypoint_pending_index_ = waypoint_pending_total_ = 0;
          waypoint_clear_pending_ = true;
        }
        navigation = true;
      } else if (e.kind == 3) {
        waypoint_pending_index_ = static_cast<std::uint8_t>(e.index >> 8);
        waypoint_pending_total_ = static_cast<std::uint8_t>(e.index & 255U);
        navigation = true;
      }
    }
    motion = target.state == NavState::Navigating && target.has_route_view;
  }
  replay_max_batch_ = std::max(replay_max_batch_, batch);
  if (elapsed >= duration_ms) {
    // Close after all events have been submitted. The measured wall time
    // includes any final lock delay; never extend the recorded timeline.
    if (!board_port_lock(250)) return;
    board_port_benchmark_phase(-1);
    board_port_unlock();
    const auto actual_ms = monotonic_ms() - auto_bench_start_ms_;
    ESP_LOGI(kTag, "REPLAY_DONE hash=%s planned_ms=%lu actual_ms=%llu events=%lu/%lu max_late_ms=%lu late_over_100ms=%lu max_batch=%lu",
        hash, static_cast<unsigned long>(duration_ms), static_cast<unsigned long long>(actual_ms),
        static_cast<unsigned long>(replay_cursor_), static_cast<unsigned long>(events_count),
        static_cast<unsigned long>(replay_max_late_ms_), static_cast<unsigned long>(replay_late_over_100_),
        static_cast<unsigned long>(replay_max_batch_));
    {
      const std::lock_guard<std::mutex> lock(state_mutex_);
      auto_bench_phase_ = done_phase;
    }
    auto_bench_start_ms_ = monotonic_ms();
    request_render(RenderNavigation); // closes BENCH_NAV before reboot
    return;
  }
  if (navigation) request_render(RenderNavigation);
  else if (motion) request_render(RenderMotion);
}
#endif

void PhoneNavBridge::update_auto_benchmark() {
  using namespace moto_auto_benchmark;
#if defined(MOTO_ESP_BENCH_DENSE)
  constexpr const char* scene_name = "dense-v1";
  constexpr int vertices_per_road = kDenseVertices;
#else
  constexpr const char* scene_name = "grid-v1";
  constexpr int vertices_per_road = 6;
#endif
  constexpr int road_count = kDenseRoadCount;
  constexpr int point_count = road_count * vertices_per_road;
  const auto now = monotonic_ms();
  // This method is owned by the motion clock task.
  if (auto_bench_phase_ == kPhaseCount) {
    if (now - auto_bench_start_ms_ >= 1500U) {
      ESP_LOGI(kTag, "BENCH_DONE phases=%d; rebooting normal profile", kPhaseCount);
      esp_restart();
    }
    return;
  }
  if (auto_bench_phase_ < 0 ||
      now - auto_bench_start_ms_ >= phases[auto_bench_phase_].duration_ms) {
    const int next = auto_bench_phase_ + 1;
    // Do not block producers or take state_mutex_ while waiting for LVGL.
    if (!board_port_lock(250)) return;
    board_port_benchmark_phase(next < kPhaseCount ? next : -1);
    board_port_unlock();
    auto_bench_start_ms_ = monotonic_ms();
    {
      const std::lock_guard<std::mutex> lock(state_mutex_);
      auto_bench_phase_ = next;
      if (next == 0) {
        // Fixed synthetic provider coordinates, not live GPS or map data.
        auto& b = snapshot_;
        b = {};
        b.state = moto::nav::NavState::Navigating;
        b.network = moto::nav::NetworkState::Online;
        b.has_destination = b.has_usable_fix = b.has_route_view = b.has_road_context = true;
        b.gnss_stale = false;
        b.horizontal_accuracy_m = 4;
        b.speed_mps = 0;
        b.route_id = "BENCH-V1";
        b.route_generation = 1;
        b.map_scene_revision = 1;
        b.route_view_origin = {45.0, 7.0};
        b.position = {45.0, 7.0};
        b.destination = {45.01, 7.01};
        b.remaining_distance_m = b.total_distance_m = 2400;
        b.remaining_duration_s = 180;
        b.speed_limit_kph = 50;
        const auto geo = [](double east, double north) -> moto::nav::Gcj02Point {
          return {45.0 + north / 111195.0, 7.0 + east / 78626.686};
        };
        static_assert(moto::nav::kRoadContextPointCapacity >= point_count &&
                      moto::nav::kRoadContextPolylineCapacity >= road_count &&
                      moto::nav::kRouteViewPointCapacity >= 16, "benchmark scene capacity");
        for (int j = 0; j < 16; ++j)
          b.route_view_points[j] = geo(j < 5 ? 0 : (j - 4) * 21, j * 35);
        b.route_view_point_count = 16;
        for (int road = 0; road < road_count; ++road) {
#if !defined(MOTO_ESP_BENCH_DENSE)
          const bool vertical = road >= 10;
          const int cross = (road % 10 - 5) * 72 + 28;
#endif
          for (int vertex = 0; vertex < vertices_per_road; ++vertex) {
            const int index = road * vertices_per_road + vertex;
#if defined(MOTO_ESP_BENCH_DENSE)
            const auto p = dense_point(road, vertex);
            b.road_context_points[index] = geo(p.east, p.north);
#else
            const int along = (vertex * 2 - 5) * 95;
            const int bend = ((road * 7 + vertex * 13) % 5 - 2) * 9;
            b.road_context_points[index] =
                vertical ? geo(cross + bend, along) : geo(along, cross + bend);
#endif
          }
          b.road_context_polylines[road] = {
              static_cast<std::uint8_t>(road * vertices_per_road),
              static_cast<std::uint8_t>(vertices_per_road),
              static_cast<moto::nav::RoadContextClass>(1 + road % 4)};
        }
        b.road_context_point_count = point_count;
        b.road_context_polyline_count = road_count;
        ++geometry_sequence_;
        ui_phone_connection_ = MOTO_UI_PHONE_ONLINE;
      }
      snapshot_.heading_deg = 0;
    }
    if (next < kPhaseCount) {
      const auto &phase = phases[next];
      ESP_LOGI(kTag, "BENCH_PHASE phase=%d name=%s zoom=%u rate_dps=%u duration_ms=%lu scene=%s roads=%d points=%d route=16",
          next, phase.name, static_cast<unsigned>(phase.zoom),
          static_cast<unsigned>(phase.rate_dps), static_cast<unsigned long>(phase.duration_ms),
          scene_name, road_count, point_count);
    }
    request_render(RenderNavigation);
    return;
  }
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    snapshot_.heading_deg = heading_deg(phases[auto_bench_phase_], now - auto_bench_start_ms_);
  }
  request_render(RenderMotion);
}
#endif

void PhoneNavBridge::update_motion_tick() {
#ifdef ESP_PLATFORM
  if (board_port_display_profile_auto_bench()) {
#if defined(MOTO_ESP_BENCH_REPLAY)
    update_replay_benchmark();
#else
    update_auto_benchmark();
#endif
    return;
  }
#endif
  bool motion = false;
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    motion = snapshot_.state == moto::nav::NavState::Navigating &&
             snapshot_.has_route_view;
  }
  // The periodic motion tick advances the real phone route smoothly
  // even when no new QMI8658 heading event arrives.
  if (motion) present_motion();
}

void PhoneNavBridge::service_diagnostics(std::uint64_t now_ms) {
#ifdef ESP_PLATFORM
  if (display_profile_query_pending_.exchange(false)) {
    SendCallback sender = nullptr;
    void* context = nullptr;
    moto::ble::DeviceCommand status;
    {
      const std::lock_guard<std::mutex> lock(state_mutex_);
      if (link_active_ && phone_session_id_ != 0) {
        sender = sender_;
        context = sender_context_;
        status.command_id = next_command_id_++;
        if (next_command_id_ == 0) next_command_id_ = 1;
      }
    }
    if (sender != nullptr) {
      status.kind = moto::ble::DeviceCommandKind::DisplayProfileStatus;
      status.x = board_port_display_profile_mhz();
      status.y = (board_port_display_profile_early_te() ? 1U : 0U) |
          (board_port_display_profile_paced() ? 2U : 0U) |
          (board_port_display_profile_core1() ? 4U : 0U) |
          (board_port_display_profile_te_off() ? 8U : 0U) |
          (board_port_display_profile_stationary_bench() ? 16U : 0U) |
          (board_port_display_profile_dual_core() ? 32U : 0U) |
          (board_port_display_profile_fine_dirty() ? 64U : 0U) |
          (board_port_display_profile_compact_dirty() ? 128U : 0U) |
          (board_port_display_profile_auto_bench() ? 256U : 0U);
      status.event_time_ms = static_cast<uint32_t>(now_ms);
      if (!sender(moto::ble::Message{status}, 0, context))
        display_profile_query_pending_.store(true);
    }
  }
#endif
  // Called only by the low-priority motion clock; no work from BLE RX or
  // from the display renderer. No send or allocation when OFF.
  // OFF/disconnection also discards an unsent previous-session batch.
  if (moto_diag_mode() == 0) {
    pending_diagnostic_batch_.records.clear();
    return;
  }
  const auto queue=moto_diag_queue_state();
  if (queue.generation!=diagnostic_generation_) {
    diagnostic_generation_=queue.generation;
    pending_diagnostic_batch_.records.clear();
    diagnostic_sent_=diagnostic_deferred_=0;
    last_diagnostic_report_ms_=now_ms;
    last_diagnostic_send_ms_=now_ms;
  }
  // Sparse at steady state; bounded catch-up when producers outrun 4/s.
  // One logical batch per service call, never a drain loop or blocking retry.
  const auto backlog=queue.count+pending_diagnostic_batch_.records.size();
  const auto interval=backlog>=16 ? 250U : backlog>=8 ? 500U : 1000U;
  if (now_ms-last_diagnostic_report_ms_>=10000U) {
    last_diagnostic_report_ms_=now_ms;
    const auto pending_age=pending_diagnostic_batch_.records.empty() ? 0U :
        static_cast<std::uint32_t>(now_ms)-pending_diagnostic_batch_.records.front().uptime_ms;
    moto_diag_event(MotoDiagEvent::DiagnosticQueue,static_cast<int32_t>(backlog),
        static_cast<int32_t>(std::max(queue.oldest_ms,pending_age)),static_cast<int32_t>(moto_diag_overwritten_records()),
        static_cast<int32_t>(diagnostic_sent_),static_cast<int32_t>(diagnostic_deferred_));
  }
  if (now_ms - last_diagnostic_send_ms_ < interval) return;
  last_diagnostic_send_ms_ = now_ms;
#ifdef ESP_PLATFORM
  static std::uint32_t last_reported_overwrites = 0;
  const auto overwritten = moto_diag_overwritten_records();
  if (overwritten != last_reported_overwrites) {
    ESP_LOGW(kTag, "diagnostics PSRAM ring overwritten=%lu",
             static_cast<unsigned long>(overwritten));
    last_reported_overwrites = overwritten;
  }
#endif
  // The batch survives transient transport congestion rather than being
  // removed from the PSRAM ring and immediately lost on send failure.
  if (pending_diagnostic_batch_.records.empty() &&
      !moto_diag_take_batch(pending_diagnostic_batch_)) return;
  SendCallback sender = nullptr;
  void* sender_context = nullptr;
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    if (sender_ == nullptr || !link_active_) return;
    sender = sender_;
    sender_context = sender_context_;
  }
  // The BLE sender may re-enter the bridge; do not hold state_mutex_ while sending.
  if (moto_diag_mode()==0 || moto_diag_queue_state().generation!=diagnostic_generation_) {
    pending_diagnostic_batch_.records.clear();return;
  }
  if (sender(moto::ble::Message{pending_diagnostic_batch_},
             0, sender_context)) {
    diagnostic_sent_+=static_cast<std::uint32_t>(pending_diagnostic_batch_.records.size());
    pending_diagnostic_batch_.records.clear();
  } else {
    ++diagnostic_deferred_;
  }
}

moto::ble::AckStatus PhoneNavBridge::on_message(
    const moto::ble::ReassembledMessage& message) {
#ifdef ESP_PLATFORM
  if (board_port_display_profile_auto_bench()) return moto::ble::AckStatus::InvalidState;
#endif
  const auto decoded = moto::ble::decode_message(
      message.type, moto::ble::ByteView(message.payload));
  if (!decoded.ok()) {
    ESP_LOGW(kTag, "drop %u payload: %s at %u",
             static_cast<unsigned>(message.type),
             moto::ble::to_string(decoded.error),
             static_cast<unsigned>(decoded.offset));
    return moto::ble::AckStatus::Failed;
  }

  return std::visit(
      [this](const auto& value) -> moto::ble::AckStatus {
        using T = std::decay_t<decltype(value)>;
        if constexpr (std::is_same_v<T, moto::ble::ConnectionStatus>) {
          if (value.role != moto::ble::EndpointRole::Phone ||
              value.minimum_version > moto::ble::kProtocolVersion ||
              value.maximum_version < moto::ble::kProtocolVersion) {
            return moto::ble::AckStatus::Unsupported;
          }
          {
            const std::lock_guard<std::mutex> lock(state_mutex_);
            if (!link_active_ || value.session_id == 0)
              return moto::ble::AckStatus::InvalidState;
            if (value.state == moto::ble::ConnectionState::Closing) {
              if (!power_connected_.load(std::memory_order_relaxed) ||
                  phone_session_id_ != value.session_id)
                return moto::ble::AckStatus::InvalidState;
              power_voluntary_close_.store(true, std::memory_order_relaxed);
              ESP_LOGI(kTag, "Voluntary phone closing received");
            } else if (value.state == moto::ble::ConnectionState::Ready) {
              power_voluntary_close_.store(false, std::memory_order_relaxed);
              power_ever_connected_.store(true, std::memory_order_relaxed);
              power_connected_.store(true, std::memory_order_release);
            } else {
              // Starting/Degraded cannot cancel an existing loss deadline.
              power_connected_.store(false, std::memory_order_release);
            }
            if (phone_session_id_ != value.session_id || value.state != moto::ble::ConnectionState::Ready) {
              snapshot_.has_speed_alert = false;
              speed_alert_received_ms_ = 0;
            }
#if defined(MOTO_ESP_RENDER_SHADOW)
            // Require explicit bilateral opt-in and the two-phase Android
            // handshake. The legacy restore/Ready path stays unchanged.
            const bool shadow=(value.capabilities & moto::ble::CapabilityRenderShadow)!=0;
            const bool trial=(value.capabilities & moto::ble::CapabilityRenderParityTrial)!=0;
            const bool road_reuse=trial && (value.capabilities & moto::ble::CapabilityRenderRoadReuse)!=0;
            // Mutually exclusive modes; bit18 is still not implemented.
            const bool cap=(shadow!=trial) && value.max_frame_size>=100 &&
                (value.capabilities & moto::ble::CapabilityRenderOffloadV1)==0;
            if (value.state==moto::ble::ConnectionState::Starting) {
              render_shadow_.disconnect();
              render_shadow_starting_=cap;
              render_trial_starting_=cap && trial;
              render_road_reuse_starting_=cap && road_reuse;
              render_shadow_ready_=render_trial_ready_=false;
            } else if (value.state==moto::ble::ConnectionState::Ready &&
                       phone_session_id_==value.session_id && render_shadow_starting_ && cap &&
                       render_trial_starting_==trial) {
              if (!render_shadow_ready_) {
                render_shadow_.connect(value.session_id,true,true,false,
                    render_road_reuse_starting_ && road_reuse);
                render_shadow_input_={};
                ++render_shadow_anchor_generation_;
                render_shadow_ready_=true;
                render_trial_ready_=trial;
              }
            } else {
              render_shadow_.disconnect();
              render_shadow_starting_=render_shadow_ready_=false;
              render_trial_starting_=render_trial_ready_=false;
            }
#endif
            phone_session_id_ = value.session_id;
            switch (value.state) {
              case moto::ble::ConnectionState::Ready:
                ui_phone_connection_ = MOTO_UI_PHONE_ONLINE;
                break;
              case moto::ble::ConnectionState::Closing:
                ui_phone_connection_ = MOTO_UI_PHONE_OFFLINE;
                break;
              case moto::ble::ConnectionState::Starting:
              case moto::ble::ConnectionState::Degraded:
                ui_phone_connection_ = MOTO_UI_PHONE_CONNECTING;
              break;
            }
          }
          present_navigation();
        } else if constexpr (std::is_same_v<T, moto::ble::RenderReset> ||
                             std::is_same_v<T, moto::ble::RenderScene> ||
                             std::is_same_v<T, moto::ble::RenderCamera>) {
#if defined(MOTO_ESP_RENDER_SHADOW)
          const std::lock_guard<std::mutex> lock(state_mutex_);
          if (!link_active_ || !render_shadow_ready_ || !phone_session_id_)
            return moto::ble::AckStatus::Unsupported;
          moto::ble::AckStatus result=moto::ble::AckStatus::Unsupported;
          if constexpr (std::is_same_v<T,moto::ble::RenderReset>) {
            result=render_shadow_.reset(value);
          } else if constexpr (std::is_same_v<T,moto::ble::RenderScene>) {
            result=render_shadow_.scene(value);
          } else {
            const auto now=monotonic_ms();
            result=render_shadow_.camera(value,now);
            if (result==moto::ble::AckStatus::Ok) {
              const auto view=render_shadow_.view(now);
              if (view) {
                render_shadow_input_.reference_camera_serial=value.camera_serial;
                render_shadow_input_.reference_connection_generation=view->connection_generation;
                render_shadow_input_.at_receipt=render_shadow_input_.latest;
              }
            }
            if (now-render_shadow_log_ms_>=2000U) {
              render_shadow_log_ms_=now;
              const auto view=render_shadow_.view(now);
              ESP_LOGI(kTag,"RENDER_SHADOW_RX camera=%u status=%u ready=%u age_ms=%u",
                  static_cast<unsigned>(value.camera_serial),
                  static_cast<unsigned>(result),view ? 1U : 0U,
                  static_cast<unsigned>(value.fix_age_ms));
              moto_diag_event(MotoDiagEvent::RenderShadowRx,
                  static_cast<std::int32_t>(value.camera_serial),
                  static_cast<std::int32_t>(result),view ? 1 : 0,
                  value.fix_age_ms,value.scale_q12);
            }
          }
          return result;
#else
          return moto::ble::AckStatus::Unsupported;
#endif
        } else if constexpr (std::is_same_v<T, moto::ble::PowerPolicy>) {
          // One-shot setting from Android, retained across BLE disconnections.
          // The protocol decoder has already validated the 1..30 minute range.
          const std::lock_guard<std::mutex> lock(state_mutex_);
          if (!link_active_ || phone_session_id_ == 0)
            return moto::ble::AckStatus::InvalidState;
          coffee_timeout_minutes_.store(value.coffee_timeout_minutes,
                                        std::memory_order_relaxed);
          ESP_LOGI(kTag, "Coffee pause auto-off timeout: %u min",
                   static_cast<unsigned>(value.coffee_timeout_minutes));
        } else if constexpr (std::is_same_v<T, moto::ble::Heartbeat>) {
          bool expired = false;
          {
            const std::lock_guard<std::mutex> lock(state_mutex_);
            if (phone_session_id_ != 0 && value.session_id != phone_session_id_)
              return moto::ble::AckStatus::InvalidState;
            if (snapshot_.has_speed_alert && monotonic_ms() - speed_alert_received_ms_ >= 2500U) {
              snapshot_.has_speed_alert = false;
              expired = true;
            }
          }
          if (expired) present_navigation();
        } else if constexpr (std::is_same_v<T, moto::ble::DiagnosticControl>) {
          // Only the connected phone can request capture. OFF is always safe.
          {
            const std::lock_guard<std::mutex> lock(state_mutex_);
            if (!link_active_) return moto::ble::AckStatus::InvalidState;
          }
          moto_diag_set_mode(value.mode);
          if (value.mode != 0) {
            moto_diag_event(MotoDiagEvent::Boot, value.mode);
          }
        } else if constexpr (std::is_same_v<T, moto::ble::DiagnosticBatch>) {
          return moto::ble::AckStatus::Unsupported;
        } else if constexpr (
            std::is_same_v<T, moto::ble::NavigationSnapshot>) {
          consume_navigation(value);
        } else if constexpr (std::is_same_v<T, moto::ble::RouteGeometry>) {
          return consume_geometry(value);
        } else if constexpr (std::is_same_v<T, moto::ble::SpeedAlert>) {
          return consume_speed_alert(value);
        } else if constexpr (
            std::is_same_v<T, moto::ble::TrafficDeviation>) {
          consume_traffic(value);
        } else if constexpr (std::is_same_v<T, moto::ble::MediaState>) {
          // Old phones may still send media; acknowledge without retaining or rendering.
          return moto::ble::AckStatus::Ok;
        } else if constexpr (std::is_same_v<T, moto::ble::MapScene>) {
          return consume_map_scene(value);
        } else if constexpr (std::is_same_v<T, moto::ble::Ack>) {
          ESP_LOGD(kTag, "phone ack sequence=%u command=%u status=%u",
                   value.acknowledged_sequence, value.command_id,
                   static_cast<unsigned>(value.status));
        } else if constexpr (std::is_same_v<T, moto::ble::DeviceCommand>) {
#ifdef ESP_PLATFORM
          {
            const std::lock_guard<std::mutex> lock(state_mutex_);
            if (!link_active_ || phone_session_id_ == 0 ||
                !power_connected_.load(std::memory_order_acquire))
              return moto::ble::AckStatus::InvalidState;
          }
          if (value.kind == moto::ble::DeviceCommandKind::DisplayProfileQuery) {
            display_profile_query_pending_.store(true);
            return moto::ble::AckStatus::Ok;
          }
          if (value.kind == moto::ble::DeviceCommandKind::DisplayProfileApply) {
            return board_port_request_display_profile(value.x, (value.y & 1U) != 0,
                (value.y & 2U) != 0, (value.y & 4U) != 0, (value.y & 8U) != 0,
                (value.y & 16U) != 0, (value.y & 32U) != 0, (value.y & 64U) != 0, (value.y & 128U) != 0, (value.y & 256U) != 0)
                ? moto::ble::AckStatus::Ok : moto::ble::AckStatus::InvalidState;
          }
#endif
          return moto::ble::AckStatus::Unsupported;
        }
        return moto::ble::AckStatus::Ok;
      },
      decoded.value);
}

void PhoneNavBridge::consume_navigation(
    const moto::ble::NavigationSnapshot& input) {
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    auto& phone_snapshot = phone_snapshot_locked();
#if defined(MOTO_ESP_RENDER_SHADOW)
    if (render_shadow_ready_) render_shadow_.navigation(input);
#endif
    // Receiving a valid navigation snapshot proves that the two-phase
    // protocol session is usable even if a reordered Ready frame was not
    // observed by this bridge callback.
    ui_phone_connection_ = MOTO_UI_PHONE_ONLINE;
    // A phone course is absolute while moving; use it as the low-frequency
    // anchor and preserve the local gyroscope's much faster response between
    // Core Location updates. At walking/standstill speeds Core Location course
    // is commonly stale, so MotionHeadingFusion deliberately does not pull the
    // display back toward it.
    const float phone_speed_mps =
        static_cast<float>(input.speed_deci_kph) / 36.0F;
    const float phone_heading_deg =
        static_cast<float>(input.heading_cdeg) / 100.0F;
    const bool has_usable_fix = has_flag(
        input.flags, moto::ble::NavigationHasFix);
    // Snapshots can arrive 4x per second while the phone's GNSS course is
    // updated only about once per second. Re-anchoring every copy would
    // compound the correction gain and effectively disable gyro smoothing.
    const bool valid_course = has_usable_fix && !has_flag(
        input.flags, moto::ble::NavigationGnssStale) &&
        std::isfinite(phone_heading_deg) &&
        phone_heading_deg >= 0.0F && phone_heading_deg < 360.0F;
    const std::uint64_t anchor_now_ms = monotonic_ms();
    const bool repeat_course = last_phone_anchor_ms_ != 0 &&
        anchor_now_ms >= last_phone_anchor_ms_ &&
        anchor_now_ms - last_phone_anchor_ms_ < 900U &&
        std::abs(phone_heading_deg - last_anchored_phone_heading_deg_) < 0.01F;
    if (valid_course && (phone_speed_mps < 1.5F || !repeat_course)) {
      heading_fusion_.anchor(phone_heading_deg, phone_speed_mps, true, NAN, anchor_now_ms);
#if defined(MOTO_ESP_RENDER_SHADOW)
      if (render_shadow_ready_) {
        ++render_shadow_anchor_generation_;
        render_shadow_input_.latest.reset();
      }
#endif
      last_phone_anchor_ms_ = anchor_now_ms;
      last_anchored_phone_heading_deg_ = phone_heading_deg;
    }

#if defined(MOTO_ESP_RENDER_SHADOW)
    if (render_shadow_ready_) {
      render_shadow_input_.speed_mps=phone_speed_mps;
      render_shadow_input_.speed_received_ms=anchor_now_ms;
    }
#endif
    phone_snapshot.state = map_state(input.state);
    // A waypoint notice reuses the existing bounded instruction string.
    // Keep notification state separate from actual maneuvers and route geometry.
    if (input.state == moto::ble::NavigationState::Idle ||
        input.state == moto::ble::NavigationState::Arrived) {
      waypoint_seen_index_ = 0;
      waypoint_pending_index_ = 0;
      waypoint_pending_total_ = 0;
      waypoint_clear_pending_ = true;
    } else {
      unsigned reached = 0;
      unsigned total = 0;
      if (std::sscanf(input.instruction.c_str(),
                      "WP_REACHED:%u/%u", &reached, &total) == 2 &&
          reached > 0 && reached <= total && total <= 99 &&
          reached != waypoint_seen_index_) {
        waypoint_seen_index_ = static_cast<std::uint8_t>(reached);
        waypoint_pending_index_ = static_cast<std::uint8_t>(reached);
        waypoint_pending_total_ = static_cast<std::uint8_t>(total);
      }
    }
    power_arrived_.store(input.state == moto::ble::NavigationState::Arrived,
                         std::memory_order_relaxed);
    phone_snapshot.network = map_network(input.network);
    // Legacy wire page values must not select a removed display page.
    phone_snapshot.display_page = moto::nav::DisplayPage::Navigation;
    phone_snapshot.has_destination = has_flag(
        input.flags, moto::ble::NavigationHasDestination);
    phone_snapshot.has_pending_waypoints = has_flag(
        input.flags, moto::ble::NavigationHasPendingWaypoints);
    phone_snapshot.has_usable_fix = has_usable_fix;
    phone_snapshot.gnss_stale = has_flag(
        input.flags, moto::ble::NavigationGnssStale);
    phone_snapshot.off_route = has_flag(
        input.flags, moto::ble::NavigationOffRoute);
    phone_snapshot.route_request_in_flight = has_flag(
        input.flags, moto::ble::NavigationRouteRequestInFlight);
    phone_snapshot.traffic_request_in_flight = has_flag(
        input.flags, moto::ble::NavigationTrafficRequestInFlight);
    phone_snapshot.has_next_maneuver = has_flag(
        input.flags, moto::ble::NavigationHasNextManeuver);
    phone_snapshot.speed_mps = phone_speed_mps;
    phone_snapshot.heading_deg = heading_fusion_.initialized()
                                     ? heading_fusion_.heading_deg()
                                     : phone_heading_deg;
    phone_snapshot.horizontal_accuracy_m =
        static_cast<float>(input.accuracy_dm) / 10.0F;
    phone_snapshot.cross_track_distance_m =
        static_cast<float>(input.cross_track_dm) / 10.0F;
    phone_snapshot.speed_limit_kph = input.speed_limit_kph;
    phone_snapshot.route_progress_m = input.route_progress_m;
    phone_snapshot.total_distance_m = input.total_distance_m;
    phone_snapshot.remaining_distance_m = input.remaining_distance_m;
    phone_snapshot.remaining_duration_s = input.remaining_duration_s;
    phone_snapshot.traffic_ahead = map_traffic(input.traffic);
    phone_snapshot.now_ms = monotonic_ms();
    phone_snapshot.last_fix_ms =
        phone_snapshot.has_usable_fix ? phone_snapshot.now_ms : 0;

    char route_id[20]{};
    std::snprintf(route_id, sizeof(route_id), "ble-%08lx",
                  static_cast<unsigned long>(input.route_token));
    const bool same_route_as_previous =
        phone_snapshot.route_id == route_id &&
        phone_snapshot.route_generation == input.route_generation;
    phone_snapshot.route_id = route_id;
    phone_snapshot.route_generation = input.route_generation;
    if (!same_route_as_previous || input.state != moto::ble::NavigationState::Navigating ||
        !phone_snapshot.has_usable_fix || phone_snapshot.gnss_stale ||
        phone_snapshot.off_route || phone_snapshot.route_request_in_flight ||
        monotonic_ms() - speed_alert_received_ms_ >= 2500U) {
      phone_snapshot.has_speed_alert = false;
      speed_alert_received_ms_ = 0;
    }

    // Phone-supplied MotoMap context is authoritative. Before the first
    // MapScene revision no gray-road context may be fabricated locally.
    // Preserve a valid MapScene until the next atomic replacement.
    if (phone_snapshot.map_scene_revision == 0) {
      clear_map_context(phone_snapshot);
    }

    phone_snapshot.next_maneuver = {};
    if (phone_snapshot.has_next_maneuver) {
      phone_snapshot.next_maneuver.id = input.maneuver_id;
      phone_snapshot.next_maneuver.type = map_maneuver(input.maneuver);
      phone_snapshot.next_maneuver.route_offset_m =
          static_cast<double>(input.route_progress_m) +
          input.distance_to_maneuver_m;
      phone_snapshot.next_maneuver.road_name = input.road_name;
      phone_snapshot.next_maneuver.instruction = input.instruction;
      phone_snapshot.next_maneuver.roundabout_exit = input.roundabout_exit;
      phone_snapshot.distance_to_next_maneuver_m =
          input.distance_to_maneuver_m;
    } else {
      phone_snapshot.distance_to_next_maneuver_m = 0.0;
    }

    const bool was_showing_route = phone_snapshot.has_route_view;
    const bool expects_geometry = has_flag(
        input.flags, moto::ble::NavigationHasRouteView);
    if (!expects_geometry) {
      phone_snapshot.has_route_view = false;
    } else if (geometry_.complete &&
               geometry_.route_token == input.route_token &&
               geometry_.route_generation == input.route_generation) {
      apply_geometry_locked(phone_snapshot);
    } else if (!same_route_as_previous || !was_showing_route) {
      // A genuinely new route must wait for its matching geometry.
      phone_snapshot.has_route_view = false;
    } else {
      // Periodic BLE geometry updates replace the staging buffer chunk by
      // chunk. Keep displaying the last fully committed route while the new
      // fragments are in flight; otherwise 350 ms snapshots blank the map.
      ESP_LOGD(kTag, "retaining last matching route during BLE geometry refresh");
    }
    if (!was_showing_route && phone_snapshot.has_route_view) {
      ESP_LOGI(kTag, "route geometry visible: points=%u",
               static_cast<unsigned>(phone_snapshot.route_view_point_count));
    }
  }
#ifdef ESP_PLATFORM
  // Sparse incoming BLE snapshots; record all maneuver transitions.
  static std::uint64_t last_diag_ms = 0;
  static std::uint32_t last_diag_id = ~std::uint32_t{0};
  static int last_diag_type = -1;
  const auto now = monotonic_ms();
  if (now - last_diag_ms >= 1000 ||
      last_diag_id != input.maneuver_id ||
      last_diag_type != static_cast<int>(input.maneuver)) {
    moto_diag_event(MotoDiagEvent::Snapshot,
                    static_cast<int32_t>(input.maneuver_id),
                    static_cast<int32_t>(input.distance_to_maneuver_m),
                    static_cast<int32_t>(input.heading_cdeg),
                    static_cast<int32_t>(input.speed_deci_kph),
                    (static_cast<int32_t>(input.flags) << 8) |
                        static_cast<int32_t>(input.maneuver));
    last_diag_ms = now;
    last_diag_id = input.maneuver_id;
    last_diag_type = static_cast<int>(input.maneuver);
  }
#endif
  present_navigation();
}

#if defined(MOTO_ESP_RENDER_SHADOW)
void PhoneNavBridge::update_route_content_locked() {
  const auto& a=geometry_content_;
  const auto& b=geometry_;
  const auto equal_point=[](const auto& p,const auto& q) {
    return p.latitude_deg==q.latitude_deg && p.longitude_deg==q.longitude_deg;
  };
  bool same=a.complete && b.complete && a.route_token==b.route_token &&
      a.route_generation==b.route_generation && a.point_count==b.point_count &&
      a.waypoint_marker_count==b.waypoint_marker_count;
  if (same) same=std::equal(a.points.begin(),a.points.begin()+a.point_count,
      b.points.begin(),equal_point);
  if (same) same=std::equal(a.waypoint_markers.begin(),
      a.waypoint_markers.begin()+a.waypoint_marker_count,b.waypoint_markers.begin(),equal_point) &&
      std::equal(a.waypoint_marker_indices.begin(),
      a.waypoint_marker_indices.begin()+a.waypoint_marker_count,b.waypoint_marker_indices.begin());
  if (!same) { geometry_content_=b; ++route_content_serial_; }
}
#endif

moto::ble::AckStatus PhoneNavBridge::consume_geometry(
    const moto::ble::RouteGeometry& input) {
  if (input.total_point_count > moto::nav::kRouteViewPointCapacity) {
    ESP_LOGW(kTag, "route geometry rejected: %u points exceed capacity",
             static_cast<unsigned>(input.total_point_count));
    return moto::ble::AckStatus::Unsupported;
  }

  bool complete = false;
  bool matched_current_snapshot = false;
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    if (input.chunk_index == 0) {
      geometry_ = {};
      geometry_.active = true;
      geometry_.route_token = input.route_token;
      geometry_.route_generation = input.route_generation;
      geometry_.chunk_count = input.chunk_count;
      geometry_.total_point_count = input.total_point_count;
      geometry_.origin_e6 = input.view_origin;
      geometry_.origin = {
          static_cast<double>(input.view_origin.latitude_e6) / 1'000'000.0,
          static_cast<double>(input.view_origin.longitude_e6) / 1'000'000.0,
      };
      // Marker metadata belongs to exactly this validated BLE geometry window.
      geometry_.waypoint_marker_count = static_cast<std::uint8_t>(
          std::min(input.waypoint_markers.size(), moto::nav::kWaypointMarkerCapacity));
      for (std::size_t i = 0; i < geometry_.waypoint_marker_count; ++i) {
        const auto& marker = input.waypoint_markers[i];
        geometry_.waypoint_markers[i] = {
            static_cast<double>(marker.point.latitude_e6) / 1'000'000.0,
            static_cast<double>(marker.point.longitude_e6) / 1'000'000.0};
        geometry_.waypoint_marker_indices[i] = marker.index;
      }
    }

    if (!geometry_.active || input.route_token != geometry_.route_token ||
        input.route_generation != geometry_.route_generation ||
        input.chunk_count != geometry_.chunk_count ||
        input.total_point_count != geometry_.total_point_count ||
        input.chunk_index != geometry_.next_chunk ||
        input.first_point_index != geometry_.point_count ||
        !(input.view_origin == geometry_.origin_e6)) {
      geometry_ = {};
      return moto::ble::AckStatus::InvalidState;
    }

    for (const auto& point : input.points) {
      if (geometry_.point_count >= moto::nav::kRouteViewPointCapacity) {
        geometry_ = {};
        return moto::ble::AckStatus::Unsupported;
      }
      geometry_.points[geometry_.point_count++] = {
          static_cast<double>(point.latitude_e6) / 1'000'000.0,
          static_cast<double>(point.longitude_e6) / 1'000'000.0,
      };
    }
    ++geometry_.next_chunk;

    if (geometry_.next_chunk == geometry_.chunk_count) {
      if (geometry_.point_count != geometry_.total_point_count) {
        geometry_ = {};
        return moto::ble::AckStatus::InvalidState;
      }
      geometry_.complete = true;
      geometry_.active = false;
      ++geometry_sequence_;
#if defined(MOTO_ESP_RENDER_SHADOW)
      update_route_content_locked();
#endif
      apply_geometry_locked(phone_snapshot_locked());
      complete = true;
      matched_current_snapshot = phone_snapshot_locked().has_route_view;
    }
  }
  if (complete) {
    ESP_LOGI(kTag,
             "route geometry committed: token=%lu generation=%lu points=%u active=%u",
             static_cast<unsigned long>(input.route_token),
             static_cast<unsigned long>(input.route_generation),
             static_cast<unsigned>(input.total_point_count),
             matched_current_snapshot ? 1U : 0U);
  }
  // RouteGeometry is queued immediately before its matching
  // NavigationSnapshot by the iPhone.  Retain the completed geometry here and
  // let that snapshot perform the single full LVGL update for the pair.  A
  // second blocking redraw in the BLE worker halved receive throughput and
  // could eventually fill the bounded RX queue during continuous navigation.
  // The next (5 Hz) snapshot is therefore the presentation boundary.
  return moto::ble::AckStatus::Ok;
}

moto::ble::AckStatus PhoneNavBridge::consume_speed_alert(
    const moto::ble::SpeedAlert& input) {
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    if (!link_active_ || phone_session_id_ == 0 || input.session_id != phone_session_id_)
      return moto::ble::AckStatus::InvalidState;
    auto& target = phone_snapshot_locked();
    if (!input.valid) {
      target.has_speed_alert = false;
      speed_alert_received_ms_ = 0;
    } else {
      char expected[20]{};
      std::snprintf(expected,sizeof(expected),"ble-%08lx",
                    static_cast<unsigned long>(input.route_token));
      if (target.route_id != expected || target.route_generation != input.route_generation ||
          target.state != moto::nav::NavState::Navigating || !target.has_usable_fix ||
          target.gnss_stale || target.off_route || target.route_request_in_flight)
        return moto::ble::AckStatus::InvalidState;
      target.has_speed_alert = true;
      target.speed_alert_distance_m = input.distance_m;
      target.speed_alert_point = {
          static_cast<double>(input.point.latitude_e6)/1'000'000.0,
          static_cast<double>(input.point.longitude_e6)/1'000'000.0};
      speed_alert_received_ms_ = monotonic_ms();
    }
  }
  present_navigation();
  return moto::ble::AckStatus::Ok;
}

void PhoneNavBridge::consume_traffic(
    const moto::ble::TrafficDeviation& input) {
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    auto& phone_snapshot = phone_snapshot_locked();
    char expected[20]{};
    std::snprintf(expected, sizeof(expected), "ble-%08lx",
                  static_cast<unsigned long>(input.route_token));
    if (phone_snapshot.route_id != expected ||
        phone_snapshot.route_generation != input.route_generation) {
      return;
    }
    phone_snapshot.last_traffic_update_ms = input.observed_at_ms;
    phone_snapshot.remaining_duration_s = input.remaining_duration_s;
    phone_snapshot.cross_track_distance_m =
        static_cast<float>(input.cross_track_dm) / 10.0F;
    phone_snapshot.off_route = (input.flags & moto::ble::OffRoute) != 0U;
    if ((input.flags & moto::ble::Rerouting) != 0U) {
      phone_snapshot.state = moto::nav::NavState::Rerouting;
      phone_snapshot.has_speed_alert = false;
      speed_alert_received_ms_ = 0;
    }
    if ((input.flags & moto::ble::RouteInvalidated) != 0U) {
      geometry_ = {};
#if defined(MOTO_ESP_RENDER_SHADOW)
      geometry_content_={}; ++route_content_serial_;
#endif
      phone_snapshot.has_route_view = false;
      phone_snapshot.has_speed_alert = false;
      speed_alert_received_ms_ = 0;
    }
  }
  present_navigation();
}

moto::ble::AckStatus PhoneNavBridge::consume_map_scene(
    const moto::ble::MapScene& input) {
  std::size_t road_point_count = 0;
  for (const auto& road : input.roads) {
    road_point_count += road.points.size();
  }
#ifdef ESP_PLATFORM
  moto_diag_event(MotoDiagEvent::MapScene,
                  static_cast<int32_t>(input.scene_revision),
                  static_cast<int32_t>(input.roads.size()),
                  static_cast<int32_t>(road_point_count), 0);
#endif
  if (input.roads.size() > moto::nav::kRoadContextPolylineCapacity ||
      road_point_count > moto::nav::kRoadContextPointCapacity) {
    return moto::ble::AckStatus::Unsupported;
  }

  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    auto& target = phone_snapshot_locked();

    // A MapScene is a complete window replacement. Retransmitted or delayed
    // older windows must not roll the display back after the rider has crossed
    // into a newer offline-map tile.
    if (target.map_scene_revision != 0 &&
        input.scene_revision <= target.map_scene_revision) {
      return moto::ble::AckStatus::Duplicate;
    }

    // The decoder has already validated every class, point count and GCJ-02
    // coordinate. Populate hidden storage first and publish counts/flags last,
    // so observers under state_mutex_ see either the old complete scene or the
    // new complete scene, never a mixture of revisions.
    std::size_t next_road_point = 0;
    std::size_t next_road = 0;
    for (const auto& road : input.roads) {
      const std::size_t first = next_road_point;
      for (const auto& point : road.points) {
        target.road_context_points[next_road_point++] = {
            static_cast<double>(point.latitude_e6) / 1'000'000.0,
            static_cast<double>(point.longitude_e6) / 1'000'000.0,
        };
      }
      target.road_context_polylines[next_road++] = {
          static_cast<std::uint8_t>(first),
          static_cast<std::uint8_t>(road.points.size()),
          map_road_class(road.road_class),
      };
    }

    target.road_context_point_count =
        static_cast<std::uint8_t>(next_road_point);
    target.road_context_polyline_count =
        static_cast<std::uint8_t>(next_road);
    target.has_road_context = next_road > 0;
    target.map_scene_revision = input.scene_revision;
#if defined(MOTO_ESP_RENDER_SHADOW)
    legacy_map_basis_={input.scene_revision,input.view_origin};
    ++map_geometry_serial_;
#endif
  }
  ESP_LOGI(kTag,
           "map scene committed: revision=%lu roads=%u/%u",
           static_cast<unsigned long>(input.scene_revision),
           static_cast<unsigned>(input.roads.size()),
           static_cast<unsigned>(road_point_count));
  present_navigation();
  return moto::ble::AckStatus::Ok;
}

void PhoneNavBridge::apply_geometry_locked(moto::nav::NavSnapshot& target) {
  if (!geometry_.complete || target.route_id.empty()) {
    target.has_route_view = false;
    target.waypoint_marker_count = 0;
    return;
  }
  char expected[20]{};
  std::snprintf(expected, sizeof(expected), "ble-%08lx",
                static_cast<unsigned long>(geometry_.route_token));
  if (target.route_id != expected ||
      target.route_generation != geometry_.route_generation) {
    target.has_route_view = false;
    target.waypoint_marker_count = 0;
    return;
  }
  target.route_view_origin = geometry_.origin;
  target.route_view_point_count =
      static_cast<std::uint8_t>(geometry_.point_count);
  std::copy_n(geometry_.points.begin(), geometry_.point_count,
              target.route_view_points.begin());
  target.has_route_view = geometry_.point_count >= 2;
  target.waypoint_marker_count = target.has_route_view ? geometry_.waypoint_marker_count : 0;
  for (std::size_t i = 0; i < target.waypoint_marker_count; ++i) {
    target.waypoint_markers[i] = geometry_.waypoint_markers[i];
    target.waypoint_marker_indices[i] = geometry_.waypoint_marker_indices[i];
  }
}

moto::nav::NavSnapshot& PhoneNavBridge::phone_snapshot_locked() noexcept {
  return snapshot_;
}

void PhoneNavBridge::present_navigation() {
  request_render(RenderNavigation);
}

void PhoneNavBridge::present_motion() {
  request_render(RenderMotion);
}

void PhoneNavBridge::request_render(std::uint32_t flags) noexcept {
  pending_render_flags_.fetch_or(flags, std::memory_order_release);
#ifdef ESP_PLATFORM
  const TaskHandle_t task =
      render_task_handle_.load(std::memory_order_acquire);
  if (task != nullptr) {
    xTaskNotifyGive(task);
  }
#endif
}

bool PhoneNavBridge::render_pending() {
  const std::uint32_t requested =
      pending_render_flags_.exchange(0, std::memory_order_acq_rel);
  if (requested == 0U) {
    return false;
  }

  const bool navigation = (requested & RenderNavigation) != 0U;
  const bool motion = !navigation && (requested & RenderMotion) != 0U;
#if defined(MOTO_ESP_RENDER_SHADOW)
  std::optional<moto::offload::RenderSceneCache::View> shadow_view;
  moto::offload::LocalCameraMotion::MotionInput shadow_input;
  bool trial_requested=false,trial_candidate=false;
  int handoff_reason=0;
  std::uint64_t trial_view_ms=0, trial_handoff_ms=0;
  std::optional<moto::ble::RenderPoint> trial_measured_center;
  std::uint32_t trial_token=0,trial_generation=0;
  auto trial_result=moto::offload::ParityResult::Invalid;
#if defined(MOTO_ESP_LIVE_PROTECTED)
  using Live=moto::offload::LiveRenderProtection;
  bool live_protected=false,live_applied=false;
  auto live_result=Live::Result::Other;
  std::uint64_t live_late_us=0;
#endif
#ifdef ESP_PLATFORM
  std::uint16_t trial_local_scale=0;
  bool trial_local_zoom=false;
  moto::offload::AlignedProbe trial_shared_pose;
  auto view_status=moto::offload::RenderSceneCache::ViewStatus::Disabled;
#endif
#endif
#ifdef ESP_PLATFORM
  int bench_phase = -1;
#endif
#if defined(ESP_PLATFORM) && (defined(MOTO_ESP_CURVE_ZOOM_EXPERIMENT) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT))
  // Experiment-only serial telemetry, once per five seconds, no persistent
  // diagnostics or extra work in NimBLE/IMU callbacks.
  static std::uint64_t telemetry_window_us = 0;
  static std::uint64_t projection_total_us = 0;
  static std::uint64_t projection_max_us = 0;
  static std::uint64_t lock_wait_max_us = 0;
  static std::uint32_t telemetry_frames = 0;
  const std::uint64_t measurement_start_us =
      static_cast<std::uint64_t>(esp_timer_get_time());
  if (telemetry_window_us == 0) telemetry_window_us = measurement_start_us;
#endif
#ifdef ESP_PLATFORM
  // Trace the exact stage reached by the renderer. These samples stay in the
  // persistent flash log even when BLE RX continues but the screen freezes.
  // Throttle to one diagnostic render trace every ~2 seconds.
  static std::uint64_t last_render_phase_ms = 0;
  const std::uint64_t render_now_ms = monotonic_ms();
  const bool trace_render = navigation &&
      (render_now_ms - last_render_phase_ms >= 2000U);
  if (trace_render) {
    last_render_phase_ms = render_now_ms;
    moto_diag_event(MotoDiagEvent::RenderPhase, 1);  // before snapshot copy
  }
#endif
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
#if defined(MOTO_ESP_RENDER_SHADOW)
    if (render_shadow_ready_) {
#ifdef ESP_PLATFORM
      trial_view_ms=monotonic_ms();
      shadow_view=render_shadow_.view(trial_view_ms,&view_status);
#else
      shadow_view=render_shadow_.view(monotonic_ms());
#endif
      shadow_input=render_shadow_input_;
      trial_requested=render_trial_ready_;
      if (geometry_.complete && snapshot_.has_route_view &&
          snapshot_.state==moto::nav::NavState::Navigating &&
          snapshot_.has_destination && snapshot_.has_usable_fix &&
          !snapshot_.gnss_stale && !snapshot_.off_route &&
          !snapshot_.route_request_in_flight &&
          geometry_.route_generation==snapshot_.route_generation) {
        char expected[20]{};
        std::snprintf(expected,sizeof(expected),"ble-%08lx",
                      static_cast<unsigned long>(geometry_.route_token));
        if (snapshot_.route_id==expected) {
          trial_token=geometry_.route_token;
          trial_generation=geometry_.route_generation;
        }
      }
    }
#endif
    #ifdef ESP_PLATFORM
    if (board_port_display_profile_auto_bench()) bench_phase = auto_bench_phase_;
    #endif
    if (navigation) {
      // Geometry and strings are refreshed only for a real navigation update.
      // At motion cadence, snapshot_ changes heading only; avoid
      // copying the heavy road/building/route arrays on every motion tick.
      render_snapshot_ = snapshot_;
      render_geometry_sequence_ = geometry_sequence_;
#if defined(MOTO_ESP_REPLAY_PARITY)
      render_replay_fix_age_=replay_fix_age_;
      render_replay_token_=geometry_.complete && render_snapshot_.has_route_view &&
          geometry_.route_generation==render_snapshot_.route_generation ? geometry_.route_token : 0;
#endif
#if defined(MOTO_ESP_RENDER_SHADOW)
      render_route_content_serial_=route_content_serial_;
      render_map_basis_=legacy_map_basis_;
      render_map_geometry_serial_=map_geometry_serial_;
#endif
    } else if (motion) {
      render_snapshot_.heading_deg = snapshot_.heading_deg;
      // Always pass the measured BLE anchor to MapOriginPredictor rather
      // than feeding the previous predicted origin back into itself.
      render_snapshot_.route_view_origin = snapshot_.route_view_origin;
    }
    if (navigation) {
      render_phone_connection_ = ui_phone_connection_;
      render_waypoint_index_ = waypoint_pending_index_;
      render_waypoint_total_ = waypoint_pending_total_;
      render_waypoint_clear_ = waypoint_clear_pending_;
      waypoint_pending_index_ = 0;
      waypoint_pending_total_ = 0;
      waypoint_clear_pending_ = false;
    }
  }

#ifdef ESP_PLATFORM
  // Phase-local NAV telemetry is owned solely by this task, with no extra lock.
  static int nav_bench_phase = -1;
  static std::uint64_t nav_bench_start = 0, nav_bench_projection = 0;
  static std::uint64_t nav_bench_proj_max = 0, nav_bench_lock_max = 0, nav_bench_apply_max = 0;
  static unsigned nav_bench_count = 0, nav_bench_timeouts = 0;
  if (bench_phase != nav_bench_phase) {
    const auto now_us = static_cast<std::uint64_t>(esp_timer_get_time());
    if (nav_bench_phase >= 0 && nav_bench_phase < moto_auto_benchmark::kPhaseCount) {
      const auto elapsed = now_us - nav_bench_start;
      ESP_LOGI(kTag, "BENCH_NAV phase=%d elapsed_ms=%llu frames=%u hz=%.2f projection_avg_us=%llu projection_max_us=%llu lock_max_us=%llu apply_max_us=%llu lock_timeouts=%u",
          nav_bench_phase, static_cast<unsigned long long>(elapsed / 1000), nav_bench_count,
          elapsed ? nav_bench_count * 1000000.0 / elapsed : 0.0,
          static_cast<unsigned long long>(nav_bench_count ? nav_bench_projection / nav_bench_count : 0),
          static_cast<unsigned long long>(nav_bench_proj_max),
          static_cast<unsigned long long>(nav_bench_lock_max),
          static_cast<unsigned long long>(nav_bench_apply_max), nav_bench_timeouts);
    }
    nav_bench_phase = bench_phase; nav_bench_start = now_us;
    nav_bench_projection = nav_bench_proj_max = nav_bench_lock_max = nav_bench_apply_max = 0;
    nav_bench_count = nav_bench_timeouts = 0;
  }
  // Counters refer to successfully applied navigation/motion frames, not LCD refreshes.
#if defined(MOTO_ESP_REPLAY_ONLY)
  static unsigned only_guided=0,only_visible=0,only_blank=0,only_other=0;
  static std::uint64_t only_log_ms=0;
#endif
#if defined(MOTO_ESP_REPLAY_PROTECTED)
  using ProtectedResult=moto::offload::ReplayParityAdapter::ProtectedResult;
  using ProtectedHandoff=moto::offload::ReplayParityAdapter::HandoffReason;
  static unsigned protected_counts[9]{},protected_late_reasons[16]{};
  static unsigned protected_late_fast=0,protected_late_audit=0,protected_relock_timeout=0;
  static std::uint64_t protected_log_ms=0,protected_first_wait_max=0,
      protected_late_wait_max=0,protected_relock_wait_max=0,protected_reproject_total=0;
  const auto log_protected=[&](const char* label) {
    ESP_LOGI(kTag,"%s guided=%u fast=%u audit_ok=%u no_view=%u geometry=%u unsupported=%u projection=%u audit_mismatch=%u late=%u other=%u checks=%u hits=%u",
        label,protected_counts[1]+protected_counts[2]+protected_counts[3]+protected_counts[4]+
        protected_counts[5]+protected_counts[6]+protected_counts[7]+protected_counts[8],
        protected_counts[1],protected_counts[2],protected_counts[3],protected_counts[4],
        protected_counts[5],protected_counts[6],protected_counts[7],protected_counts[8],protected_counts[0],
        replay_parity_.geometry_checks(),replay_parity_.geometry_hits());
  };
  const auto log_protected_handoff=[&](const char* label) {
    ESP_LOGI(kTag,"%s late_fast=%u late_audit=%u lock_busy=%u nav_invalid=%u route_identity=%u route_content=%u anchor=%u map_revision=%u map_geometry=%u pending_nav=%u cache_invalid=%u scene_changed=%u camera_changed=%u clock_invalid=%u expired=%u relock_timeout=%u first_wait_max_us=%llu late_wait_max_us=%llu relock_wait_max_us=%llu reproject_total_us=%llu",
        label,protected_late_fast,protected_late_audit,protected_late_reasons[1],
        protected_late_reasons[3],protected_late_reasons[4],protected_late_reasons[5],
        protected_late_reasons[9],protected_late_reasons[6],protected_late_reasons[7],
        protected_late_reasons[8],protected_late_reasons[11],protected_late_reasons[12],
        protected_late_reasons[13],protected_late_reasons[14],protected_late_reasons[15],
        protected_relock_timeout,static_cast<unsigned long long>(protected_first_wait_max),
        static_cast<unsigned long long>(protected_late_wait_max),
        static_cast<unsigned long long>(protected_relock_wait_max),
        static_cast<unsigned long long>(protected_reproject_total));
  };
#endif
  if (bench_phase >= moto_auto_benchmark::kPhaseCount) {
#if defined(MOTO_ESP_REPLAY_PROTECTED)
    if (protected_log_ms) {
      log_protected("REPLAY_PROTECTED_DONE");
      log_protected_handoff("REPLAY_PROTECTED_HANDOFF_DONE");
      protected_log_ms=0;
    }
#endif
#if defined(MOTO_ESP_REPLAY_ONLY)
    if (only_log_ms) {
      ESP_LOGI(kTag,"REPLAY_OFFLOAD_ONLY_DONE guided=%u visible=%u blank=%u other=%u scenes=%u cameras=%u checks=%u hits=%u",
          only_guided,only_visible,only_blank,only_other,replay_parity_.scenes_built(),replay_parity_.cameras_built(),
          replay_parity_.geometry_checks(),replay_parity_.geometry_hits());
      only_log_ms=0;
    }
#endif
#if defined(MOTO_ESP_REPLAY_PARITY)
    if (replay_parity_log_ms_) {
      ESP_LOGI(kTag,"REPLAY_PARITY_DONE frames=%u matched=%u mismatched=%u missing=%u aligned_tested=%u aligned_matched=%u scenes=%u cameras=%u",
          static_cast<unsigned>(replay_parity_.frames()),static_cast<unsigned>(replay_parity_.matched()),static_cast<unsigned>(replay_parity_.mismatched()),
          static_cast<unsigned>(replay_parity_.missing()),static_cast<unsigned>(replay_parity_.aligned_tested()),static_cast<unsigned>(replay_parity_.aligned_matched()),
          static_cast<unsigned>(replay_parity_.scenes_built()),static_cast<unsigned>(replay_parity_.cameras_built()));
      ESP_LOGI(kTag,"REPLAY_GEOMETRY_MEMO checks=%u hits=%u",static_cast<unsigned>(replay_parity_.geometry_checks()),static_cast<unsigned>(replay_parity_.geometry_hits()));
      replay_parity_log_ms_=0;
    }
#endif
    return false;
  }
  const bool bench_measuring = bench_phase >= 0;
#if defined(MOTO_ESP_REPLAY_PROTECTED)
  const bool replay_protected=bench_measuring;
  auto protected_result=ProtectedResult::Other;
  auto protected_handoff=ProtectedHandoff::Ready;
  bool protected_legacy_ready=false;
  std::uint64_t protected_late_projection_us=0;
#endif
#if defined(MOTO_ESP_REPLAY_ONLY)
  const bool replay_only=bench_measuring;
  bool only_ready=false;
#endif
  const auto bench_projection_start = bench_measuring ? esp_timer_get_time() : 0;
  if (bench_measuring) {
#if defined(MOTO_ESP_BENCH_REPLAY)
    presenter_.set_benchmark_zoom(0.0); // real contextual zoom, not Dense's forced scale
#else
    presenter_.set_benchmark_zoom(moto_auto_benchmark::phases[bench_phase].zoom);
#endif
  }
#endif
  // Projection is the expensive part of a motion frame (hundreds of map
  // points and trigonometry), but it does not call LVGL. Keep it outside the
  // display mutex so the LVGL worker can finish the previous flush in parallel.
#ifdef ESP_PLATFORM
  if (trace_render) moto_diag_event(MotoDiagEvent::RenderPhase, 2);
#endif
#if defined(MOTO_ESP_REPLAY_PARITY)
  if (bench_measuring)
    replay_parity_.offer(render_snapshot_,render_replay_token_,render_replay_fix_age_,monotonic_ms(),
        render_geometry_sequence_,render_map_geometry_serial_);
#endif
#if defined(MOTO_ESP_LIVE_PROTECTED)
  live_protected=trial_requested && (navigation || motion) &&
      !board_port_display_profile_auto_bench();
  if (!live_protected) live_protection_.clear();
#endif
  if (navigation || motion) {
    if (render_snapshot_.state == moto::nav::NavState::Navigating &&
        render_snapshot_.has_route_view &&
        render_snapshot_.route_view_point_count >= 2) {
      const auto& origin = render_snapshot_.route_view_origin;
#if defined(MOTO_ESP_RENDER_SHADOW)
      if (trial_requested && shadow_view && moto_diag_mode()!=0)
        trial_measured_center=moto::offload::quantize_in_map_basis(render_map_basis_.origin,origin);
#endif
      const std::uint64_t prediction_ms = monotonic_ms();
      const bool usable = render_snapshot_.has_usable_fix &&
          !render_snapshot_.gnss_stale;
      float turn_assist = 0.0F;
#if defined(MOTO_ESP_TURN_ASSIST_EXPERIMENT)
      // Keep this state exclusively in the render task. A reroute invalidates
      // the recent curve history, but does not alter the fused rotation.
      if (turn_assist_route_id_ != render_snapshot_.route_id ||
          turn_assist_route_generation_ != render_snapshot_.route_generation) {
        turn_assist_policy_.reset();
        turn_assist_route_id_ = render_snapshot_.route_id;
        turn_assist_route_generation_ = render_snapshot_.route_generation;
      }
      turn_assist = turn_assist_policy_.observe(
          render_snapshot_.heading_deg, render_snapshot_.speed_mps,
          prediction_ms, usable);
#endif
      const auto predicted = map_origin_predictor_.advance(
          {origin.latitude_deg, origin.longitude_deg}, prediction_ms,
          render_geometry_sequence_, render_snapshot_.route_id,
          render_snapshot_.route_generation, render_snapshot_.speed_mps,
          render_snapshot_.heading_deg, usable, turn_assist);
      render_snapshot_.route_view_origin = {
          predicted.latitude_deg, predicted.longitude_deg};
    } else {
      // Clear stale motion prediction when the route or GPS changes.
      map_origin_predictor_ = MapOriginPredictor{};
      turn_assist_policy_.reset();
      turn_assist_route_id_.clear();
      turn_assist_route_generation_ = 0;
    }
    #if defined(MOTO_ESP_LIVE_PROTECTED)
    if (live_protected) presenter_.update_zoom_only(render_snapshot_);
    else
    #endif
    #if defined(MOTO_ESP_REPLAY_PROTECTED)
    if (replay_protected) presenter_.update_zoom_only(render_snapshot_);
    else
    #endif
    #if defined(MOTO_ESP_REPLAY_ONLY)
    if (replay_only) presenter_.update_zoom_only(render_snapshot_);
    else
    #endif
      presenter_.update(render_snapshot_);
  }
#if defined(MOTO_ESP_REPLAY_PROTECTED)
  if (replay_protected)
    protected_result=replay_parity_.render_protected(render_snapshot_,presenter_,monotonic_ms(),
        render_route_content_serial_,render_map_geometry_serial_,render_trial_ui_);
#endif
#if defined(MOTO_ESP_REPLAY_ONLY)
  if (replay_only) {
    only_ready=replay_parity_.render_only(render_snapshot_,presenter_,monotonic_ms(),
        render_route_content_serial_,render_map_geometry_serial_,render_trial_ui_);
  }
#endif
#if defined(MOTO_ESP_REPLAY_PARITY)
  if (bench_measuring
#if defined(MOTO_ESP_REPLAY_PROTECTED)
      && !replay_protected
#endif
#if defined(MOTO_ESP_REPLAY_ONLY)
      && !replay_only
#endif
      ) {
    const auto now=monotonic_ms();
    const bool report=!replay_parity_log_ms_ || now-replay_parity_log_ms_>=2000;
    const auto sample=replay_parity_.compare(render_snapshot_,presenter_,now,report,render_geometry_sequence_,render_map_geometry_serial_);
    if (report) {
      replay_parity_log_ms_=now;
      ESP_LOGI(kTag,"REPLAY_PARITY frames=%u matched=%u mismatched=%u missing=%u normal=%d aligned=%d status=%d raw_route=%d cache=%d aligned_tested=%u aligned_matched=%u scenes=%u cameras=%u",
          static_cast<unsigned>(replay_parity_.frames()),static_cast<unsigned>(replay_parity_.matched()),static_cast<unsigned>(replay_parity_.mismatched()),
          static_cast<unsigned>(replay_parity_.missing()),sample.normal,sample.aligned,
          static_cast<int>(sample.aligned_status),static_cast<int>(sample.raw_route),
          static_cast<int>(sample.view_status),static_cast<unsigned>(replay_parity_.aligned_tested()),static_cast<unsigned>(replay_parity_.aligned_matched()),
          static_cast<unsigned>(replay_parity_.scenes_built()),static_cast<unsigned>(replay_parity_.cameras_built()));
    }
  }
#endif
#if defined(MOTO_ESP_RENDER_SHADOW)
  #if defined(MOTO_ESP_REPLAY_PROTECTED)
  if (!replay_protected) {
  #endif
  #if defined(MOTO_ESP_REPLAY_ONLY)
  if (!replay_only) {
  #endif
#if defined(MOTO_ESP_LIVE_PROTECTED)
  if (live_protected) {
    render_shadow_motion_.reset();
    moto::offload::AlignedProbe probe;
    if (shadow_view) {
      probe=render_geometry_memo_.align(shadow_view->scene,shadow_view->camera,
          render_snapshot_,render_map_basis_,render_route_content_serial_,
          render_map_geometry_serial_,trial_token,trial_generation,
          presenter_.applied_zoom_factor(),presenter_.ui_state().maneuver_map_zoom_active!=0);
    } else render_geometry_memo_.clear();
    live_result=live_protection_.render(shadow_view,probe,render_snapshot_,render_map_basis_,
        render_route_content_serial_,render_map_geometry_serial_,trial_token,trial_generation,
        monotonic_ms(),presenter_,render_trial_ui_,trial_result);
  } else
#endif
  // Bit19 is probe only. Bit20 compares an independently projected
  // local frame to the complete current legacy frame. Legacy is always
  // calculated in this trial: it is the oracle AND the fallback.
  if (!shadow_view) {
    render_geometry_memo_.clear();
    render_shadow_motion_.reset();
#ifdef ESP_PLATFORM
    render_shadow_probe_start_=render_shadow_probe_total_=0;
    render_shadow_probe_frames_=0;
    render_shadow_probe_checksum_=0;
#endif
  } else {
#ifdef ESP_PLATFORM
    const auto probe_begin=static_cast<std::uint64_t>(esp_timer_get_time());
#endif
    // E-INT2c.2: one authoritative motion/zoom engine. Bit20 uses the
    // existing predicted pose, not a second interpolator. The received
    // camera remains a freshness/identity gate, not a competing pose.
    // Bit19 retains independent motion for historical shadow diagnostics.
    if (trial_requested) {
      render_shadow_motion_.reset();
      const auto probe=render_geometry_memo_.align(
          shadow_view->scene,shadow_view->camera,render_snapshot_,
          render_map_basis_,render_route_content_serial_,render_map_geometry_serial_,
          trial_token,trial_generation,
          presenter_.applied_zoom_factor(),
          presenter_.ui_state().maneuver_map_zoom_active!=0);
#ifdef ESP_PLATFORM
      trial_shared_pose=probe;
#endif
      if (probe.camera && probe.route==moto::offload::RawRouteMatch::Match) {
#ifdef ESP_PLATFORM
        trial_local_scale=probe.camera->scale_q12;
        trial_local_zoom=(probe.camera->flags & 2U)!=0;
#endif
        trial_result=moto::offload::prepare_parity_trial(*shadow_view->scene,*probe.camera,
            trial_token,trial_generation,presenter_.ui_state(),render_trial_ui_);
        trial_candidate=trial_result==moto::offload::ParityResult::Ok;
      } else if (probe.route==moto::offload::RawRouteMatch::Counts) {
        trial_result=moto::offload::ParityResult::Counts;
      } else if (probe.route==moto::offload::RawRouteMatch::Points) {
        trial_result=moto::offload::ParityResult::Route;
      }
    } else if (const auto camera=render_shadow_motion_.advance(render_shadow_,*shadow_view,
        shadow_input,monotonic_ms())) {
      const moto::offload::LocalTransform2D transform(*camera);
      std::uint32_t checksum=0;
      const auto project=[&](moto::ble::RenderPoint p) {
        const auto q=moto::offload::LocalTransform2D::round(
            moto::offload::LocalTransform2D::bounded(transform.project(p)));
        checksum=checksum*31U+static_cast<std::uint16_t>(q.x);
        checksum=checksum*31U+static_cast<std::uint16_t>(q.y);
      };
      for (const auto& p:shadow_view->scene->route) project(p);
      for (const auto& p:shadow_view->scene->roads) project(p);
      for (const auto& p:shadow_view->scene->waypoints) project(p.point);
      for (const auto& p:shadow_view->scene->alerts) project(p);
#ifdef ESP_PLATFORM
      const auto done=static_cast<std::uint64_t>(esp_timer_get_time());
      if (!render_shadow_probe_start_) render_shadow_probe_start_=probe_begin;
      render_shadow_probe_total_+=done-probe_begin;
      ++render_shadow_probe_frames_;
      render_shadow_probe_checksum_^=checksum;
      if (done-render_shadow_probe_start_>=2000000U) {
        // Checksum keeps the probe's work observable, but is NOT logged:
        // diagnostics contain counts/times only, not location fingerprints.
        volatile auto observed=render_shadow_probe_checksum_;
        (void)observed;
        ESP_LOGI(kTag,"RENDER_SHADOW_PROBE frames=%u avg_us=%llu vertices=%u",
            render_shadow_probe_frames_,
            static_cast<unsigned long long>(render_shadow_probe_total_/render_shadow_probe_frames_),
            static_cast<unsigned>(shadow_view->scene->route.size()+shadow_view->scene->roads.size()));
        moto_diag_event(MotoDiagEvent::RenderShadowProbe,
            static_cast<std::int32_t>(render_shadow_probe_frames_),
            static_cast<std::int32_t>(render_shadow_probe_total_/render_shadow_probe_frames_),
            static_cast<std::int32_t>(shadow_view->scene->route.size()+shadow_view->scene->roads.size()));
        render_shadow_probe_start_=done;render_shadow_probe_total_=0;
        render_shadow_probe_frames_=0;render_shadow_probe_checksum_=0;
      }
#else
      (void)checksum;
#endif
    }
  }
#if defined(MOTO_ESP_REPLAY_ONLY)
  }
#endif
#if defined(MOTO_ESP_REPLAY_PROTECTED)
  }
#endif
#endif
#if defined(ESP_PLATFORM) && (defined(MOTO_ESP_CURVE_ZOOM_EXPERIMENT) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT))
  const std::uint64_t projection_done_us =
      static_cast<std::uint64_t>(esp_timer_get_time());
  const std::uint64_t projection_us = projection_done_us - measurement_start_us;
  if (navigation || motion) {
    projection_total_us += projection_us;
    projection_max_us = std::max(projection_max_us, projection_us);
  }
#endif
#ifdef ESP_PLATFORM
  if (trace_render) moto_diag_event(MotoDiagEvent::RenderPhase, 3); // wait LVGL
  // A stalled display worker must not trap the render task forever. Coalesce
  // the pending navigation state and try again; never hold the BLE mutex here.
  constexpr uint32_t kDisplayLockTimeoutMs = 250;
#else
  constexpr uint32_t kDisplayLockTimeoutMs = UINT32_MAX;
#endif
  #ifdef ESP_PLATFORM
  const auto bench_projection_done = bench_measuring ? esp_timer_get_time() : 0;
  #endif
  if (!board_port_lock(kDisplayLockTimeoutMs)) {
#ifdef ESP_PLATFORM
    if (bench_measuring) ++nav_bench_timeouts;
    // The lock was unavailable; log one warning per second, retain the
    // coalesced frame and retry without interfering with BLE RX.
    static std::uint64_t last_timeout_trace_ms = 0;
    const auto now = monotonic_ms();
    if (now - last_timeout_trace_ms >= 1000U) {
      moto_diag_event(MotoDiagEvent::RenderLockTimeout,
                      static_cast<int32_t>(kDisplayLockTimeoutMs));
      last_timeout_trace_ms = now;
    }
    vTaskDelay(pdMS_TO_TICKS(10));
#endif
#if defined(MOTO_ESP_LIVE_PROTECTED)
    live_protection_.clear();
#endif
    request_render(requested);
    return false;
  }
#if defined(MOTO_ESP_LIVE_PROTECTED)
  if (live_protected && Live::candidate(live_result)) {
    {
      const std::unique_lock<std::mutex> state_lock(state_mutex_,std::try_to_lock);
      if (!state_lock.owns_lock()) handoff_reason=1;
      else if (!render_trial_ready_) handoff_reason=2;
      else if (!(snapshot_.state==moto::nav::NavState::Navigating &&
          snapshot_.has_destination && snapshot_.has_usable_fix && snapshot_.has_route_view &&
          !snapshot_.gnss_stale && !snapshot_.off_route && !snapshot_.route_request_in_flight &&
          Live::same_overlays(snapshot_,render_snapshot_))) handoff_reason=3;
      else if (snapshot_.route_id!=render_snapshot_.route_id ||
          snapshot_.route_generation!=render_snapshot_.route_generation) handoff_reason=4;
      else if (route_content_serial_!=render_route_content_serial_) handoff_reason=5;
      else if (geometry_sequence_!=render_geometry_sequence_) handoff_reason=9;
      else if (snapshot_.map_scene_revision!=render_snapshot_.map_scene_revision) handoff_reason=6;
      else if (map_geometry_serial_!=render_map_geometry_serial_) handoff_reason=7;
      else if ((pending_render_flags_.load(std::memory_order_acquire)&RenderNavigation)!=0U) handoff_reason=8;
      else {
        trial_handoff_ms=monotonic_ms();
        handoff_reason=static_cast<int>(render_shadow_.current_status(*shadow_view,trial_handoff_ms));
        if (!handoff_reason && snapshot_.has_speed_alert &&
            (!speed_alert_received_ms_ || trial_handoff_ms<speed_alert_received_ms_ ||
             trial_handoff_ms-speed_alert_received_ms_>=2500U))
          handoff_reason=3;
        if (!handoff_reason && !live_protection_.audit_current(trial_handoff_ms))
          handoff_reason=10;
      }
    }
    if (!trial_handoff_ms) trial_handoff_ms=monotonic_ms();
    if (!handoff_reason) live_applied=true;
    else {
      const bool ready=Live::has_legacy(live_result);
      live_result=Live::Result::Late;
      live_protection_.clear();
      if (!ready) {
        board_port_unlock();
        const auto start=esp_timer_get_time();
        presenter_.project_current_geometry(render_snapshot_);
        live_late_us=static_cast<std::uint64_t>(esp_timer_get_time()-start);
#if defined(MOTO_ESP_CURVE_ZOOM_EXPERIMENT) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
        projection_total_us+=live_late_us;
        projection_max_us=std::max(projection_max_us,projection_us+live_late_us);
#endif
        if (!board_port_lock(kDisplayLockTimeoutMs)) {
          moto_diag_event(MotoDiagEvent::RenderLockTimeout,kDisplayLockTimeoutMs);
          request_render(requested);
          return false;
        }
      }
    }
  }
#endif
#if defined(MOTO_ESP_REPLAY_PROTECTED)
  if (replay_protected) {
    const auto first_wait=static_cast<std::uint64_t>(esp_timer_get_time()-bench_projection_done);
    protected_first_wait_max=std::max(protected_first_wait_max,first_wait);
    if (moto::offload::ReplayParityAdapter::protected_local(protected_result)) {
      {
        const std::unique_lock<std::mutex> state_lock(state_mutex_,std::try_to_lock);
        if (!state_lock.owns_lock()) protected_handoff=ProtectedHandoff::LockBusy;
        else {
          protected_handoff=moto::offload::ReplayParityAdapter::protected_snapshot_reason(
              snapshot_,render_snapshot_,
              {route_content_serial_,geometry_sequence_,map_geometry_serial_},
              {render_route_content_serial_,render_geometry_sequence_,render_map_geometry_serial_},false);
          // Keep the pending-navigation load at the final guard boundary,
          // after geometry checks, just as in live parity.
          if (protected_handoff==ProtectedHandoff::Ready &&
              (pending_render_flags_.load(std::memory_order_acquire)&RenderNavigation)!=0U)
            protected_handoff=ProtectedHandoff::PendingNavigation;
          if (protected_handoff==ProtectedHandoff::Ready)
            protected_handoff=replay_parity_.only_current_reason(monotonic_ms());
        }
      }
      if (protected_handoff!=ProtectedHandoff::Ready) {
        protected_late_wait_max=std::max(protected_late_wait_max,first_wait);
        protected_legacy_ready=moto::offload::ReplayParityAdapter::protected_has_legacy(protected_result);
        protected_result=ProtectedResult::Late;
        // Never publish the rejected offload candidate. Both paths revoke
        // qualification. AuditMatch already computed this exact legacy frame:
        // retain the LVGL lock, avoid a redundant projection and relock.
        // Fast must release the display lock before computing legacy.
        if (protected_legacy_ready) {
          replay_parity_.invalidate_protection();
        } else {
          board_port_unlock();
          const auto start=esp_timer_get_time();
          replay_parity_.invalidate_protection();
          presenter_.project_current_geometry(render_snapshot_);
          protected_late_projection_us=static_cast<std::uint64_t>(esp_timer_get_time()-start);
#if defined(MOTO_ESP_CURVE_ZOOM_EXPERIMENT) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
          projection_total_us+=protected_late_projection_us;
          projection_max_us=std::max(projection_max_us,projection_us+protected_late_projection_us);
#endif
          const auto relock_start=esp_timer_get_time();
          if (!board_port_lock(kDisplayLockTimeoutMs)) {
            ++nav_bench_timeouts;
            ++protected_relock_timeout;
            request_render(requested);
            return false;
          }
          protected_relock_wait_max=std::max(protected_relock_wait_max,
              static_cast<std::uint64_t>(esp_timer_get_time()-relock_start));
        }
      }
    }
  }
#endif
#if defined(ESP_PLATFORM) && (defined(MOTO_ESP_CURVE_ZOOM_EXPERIMENT) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT))
  const std::uint64_t lock_done_us =
      static_cast<std::uint64_t>(esp_timer_get_time());
  auto lock_wait_us=lock_done_us-projection_done_us;
#if defined(MOTO_ESP_REPLAY_PROTECTED)
  lock_wait_us-=std::min(lock_wait_us,protected_late_projection_us);
#endif
#if defined(MOTO_ESP_LIVE_PROTECTED)
  lock_wait_us-=std::min(lock_wait_us,live_late_us);
#endif
  lock_wait_max_us=std::max(lock_wait_max_us,lock_wait_us);
#endif
#ifdef ESP_PLATFORM
  const auto bench_lock_done = bench_measuring ? esp_timer_get_time() : 0;
  if (trace_render) moto_diag_event(MotoDiagEvent::RenderPhase, 4); // LVGL acquired
#endif
  // Do not wait for state_mutex_ while holding the LVGL lock. A raced
  // navigation update or expired scene selects the same legacy state that
  // this render would have used without the experiment. No BLE/LVGL call
  // under the navigation mutex; the parity frame has no independent HUD
  // or geometry semantics and cannot outlive its legacy reference.
  const moto_ui_state_t* published=&presenter_.ui_state();
#if defined(MOTO_ESP_REPLAY_PROTECTED)
  if (replay_protected && moto::offload::ReplayParityAdapter::protected_local(protected_result))
    published=&render_trial_ui_;
#endif
#if defined(MOTO_ESP_REPLAY_ONLY)
  if (replay_only) {
    // Recheck freshness at publication. On failure publish HUD without any map.
    if (only_ready && !replay_parity_.only_current(monotonic_ms())) only_ready=false;
    if (!only_ready) render_trial_ui_=presenter_.ui_state();
    published=&render_trial_ui_;
  }
#endif
#if defined(MOTO_ESP_RENDER_SHADOW)
  render_trial_applied_=false;
#if defined(MOTO_ESP_LIVE_PROTECTED)
  if (live_applied) {published=&render_trial_ui_;render_trial_applied_=true;}
#endif
  if (trial_candidate && shadow_view
#if defined(MOTO_ESP_REPLAY_PARITY)
      && !bench_measuring
#endif
      ) {
    const std::unique_lock<std::mutex> state_lock(state_mutex_,std::try_to_lock);
    if (!state_lock.owns_lock()) handoff_reason=1;
    else if (!render_trial_ready_) handoff_reason=2;
    else if (!(snapshot_.state==moto::nav::NavState::Navigating &&
        snapshot_.has_destination && snapshot_.has_usable_fix &&
        snapshot_.has_route_view && !snapshot_.gnss_stale && !snapshot_.off_route &&
        !snapshot_.route_request_in_flight)) handoff_reason=3;
    else if (snapshot_.route_id!=render_snapshot_.route_id ||
        snapshot_.route_generation!=render_snapshot_.route_generation) handoff_reason=4;
    else if (route_content_serial_!=render_route_content_serial_) handoff_reason=5;
    // Still reject a raced anchor update: the old frame used the old pose.
    else if (geometry_sequence_!=render_geometry_sequence_) handoff_reason=9;
    else if (snapshot_.map_scene_revision!=render_snapshot_.map_scene_revision)
      handoff_reason=6;
    else if (map_geometry_serial_!=render_map_geometry_serial_) handoff_reason=7;
    else if ((pending_render_flags_.load(std::memory_order_acquire)&RenderNavigation)!=0U)
      handoff_reason=8;
    else {
      trial_handoff_ms=monotonic_ms();
      handoff_reason=static_cast<int>(render_shadow_.current_status(*shadow_view,trial_handoff_ms));
    }
    if (!trial_handoff_ms) trial_handoff_ms=monotonic_ms();
    if (handoff_reason==0) {
      published=&render_trial_ui_;
      render_trial_applied_=true;
    }
  }
#endif
  if (navigation) {
    moto_nav_ui_set_phone_connection(render_phone_connection_);
    if (published==&presenter_.ui_state()) presenter_.apply_to_lvgl();
    else moto_nav_ui_set_state(published);
    if (render_waypoint_clear_) moto_nav_ui_clear_waypoint_reached();
    if (render_waypoint_index_ > 0)
      moto_nav_ui_show_waypoint_reached(render_waypoint_index_,
                                       render_waypoint_total_);
  } else if (motion) {
    moto_nav_ui_set_motion_state(published);
  }
#ifdef ESP_PLATFORM
  if (trace_render) {
    moto_diag_event(MotoDiagEvent::RenderPhase, 5); // UI method returned
    const auto& state = *published;
    moto_diag_event(MotoDiagEvent::Render,
                    static_cast<int32_t>(state.maneuver),
                    static_cast<int32_t>(state.distance_to_maneuver_m),
                    static_cast<int32_t>(state.route_point_count),
                    static_cast<int32_t>(state.road_polyline_count),
                    static_cast<int32_t>(state.maneuver_map_zoom_active));
  }
#endif
  board_port_unlock();
#if defined(MOTO_ESP_REPLAY_PROTECTED)
  if (replay_protected && (navigation || motion)) {
    ++protected_counts[static_cast<unsigned>(protected_result)];
    if (protected_result==ProtectedResult::Late) {
      ++protected_late_reasons[static_cast<unsigned>(protected_handoff)];
      if (protected_legacy_ready) ++protected_late_audit;
      else {
        ++protected_late_fast;
        protected_reproject_total+=protected_late_projection_us;
      }
    }
    const auto now=monotonic_ms();
    if (!protected_log_ms || now-protected_log_ms>=2000U) {
      log_protected("REPLAY_PROTECTED");
      log_protected_handoff("REPLAY_PROTECTED_HANDOFF");
      protected_log_ms=now;
    }
  }
#endif
#if defined(MOTO_ESP_REPLAY_ONLY)
  if (replay_only && (navigation || motion)) {
    if (render_snapshot_.state==moto::nav::NavState::Navigating) {
      ++only_guided;
      if (only_ready) ++only_visible; else ++only_blank;
    } else ++only_other;
    const auto now=monotonic_ms();
    if (!only_log_ms || now-only_log_ms>=2000U) {
      ESP_LOGI(kTag,"REPLAY_OFFLOAD_ONLY guided=%u visible=%u blank=%u other=%u",
          only_guided,only_visible,only_blank,only_other);
      only_log_ms=now;
    }
  }
#endif
#if defined(ESP_PLATFORM) && defined(MOTO_ESP_RENDER_SHADOW)
  // Idle is not a failed parity frame. Keep the denominator limited to
  // guided navigation; still record missing/expired cameras while guided.
  // Render-task-owned counters, no logging while either mutex is held.
  static unsigned handoff_counts[16]{};
  const bool handoff_diag=moto_diag_mode()!=0;
#if defined(MOTO_ESP_LIVE_PROTECTED)
  // Live counters are separate from parity: a fast frame was NOT audited.
  static unsigned live_counts[10]{},live_reasons[16]{};
  static std::uint64_t live_log_ms=0;
  if (live_protected && render_snapshot_.state==moto::nav::NavState::Navigating) {
    ++live_counts[static_cast<unsigned>(live_result)];
    if (live_result==Live::Result::Late) ++live_reasons[handoff_reason];
    const auto now=monotonic_ms();
    if (!live_log_ms || now-live_log_ms>=2000U) {
      unsigned fallback=0;
      for (unsigned i=3;i<10;++i) fallback+=live_counts[i];
      ESP_LOGI(kTag,"RENDER_LIVE_PROTECTED fast=%u audit=%u fallback=%u late=%u no_view=%u geometry=%u unsupported=%u envelope=%u mismatch=%u projection=%u",
          live_counts[1],live_counts[2],fallback,live_counts[9],live_counts[3],
          live_counts[4],live_counts[5],live_counts[6],live_counts[7],live_counts[8]);
      moto_diag_event(MotoDiagEvent::RenderLiveProtected,live_counts[1],live_counts[2],
          fallback,live_counts[9],live_counts[7]);
      moto_diag_event(MotoDiagEvent::RenderLiveFallback,live_counts[3],live_counts[4],
          live_counts[5],live_counts[6],live_counts[8]);
      if (handoff_diag) {
        for (int reason=1;reason<16;++reason)
          if (live_reasons[reason]) moto_diag_event(MotoDiagEvent::RenderHandoff,reason,live_reasons[reason]);
        if (shadow_view) {
          const auto age=[&](std::uint64_t t)->std::int32_t {
            if (t<shadow_view->received_ms) return -1;
            return static_cast<std::int32_t>(std::min<std::uint64_t>(
                2147483647ULL,t-shadow_view->received_ms+shadow_view->camera.fix_age_ms));
          };
          moto_diag_event(MotoDiagEvent::RenderCameraAge,
              static_cast<std::int32_t>(shadow_view->camera.camera_serial),
              shadow_view->camera.fix_age_ms,age(trial_view_ms),
              trial_handoff_ms ? age(trial_handoff_ms) : -1,
              trial_handoff_ms ? handoff_reason : -1);
        }
      }
      for (auto& n:live_counts) n=0;
      for (auto& n:live_reasons) n=0;
      live_log_ms=now;
    }
  } else {
    for (auto& n:live_counts) n=0;
    for (auto& n:live_reasons) n=0;
    live_log_ms=0;
  }
#endif
  if (trial_requested && render_snapshot_.state==moto::nav::NavState::Navigating
#if defined(MOTO_ESP_LIVE_PROTECTED)
      && !live_protected
#endif
      ) {
    if (handoff_diag && trial_candidate && trial_handoff_ms)
      ++handoff_counts[handoff_reason];
    if (render_trial_applied_) ++render_trial_accepted_;
    else ++render_trial_fallback_;
    const auto now=monotonic_ms();
    if (now-render_trial_log_ms_>=2000U) {
      ESP_LOGI(kTag,"RENDER_PARITY accepted=%u fallback=%u last=%u applied=%u camera=%u",
          render_trial_accepted_,render_trial_fallback_,
          static_cast<unsigned>(trial_result),render_trial_applied_ ? 1U : 0U,
          shadow_view ? shadow_view->camera.camera_serial : 0U);
      moto_diag_event(MotoDiagEvent::RenderParity,
          static_cast<std::int32_t>(render_trial_accepted_),
          static_cast<std::int32_t>(render_trial_fallback_),
          static_cast<std::int32_t>(trial_result),render_trial_applied_ ? 1 : 0,
          shadow_view ? static_cast<std::int32_t>(shadow_view->camera.camera_serial) : 0);
      if (shadow_view) {
        const auto legacy_zoom=static_cast<int>(std::lround(presenter_.applied_zoom_factor()*100.0));
        const int flags=(presenter_.ui_state().maneuver_map_zoom_active ? 1 : 0) |
            ((shadow_view->camera.flags & 2U) ? 2 : 0) | (trial_local_zoom ? 4 : 0);
        ESP_LOGI(kTag,"RENDER_PARITY_ZOOM legacy_x100=%d target_q12=%u local_q12=%u flags=%d camera=%u",
            legacy_zoom,static_cast<unsigned>(shadow_view->camera.scale_q12),
            static_cast<unsigned>(trial_local_scale),flags,
            static_cast<unsigned>(shadow_view->camera.camera_serial));
        moto_diag_event(MotoDiagEvent::RenderParityZoom,legacy_zoom,
            shadow_view->camera.scale_q12,trial_local_scale,flags,
            static_cast<std::int32_t>(shadow_view->camera.camera_serial));
      }
      // Same diagnostic event ABI; now the aligned pose is the normal
      // trial pose. No second diagnostic projection or invented pose delta.
      if (moto_diag_mode()!=0) {
        using namespace moto::offload;
        int status=10+static_cast<int>(view_status);
        int aligned_result=-1,raw_route=0;
        const auto serial=shadow_view ? shadow_view->camera.camera_serial : 0U;
        if (shadow_view) {
          status=static_cast<int>(trial_shared_pose.status);
          raw_route=static_cast<int>(trial_shared_pose.route);
          if (trial_shared_pose.camera && trial_shared_pose.route==RawRouteMatch::Match)
            aligned_result=static_cast<int>(trial_result);
        }
        if (render_trial_applied_) status=static_cast<int>(AlignedProbeStatus::LiveMatched);
        else if (trial_candidate) status=static_cast<int>(AlignedProbeStatus::HandoffRejected);
        ESP_LOGI(kTag,"RENDER_SHARED_POSE status=%d result=%u raw_route=%d camera=%u",
            status,static_cast<unsigned>(trial_result),raw_route,static_cast<unsigned>(serial));
        moto_diag_event(MotoDiagEvent::RenderAligned,status,
            static_cast<std::int32_t>(trial_result),aligned_result,raw_route,
            static_cast<std::int32_t>(serial));
      }
      if (handoff_diag) {
        for (int reason=0;reason<16;++reason) {
          if (!handoff_counts[reason]) continue;
          moto_diag_event(MotoDiagEvent::RenderHandoff,reason,
              static_cast<std::int32_t>(handoff_counts[reason]));
        }
        if (shadow_view) {
          const auto age=[&](std::uint64_t t)->std::int32_t {
            if (t<shadow_view->received_ms) return -1;
            return static_cast<std::int32_t>(std::min<std::uint64_t>(
                2147483647ULL,t-shadow_view->received_ms+shadow_view->camera.fix_age_ms));
          };
          moto_diag_event(MotoDiagEvent::RenderCameraAge,
              static_cast<std::int32_t>(shadow_view->camera.camera_serial),
              shadow_view->camera.fix_age_ms,age(trial_view_ms),
              trial_handoff_ms ? age(trial_handoff_ms) : -1,
              trial_handoff_ms ? handoff_reason : -1);
          using moto::offload::AlignedProbeStatus;
          if (trial_measured_center &&
              (trial_shared_pose.status==AlignedProbeStatus::Compared ||
               trial_shared_pose.status==AlignedProbeStatus::PoseOutOfRange)) {
            const auto predicted=moto::offload::quantize_in_map_basis(
                render_map_basis_.origin,render_snapshot_.route_view_origin);
            if (predicted) {
              const auto& scene=*shadow_view->scene;
              const auto margin=[&](moto::ble::RenderPoint p)->std::int32_t {
                return std::min({int(p.x)-int(scene.min_x),int(scene.max_x)-int(p.x),
                    int(p.y)-int(scene.min_y),int(scene.max_y)-int(p.y)});
              };
              const auto dx=int(predicted->x)-int(trial_measured_center->x);
              const auto dy=int(predicted->y)-int(trial_measured_center->y);
              moto_diag_event(MotoDiagEvent::RenderPrediction,
                  static_cast<std::int32_t>(shadow_view->camera.camera_serial),
                  static_cast<std::int32_t>(std::lround(std::hypot(double(dx),double(dy))*12.5)),
                  margin(*trial_measured_center),margin(*predicted),
                  static_cast<std::int32_t>(trial_shared_pose.status));
            }
          }
        }
      }
      for (auto& count:handoff_counts) count=0;
      render_trial_log_ms_=now;
      render_trial_accepted_=render_trial_fallback_=0;
    }
  } else {
    for (auto& count:handoff_counts) count=0;
    render_trial_log_ms_=0;
    render_trial_accepted_=render_trial_fallback_=0;
  }
#endif
#ifdef ESP_PLATFORM
  if (bench_measuring) {
    auto projection = static_cast<std::uint64_t>(bench_projection_done - bench_projection_start);
    auto lock = static_cast<std::uint64_t>(bench_lock_done - bench_projection_done);
#if defined(MOTO_ESP_REPLAY_PROTECTED)
    projection+=protected_late_projection_us;
    lock-=std::min(lock,protected_late_projection_us);
#endif
    const auto apply = static_cast<std::uint64_t>(esp_timer_get_time() - bench_lock_done);
    nav_bench_projection += projection;
    nav_bench_proj_max = std::max(nav_bench_proj_max, projection);
    nav_bench_lock_max = std::max(nav_bench_lock_max, lock);
    nav_bench_apply_max = std::max(nav_bench_apply_max, apply);
    ++nav_bench_count;
  }
#endif
#if defined(ESP_PLATFORM) && (defined(MOTO_ESP_CURVE_ZOOM_EXPERIMENT) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT))
  static std::uint64_t lvgl_apply_max_us = 0;
  const std::uint64_t unlock_done_us =
      static_cast<std::uint64_t>(esp_timer_get_time());
  lvgl_apply_max_us = std::max(lvgl_apply_max_us,
                               unlock_done_us - lock_done_us);
  if (navigation || motion) ++telemetry_frames;
  const std::uint64_t end_us =
      static_cast<std::uint64_t>(esp_timer_get_time());
  if (end_us - telemetry_window_us >= 5'000'000ULL) {
    const std::uint64_t elapsed_us = end_us - telemetry_window_us;
    ESP_LOGI(kTag,
             "NAV_EXP render=%lu/5s hz=%lu projection_avg=%luus max=%luus "
             "lock_max=%luus apply_max=%luus zoom_x100=%lu int_free=%lu psram_free=%lu",
             static_cast<unsigned long>(telemetry_frames),
             static_cast<unsigned long>(
                 telemetry_frames * 1'000'000ULL / elapsed_us),
             static_cast<unsigned long>(
                 telemetry_frames ? projection_total_us / telemetry_frames : 0),
             static_cast<unsigned long>(projection_max_us),
             static_cast<unsigned long>(lock_wait_max_us),
             static_cast<unsigned long>(lvgl_apply_max_us),
             static_cast<unsigned long>(
                 std::lround(presenter_.applied_zoom_factor() * 100.0)),
             static_cast<unsigned long>(
                 heap_caps_get_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)),
             static_cast<unsigned long>(
                 heap_caps_get_free_size(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)));
    telemetry_window_us = end_us;
    telemetry_frames = 0;
    projection_total_us = 0;
    projection_max_us = 0;
    lock_wait_max_us = 0;
    lvgl_apply_max_us = 0;
  }
#endif
  return navigation || motion;
}

#ifdef ESP_PLATFORM
void PhoneNavBridge::render_task(void* context) {
  // One observation at task entry, no hot-loop instrumentation. For the
  // unpinned alternate profile this is only the initial executing core.
#if defined(MOTO_ESP_LIVE_PROTECTED)
  ESP_LOGW(kTag,"LIVE_PROTECTED_BUILD enabled=1 requires_bit20=1 audit_ms=500 experimental=1");
#endif
  ESP_LOGI(kTag, "NAV_RENDER_STARTED actual_core=%d priority=%u",
           static_cast<int>(xPortGetCoreID()),
           static_cast<unsigned>(uxTaskPriorityGet(nullptr)));
  static_cast<PhoneNavBridge*>(context)->run_renderer();
}

void PhoneNavBridge::run_renderer() {
  // Motion-only requests are paced; critical BLE updates must remain immediate.
  moto::nav::MotionRenderPacingClock pacing;
  while (true) {
    ulTaskNotifyTake(pdTRUE, portMAX_DELAY);
    while (true) {
      const std::uint32_t pending =
          pending_render_flags_.load(std::memory_order_acquire);
      if (pending == 0U) break;
      if (pending == RenderMotion) {
        float speed_mps = 0.0F;
        float heading_deg = 0.0F;
        {
          const std::lock_guard<std::mutex> lock(state_mutex_);
          speed_mps = snapshot_.speed_mps;
          heading_deg = snapshot_.heading_deg;
        }
        const bool force_moving_period = board_port_display_profile_stationary_bench()
#if !defined(MOTO_ESP_BENCH_REPLAY)
            || board_port_display_profile_auto_bench()
#endif
            ;
        const std::uint32_t period = force_moving_period
            ? moto::nav::kMovingMotionPeriodMs
            : moto::nav::motion_render_period_ms(speed_mps, pacing.last_heading_deg(), heading_deg);
        const std::uint32_t wait = pacing.wait_ms(monotonic_ms(), period);
        if (wait > 0U) {
          // Keep the motion flag pending. A critical navigation notification
          // interrupts this wait and will bypass the motion throttle.
          ulTaskNotifyTake(pdTRUE,
                           std::max<TickType_t>(1, pdMS_TO_TICKS(wait)));
          continue;
        }
      }
      // Capture the start of preparation/lock/apply, but only publish that
      // timestamp after a successful update. Critical navigation requests
      // still bypass the wait above and refresh the same pacing clock.
      const auto start_ms = monotonic_ms();
      const bool applied = render_pending();
      if (applied) {
        pacing.record_result(true, start_ms, monotonic_ms(),
                             render_snapshot_.heading_deg);
      }
    }
  }
}
#endif

// Only Android owns the route plan; ESP32 may request a guarded skip.
void PhoneNavBridge::waypoint_skip_command(void* context) {
  auto* self = static_cast<PhoneNavBridge*>(context);
  {
    const std::lock_guard<std::mutex> lock(self->state_mutex_);
    if (self->snapshot_.state != moto::nav::NavState::Navigating ||
        !self->snapshot_.has_pending_waypoints ||
        !self->snapshot_.has_destination ||
        self->snapshot_.route_request_in_flight) return;
  }
  moto::ble::DeviceCommand command;
  command.kind = moto::ble::DeviceCommandKind::SkipNextWaypoint;
  command.page = moto::ble::DisplayPage::Navigation;
  self->send_device_command(command);
}

void PhoneNavBridge::send_device_command(moto::ble::DeviceCommand command) {
  SendCallback sender = nullptr;
  void* sender_context = nullptr;
  {
    const std::lock_guard<std::mutex> lock(state_mutex_);
    if (sender_ == nullptr || !link_active_) {
      return;
    }
    sender = sender_;
    sender_context = sender_context_;
    command.command_id = next_command_id_;
    ++next_command_id_;
    if (next_command_id_ == 0) {
      next_command_id_ = 1;
    }
  }
  command.event_time_ms = static_cast<std::uint32_t>(monotonic_ms());
  const moto::ble::Message message = command;
  // Sending can block briefly and can cause Core/NimBLE callbacks. Never keep
  // state_mutex_ held across this boundary.
  sender(message, moto::ble::AckRequested | moto::ble::Urgent,
         sender_context);
}

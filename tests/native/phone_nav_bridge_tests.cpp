#include "phone_nav_bridge.h"
#include "motion_render_pacing.h"
#include "coffee_pause_policy.hpp"
#include "phone_nav_bridge_test_probe.hpp"

#include <atomic>
#include <chrono>
#include <cstdlib>
#include <iostream>
#include <string>
#include <thread>
#include <vector>

namespace {

int failures = 0;

void pump(PhoneNavBridge& bridge) {
  bridge.render_pending_for_test();
}

#define CHECK(condition)                                                   \
  do {                                                                     \
    if (!(condition)) {                                                    \
      std::cerr << __FILE__ << ':' << __LINE__                             \
                << " CHECK failed: " #condition << '\n';                  \
      ++failures;                                                          \
    }                                                                      \
  } while (false)

moto::ble::ReassembledMessage make_message(
    const moto::ble::Message& message,
    std::uint16_t sequence) {
  const moto::ble::BytesResult encoded = moto::ble::encode_message(message);
  if (!encoded.ok()) {
    std::cerr << "Could not encode bridge test message\n";
    ++failures;
    return {};
  }
  moto::ble::ReassembledMessage result;
  result.type = moto::ble::message_type(message);
  result.sequence = sequence;
  result.payload = encoded.value;
  return result;
}

struct ReentrantSenderContext {
  PhoneNavBridge* bridge = nullptr;
  int calls = 0;
  moto::ble::DisplayPage last_page = moto::ble::DisplayPage::Navigation;
};

bool reentrant_sender(const moto::ble::Message& message,
                      std::uint8_t,
                      void* context) {
  auto* sender = static_cast<ReentrantSenderContext*>(context);
  const auto* command = std::get_if<moto::ble::DeviceCommand>(&message);
  if (command == nullptr) {
    return false;
  }
  ++sender->calls;
  sender->last_page = command->page;

  // A real transport can synchronously reject a send or cause a link callback.
  // This re-entry deadlocks if PhoneNavBridge keeps state_mutex_ while sending.
  sender->bridge->on_link_state(false);
  return true;
}

struct CommandSenderContext {
  std::vector<moto::ble::DeviceCommand> commands;
  std::vector<std::uint8_t> flags;
};

bool record_command_sender(const moto::ble::Message& message,
                         std::uint8_t flags,
                         void* context) {
  auto* sender = static_cast<CommandSenderContext*>(context);
  const auto* command = std::get_if<moto::ble::DeviceCommand>(&message);
  if (command == nullptr) return false;
  sender->commands.push_back(*command);
  sender->flags.push_back(flags);
  return true;
}

void test_sender_is_called_without_bridge_state_lock() {
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  ReentrantSenderContext sender{&bridge};
  bridge.set_sender(reentrant_sender, &sender);
  bridge.install_ui_callbacks();
  bridge.on_link_state(true);

  moto::ble::NavigationSnapshot nav;
  nav.state = moto::ble::NavigationState::Navigating;
  nav.flags = moto::ble::NavigationHasDestination |
              moto::ble::NavigationHasPendingWaypoints;
  CHECK(bridge.on_message(make_message(nav, 1)) == moto::ble::AckStatus::Ok);
  moto::test::emit_waypoint_skip();
  CHECK(sender.calls == 1);
  CHECK(sender.last_page == moto::ble::DisplayPage::Navigation);
}

void test_power_monitor_tracks_arrival_and_phone_reconnection() {
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  CHECK(!bridge.has_ever_connected());
  CHECK(!bridge.phone_connected());
  CHECK(!bridge.phone_arrived());

  bridge.on_link_state(true);
  CHECK(!bridge.has_ever_connected());
  CHECK(!bridge.phone_connected());
  moto::ble::ConnectionStatus ready;
  ready.role = moto::ble::EndpointRole::Phone;
  ready.state = moto::ble::ConnectionState::Ready;
  ready.session_id = 77;
  CHECK(bridge.on_message(make_message(ready, 100)) == moto::ble::AckStatus::Ok);
  CHECK(bridge.has_ever_connected());
  CHECK(bridge.phone_connected());
  moto::ble::NavigationSnapshot nav;
  nav.state = moto::ble::NavigationState::Navigating;
  CHECK(bridge.on_message(make_message(moto::ble::Message{nav}, 101)) ==
        moto::ble::AckStatus::Ok);
  CHECK(!bridge.phone_arrived());

  nav.state = moto::ble::NavigationState::Arrived;
  CHECK(bridge.on_message(make_message(moto::ble::Message{nav}, 102)) ==
        moto::ble::AckStatus::Ok);
  CHECK(bridge.phone_arrived());
  nav.state = moto::ble::NavigationState::Navigating;
  CHECK(bridge.on_message(make_message(moto::ble::Message{nav}, 103)) ==
        moto::ble::AckStatus::Ok);
  CHECK(!bridge.phone_arrived());

  bridge.on_link_state(false);
  CHECK(bridge.has_ever_connected());
  CHECK(!bridge.phone_connected());
  CHECK(!bridge.phone_arrived());
  bridge.on_link_state(true);
  CHECK(!bridge.phone_connected());
  CHECK(bridge.has_ever_connected());
  ready.session_id = 78;
  CHECK(bridge.on_message(make_message(ready, 104)) == moto::ble::AckStatus::Ok);
  CHECK(bridge.phone_connected());
}

void test_partial_reconnect_preserves_power_deadline() {
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  CoffeePausePolicy policy;
  using State = CoffeePausePolicy::State;
  auto tick = [&](std::uint64_t now) {
    return policy.update(now, bridge.has_ever_connected(),
                         bridge.phone_connected(), bridge.phone_arrived(),
                         1, bridge.voluntary_close());
  };
  moto::ble::ConnectionStatus status;
  status.role = moto::ble::EndpointRole::Phone;
  status.state = moto::ble::ConnectionState::Ready;
  status.session_id = 81;
  bridge.on_link_state(true);
  CHECK(bridge.on_message(make_message(status, 1)) == moto::ble::AckStatus::Ok);
  CHECK(tick(0) == State::Awake);
  bridge.on_link_state(false);
  CHECK(tick(100) == State::Awake);
  CHECK(tick(30100) == State::Paused);
  bridge.on_link_state(true);
  status.state = moto::ble::ConnectionState::Starting;
  status.session_id = 82;
  CHECK(bridge.on_message(make_message(status, 2)) == moto::ble::AckStatus::Ok);
  CHECK(tick(45000) == State::Paused);
  bridge.on_link_state(false);
  bridge.on_link_state(true);
  CHECK(tick(60100) == State::PowerOffAfterLoss);
  status.state = moto::ble::ConnectionState::Ready;
  CHECK(bridge.on_message(make_message(status, 3)) == moto::ble::AckStatus::Ok);
  CHECK(tick(61000) == State::Awake);
  status.state = moto::ble::ConnectionState::Closing;
  CHECK(bridge.on_message(make_message(status, 4)) == moto::ble::AckStatus::Ok);
  bridge.on_link_state(false);
  CHECK(tick(62000) == State::Awake);
  bridge.on_link_state(true);
  status.state = moto::ble::ConnectionState::Starting;
  status.session_id = 83;
  CHECK(bridge.on_message(make_message(status, 5)) == moto::ble::AckStatus::Ok);
  CHECK(bridge.voluntary_close());
  CHECK(tick(92000) == State::Awake);
  CHECK(tick(182000) == State::PowerOffAfterClosing);
}

void test_coffee_timeout_settings_require_handshake_and_survive_disconnect() {
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  CHECK(bridge.coffee_timeout_minutes() == 10);
  CHECK(bridge.on_message(make_message(
      moto::ble::PowerPolicy{30}, 1)) == moto::ble::AckStatus::InvalidState);
  bridge.on_link_state(true);
  CHECK(bridge.on_message(make_message(
      moto::ble::PowerPolicy{30}, 2)) == moto::ble::AckStatus::InvalidState);
  moto::ble::ConnectionStatus connected;
  connected.role = moto::ble::EndpointRole::Phone;
  connected.state = moto::ble::ConnectionState::Ready;
  connected.session_id = 77;
  connected.max_frame_size = 185;
  CHECK(bridge.on_message(make_message(connected, 3)) ==
        moto::ble::AckStatus::Ok);
  CHECK(bridge.on_message(make_message(
      moto::ble::PowerPolicy{30}, 4)) == moto::ble::AckStatus::Ok);
  CHECK(bridge.coffee_timeout_minutes() == 30);
  bridge.on_link_state(false);
  CHECK(bridge.coffee_timeout_minutes() == 30);
  CHECK(bridge.on_message(make_message(
      moto::ble::PowerPolicy{5}, 5)) == moto::ble::AckStatus::InvalidState);
  bridge.on_link_state(true);
  connected.session_id = 78;
  CHECK(bridge.on_message(make_message(connected, 6)) ==
        moto::ble::AckStatus::Ok);
  CHECK(bridge.on_message(make_message(
      moto::ble::PowerPolicy{5}, 7)) == moto::ble::AckStatus::Ok);
  CHECK(bridge.coffee_timeout_minutes() == 5);
}

void test_diagnostic_control_is_opt_in_and_requires_link() {
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  // OFF and no link by default, the control must not enable capture.
  CHECK(bridge.on_message(make_message(
      moto::ble::Message{moto::ble::DiagnosticControl{2}}, 1)) ==
      moto::ble::AckStatus::InvalidState);
  bridge.on_link_state(true);
  CHECK(bridge.on_message(make_message(
      moto::ble::Message{moto::ble::DiagnosticControl{1}}, 2)) ==
      moto::ble::AckStatus::Ok);
  CHECK(bridge.on_message(make_message(
      moto::ble::Message{moto::ble::DiagnosticControl{0}}, 3)) ==
      moto::ble::AckStatus::Ok);
  bridge.on_link_state(false);
  CHECK(bridge.on_message(make_message(
      moto::ble::Message{moto::ble::DiagnosticControl{2}}, 4)) ==
      moto::ble::AckStatus::InvalidState);
}

void test_navigation_and_touch_updates_are_serialized() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  bridge.install_ui_callbacks();
  bridge.on_link_state(true);

  constexpr int kIterations = 2'000;
  std::atomic<bool> begin{false};
  std::thread phone([&]() {
    while (!begin.load()) {
      std::this_thread::yield();
    }
    for (int index = 0; index < kIterations; ++index) {
      moto::ble::NavigationSnapshot snapshot;
      snapshot.state = moto::ble::NavigationState::Navigating;
      snapshot.network = moto::ble::NetworkState::Online;
      snapshot.flags = moto::ble::NavigationHasNextManeuver;
      snapshot.maneuver = (index % 2 == 0)
                              ? moto::ble::Maneuver::Left
                              : moto::ble::Maneuver::Right;
      snapshot.route_token = 17;
      snapshot.route_generation = 3;
      snapshot.road_name = "并发道路-" + std::to_string(index) +
                           std::string(32, static_cast<char>('a' + index % 26));
      snapshot.distance_to_maneuver_m = static_cast<std::uint32_t>(index);
      const auto message = make_message(
          moto::ble::Message{snapshot},
          static_cast<std::uint16_t>(index % 65'535 + 1));
      CHECK(bridge.on_message(message) == moto::ble::AckStatus::Ok);
    }
  });

  std::thread touch([&]() {
    while (!begin.load()) {
      std::this_thread::yield();
    }
    for (int index = 0; index < kIterations; ++index) {
      moto::test::emit_waypoint_skip();
    }
  });

  begin.store(true);
  phone.join();
  touch.join();

  // Thousands of producer updates collapse into the latest complete state;
  // none of the producer threads enters LVGL.
  CHECK(moto::test::phone_nav_bridge_apply_count() == 0);
  CHECK(moto::test::phone_nav_bridge_board_lock_count() == 0);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_apply_count() == 1);
  // Intentionally long stress-test labels are now hidden on the compact
  // street arc, but the latest phone snapshot must still be delivered.
  const std::string final_name = moto::test::phone_nav_bridge_last_road_name();
  CHECK(final_name.empty());
  CHECK(moto::test::phone_nav_bridge_last_distance_to_maneuver_m() ==
        static_cast<std::uint32_t>(kIterations - 1));
  CHECK(moto::test::phone_nav_bridge_last_maneuver() ==
        MOTO_MANEUVER_RIGHT);
}

void test_ble_submission_never_waits_for_lvgl_and_retries_latest_state() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);

  moto::ble::NavigationSnapshot first;
  first.state = moto::ble::NavigationState::Navigating;
  first.network = moto::ble::NetworkState::Online;
  first.flags = moto::ble::NavigationHasNextManeuver;
  first.route_token = 29;
  first.route_generation = 1;
  first.maneuver = moto::ble::Maneuver::Left;
  first.road_name = "旧状态";

  moto::test::phone_nav_bridge_set_board_lock_available(false);
  CHECK(bridge.on_message(make_message(first, 1)) ==
        moto::ble::AckStatus::Ok);
  CHECK(moto::test::phone_nav_bridge_board_lock_count() == 0);
  CHECK(moto::test::phone_nav_bridge_apply_count() == 0);

  // Only the render consumer attempts LVGL. Failure keeps the dirty bit and
  // the producer remains completely decoupled from that unavailable lock.
  CHECK(!bridge.render_pending_for_test());
  CHECK(moto::test::phone_nav_bridge_board_lock_count() == 1);
  CHECK(moto::test::phone_nav_bridge_apply_count() == 0);

  auto latest = first;
  latest.maneuver = moto::ble::Maneuver::Right;
  latest.road_name = "保留的最新状态";
  CHECK(bridge.on_message(make_message(latest, 2)) ==
        moto::ble::AckStatus::Ok);
  CHECK(moto::test::phone_nav_bridge_board_lock_count() == 1);

  moto::test::phone_nav_bridge_set_board_lock_available(true);
  CHECK(bridge.render_pending_for_test());
  CHECK(moto::test::phone_nav_bridge_apply_count() == 1);
  CHECK(moto::test::phone_nav_bridge_last_road_name() == "保留的最新状态");
  CHECK(moto::test::phone_nav_bridge_last_maneuver() ==
        MOTO_MANEUVER_RIGHT);
  CHECK(!bridge.render_pending_for_test());
  CHECK(moto::test::phone_nav_bridge_apply_count() == 1);
}

void test_phone_connection_lifecycle_reaches_the_ui() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);

  bridge.on_link_state(true);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_phone_connection() ==
        MOTO_UI_PHONE_CONNECTING);

  moto::ble::ConnectionStatus starting;
  starting.role = moto::ble::EndpointRole::Phone;
  starting.state = moto::ble::ConnectionState::Starting;
  starting.minimum_version = moto::ble::kProtocolVersion;
  starting.maximum_version = moto::ble::kProtocolVersion;
  starting.session_id = 1234;
  CHECK(bridge.on_message(make_message(starting, 10)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_phone_connection() ==
        MOTO_UI_PHONE_CONNECTING);

  starting.state = moto::ble::ConnectionState::Ready;
  CHECK(bridge.on_message(make_message(starting, 11)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_phone_connection() ==
        MOTO_UI_PHONE_ONLINE);

  moto::ble::NavigationSnapshot navigation;
  navigation.state = moto::ble::NavigationState::Navigating;
  navigation.network = moto::ble::NetworkState::Online;
  navigation.flags = moto::ble::NavigationHasNextManeuver;
  navigation.route_token = 17;
  navigation.route_generation = 1;
  navigation.road_name = "Previous turn";
  navigation.maneuver = moto::ble::Maneuver::Right;
  navigation.distance_to_maneuver_m = 88;
  CHECK(bridge.on_message(make_message(navigation, 12)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_distance_to_maneuver_m() == 88);

  bridge.on_link_state(false);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_phone_connection() ==
        MOTO_UI_PHONE_OFFLINE);
  CHECK(moto::test::phone_nav_bridge_last_distance_to_maneuver_m() == 0);
  CHECK(moto::test::phone_nav_bridge_last_road_name().empty());
}

void test_waypoint_skip_command_requires_active_stop() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  CommandSenderContext sender;
  bridge.set_sender(record_command_sender, &sender);
  bridge.install_ui_callbacks();
  bridge.on_link_state(true);
  // No navigation or visible stop: do not emit a command.
  moto::test::emit_waypoint_skip();
  CHECK(sender.commands.empty());

  moto::ble::NavigationSnapshot nav;
  nav.state = moto::ble::NavigationState::Navigating;
  nav.network = moto::ble::NetworkState::Online;
  nav.route_token = 123;
  nav.route_generation = 1;
  nav.flags = moto::ble::NavigationHasDestination |
              moto::ble::NavigationHasRouteView;
  CHECK(bridge.on_message(make_message(nav, 71)) ==
        moto::ble::AckStatus::Ok);
  // No geometry window and no marker is necessary: a distant skippable
  // intermediate stop is signalled by the dedicated navigation flag.
  nav.flags |= moto::ble::NavigationHasPendingWaypoints;
  CHECK(bridge.on_message(make_message(nav, 73)) == moto::ble::AckStatus::Ok);
  moto::test::emit_waypoint_skip();
  CHECK(sender.commands.size() == 1);
  if (!sender.commands.empty()) {
    CHECK(sender.commands[0].kind ==
          moto::ble::DeviceCommandKind::SkipNextWaypoint);
    CHECK(sender.commands[0].page == moto::ble::DisplayPage::Navigation);
  }
  nav.flags &= ~moto::ble::NavigationHasPendingWaypoints;
  CHECK(bridge.on_message(make_message(nav, 74)) == moto::ble::AckStatus::Ok);
  moto::test::emit_waypoint_skip();
  CHECK(sender.commands.size() == 1);
  bridge.on_link_state(false);
  moto::test::emit_waypoint_skip();
  CHECK(sender.commands.size() == 1);
}

void test_retired_media_and_page_commands_are_ignored() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  CommandSenderContext sender;
  bridge.set_sender(record_command_sender, &sender);
  bridge.install_ui_callbacks();
  bridge.on_link_state(true);

  moto::ble::ConnectionStatus ready;
  ready.role = moto::ble::EndpointRole::Phone;
  ready.state = moto::ble::ConnectionState::Starting;
  ready.minimum_version = moto::ble::kProtocolVersion;
  ready.maximum_version = moto::ble::kProtocolVersion;
  ready.capabilities = moto::ble::CapabilityMediaState |
                       moto::ble::CapabilityMusicCommands |
                       moto::ble::CapabilityCommandAck;
  ready.session_id = 4321;
  CHECK(bridge.on_message(make_message(ready, 20)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(!moto::test::phone_nav_bridge_music_page_enabled());
  ready.state = moto::ble::ConnectionState::Ready;
  CHECK(bridge.on_message(make_message(ready, 21)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(!moto::test::phone_nav_bridge_music_page_enabled());
  const int before_media = moto::test::phone_nav_bridge_apply_count();
  const int before_lock = moto::test::phone_nav_bridge_board_lock_count();

  moto::ble::MediaState media;
  media.flags = moto::ble::MediaConnected |
                moto::ble::MediaPlaying |
                moto::ble::MediaLikeAvailable;
  media.track_token = 88;
  media.position_s = 12;
  media.duration_s = 240;
  media.source_name = "APPLE MUSIC";
  media.track_title = "夜间骑行";
  media.artist_name = "MOTO GPS";
  CHECK(bridge.on_message(make_message(media, 22)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(!moto::test::phone_nav_bridge_media_connected());
  CHECK(moto::test::phone_nav_bridge_media_title().empty());
  CHECK(moto::test::phone_nav_bridge_apply_count() == before_media);
  CHECK(moto::test::phone_nav_bridge_board_lock_count() == before_lock);
  moto::test::emit_music_command(MOTO_MUSIC_PREVIOUS);
  moto::test::emit_music_command(MOTO_MUSIC_TOGGLE_PLAYBACK);
  moto::test::emit_music_command(MOTO_MUSIC_NEXT);
  moto::test::emit_music_command(MOTO_MUSIC_LIKE);
  moto::test::emit_page_change(MOTO_UI_PAGE_SPEED);
  CHECK(sender.commands.empty());
  CHECK(bridge.phone_connected());
}

void test_legacy_demo_route_token_does_not_inject_fake_roads() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  // Even an old iOS demo token must be treated as an ordinary phone route,
  // never as permission to generate Jinan geometry in production firmware.
  moto::ble::NavigationSnapshot snapshot;
  snapshot.state = moto::ble::NavigationState::Navigating;
  snapshot.network = moto::ble::NetworkState::Online;
  snapshot.route_token =
      moto::ble::route_token("demo-jinan-big-data-d-to-inspur-v2");
  snapshot.route_generation = 1;
  CHECK(bridge.on_message(make_message(snapshot, 45)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_road_point_count() == 0);
  CHECK(moto::test::phone_nav_bridge_last_road_polyline_count() == 0);
}

void test_map_scene_atomically_replaces_roads_at_capacity() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);

  moto::ble::NavigationSnapshot navigation;
  navigation.state = moto::ble::NavigationState::Navigating;
  navigation.network = moto::ble::NetworkState::Online;
  navigation.flags = moto::ble::NavigationHasRouteView;
  navigation.route_token = 77;
  navigation.route_generation = 1;
  navigation.heading_cdeg = 9'000;
  CHECK(bridge.on_message(make_message(navigation, 50)) ==
        moto::ble::AckStatus::Ok);

  moto::ble::RouteGeometry geometry;
  geometry.route_token = 77;
  geometry.route_generation = 1;
  geometry.total_point_count = 2;
  geometry.view_origin = {36'670'000, 117'130'000};
  geometry.points = {
      geometry.view_origin,
      {36'670'000, 117'131'000},
  };
  CHECK(bridge.on_message(make_message(geometry, 51)) ==
        moto::ble::AckStatus::Ok);

  moto::ble::MapScene first;
  first.scene_revision = 1;
  first.view_origin = geometry.view_origin;
  first.radius_m = 500;
  first.roads = {
      {moto::ble::MapRoadClass::Primary,
       {{36'670'000, 117'130'000}, {36'670'000, 117'131'000}}},
  };
  first.buildings = {
      {moto::ble::MapBuildingClass::Landmark,
       {{36'670'100, 117'130'100},
        {36'670'100, 117'130'200},
        {36'670'200, 117'130'200}}},
  };
  const int before_first = moto::test::phone_nav_bridge_apply_count();
  CHECK(bridge.on_message(make_message(first, 52)) ==
        moto::ble::AckStatus::Ok);
  CHECK(moto::test::phone_nav_bridge_apply_count() == before_first);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_apply_count() == before_first + 1);
  CHECK(moto::test::phone_nav_bridge_last_road_point_count() == 2);
  CHECK(moto::test::phone_nav_bridge_last_road_polyline_count() == 1);
  CHECK(moto::test::phone_nav_bridge_last_road_class() ==
        static_cast<std::uint8_t>(moto::ble::MapRoadClass::Primary));

  moto::ble::MapScene maximum;
  maximum.scene_revision = 2;
  maximum.view_origin = geometry.view_origin;
  maximum.radius_m = 700;
  for (std::size_t road_index = 0;
       road_index < moto::ble::kMaxMapSceneRoads; ++road_index) {
    moto::ble::MapRoadPolyline road;
    road.road_class = road_index == 0
                          ? moto::ble::MapRoadClass::Service
                          : moto::ble::MapRoadClass::Residential;
    for (std::size_t point_index = 0; point_index < 8; ++point_index) {
      road.points.push_back({
          geometry.view_origin.latitude_e6 +
              static_cast<std::int32_t>(road_index * 20 + point_index),
          geometry.view_origin.longitude_e6 +
              static_cast<std::int32_t>(road_index * 25 + point_index * 3),
      });
    }
    maximum.roads.push_back(std::move(road));
  }
  const int before_maximum = moto::test::phone_nav_bridge_apply_count();
  CHECK(bridge.on_message(make_message(maximum, 53)) ==
        moto::ble::AckStatus::Ok);
  CHECK(moto::test::phone_nav_bridge_apply_count() == before_maximum);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_apply_count() == before_maximum + 1);
  CHECK(moto::test::phone_nav_bridge_last_road_point_count() ==
        moto::ble::kMaxMapSceneRoadPoints);
  CHECK(moto::test::phone_nav_bridge_last_road_polyline_count() ==
        moto::ble::kMaxMapSceneRoads);
  CHECK(moto::test::phone_nav_bridge_last_road_class() ==
        static_cast<std::uint8_t>(moto::ble::MapRoadClass::Service));

  const int before_stale = moto::test::phone_nav_bridge_apply_count();
  CHECK(bridge.on_message(make_message(first, 54)) ==
        moto::ble::AckStatus::Duplicate);
  CHECK(moto::test::phone_nav_bridge_apply_count() == before_stale);
  CHECK(moto::test::phone_nav_bridge_last_road_point_count() ==
        moto::ble::kMaxMapSceneRoadPoints);

  moto::ble::MapScene empty;
  empty.scene_revision = 3;
  empty.view_origin = geometry.view_origin;
  empty.radius_m = 500;
  CHECK(bridge.on_message(make_message(empty, 55)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_road_point_count() == 0);
  CHECK(moto::test::phone_nav_bridge_last_road_polyline_count() == 0);
}

void test_imu_presentation_preserves_motion_phase_and_stale_course_is_ignored() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  // The IMU is usually ready before BLE. Its relative zero cannot become the
  // absolute heading when the phone finally connects.
  bridge.on_imu_sample(0.0F, 1);
  moto::ble::NavigationSnapshot navigation;
  navigation.state = moto::ble::NavigationState::Navigating;
  navigation.display_page = moto::ble::DisplayPage::Compass; // legacy wire value
  navigation.flags = moto::ble::NavigationHasFix |
                     moto::ble::NavigationHasRouteView |
                     moto::ble::NavigationHasNextManeuver;
  navigation.route_token = 77;
  navigation.route_generation = 1;
  moto::ble::RouteGeometry geometry;
  geometry.route_token = 77;
  geometry.route_generation = 1;
  geometry.total_point_count = 2;
  geometry.view_origin = {45'000'000, 9'000'000};
  geometry.points = {geometry.view_origin, {45'000'000, 9'001'000}};
  CHECK(bridge.on_message(make_message(geometry, 10)) == moto::ble::AckStatus::Ok);
  navigation.maneuver = moto::ble::Maneuver::Left;
  navigation.distance_to_maneuver_m = 140;
  navigation.heading_cdeg = 9'000;
  navigation.speed_deci_kph = 360;
  CHECK(bridge.on_message(make_message(navigation, 1)) == moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_heading_deg() == 90);

  const int before = moto::test::phone_nav_bridge_apply_count();
  constexpr std::uint64_t duration_ms = 1'000;
  constexpr std::uint64_t imu_period_ms = 8;  // 125 Hz sensor
  constexpr auto motion_period_ms = moto::nav::kMovingMotionPeriodMs;
  static_assert(motion_period_ms == 16, "Update the K3 cadence regression intentionally");
  for (std::uint64_t time = imu_period_ms; time <= duration_ms;
       time += imu_period_ms) {
    // At 16 ms the nominal 8 ms IMU sampling grid divides exactly.
    // Delay every fourth sample by 1 ms to exercise phase preservation:
    // resetting to the arrival timestamp would lose the next 16 ms slot.
    const std::uint64_t sample_ms = time + (time % 32 == 0 ? 1 : 0);
    bridge.on_imu_sample(45.0F, sample_ms);
    pump(bridge);
    CHECK(moto::test::phone_nav_bridge_apply_count() - before ==
          static_cast<int>(sample_ms / motion_period_ms));
  }
  const int motion_frames = moto::test::phone_nav_bridge_apply_count() - before;
  CHECK(motion_frames == static_cast<int>(duration_ms / motion_period_ms));
  CHECK(motion_frames == 62);  // complete nominal 16 ms slots in one second
  // Heading-only render frames must not lose navigation/maneuver state.
  CHECK(moto::test::phone_nav_bridge_last_maneuver() == MOTO_MANEUVER_LEFT);
  CHECK(moto::test::phone_nav_bridge_last_distance_to_maneuver_m() == 140U);
  const auto before_stale = moto::test::phone_nav_bridge_last_heading_deg();
  navigation.heading_cdeg = 27'000;
  navigation.flags |= moto::ble::NavigationGnssStale;
  CHECK(bridge.on_message(make_message(navigation, 2)) == moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_last_heading_deg() == before_stale);
}


void test_waypoint_notice_deduplicates_and_clears_on_idle() {
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  bridge.on_link_state(true);
  moto::ble::NavigationSnapshot nav;
  nav.state = moto::ble::NavigationState::Navigating;
  nav.instruction = "WP_REACHED:1/2";
  CHECK(bridge.on_message(make_message(moto::ble::Message{nav}, 100)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_waypoint_notice_events() == 1);
  CHECK(moto::test::phone_nav_bridge_last_waypoint_notice_index() == 1);
  CHECK(moto::test::phone_nav_bridge_last_waypoint_notice_total() == 2);

  // The same notice is present in many 250ms BLE snapshots; it must not
  // restart the 7-second UI timer or become another reached-stop event.
  CHECK(bridge.on_message(make_message(moto::ble::Message{nav}, 101)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_waypoint_notice_events() == 1);

  nav.instruction = "WP_REACHED:2/2";
  CHECK(bridge.on_message(make_message(moto::ble::Message{nav}, 102)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_waypoint_notice_events() == 2);
  CHECK(moto::test::phone_nav_bridge_last_waypoint_notice_index() == 2);

  nav.state = moto::ble::NavigationState::Idle;
  nav.instruction.clear();
  CHECK(bridge.on_message(make_message(moto::ble::Message{nav}, 103)) ==
        moto::ble::AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_waypoint_clear_events() >= 1);
}

void test_render_shadow_transport_does_not_replace_ui() {
  using namespace moto::ble;
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  bridge.on_link_state(true);
  ConnectionStatus phone;
  phone.role=EndpointRole::Phone;phone.state=ConnectionState::Starting;
  phone.session_id=7;phone.max_frame_size=182;
  phone.capabilities=CapabilityRenderShadow;
  CHECK(bridge.on_message(make_message(phone,1))==AckStatus::Ok);
  phone.state=ConnectionState::Ready;
  CHECK(bridge.on_message(make_message(phone,2))==AckStatus::Ok);
  NavigationSnapshot n;
  n.state=NavigationState::Navigating;
  n.flags=NavigationHasDestination|NavigationHasFix|NavigationHasRouteView;
  n.route_token=4;n.route_generation=5;
  CHECK(bridge.on_message(make_message(n,3))==AckStatus::Ok);
  pump(bridge);
  RenderScene s;s.identity={7,1,1,4,5};
  s.min_x=s.min_y=-100;s.max_x=s.max_y=100;s.route={{0,0},{0,-80}};
  RenderCamera c{s.identity,1,0,{0,0},0,4096,3728,4059,0,1};
#if defined(MOTO_ESP_RENDER_SHADOW)
  CHECK(bridge.on_message(make_message(RenderReset{7,1,3},4))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(s,5))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(c,6))==AckStatus::Ok);
  pump(bridge);
  // No legacy RouteGeometry was supplied: shadow must not create a route.
  CHECK(presenter.ui_state().route_point_count==0);
  n.route_generation=6;
  CHECK(bridge.on_message(make_message(n,7))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(s,8))==AckStatus::InvalidState);
#else
  CHECK(bridge.on_message(make_message(RenderReset{7,1,3},4))==AckStatus::Unsupported);
#endif
  bridge.on_link_state(false);
  CHECK(bridge.on_message(make_message(c,9))==AckStatus::Unsupported);
}

#if defined(MOTO_ESP_RENDER_SHADOW)
void test_render_parity_trial_selects_matching_geometry_only() {
  using namespace moto::ble;
  moto::test::reset_phone_nav_bridge_probe();
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  bridge.on_link_state(true);
  ConnectionStatus phone;
  phone.role=EndpointRole::Phone;phone.state=ConnectionState::Starting;
  phone.session_id=7;phone.max_frame_size=182;
  phone.capabilities=CapabilityRenderParityTrial;
  CHECK(bridge.on_message(make_message(phone,1))==AckStatus::Ok);
  phone.state=ConnectionState::Ready;
  CHECK(bridge.on_message(make_message(phone,2))==AckStatus::Ok);
  NavigationSnapshot n;
  n.state=NavigationState::Navigating;n.network=NetworkState::Online;
  n.flags=NavigationHasDestination|NavigationHasFix|NavigationHasRouteView;
  n.route_token=4;n.route_generation=5;
  CHECK(bridge.on_message(make_message(n,3))==AckStatus::Ok);
  RouteGeometry geometry;
  geometry.route_token=4;geometry.route_generation=5;
  geometry.total_point_count=2;
  geometry.view_origin={44000000,7000000};
  geometry.points={geometry.view_origin,{44001000,7000000}};
  CHECK(bridge.on_message(make_message(geometry,4))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(n,5))==AckStatus::Ok);
  pump(bridge);
  CHECK(presenter.ui_state().route_point_count==2);
  CHECK(!bridge.parity_applied_for_test());
  MapScene map;
  map.scene_revision=1;map.radius_m=500;map.view_origin=geometry.view_origin;
  map.roads.push_back({MapRoadClass::Residential,{geometry.view_origin,{44001000,7000000}}});
  CHECK(bridge.on_message(make_message(map,14))==AckStatus::Ok);
  RenderScene s;s.identity={7,1,1,4,5};
  s.min_x=s.min_y=-1000;s.max_x=s.max_y=1000;
  s.roads={{0,0},{0,-890}};s.spans={{0,2,3}};
  s.route={{0,0},{0,-890}}; // 111.195 m north, 1/8 m units
  RenderCamera c{s.identity,1,0,{40,40},9000,4096,3728,4059,0,3}; // deliberately different phone pose
  CHECK(bridge.on_message(make_message(RenderReset{7,1,3},6))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(s,7))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(c,8))==AckStatus::Ok);
  const int before=moto::test::phone_nav_bridge_apply_count();
  CHECK(bridge.on_message(make_message(n,9))==AckStatus::Ok);
  pump(bridge);
  CHECK(moto::test::phone_nav_bridge_apply_count()==before+1);
  CHECK(bridge.parity_applied_for_test());

#if defined(MOTO_ESP_LIVE_PROTECTED)
  // Actual message sequence: new legacy destination marker and active
  // warning, then scene/camera. The alert can change without a route serial.
  geometry.waypoint_markers={{0,{44001000,7000000}}};
  CHECK(bridge.on_message(make_message(geometry,15))==AckStatus::Ok);
  SpeedAlert alert{7,4,5,1,50,{44000500,7000000}};
  CHECK(bridge.on_message(make_message(alert,16))==AckStatus::Ok);
  pump(bridge);
  CHECK(!bridge.parity_applied_for_test());
  ++s.identity.scene_revision;
  s.waypoints={{0,{0,-890}}};s.alerts={{0,-445}};
  c.identity=s.identity;++c.camera_serial;
  CHECK(bridge.on_message(make_message(s,17))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(c,18))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(n,19))==AckStatus::Ok);
  pump(bridge);
  CHECK(bridge.parity_applied_for_test());
  CHECK(presenter.ui_state().has_speed_alert_marker);
  CHECK(presenter.ui_state().waypoint_marker_count==1);
  alert.distance_m=29;
  CHECK(bridge.on_message(make_message(alert,20))==AckStatus::Ok);
  pump(bridge);
  CHECK(bridge.parity_applied_for_test());
  CHECK(presenter.ui_state().speed_alert_distance_m==29);
  alert.valid=0;alert.distance_m=0;alert.point={};
  CHECK(bridge.on_message(make_message(alert,21))==AckStatus::Ok);
  pump(bridge);
  CHECK(!bridge.parity_applied_for_test());
  CHECK(!presenter.ui_state().has_speed_alert);
  ++s.identity.scene_revision;s.alerts.clear();
  c.identity=s.identity;++c.camera_serial;
  CHECK(bridge.on_message(make_message(s,22))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(c,23))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(n,24))==AckStatus::Ok);
  pump(bridge);
  CHECK(bridge.parity_applied_for_test());
#endif
  ++s.identity.scene_revision;s.route[1].x=800; // same route identity, false geometry
  c.identity=s.identity;++c.camera_serial;
  CHECK(bridge.on_message(make_message(s,10))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(c,11))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(n,12))==AckStatus::Ok);
  pump(bridge);
  CHECK(!bridge.parity_applied_for_test());
  CHECK(presenter.ui_state().route_point_count==2);
  n.route_generation=6;
  CHECK(bridge.on_message(make_message(n,13))==AckStatus::Ok);
  pump(bridge);
  CHECK(!bridge.parity_applied_for_test());
  bridge.on_link_state(false);
  pump(bridge);
  CHECK(!bridge.parity_applied_for_test());
}

void test_route_content_revision_excludes_anchor_refresh() {
  using namespace moto::ble;
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  bridge.on_link_state(true);
  RouteGeometry g;
  g.route_token=4;g.route_generation=5;g.total_point_count=2;
  g.view_origin={44000000,7000000};
  g.points={g.view_origin,{44001000,7000000}};
  CHECK(bridge.on_message(make_message(g,1))==AckStatus::Ok);
  const auto content=bridge.route_content_serial_for_test();
  const auto anchor=bridge.geometry_sequence_for_test();
  g.view_origin.latitude_e6+=100;
  CHECK(bridge.on_message(make_message(g,2))==AckStatus::Ok);
  CHECK(bridge.route_content_serial_for_test()==content);
  CHECK(bridge.geometry_sequence_for_test()==anchor+1);
  g.points[0].latitude_e6+=1;
  CHECK(bridge.on_message(make_message(g,3))==AckStatus::Ok);
  CHECK(bridge.route_content_serial_for_test()==content+1);
  CHECK(bridge.geometry_sequence_for_test()==anchor+2);
  g.route_generation++;
  CHECK(bridge.on_message(make_message(g,4))==AckStatus::Ok);
  CHECK(bridge.route_content_serial_for_test()==content+2);
  bridge.on_link_state(false);
}
void test_render_parity_requires_matching_two_phase_mode() {
  using namespace moto::ble;
  moto::nav::NavPresenter presenter;
  PhoneNavBridge bridge(presenter);
  bridge.on_link_state(true);
  ConnectionStatus phone;
  phone.role=EndpointRole::Phone;phone.state=ConnectionState::Starting;
  phone.session_id=7;phone.max_frame_size=182;
  phone.capabilities=CapabilityRenderShadow;
  CHECK(bridge.on_message(make_message(phone,1))==AckStatus::Ok);
  phone.state=ConnectionState::Ready;
  phone.capabilities=CapabilityRenderParityTrial;
  CHECK(bridge.on_message(make_message(phone,2))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(RenderReset{7,1,3},3))==AckStatus::Unsupported);
  bridge.on_link_state(false);
  bridge.on_link_state(true);
  phone.state=ConnectionState::Starting;
  phone.capabilities=CapabilityRenderShadow|CapabilityRenderParityTrial;
  CHECK(bridge.on_message(make_message(phone,4))==AckStatus::Ok);
  phone.state=ConnectionState::Ready;
  CHECK(bridge.on_message(make_message(phone,5))==AckStatus::Ok);
  CHECK(bridge.on_message(make_message(RenderReset{7,1,3},6))==AckStatus::Unsupported);
}
#endif

}  // namespace

int main() {
  test_render_shadow_transport_does_not_replace_ui();
#if defined(MOTO_ESP_RENDER_SHADOW)
  test_render_parity_trial_selects_matching_geometry_only();
  test_render_parity_requires_matching_two_phase_mode();
  test_route_content_revision_excludes_anchor_refresh();
#endif
  test_sender_is_called_without_bridge_state_lock();
  test_navigation_and_touch_updates_are_serialized();
  test_waypoint_notice_deduplicates_and_clears_on_idle();
  test_diagnostic_control_is_opt_in_and_requires_link();
  test_power_monitor_tracks_arrival_and_phone_reconnection();
  test_partial_reconnect_preserves_power_deadline();
  test_coffee_timeout_settings_require_handshake_and_survive_disconnect();
  test_ble_submission_never_waits_for_lvgl_and_retries_latest_state();
  test_phone_connection_lifecycle_reaches_the_ui();
  test_waypoint_skip_command_requires_active_stop();
  test_retired_media_and_page_commands_are_ignored();
  test_legacy_demo_route_token_does_not_inject_fake_roads();
  test_map_scene_atomically_replaces_roads_at_capacity();
  test_imu_presentation_preserves_motion_phase_and_stale_course_is_ignored();

  if (failures != 0) {
    std::cerr << failures << " phone navigation bridge checks failed\n";
    return EXIT_FAILURE;
  }
  std::cout << "All phone navigation bridge checks passed\n";
  return EXIT_SUCCESS;
}

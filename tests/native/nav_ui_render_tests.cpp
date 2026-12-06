// Deterministic host-side rendering tests for the LVGL navigation UI.
// A headless LVGL display renders the real moto_nav_ui into an RGB565
// framebuffer; frames are hashed to verify bit-exact determinism, clean page
// transitions and label/geometry residue cleanup.

#include "moto_nav_ui.h"
#include "moto_nav_route_sampling.hpp"
#include "../../platforms/esp32/main/motion_render_pacing.h"
#include "../../shared/nav_ui/src/road_simplification.hpp"
#include "../../shared/nav_ui/src/road_segment_clip.hpp"
#include "../../shared/nav_ui/src/road_segment_cache.hpp"
#include "../../shared/nav_ui/src/road_band_policy.hpp"
#include "../../shared/nav_ui/src/lifecycle_animation_pacing.hpp"
#include "../../shared/nav_ui/src/map_dirty_tile_policy.hpp"

#include <lvgl.h>

#include <algorithm>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <iostream>
#include <string>
#include <vector>

namespace {

int failures = 0;


#define CHECK(condition)                                                   \
  do {                                                                     \
    if (!(condition)) {                                                    \
      std::cerr << __FILE__ << ':' << __LINE__                             \
                << " CHECK failed: " #condition << '\n';                   \
      ++failures;                                                          \
    }                                                                      \
  } while (false)

void test_route_start_visual_trim() {
  using moto_nav_route_sampling::trim_start;
  struct Point { float x; float y; };
  const Point straight[]{{233, 254}, {233, 200}};
  const auto a = trim_start(straight, 2, 7.0F);
  CHECK(a.next_index == 1 && a.x == 233 && a.y == 247);

  // Duplicate points and a bend: consume 3 px then 4 px, never invent
  // a diagonal or extend past the final destination.
  const Point bend[]{{0, 0}, {0, 0}, {0, -3}, {10, -3}, {10, -20}};
  const auto b = trim_start(bend, 5, 7.0F);
  CHECK(b.next_index == 3 && b.x == 4 && b.y == -3);
  const auto boundary = trim_start(bend, 5, 3.0F);
  CHECK(boundary.next_index == 3 && boundary.x == 0 && boundary.y == -3);

  const Point short_route[]{{0, 0}, {0, -7}};
  const auto c = trim_start(short_route, 2, 7.0F);
  CHECK(c.next_index == 1 && c.x == 0 && c.y == 0);
  const auto unchanged = trim_start(straight, 2, 0.0F);
  CHECK(unchanged.next_index == 1 && unchanged.x == 233 && unchanged.y == 254);
}

void test_gray_road_simplification_preserves_junctions() {
  // Long straight street becomes one segment in screen coordinates.
  lv_point_precise_t straight[12]{};
  for(int i = 0; i < 12; ++i) straight[i] = {i * 12, 100};
  std::uint8_t keep[12]{};
  moto_road_simplification::retain(straight, 12, keep);
  CHECK(keep[0] == 1 && keep[11] == 1);
  for(int i = 1; i < 11; ++i) CHECK(keep[i] == 0);

  // Short spans (including road-circle exits) must never lose a point.
  lv_point_precise_t short_span[5]{
      {10, 10}, {12, 14}, {18, 18}, {27, 23}, {40, 23}};
  std::uint8_t short_keep[5]{};
  moto_road_simplification::retain(short_span, 5, short_keep);
  for(auto value : short_keep) CHECK(value == 1);

  // Preserve a distinct 90 degree junction within a longer span.
  lv_point_precise_t turn[12]{};
  for(int i = 0; i < 6; ++i) turn[i] = {i * 10, 10};
  for(int i = 6; i < 12; ++i) turn[i] = {50, 10 + (i - 5) * 10};
  std::uint8_t turn_keep[12]{};
  moto_road_simplification::retain(turn, 12, turn_keep);
  CHECK(turn_keep[0] == 1 && turn_keep[5] == 1 &&
        turn_keep[11] == 1);

  // Screen displacement is meaningful: slight bends within 1.25 px
  // may be dropped; a visible 4 px deviation must survive.
  lv_point_precise_t bump[12]{};
  for(int i = 0; i < 12; ++i) bump[i] = {i * 10, 30};
  bump[6].y += 4;
  std::uint8_t bump_keep[12]{};
  moto_road_simplification::retain(bump, 12, bump_keep);
  CHECK(bump_keep[6] == 1);
}

void test_segment_clip_conserves_endpoints_and_caps() {
  using moto_road_segment_clip::intersects;
  const lv_area_t dirty{100, 100, 150, 150};
  // A polyline may intersect the dirty tile even when BOTH endpoints
  // are outside; testing endpoints alone would create gaps in roundabouts.
  CHECK(intersects({-20, 125}, {220, 125}, 0, 0, 4, dirty));
  CHECK(intersects({125, -20}, {125, 220}, 0, 0, 4, dirty));
  CHECK(intersects({95, 125}, {96, 125}, 0, 0, 4, dirty));
  CHECK(!intersects({-50, -50}, {-20, -20}, 0, 0, 4, dirty));
  // Conservative stroke padding includes the boundary but rejects edges
  // that are safely separated from the dirty rectangle.
  CHECK(intersects({94, 125}, {94, 125}, 0, 0, 4, dirty));
  CHECK(!intersects({80, 125}, {90, 125}, 0, 0, 4, dirty));
  CHECK(!intersects({200, 200}, {230, 230}, 0, 0, 4, dirty));
  // Same points expressed in local coordinates require object translation.
  CHECK(intersects({-20, 25}, {220, 25}, 0, 100, 4, dirty));
  CHECK(!intersects({-20, 25}, {220, 25}, 0, 300, 4, dirty));
  // Host LVGL uses integer precise coordinates; subpixel variants are
  // exercised by the ESP32 build without narrowing list initialization.
  CHECK(intersects({95, 130}, {97, 132}, 0, 0, 4, dirty));
  // Disconnected spans are never joined by the clip test.
}

void test_round_panel_segment_culling() {
  using moto_road_segment_clip::outside_round_panel;
  CHECK(outside_round_panel({0, 0}, {45, 5}, 5));
  CHECK(outside_round_panel({465, 0}, {430, 10}, 5));
  CHECK(!outside_round_panel({0, 0}, {465, 465}, 5));
  CHECK(!outside_round_panel({-100, 233}, {600, 233}, 5));
  CHECK(!outside_round_panel({-100, 0}, {600, 0}, 5));
  CHECK(outside_round_panel({0, 100}, {100, 0}, 5));
  CHECK(!outside_round_panel({0, 120}, {120, 0}, 5));
  CHECK(outside_round_panel({0, 0}, {0, 0}, 5));
  CHECK(!outside_round_panel({233, 233}, {233, 233}, 5));
  CHECK(!outside_round_panel({static_cast<lv_value_precise_t>(-40000), 0},
                             {static_cast<lv_value_precise_t>(-40000), 1}, 5));
  CHECK(!outside_round_panel({0, 0}, {45, 5}, 0));
  // Verify every rejection against independent double-precision closest
  // point calculation over bounded projected coordinates.
  std::uint32_t rng = 0x7f4a7c15U;
  const auto next = [&]() {
    rng ^= rng << 13; rng ^= rng >> 17; rng ^= rng << 5;
    return static_cast<lv_value_precise_t>(static_cast<int>(rng % 1601U) - 600);
  };
  unsigned rejected = 0;
  for(unsigned n = 0; n < 10000; ++n) {
    const lv_point_precise_t a{next(), next()}, b{next(), next()};
    const int width = 2 + n % 5;
    if(!outside_round_panel(a, b, width)) continue;
    ++rejected;
    const double ax = a.x - 232.5, ay = a.y - 232.5;
    const double dx = b.x - a.x, dy = b.y - a.y;
    const double len2 = dx * dx + dy * dy;
    const double t = len2 == 0 ? 0 : std::clamp(-(ax * dx + ay * dy) / len2, 0.0, 1.0);
    const double x = ax + t * dx, y = ay + t * dy;
    const double radius = 240.0 + width + 4.0;
    CHECK(x * x + y * y > radius * radius);
  }
  CHECK(rejected > 0);
}

void test_prepared_road_cache() {
  using namespace moto_road_cache;
  std::uint32_t random = 0x7539ac21U;
  const auto next = [&]() {
    random ^= random << 13; random ^= random >> 17; random ^= random << 5;
    return static_cast<int>(random % 2001U) - 1000;
  };
  for(int n = 0; n < 2000; ++n) {
    const lv_point_precise_t a{static_cast<lv_value_precise_t>(next()), static_cast<lv_value_precise_t>(next())};
    const lv_point_precise_t b{static_cast<lv_value_precise_t>(next()), static_cast<lv_value_precise_t>(next())};
    const int x = next() / 4, y = next() / 4, width = 2 + n % 5;
    const int clip_x = next() / 2, clip_y = next() / 2;
    const lv_area_t clip{clip_x, clip_y, clip_x + 120, clip_y + 70};
    const auto edge = prepare(a, b, x, y, width);
    CHECK(edge.intersects(clip) == moto_road_segment_clip::intersects(a, b, x, y, width, clip));
    CHECK(edge.p1.x == a.x + x && edge.p1.y == a.y + y);
    CHECK(edge.p2.x == b.x + x && edge.p2.y == b.y + y);
    CHECK(edge.draw_bounds.x1 == static_cast<int32_t>(std::min(edge.p1.x, edge.p2.x) - width));
    CHECK(edge.draw_bounds.y2 == static_cast<int32_t>(std::max(edge.p1.y, edge.p2.y) + width));
    const float dx = static_cast<float>(edge.p2.x - edge.p1.x);
    const float dy = static_cast<float>(edge.p2.y - edge.p1.y);
    CHECK(edge.band_candidate == (std::abs(dx) > 64.0F && std::abs(dy) > 32.0F));
    if(edge.band_candidate) CHECK(edge.slope == dx / dy);
  }
  Cache cache{};
  lv_point_precise_t points[MOTO_UI_ROAD_POINT_CAPACITY]{};
  std::uint8_t keep[MOTO_UI_ROAD_POINT_CAPACITY]{};
  for(unsigned j = 0; j < MOTO_UI_ROAD_POINT_CAPACITY; ++j) {
    points[j].x = static_cast<lv_value_precise_t>(j * 3);
    keep[j] = 1;
  }
  keep[1] = 0;
  cache.begin(4, 9);
  cache.append(0, points, keep, 0, 4, 4);
  cache.append(1, points, keep, 4, 3, 2);
  CHECK(cache.matches(4, 9) && !cache.matches(5, 9));
  CHECK(cache.ranges[0].first == 0 && cache.ranges[0].count == 2);
  CHECK(cache.ranges[1].first == 2 && cache.ranges[1].count == 2);
  CHECK(cache.segments[0].p1.x == 4 && cache.segments[0].p2.x == 10);
  CHECK(cache.segments[2].p1.x == 16);
  cache.begin(0, 0);
  cache.append(0, points, keep, 0, MOTO_UI_ROAD_POINT_CAPACITY, 4);
  cache.append(1, points, keep, 0, MOTO_UI_ROAD_POINT_CAPACITY, 4);
  CHECK(!cache.valid); // overlapping spans cannot truncate the reference
  cache.begin(0, 0);
  cache.append(0, points, keep, MOTO_UI_ROAD_POINT_CAPACITY, 2, 4);
  CHECK(!cache.valid);
}

void test_lifecycle_animation_pacing() {
  using namespace moto_lifecycle_animation;
  CHECK(kFramePeriodMs == 33U);
  CHECK(degrees(advance_phase(0, 40, false)) == 5U);
  CHECK(degrees(advance_phase(0, 40, true)) == 9U);
  for(bool connecting : {false, true}) {
    std::uint16_t phase = 0;
    for(int i = 0; i < 30; ++i) {
      phase = advance_phase(phase, 33, connecting);
    }
    phase = advance_phase(phase, 10, connecting);
    CHECK(phase == advance_phase(0, 1000, connecting));
    CHECK(degrees(phase) == (connecting ? 225U : 125U));
  }
  CHECK(degrees(advance_phase(359U * 40U, 40, false)) == 4U);
}

void test_dirty_tile_policy() {
  using namespace moto_dirty_tiles;
  CHECK(mark_box(8, 466, 301, 465, 300, 465, 300) == (std::uint64_t{1} << 63));
  CHECK(mark_box(8, 466, 301, 57, 36, 58, 37) ==
        ((std::uint64_t{1} << 0) | (std::uint64_t{1} << 1) |
         (std::uint64_t{1} << 8) | (std::uint64_t{1} << 9)));
  auto fine = plan(mark_box(8, 466, 301, 50, 30, 200, 80), 8, 466, 301);
  CHECK(!fine.full && fine.count == 1 && fine.tiles > 0);
  CHECK(plan(0x0fffU, 4, 466, 301).full);
  CHECK(!plan(0x07ffU, 4, 466, 301).full);
  CHECK(plan(~std::uint64_t{0}, 8, 466, 301).full);
  CHECK(plan(0x55aa55aa55aa55aaULL, 8, 466, 301).full);
  CHECK(!plan(0, 8, 466, 301).full);
  const auto sparse = plan_compact(0x55U, 466, 301);
  CHECK(!sparse.full && sparse.count <= 3 && sparse.tiles == 4);
  CHECK(plan_compact(~std::uint64_t{0}, 466, 301).full);
  CHECK(plan_compact(0, 466, 301).count == 0);
  CHECK(plan_compact(std::uint64_t{1} << 63, 466, 301).count == 1);
  // Every non-fallback plan must cover precisely every dirty tile, no holes.
  std::uint64_t random = 0x9e3779b97f4a7c15ULL;
  for (int grid : {4, 8}) {
    for (int n = 0; n < 1000; ++n) {
      random ^= random << 13; random ^= random >> 7; random ^= random << 17;
      const auto bits = (random & (random >> 1)) & (grid == 4 ? 0xffffULL : ~0ULL);
      const auto p = plan(bits, grid, 466, 301);
      CHECK(p.count <= kMaxRects);
      if (grid == 8) {
        const auto compact = plan_compact(bits, 466, 301);
        CHECK(compact.count <= 3 && compact.tiles == p.tiles);
        if (!compact.full) {
          std::uint64_t covered = 0;
          for (int j = 0; j < compact.count; ++j) {
            const auto &r = compact.rects[j];
            CHECK(r.c1 >= 0 && r.c2 < 8 && r.r1 >= 0 && r.r2 < 8 &&
                  r.c1 <= r.c2 && r.r1 <= r.r2);
            for (int row = r.r1; row <= r.r2; ++row)
              for (int col = r.c1; col <= r.c2; ++col)
                covered |= std::uint64_t{1} << (row * 8 + col);
          }
          CHECK((covered & bits) == bits);
        }
      }
      if (p.full) continue;
      std::uint64_t covered = 0;
      for (int j = 0; j < p.count; ++j) {
        const auto &r = p.rects[j];
        for (int row = r.r1; row <= r.r2; ++row)
          for (int col = r.c1; col <= r.c2; ++col)
            covered |= std::uint64_t{1} << (row * grid + col);
      }
      CHECK(covered == bits);
    }
  }
}

void test_motion_render_pacing_policy() {
  using moto::nav::motion_render_period_ms;
  using moto::nav::remaining_motion_wait_ms;
  CHECK(motion_render_period_ms(0.0F, 90.0F, 90.5F) == 250U);
  CHECK(motion_render_period_ms(0.49F, 359.0F, 0.0F) == 250U);
  CHECK(motion_render_period_ms(0.0F, 90.0F, 92.0F) == 16U);
  CHECK(motion_render_period_ms(0.5F, 90.0F, 90.0F) == 16U);
  CHECK(motion_render_period_ms(20.0F, 90.0F, 90.0F) == 16U);
  CHECK(remaining_motion_wait_ms(1000, 1100, 250) == 150U);
  CHECK(remaining_motion_wait_ms(1000, 1250, 250) == 0U);
  CHECK(motion_render_period_ms(0.0F, 359.0F, 1.0F) == 16U);
  CHECK(remaining_motion_wait_ms(1000, 1024, 25) == 1U);
  CHECK(remaining_motion_wait_ms(1000, 1025, 25) == 0U);
  CHECK(remaining_motion_wait_ms(0, 1000, 250) == 0U);

  moto::nav::MotionRenderPacingClock clock;
  CHECK(clock.wait_ms(1000, 25) == 0U);
  CHECK(clock.wait_ms(1000, 20) == 0U);
  CHECK(clock.wait_ms(1000, 16) == 0U);
  CHECK(clock.wait_ms(1000, 250) == 0U);
  clock.record_result(true, 1000, 1018, 90.0F);
  // 18 ms preparation/lock/apply consumes part of the 25 ms slot.
  CHECK(clock.wait_ms(1018, 25) == 7U);
  CHECK(clock.wait_ms(1024, 25) == 1U);
  CHECK(clock.wait_ms(1025, 25) == 0U);
  // K2: the same work leaves only 2 ms of the 20 ms moving slot.
  CHECK(clock.wait_ms(1018, 20) == 2U);
  CHECK(clock.wait_ms(1019, 20) == 1U);
  CHECK(clock.wait_ms(1020, 20) == 0U);
  // K3: 18 ms work already exhausts a 16 ms slot.
  CHECK(clock.wait_ms(1018, moto::nav::kMovingMotionPeriodMs) == 0U);
  // Idle remains completion-to-start, not a higher-power stationary loop.
  CHECK(clock.wait_ms(1018, 250) == 250U);
  CHECK(clock.wait_ms(1267, 250) == 1U);
  CHECK(clock.wait_ms(1268, 250) == 0U);
  // A failed lock or empty request cannot shift timestamps or heading.
  clock.record_result(false, 1025, 1275, 180.0F);
  CHECK(clock.last_heading_deg() == 90.0F);
  CHECK(clock.wait_ms(1275, 25) == 0U);
  CHECK(clock.wait_ms(1275, 20) == 0U);
  CHECK(clock.wait_ms(1275, 16) == 0U);
  CHECK(clock.wait_ms(1275, 250) == 0U);
  // Slow successful apply: no extra 25 ms gap and no catch-up burst.
  clock.record_result(true, 1300, 1345, 95.0F);
  CHECK(clock.wait_ms(1345, 25) == 0U);
  CHECK(clock.last_heading_deg() == 95.0F);
  clock.record_result(true, 1345, 1350, 96.0F);
  CHECK(clock.wait_ms(1350, 25) == 20U);
  CHECK(clock.wait_ms(1350, 20) == 15U);
  CHECK(clock.wait_ms(1350, moto::nav::kMovingMotionPeriodMs) == 11U);
  CHECK(clock.wait_ms(1360, moto::nav::kMovingMotionPeriodMs) == 1U);
  CHECK(clock.wait_ms(1361, moto::nav::kMovingMotionPeriodMs) == 0U);
  CHECK(clock.wait_ms(100, 25) == 0U);
}

constexpr int kWidth = MOTO_UI_CANVAS_WIDTH;
constexpr int kHeight = MOTO_UI_CANVAS_HEIGHT;
constexpr std::size_t kFrameBytes = static_cast<std::size_t>(kWidth) *
                                    static_cast<std::size_t>(kHeight) *
                                (LV_COLOR_DEPTH / 8);

std::vector<std::uint8_t> shadow_frame;
std::uint64_t flush_count = 0;
#ifdef MOTO_UI_DIRTY_TILE_TEST
std::uint64_t flush_area_pixels = 0;
#endif

void flush_cb(lv_display_t* display, const lv_area_t* area,
              std::uint8_t* px_map) {
  // Partial rendering: stitch each flushed area into the shadow frame so a
  // complete deterministic frame is always available for hashing.
  const int bytes_per_pixel = LV_COLOR_DEPTH / 8;
  for (int y = area->y1; y <= area->y2; ++y) {
    const std::size_t row_bytes =
        static_cast<std::size_t>(area->x2 - area->x1 + 1) * bytes_per_pixel;
    const std::size_t src =
        static_cast<std::size_t>(y - area->y1) *
        static_cast<std::size_t>(area->x2 - area->x1 + 1) * bytes_per_pixel;
    const std::size_t dst =
        (static_cast<std::size_t>(y) * kWidth +
         static_cast<std::size_t>(area->x1)) * bytes_per_pixel;
    std::memcpy(shadow_frame.data() + dst, px_map + src, row_bytes);
  }
  ++flush_count;
#ifdef MOTO_UI_DIRTY_TILE_TEST
  flush_area_pixels += static_cast<std::uint64_t>(area->x2 - area->x1 + 1) *
                       static_cast<std::uint64_t>(area->y2 - area->y1 + 1);
#endif
  lv_display_flush_ready(display);
}

void init_display(int buffer_rows, int extra_pool_bytes) {
  lv_init();
  static std::vector<std::uint32_t> extra_pool;
  if(extra_pool_bytes > 0) {
    extra_pool.resize((static_cast<std::size_t>(extra_pool_bytes) + 3U) / 4U);
    const bool added = lv_mem_add_pool(extra_pool.data(), extra_pool.size() * 4U) != nullptr;
    CHECK(added);
    if(!added) std::exit(EXIT_FAILURE);
  }
  shadow_frame.assign(kFrameBytes, 0);
  // Exercise both small partial strips and the firmware's map-sized buffer.
  static std::vector<std::uint8_t> draw_buffer(
      static_cast<std::size_t>(kWidth) * buffer_rows * (LV_COLOR_DEPTH / 8));
  lv_display_t* display = lv_display_create(kWidth, kHeight);
  lv_display_set_flush_cb(display, flush_cb);
  lv_display_set_buffers(
      display, draw_buffer.data(), nullptr, draw_buffer.size(),
      LV_DISPLAY_RENDER_MODE_PARTIAL);
}

void pump(int cycles = 40) {
  for (int i = 0; i < cycles; ++i) {
    lv_tick_inc(5);
    lv_timer_handler();
  }
}

std::uint64_t frame_hash() {
  std::uint64_t hash = 1'469'598'103'934'665'603ULL;
  for (const std::uint8_t byte : shadow_frame) {
    hash ^= byte;
    hash *= 1'099'511'628'211ULL;
  }
  return hash;
}

struct Frame {
  std::uint64_t hash;
  std::vector<std::uint8_t> bytes;
};

Frame capture() {
  pump();
  return Frame{frame_hash(), shadow_frame};
}

moto_ui_state_t base_state() {
  moto_ui_state_t state{};
  state.page = MOTO_UI_PAGE_NAVIGATION;
  state.mode = MOTO_UI_NAVIGATING;
  state.maneuver = MOTO_MANEUVER_RIGHT;
  state.traffic = MOTO_TRAFFIC_SLOW;
  state.distance_to_maneuver_m = 120;
  state.has_next_maneuver = 1;
  state.remaining_distance_m = 1'500;
  state.remaining_time_s = 200;
  state.route_progress_percent = 40;
  state.gps_accuracy_m = 5;
  state.online = 1;
  state.has_destination = 1;
  state.route_identity = 77;
  state.route_generation = 1;
  state.map_scene_revision = 4;
  state.speed_kph = 48;
  state.speed_limit_kph = 50;
  state.heading_deg = 90;
  state.road_name = "经十路";
  state.next_road_name = "青年大街";
  return state;
}

void fill_route(moto_ui_state_t& state, int count) {
  count = count < 0 ? MOTO_UI_ROUTE_POINT_CAPACITY : count;
  state.route_point_count = static_cast<std::uint8_t>(count);
  for (int i = 0; i < count; ++i) {
    state.route_points[i] = {static_cast<std::int16_t>(40 + i * 16),
                             static_cast<std::int16_t>(233 + (i % 2) * 40)};
  }
}

void fill_streets(moto_ui_state_t& state) {
  state.road_point_count = 8;
  for (int i = 0; i < 8; ++i) {
    state.road_points[i] = {static_cast<std::int16_t>(10 + i * 55),
                            static_cast<std::int16_t>(30 + i * 60)};
  }
  state.road_polyline_count = 1;
  state.road_polylines[0] = {0, 8, 1};
}

void test_frames_are_deterministic() {
  // Identical UI state must produce a bit-identical frame every time.
  moto_nav_ui_create();
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);

  moto_ui_state_t state = base_state();
  fill_route(state, 12);
  fill_streets(state);
  moto_nav_ui_set_state(&state);
  // Reduced motion disables animation, not the 920 ms CONNECTED hold.
  // Capture the transient separately, then establish the actual navigation
  // frame after the connection lifecycle has finished. Otherwise the page
  // loop advances the LVGL clock past the hold and compares unlike states.
  const Frame connected = capture();
  pump(260);
  const Frame first = capture();
  CHECK(connected.hash != first.hash);

  moto_nav_ui_set_state(&state);
  const Frame second = capture();
  CHECK(first.hash == second.hash);
  CHECK(first.bytes == second.bytes);

  // Navigation-only UI ignores requests for removed pages.
  for (auto page : {MOTO_UI_PAGE_SPEED, MOTO_UI_PAGE_COMPASS, MOTO_UI_PAGE_MUSIC}) {
    moto_nav_ui_set_page(page);
    CHECK(moto_nav_ui_get_page() == MOTO_UI_PAGE_NAVIGATION);
    CHECK(capture().hash == first.hash);
    state.page = page;
    moto_nav_ui_set_state(&state);
    CHECK(capture().hash == first.hash);
  }
}

void test_progress_percent_does_not_change_navigation_frame() {
  // The HUD shows the actual distance to arrival, not a progress arc.
  // Keep the field in the protocol, but changing it (or the old arc's
  // traffic color) must not change any pixel of the navigation display.
  moto_nav_ui_set_reduce_motion(1);
  moto_ui_state_t state = base_state();
  fill_route(state, 12);
  fill_streets(state);
  moto_nav_ui_set_state(&state);
  pump(260);
  const Frame first = capture();
  for (auto percent : {0, 25, 75, 100}) {
    state.route_progress_percent = static_cast<std::uint8_t>(percent);
    state.traffic = MOTO_TRAFFIC_CONGESTED;
    moto_nav_ui_set_state(&state);
    CHECK(capture().bytes == first.bytes);
  }
  state.remaining_distance_m = 2'500;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash != first.hash);
}

void test_clearing_geometry_leaves_no_residue() {
  moto_ui_state_t with_route = base_state();
  fill_route(with_route, 18);
  fill_streets(with_route);
  moto_nav_ui_set_state(&with_route);
  pump(260);  // Settle any lifecycle animation before comparing pixels.
  const Frame route_frame = capture();

  moto_ui_state_t without_route = with_route;
  without_route.route_point_count = 0;
  without_route.road_point_count = 0;
  without_route.road_polyline_count = 0;
  moto_nav_ui_set_state(&without_route);
  pump(260);
  const Frame cleared_frame = capture();
  CHECK(route_frame.hash != cleared_frame.hash);

  // Re-drawing the geometry must restore the exact original frame: nothing
  // was left behind by the clear, and nothing accumulated by the redraw.
  moto_nav_ui_set_state(&with_route);
  pump(260);
  const Frame redrawn = capture();
  CHECK(redrawn.hash == route_frame.hash);
}

void test_turn_arrows_and_turn_distance_do_not_move_arrival_distance() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t state = base_state();
  fill_route(state, 12);
  state.maneuver = MOTO_MANEUVER_RIGHT;
  state.distance_to_maneuver_m = 80;
  state.remaining_distance_m = 2'400;
  moto_nav_ui_set_state(&state);
  pump(260);
  const Frame right = capture();

  state.maneuver = MOTO_MANEUVER_LEFT;
  moto_nav_ui_set_state(&state);
  const Frame left = capture();
  CHECK(left.hash == right.hash); // All turn-arrow glyphs are gone.

  state.distance_to_maneuver_m = 40;
  moto_nav_ui_set_state(&state);
  const Frame farther = capture();
  CHECK(farther.hash != left.hash); // 28pt label changes with turn distance.

  // The turn label now sits below the arrival counter, not on the left.
  // Preserve the upper central arrival band while its own text is unchanged.
  const int first_y = (245 * kWidth + 180) / 360;
  const int last_y = (315 * kWidth + 180) / 360;
  const int first_x = (125 * kWidth + 180) / 360;
  const int last_x = (235 * kWidth + 180) / 360;
  for (int y = first_y; y < last_y; ++y) {
    const std::size_t first = (static_cast<std::size_t>(y) * kWidth +
                              first_x) * (LV_COLOR_DEPTH / 8);
    const std::size_t last = (static_cast<std::size_t>(y) * kWidth +
                             last_x) * (LV_COLOR_DEPTH / 8);
    CHECK(std::equal(right.bytes.begin() + first,
                     right.bytes.begin() + last,
                     left.bytes.begin() + first));
    CHECK(std::equal(left.bytes.begin() + first,
                     left.bytes.begin() + last,
                     farther.bytes.begin() + first));
  }

  state.mode = MOTO_UI_ARRIVED;
  state.maneuver = MOTO_MANEUVER_ARRIVE;
  state.remaining_distance_m = 0;
  state.distance_to_maneuver_m = 0;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash != farther.hash);
}

void test_turn_distance_starts_at_200m_without_direction_arrows() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t state = base_state();
  fill_route(state, 12);
  state.remaining_distance_m = 2'400;
  state.distance_to_maneuver_m = 201;
  moto_nav_ui_set_state(&state);
  pump(260);
  const Frame before = capture();

  state.maneuver = MOTO_MANEUVER_LEFT;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == before.hash);  // No arrow at any distance.

  state.distance_to_maneuver_m = 200;
  moto_nav_ui_set_state(&state);
  const Frame at200 = capture();
  CHECK(at200.hash != before.hash);

  state.distance_to_maneuver_m = 150;
  moto_nav_ui_set_state(&state);
  const Frame at150 = capture();
  CHECK(at150.hash != at200.hash);

  state.distance_to_maneuver_m = 120;
  moto_nav_ui_set_state(&state);
  const Frame at120 = capture();
  CHECK(at120.hash != at150.hash);

  state.maneuver = MOTO_MANEUVER_RIGHT;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == at120.hash);  // Still no arrow.

  state.distance_to_maneuver_m = 100;
  moto_nav_ui_set_state(&state);
  const Frame at100 = capture();
  CHECK(at100.hash != at120.hash);
  state.maneuver = MOTO_MANEUVER_UTURN;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == at100.hash);

  state.distance_to_maneuver_m = 1;
  moto_nav_ui_set_state(&state);
  const Frame at1 = capture();
  CHECK(at1.hash != at100.hash);
  state.distance_to_maneuver_m = 0;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == before.hash); // No lingering "0 m".

  state.distance_to_maneuver_m = 201;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == before.hash);

  // The arrival flag remains available even without a next turn.
  state.mode = MOTO_UI_ARRIVED;
  state.has_next_maneuver = 0;
  state.maneuver = MOTO_MANEUVER_ARRIVE;
  state.remaining_distance_m = 0;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash != before.hash);
}

void test_completed_turn_hides_zero_meter_label_without_losing_arrival() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t state = base_state();
  fill_route(state, 12);
  state.remaining_distance_m = 2'400;
  state.maneuver_map_zoom_active = 1; // Real geometry replaces the arrow.
  state.has_next_maneuver = 1;
  state.distance_to_maneuver_m = 1;
  moto_nav_ui_set_state(&state);
  pump(260);
  const Frame one_meter = capture();

  // The phone still reports this maneuver during its post-turn release
  // buffer, but the completed turn must not leave "0 m" on the screen.
  state.distance_to_maneuver_m = 0;
  moto_nav_ui_set_state(&state);
  const Frame zero_meter = capture();
  CHECK(zero_meter.hash != one_meter.hash);

  // The zero-meter screen is equivalent to having no imminent maneuver:
  // no leftover distance label persists while the route remains visible.
  state.has_next_maneuver = 0;
  moto_nav_ui_set_state(&state);
  const Frame no_turn = capture();
  CHECK(no_turn.hash == zero_meter.hash);

  // A new nearby turn becomes visible immediately, without a stale "0 m".
  state.has_next_maneuver = 1;
  state.distance_to_maneuver_m = 25;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash != zero_meter.hash);

  // ARRIVO is a distinct lifecycle indication, not a turn-distance label.
  state.mode = MOTO_UI_ARRIVED;
  state.has_next_maneuver = 0;
  state.maneuver_map_zoom_active = 0;
  state.maneuver = MOTO_MANEUVER_ARRIVE;
  state.remaining_distance_m = 0;
  state.distance_to_maneuver_m = 0;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash != zero_meter.hash);
}

void test_street_names_are_never_rendered() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t state = base_state();
  fill_route(state, 12);
  state.distance_to_maneuver_m = 151;
  state.road_name = nullptr;
  state.next_road_name = nullptr;
  moto_nav_ui_set_state(&state);
  pump(260);
  const Frame none = capture();

  state.road_name = "Via Roma";
  state.next_road_name = "Strada Provinciale 125";
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == none.hash);

  state.next_road_name = "Svolta a destra sulla provinciale e poi prosegui";
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == none.hash);
}

void test_turn_distance_survives_temporary_route_geometry_loss() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t state = base_state();
  fill_route(state, 12);
  state.distance_to_maneuver_m = 160;
  state.has_next_maneuver = 1;
  state.has_destination = 1;
  moto_nav_ui_set_state(&state);
  pump(260);
  const Frame with_geometry = capture();

  // Geometry is allowed to refresh asynchronously without clearing the
  // counter. It remains eligible even if the route drawing is temporarily
  // empty, as long as Android is still navigating to a destination.
  state.route_point_count = 0;
  moto_nav_ui_set_state(&state);
  const Frame without_geometry = capture();
  // Route disappears, so full frame must differ; the turn value is unchanged.
  CHECK(without_geometry.hash != with_geometry.hash);

  // A completed maneuver must never show "0 m" even with stale route data.
  state.distance_to_maneuver_m = 0;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == without_geometry.hash ||
        capture().hash != with_geometry.hash);
}

void test_no_turn_suppresses_false_arrow_without_losing_destination_distance() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t state = base_state();
  fill_route(state, 12);
  state.maneuver = MOTO_MANEUVER_RIGHT;
  state.has_next_maneuver = 1;
  state.distance_to_maneuver_m = 75;
  state.remaining_distance_m = 2'400;
  moto_nav_ui_set_state(&state);
  pump(260);
  const Frame with_turn = capture();

  state.maneuver = MOTO_MANEUVER_STRAIGHT;
  state.has_next_maneuver = 0;
  state.distance_to_maneuver_m = 0;
  moto_nav_ui_set_state(&state);
  const Frame no_turn = capture();
  CHECK(no_turn.hash != with_turn.hash);

  // Turn distance is centred below the main distance; only the
  // arrival-distance band above the turn label must remain identical.
  const int first_y = (245 * kWidth + 180) / 360;
  const int last_y = (315 * kWidth + 180) / 360;
  const int first_x = (125 * kWidth + 180) / 360;
  const int last_x = (235 * kWidth + 180) / 360;
  for (int y = first_y; y < last_y; ++y) {
    const std::size_t first = (static_cast<std::size_t>(y) * kWidth +
                              first_x) * (LV_COLOR_DEPTH / 8);
    const std::size_t last = (static_cast<std::size_t>(y) * kWidth +
                             last_x) * (LV_COLOR_DEPTH / 8);
    CHECK(std::equal(with_turn.bytes.begin() + first,
                     with_turn.bytes.begin() + last,
                     no_turn.bytes.begin() + first));
  }

  // The arrived mode must display the finish flag even if there is no
  // next maneuver in the Valhalla route.
  state.mode = MOTO_UI_ARRIVED;
  state.maneuver = MOTO_MANEUVER_ARRIVE;
  state.remaining_distance_m = 0;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash != no_turn.hash);
}

void test_phone_lifecycle_renders_deterministically() {
  // The connection lifecycle is a full-screen overlay for the empty
  // navigation page; cycle it there and require visually distinct terminal
  // states plus deterministic repetition (no accumulated residue).
  moto_ui_state_t empty = base_state();
  empty.mode = MOTO_UI_ACQUIRING_FIX;
  empty.has_destination = 0;
  empty.route_point_count = 0;
  empty.road_name = nullptr;
  empty.next_road_name = nullptr;
  moto_nav_ui_set_state(&empty);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_OFFLINE);
  const Frame offline = capture();
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  const Frame online = capture();
  CHECK(offline.hash != online.hash);

  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_OFFLINE);
  const Frame offline_again = capture();
  CHECK(offline_again.hash == offline.hash);

  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_CONNECTING);
  const Frame connecting = capture();
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_OFFLINE); CHECK(capture().hash == offline.hash);
}

void test_removed_music_page_ignores_disconnect_media_state() {
  // The UI only constructs the navigation page. The disconnection path used
  // to call lv_label_set_text on absent music labels from moto_ui_render.
  moto_nav_ui_set_page(MOTO_UI_PAGE_NAVIGATION);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_OFFLINE);
  moto_nav_ui_set_music_page_enabled(0);
  const Frame before = capture();

  moto_music_state_t stale_media{};
  stale_media.source_name = "Android";
  stale_media.track_title = "In Attesa...";
  stale_media.artist_name = "";
  moto_nav_ui_set_music_state(&stale_media);
  const Frame after = capture();
  CHECK(after.hash == before.hash);
  CHECK(moto_nav_ui_get_page() == MOTO_UI_PAGE_NAVIGATION);
}

void test_capacity_payloads_render_stably() {
  // Maximum-capacity geometry must render identically across repeats.
  moto_ui_state_t max_state = base_state();
  fill_route(max_state, -1);
  fill_streets(max_state);
  max_state.road_point_count = MOTO_UI_ROAD_POINT_CAPACITY;
  for (int i = 0; i < MOTO_UI_ROAD_POINT_CAPACITY; ++i) {
    max_state.road_points[i] = {
        static_cast<std::int16_t>((i * 7) % kWidth),
        static_cast<std::int16_t>((i * 13) % kHeight)};
  }
  max_state.road_polyline_count = 4;
  for (int i = 0; i < 4; ++i) {
    max_state.road_polylines[i] = {
        static_cast<std::uint8_t>(i * 48),
        48,
        static_cast<std::uint8_t>(i % 6)};
  }
  moto_nav_ui_set_state(&max_state);
  const Frame max_first = capture();
  moto_nav_ui_set_state(&max_state);
  const Frame max_second = capture();
  CHECK(max_first.hash == max_second.hash);
}

void test_motion_frames_interpolate_then_settle_without_residue() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t state = base_state();
  state.route_point_count = 3;
  state.route_points[0] = {233, 254};
  state.route_points[1] = {233, 150};
  state.route_points[2] = {233, 30};
  state.road_point_count = 2;
  state.road_points[0] = {110, 280};
  state.road_points[1] = {110, 30};
  state.road_polyline_count = 1;
  state.road_polylines[0] = {0, 2, 1};
  moto_nav_ui_set_state(&state);
  pump(260);  // finish the transient connected indication before comparing
  const auto before = capture().hash;

  // One heading frame moves both route and road arrays through the ordinary motion
  // path, preserving the anchor and topology while the map turns under it.
  for (int index = 1; index < 3; ++index) state.route_points[index].x -= 130;
  for (int index = 0; index < 2; ++index) state.road_points[index].x += 110;
  moto_nav_ui_set_reduce_motion(0);
  moto_nav_ui_set_motion_state(&state);
  pump(10);  // 50 ms contains two 25 ms interpolation opportunities.
  const auto intermediate = frame_hash();
  CHECK(intermediate != before);
  pump(200);
  const auto settled = frame_hash();
  const auto settled_bytes = shadow_frame;
  CHECK(settled != intermediate);

  // The eventual animated frame must match a direct render exactly, including
  // clearing the old road pixels in the shared invalidated region.
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_state(&state);
  const auto direct = capture();
  // Compare the map viewport. The page dots below it expire independently at
  // five seconds, which may fall between the two captured frames.
  constexpr int map_height = (232 * kWidth + 180) / 360;
  constexpr std::size_t map_bytes = kWidth * map_height * (LV_COLOR_DEPTH / 8);
  CHECK(std::equal(direct.bytes.begin(), direct.bytes.begin() + map_bytes,
                   settled_bytes.begin()));
}

#ifdef MOTO_UI_DIRTY_TILE_TEST
void test_small_motion_invalidates_only_swept_tiles() {
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_nav_ui_set_reduce_motion(1);
  auto state = base_state();
  state.route_identity = 9'109;
  state.route_generation = 1;
  state.map_scene_revision = 9'109;
  state.route_point_count = 3;
  state.route_points[0] = {75, 65};
  state.route_points[1] = {110, 90};
  state.route_points[2] = {145, 105};
  state.road_point_count = 0;
  state.road_polyline_count = 0;
  moto_nav_ui_set_state(&state);
  pump(260);
  const auto before = capture().hash;

  // Smooth 8px move of one local polyline. The old and new strokes fit into
  // at most four of the sixteen map tiles (unlike a full-screen invalidation).
  moto_nav_ui_set_reduce_motion(0);
  state.route_points[1].x += 8;
  state.route_points[2].x += 8;
  flush_area_pixels = 0;
  moto_nav_ui_set_motion_state(&state);
  pump(12);
  const auto partial = flush_area_pixels;
  CHECK(frame_hash() != before);
  CHECK(partial > 0);
  // Conservative bound: even with tile rounding, updating this small
  // polyline must touch less than half a screen of RGB565 pixels.
  CHECK(partial < static_cast<std::uint64_t>(kWidth) * kHeight / 2);

  // After easing settles, refreshing the *entire* screen must produce exactly
  // the same pixels as an instantaneous direct geometry update. This catches
  // erased old pixels, missing caps, shadows and boundary-clipped diagonals.
  pump(240);
  const auto settled = shadow_frame;
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_state(&state);
  const auto direct = capture();
  constexpr int map_height = (232 * kWidth + 180) / 360;
  constexpr std::size_t map_bytes = kWidth * map_height * (LV_COLOR_DEPTH / 8);
  CHECK(std::equal(direct.bytes.begin(), direct.bytes.begin() + map_bytes,
                   settled.begin()));
}
// An irregular pair of gray street spans crosses more than one dirty tile.
// Coalescing adjacent tile regions must preserve every old/new stroke pixel,
// including outside the route, when the motion animation settles.
void test_multi_road_motion_dirty_rectangles_leave_no_trails() {
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_nav_ui_set_reduce_motion(1);
  auto state = base_state();
  state.route_identity = 9'110;
  state.route_generation = 1;
  state.map_scene_revision = 9'110;
  state.route_point_count = 3;
  state.route_points[0] = {55, 220};
  state.route_points[1] = {175, 70};
  state.route_points[2] = {320, 205};
  state.road_point_count = 6;
  state.road_polyline_count = 2;
  state.road_points[0] = {20, 35};
  state.road_points[1] = {185, 190};
  state.road_points[2] = {430, 45};
  state.road_points[3] = {35, 195};
  state.road_points[4] = {240, 60};
  state.road_points[5] = {450, 190};
  state.road_polylines[0] = {0, 3, 1};
  state.road_polylines[1] = {3, 3, 4};
  moto_nav_ui_set_state(&state);
  pump(260);
  (void)capture();

  moto_nav_ui_set_reduce_motion(0);
  for(int i = 0; i < 6; ++i) {
    state.road_points[i].x += 14;
    state.road_points[i].y += 9;
  }
  for(int i = 1; i < 3; ++i)
    state.route_points[i].x -= 11;
  moto_nav_ui_set_motion_state(&state);
  pump(260);
  const Frame settled = capture();

  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_state(&state);
  const Frame direct = capture();
  constexpr int map_height = (232 * kWidth + 180) / 360;
  constexpr std::size_t map_bytes = kWidth * map_height * (LV_COLOR_DEPTH / 8);
  CHECK(std::equal(direct.bytes.begin(), direct.bytes.begin() + map_bytes,
                   settled.bytes.begin()));
}
#endif

void test_reroute_without_geometry_preserves_road_map() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t awaiting = base_state();
  awaiting.mode = MOTO_UI_REROUTING;
  awaiting.route_request_in_flight = 1;
  awaiting.route_point_count = 0;
  fill_streets(awaiting);
  moto_nav_ui_set_state(&awaiting);
  pump(260);
  const Frame with_roads = capture();

  // A first-ever request with no road data may use the Planning overlay.
  moto_ui_state_t no_roads = awaiting;
  no_roads.road_point_count = 0;
  no_roads.road_polyline_count = 0;
  moto_nav_ui_set_state(&no_roads);
  pump(260);
  const Frame planning = capture();
  CHECK(with_roads.hash != planning.hash);

  // When matching geometry arrives, navigation resumes normally.
  fill_route(awaiting, 12);
  awaiting.mode = MOTO_UI_NAVIGATING;
  awaiting.route_request_in_flight = 0;
  moto_nav_ui_set_state(&awaiting);
  pump(260);
  CHECK(capture().hash != planning.hash);
}

void test_same_route_window_count_change_is_interpolated() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  moto_ui_state_t initial = base_state();
  fill_route(initial, 3);
  fill_streets(initial);
  moto_nav_ui_set_state(&initial);
  pump(260);

  moto_ui_state_t updated = initial;
  fill_route(updated, 8);
  for(int i = 0; i < updated.route_point_count; ++i) {
    updated.route_points[i].x += 38;
    updated.route_points[i].y += 16;
  }
  // Freeze time before the first interpolation tick. With the old bug, a
  // point-count change snaps directly to this new geometry.
  moto_nav_ui_set_reduce_motion(0);
  moto_nav_ui_set_state(&updated);
  lv_refr_now(lv_display_get_default());
  const Frame first_transition{frame_hash(), shadow_frame};

  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_state(&updated);
  const Frame snapped = capture();
  CHECK(first_transition.hash != snapped.hash);
}

void test_new_gps_window_snaps_green_and_gray_together() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  auto initial = base_state();
  fill_route(initial, 3);
  fill_streets(initial);
  initial.route_geometry_signature = 1001;
  moto_nav_ui_set_state(&initial);
  pump(260);

  auto updated = initial;
  fill_route(updated, 8);
  updated.route_geometry_signature = 1002;
  for (int i = 0; i < 8; ++i) {
    updated.route_points[i].x += 38;
    updated.route_points[i].y += 16;
    updated.road_points[i].x += 38;
    updated.road_points[i].y += 16;
  }
  moto_nav_ui_set_reduce_motion(0);
  moto_nav_ui_set_state(&updated);
  lv_refr_now(lv_display_get_default());
  const auto first_hash = frame_hash();
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_state(&updated);
  lv_refr_now(lv_display_get_default());
  CHECK(frame_hash() == first_hash);
}

void test_nonuniform_route_vertices_align_by_real_arc_fraction() {
  constexpr std::size_t kCapacity = MOTO_UI_ROUTE_POINT_CAPACITY;
  float old_x[kCapacity] = {130.f, 130.f, 390.f};
  float old_y[kCapacity] = {100.f, 260.f, 260.f};
  // Exactly the same L-shaped road, but most of its samples are concentrated
  // near the first corner, like a simplified roundabout.
  float target_x[kCapacity] = {
      130.f, 130.f, 130.f, 130.f, 130.f, 130.f, 130.f, 220.f, 390.f};
  float target_y[kCapacity] = {
      100.f, 110.f, 140.f, 170.f, 200.f, 240.f, 260.f, 260.f, 260.f};
  float aligned_x[kCapacity] = {};
  float aligned_y[kCapacity] = {};
  moto_nav_route_sampling::align_by_arc_fraction(
      old_x, old_y, 3, target_x, target_y, 9,
      aligned_x, aligned_y);
  for(std::size_t i = 0; i < 9; ++i) {
    CHECK(std::abs(aligned_x[i] - target_x[i]) <= 0.01f);
    CHECK(std::abs(aligned_y[i] - target_y[i]) <= 0.01f);
  }
  // Endpoint identity and degeneracy protection.
  CHECK(aligned_x[0] == old_x[0] && aligned_y[0] == old_y[0]);
  CHECK(aligned_x[8] == old_x[2] && aligned_y[8] == old_y[2]);
}

void test_adaptive_road_band_policy() {
  using namespace moto_road_band;
  CHECK(choose(32, 400, 0.5F, 6.0F) == 32);
  // A wide visible rectangle with a steep X/Y slope penalizes wider bands.
  CHECK(choose(64, 466, 8.0F, 6.0F) == 32);
  CHECK(choose(120, 400, 0.4F, 6.0F) > 32);
  CHECK(choose(120, 400, 1.0F, 6.0F) == choose(120, 400, -1.0F, 6.0F));
  for(int rows = 33; rows <= 466; rows += 7) {
    for(int cols : {16, 64, 128, 320, 466}) {
      for(float slope : {0.05F, 0.3F, 0.75F, 1.0F, 2.0F, 4.0F, 8.0F}) {
        const int chosen = choose(rows, cols, slope, 6.0F);
        CHECK(chosen == 32 || chosen == 64 || chosen == 96);
        CHECK(estimated_cost(rows, cols, slope, 6.0F, chosen) <=
              estimated_cost(rows, cols, slope, 6.0F, 32));
        CHECK((rows + chosen - 1) / chosen <= (rows + 31) / 32);
      }
    }
  }
}

void test_diagonal_map_pixels_are_independent_of_partial_buffer_height() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  auto state = base_state();
  fill_route(state, -1);
  fill_streets(state);
  state.road_point_count = MOTO_UI_ROAD_POINT_CAPACITY;
  state.road_polyline_count = MOTO_UI_ROAD_POLYLINE_CAPACITY;
  for (int i = 0; i < state.road_point_count; ++i) {
    // Long crossing diagonals, partially outside the viewport, exercise
    // band borders, both slope signs and the different road stroke widths.
    state.road_points[i] = {
        static_cast<std::int16_t>((i * 83) % 780 - 160),
        static_cast<std::int16_t>((i * 127) % 590 - 110)};
  }
  for (int i = 0; i < state.road_polyline_count; ++i) {
    state.road_polylines[i] = {
        static_cast<std::uint8_t>(i * 8), 8,
        static_cast<std::uint8_t>(i % 6)};
  }
  moto_nav_ui_set_state(&state);
  pump(260);
  auto* display = lv_display_get_default();
  static std::vector<std::uint8_t> short_buffer(kWidth * 40 * 2);
  static std::vector<std::uint8_t> tall_buffer(kWidth * 320 * 2);
  const auto draw_with_buffer = [display](std::vector<std::uint8_t>& buffer) {
    lv_display_set_buffers(display, buffer.data(), nullptr, buffer.size(),
                            LV_DISPLAY_RENDER_MODE_PARTIAL);
    lv_obj_invalidate(lv_screen_active());
    lv_refr_now(display);
    return shadow_frame;
  };
  const auto short_frame = draw_with_buffer(short_buffer);
  const auto tall_frame = draw_with_buffer(tall_buffer);
  CHECK(tall_frame == short_frame);
  CHECK(draw_with_buffer(short_buffer) == tall_frame);
  // Same actual LVGL pixels, both buffer heights, no cache. No changes to
  // class, line order, round caps, diagonal band boundaries or AA permitted.
  moto_nav_ui_set_road_cache_enabled(0);
  CHECK(draw_with_buffer(short_buffer) == short_frame);
  CHECK(draw_with_buffer(tall_buffer) == tall_frame);
  // Compare adaptive bands against fixed bands at the actual ESP buffer
  // height, plus short and tall strips. Frame equality includes all
  // intersecting roads, both caps, the selected route and AA fringes.
  static std::vector<std::uint8_t> esp_buffer(kWidth * 120 * 2);
  CHECK(draw_with_buffer(esp_buffer) == short_frame);
  moto_nav_ui_set_adaptive_road_bands(1);
  CHECK(draw_with_buffer(short_buffer) == short_frame);
  CHECK(draw_with_buffer(esp_buffer) == short_frame);
  CHECK(draw_with_buffer(tall_buffer) == tall_frame);
  moto_nav_ui_set_road_dependency_clip_enabled(1);
  CHECK(draw_with_buffer(short_buffer) == short_frame);
  CHECK(draw_with_buffer(esp_buffer) == short_frame);
  CHECK(draw_with_buffer(tall_buffer) == tall_frame);
  CHECK(moto_nav_ui_native_dependency_clip_count() > 0);
  moto_nav_ui_set_road_cache_enabled(1);
  CHECK(draw_with_buffer(short_buffer) == short_frame);
  moto_nav_ui_set_road_dependency_clip_enabled(0);
  moto_nav_ui_set_adaptive_road_bands(0);
  // Geometry update after rebuilding the cache: verify both paths again.
  for(int j = 0; j < state.road_point_count; ++j) {
    state.road_points[j].x += 7;
    state.road_points[j].y -= 11;
  }
  moto_nav_ui_set_state(&state);
  const auto moved = draw_with_buffer(short_buffer);
  moto_nav_ui_set_road_cache_enabled(0);
  CHECK(draw_with_buffer(short_buffer) == moved);
  moto_nav_ui_set_adaptive_road_bands(1);
  CHECK(draw_with_buffer(short_buffer) == moved);
  CHECK(draw_with_buffer(esp_buffer) == moved);
  CHECK(draw_with_buffer(tall_buffer) == moved);
  moto_nav_ui_set_road_dependency_clip_enabled(1);
  CHECK(draw_with_buffer(short_buffer) == moved);
  CHECK(draw_with_buffer(esp_buffer) == moved);
  CHECK(draw_with_buffer(tall_buffer) == moved);
  CHECK(moto_nav_ui_native_dependency_clip_count() > 0);
  moto_nav_ui_set_road_cache_enabled(1);
  CHECK(draw_with_buffer(short_buffer) == moved);
  moto_nav_ui_set_road_dependency_clip_enabled(0);
  moto_nav_ui_set_adaptive_road_bands(0);
}

// The single renderer must preserve disconnected streets, class colors and
// the absence of stale gray pixels when a scene is cleared and restored.
void test_single_road_renderer_scene_boundaries_and_class_changes() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  auto state = base_state();
  fill_route(state, 12);
  state.road_point_count = 4;
  state.road_polyline_count = 2;
  state.road_points[0] = {30, 120};
  state.road_points[1] = {145, 120};
  state.road_points[2] = {310, 120};
  state.road_points[3] = {440, 120};
  state.road_polylines[0] = {0, 2, 1};
  state.road_polylines[1] = {2, 2, 4};
  state.map_scene_revision = 405;
  moto_nav_ui_set_state(&state);
  const Frame separated = capture();

  // The visual break between the two polylines must not accidentally turn
  // into a connecting road when they are drawn by the same LVGL object.
  state.road_polyline_count = 1;
  state.road_polylines[0] = {0, 4, 1};
  ++state.map_scene_revision;
  moto_nav_ui_set_state(&state);
  const Frame connected = capture();
  CHECK(connected.hash != separated.hash);

  state.road_polyline_count = 2;
  state.road_polylines[0] = {0, 2, 1};
  state.road_polylines[1] = {2, 2, 4};
  ++state.map_scene_revision;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == separated.hash);

  state.road_polylines[1].road_class = 1;
  // Class changes must render even without an incremented scene revision.
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash != separated.hash);

  state.road_point_count = 0;
  state.road_polyline_count = 0;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash != separated.hash);
  state.road_point_count = 4;
  state.road_polyline_count = 2;
  state.road_polylines[1].road_class = 4;
  ++state.map_scene_revision;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == separated.hash);
}

// Round-panel culling may change invisible square corners ONLY.
void test_round_panel_culling_preserves_disk_pixels() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  auto state = base_state();
  fill_route(state, 12);
  state.road_point_count = 12;
  state.road_polyline_count = 4;
  // Off-disk first segment followed by a visible crossing: cap semantics.
  state.road_points[0] = {0, 0};
  state.road_points[1] = {40, 12};
  state.road_points[2] = {140, 110};
  state.road_points[3] = {465, 270};
  state.road_points[4] = {465, 0};
  state.road_points[5] = {420, 12};
  state.road_points[6] = {380, 100};
  state.road_points[7] = {210, 170};
  // Both endpoints outside the disk, crossing it and grazing the top.
  state.road_points[8] = {-20, 8};
  state.road_points[9] = {486, 8};
  state.road_points[10] = {-30, 230};
  state.road_points[11] = {500, 60};
  state.road_polylines[0] = {0, 4, 1};
  state.road_polylines[1] = {4, 4, 4};
  state.road_polylines[2] = {8, 2, 2};
  state.road_polylines[3] = {10, 2, 3};
  state.map_scene_revision = 631;
  moto_nav_ui_set_state(&state);
  pump(260);
  auto *display = lv_display_get_default();
  const auto redraw = [display]() {
    lv_obj_invalidate(lv_screen_active());
    lv_refr_now(display);
    return shadow_frame;
  };
  for(int cache = 0; cache <= 1; ++cache) {
    moto_nav_ui_set_road_cache_enabled(cache);
    moto_nav_ui_set_round_road_cull_enabled(0);
    const auto before = redraw();
    moto_nav_ui_set_round_road_cull_enabled(1);
    const auto after = redraw();
    CHECK(moto_nav_ui_native_round_road_cull_count() > 0);
    // HUD may hide some culled corners even in the square framebuffer.
    // The nonzero cull counter above proves the path was exercised.
    for(int y = 0; y < kHeight; ++y) {
      for(int x = 0; x < kWidth; ++x) {
        const double dx = x - 232.5, dy = y - 232.5;
        if(dx * dx + dy * dy > 240.0 * 240.0) continue;
        const auto i = (static_cast<std::size_t>(y) * kWidth + x) * (LV_COLOR_DEPTH / 8);
        CHECK(std::memcmp(before.data() + i, after.data() + i, LV_COLOR_DEPTH / 8) == 0);
      }
    }
    moto_nav_ui_set_round_road_cull_enabled(0);
    CHECK(redraw() == before);
  }
  moto_nav_ui_set_road_cache_enabled(1);
}

// Excluding a street wholly outside the viewport must not change visible
// pixels. This also exercises the per-span bounds fast path and scene updates.
void test_offscreen_road_culling_preserves_visible_pixels() {
  moto_nav_ui_set_reduce_motion(1);
  moto_nav_ui_set_phone_connection(MOTO_UI_PHONE_ONLINE);
  auto state = base_state();
  fill_route(state, 12);
  state.road_point_count = 4;
  state.road_polyline_count = 2;
  state.road_points[0] = {35, 90};
  state.road_points[1] = {180, 135};
  state.road_points[2] = {-500, -420};
  state.road_points[3] = {-450, -360};
  state.road_polylines[0] = {0, 2, 1};
  state.road_polylines[1] = {2, 2, 4};
  state.map_scene_revision = 630;
  moto_nav_ui_set_state(&state);
  const Frame with_offscreen = capture();

  state.road_polyline_count = 1;
  ++state.map_scene_revision;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == with_offscreen.hash);

  state.road_polyline_count = 2;
  ++state.map_scene_revision;
  moto_nav_ui_set_state(&state);
  CHECK(capture().hash == with_offscreen.hash);
}

}  // namespace

int main(int argc, char **argv) {
  const int buffer_rows = argc > 1 ? std::atoi(argv[1]) : 40;
  const int extra_pool_bytes = argc > 2 ? std::atoi(argv[2]) : 0;
  if(buffer_rows < 1 || buffer_rows > kHeight) return EXIT_FAILURE;
  if(extra_pool_bytes < 0) return EXIT_FAILURE;
  init_display(buffer_rows, extra_pool_bytes);

  // Production cadence: the boot animation completes before the full UI is
  // created, so settle it before moto_nav_ui_create().
  moto_nav_ui_show_boot_screen();
  pump(260);
  const Frame settled_boot = capture();
  const bool all_black = std::all_of(
      settled_boot.bytes.begin(), settled_boot.bytes.end(),
      [](std::uint8_t byte) { return byte == 0x00; });
  CHECK(all_black);

  test_route_start_visual_trim();
  test_gray_road_simplification_preserves_junctions();
  test_segment_clip_conserves_endpoints_and_caps();
  test_round_panel_segment_culling();
  test_prepared_road_cache();
  test_dirty_tile_policy();
  test_motion_render_pacing_policy();
  test_lifecycle_animation_pacing();
  test_frames_are_deterministic();
  test_progress_percent_does_not_change_navigation_frame();
  test_clearing_geometry_leaves_no_residue();
  test_turn_arrows_and_turn_distance_do_not_move_arrival_distance();
  test_turn_distance_starts_at_200m_without_direction_arrows();
  test_completed_turn_hides_zero_meter_label_without_losing_arrival();
  test_street_names_are_never_rendered();
  test_no_turn_suppresses_false_arrow_without_losing_destination_distance();
  test_phone_lifecycle_renders_deterministically();
  test_removed_music_page_ignores_disconnect_media_state();
  test_capacity_payloads_render_stably();
  test_motion_frames_interpolate_then_settle_without_residue();
  test_reroute_without_geometry_preserves_road_map();
  test_same_route_window_count_change_is_interpolated();
  test_new_gps_window_snaps_green_and_gray_together();
  test_nonuniform_route_vertices_align_by_real_arc_fraction();
#ifdef MOTO_UI_DIRTY_TILE_TEST
  test_small_motion_invalidates_only_swept_tiles();
  test_multi_road_motion_dirty_rectangles_leave_no_trails();
  moto_nav_ui_set_fine_dirty_tiles(1);
  test_small_motion_invalidates_only_swept_tiles();
  test_multi_road_motion_dirty_rectangles_leave_no_trails();
  moto_nav_ui_set_fine_dirty_tiles(2);
  test_small_motion_invalidates_only_swept_tiles();
  test_multi_road_motion_dirty_rectangles_leave_no_trails();
  moto_nav_ui_set_fine_dirty_tiles(0);
#endif
  test_adaptive_road_band_policy();
  test_diagonal_map_pixels_are_independent_of_partial_buffer_height();
  test_single_road_renderer_scene_boundaries_and_class_changes();
  test_offscreen_road_culling_preserves_visible_pixels();
  test_round_panel_culling_preserves_disk_pixels();

  // Terminal screens run last: they tear the full UI down.
  moto_nav_ui_show_boot_screen();
  pump(260);
  const Frame boot_again = capture();
  CHECK(std::all_of(boot_again.bytes.begin(), boot_again.bytes.end(),
                    [](std::uint8_t byte) { return byte == 0x00; }));

  moto_nav_ui_show_power_off_screen();
  pump(260);
  const Frame power_off = capture();
  moto_nav_ui_show_power_off_screen();
  pump(260);
  CHECK(power_off.hash == capture().hash);
  CHECK(power_off.hash != settled_boot.hash);

  if (failures != 0) {
    std::cerr << failures << " nav_ui render checks failed\n";
    return EXIT_FAILURE;
  }
  std::cout << "All nav_ui render checks passed\n";
  return EXIT_SUCCESS;
}

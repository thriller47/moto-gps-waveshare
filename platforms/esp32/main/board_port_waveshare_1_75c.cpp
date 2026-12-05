#include "board_port.h"
#include "moto_nav_ui.h"
#include "display_profile_policy.hpp"
#if defined(MOTO_ESP_RASTER_PROFILE)
#include "moto_raster_profile.h"
#endif
#if defined(MOTO_ESP_FLUSH_PROFILE)
#include "moto_flush_profile.h"
#endif
#if defined(MOTO_ESP_SWAPPED_RGB565) && (!LV_USE_DRAW_SW || !LV_DRAW_SW_SUPPORT_RGB565_SWAPPED || !LV_DRAW_SW_SUPPORT_RGB565)
#error "Swapped GPS display requires both upstream software RGB565 blend destinations"
#endif
#if defined(MOTO_ESP_SWAPPED_RGB565) && defined(LV_COLOR_16_SWAP) && LV_COLOR_16_SWAP
#error "Legacy LV_COLOR_16_SWAP would double-swap the GPS buffer"
#endif
// Pinned LVGL 9.6: inspect both registered draw buffers before refresh.
#include "../../../third_party/lvgl/src/display/lv_display_private.h"
#include "../../../third_party/lvgl/src/draw/sw/lv_draw_sw_mask.h"
#include "../../../third_party/lvgl/src/draw/sw/lv_draw_sw.h"
#include "../../../third_party/lvgl/src/draw/sw/blend/lv_draw_sw_blend_to_rgb565_swapped.h"

#include <atomic>
#include <cstddef>
#include <cstdlib>
#include <cstdint>

#include "bsp/display.h"
#include "bsp/esp-bsp.h"
#include "bsp/touch.h"
#include "driver/gpio.h"
#include "driver/i2c_master.h"
#include "driver/spi_master.h"
#include "esp_attr.h"
#include "esp_check.h"
#include "esp_err.h"
#include "esp_heap_caps.h"
#include "esp_memory_utils.h"
#include "esp_intr_alloc.h"
#include "esp_lcd_co5300.h"
#include "esp_lcd_panel_io.h"
#include "esp_lcd_panel_ops.h"
#include "esp_log.h"
#include "esp_lv_adapter.h"
#include "esp_timer.h"
#include "esp_system.h"
#include "moto_diagnostics.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"
#include "freertos/task.h"
#include "freertos/idf_additions.h"
#include "sdkconfig.h"
#if defined(MOTO_ESP_GDMA_TX_PRIORITY)
extern "C" esp_err_t moto_lcd_gdma_raise_tx_priority(spi_host_device_t host);
#endif
#if defined(MOTO_ESP_LCD_STAGING)
extern "C" esp_err_t moto_lcd_staging_begin(spi_host_device_t host);
extern "C" void moto_lcd_staging_phase(int previous, int next);
#endif
#if defined(MOTO_ESP_SWAPPED_MASK16)
extern "C" int moto_swapped_mask_selftest(void);
#endif
#if defined(MOTO_ESP_RGB565_FAST_BLEND)
extern "C" int moto_rgb565_fast_selftest(void);
#endif

namespace {
constexpr char kTag[] = "board_waveshare";
// Adapter 0.8.0 retains the 0.6.4 defaults used here, including zeroed callbacks.
// Avoid partial aggregate initialization in the vendor convenience macros.
esp_lv_adapter_config_t default_adapter_config() {
  return {
      .task_stack_size = ESP_LV_ADAPTER_DEFAULT_STACK_SIZE,
      .task_priority = ESP_LV_ADAPTER_DEFAULT_TASK_PRIORITY,
      .task_core_id = ESP_LV_ADAPTER_DEFAULT_TASK_CORE_ID,
      .tick_period_ms = ESP_LV_ADAPTER_DEFAULT_TICK_PERIOD_MS,
      .task_min_delay_ms = ESP_LV_ADAPTER_DEFAULT_TASK_MIN_DELAY_MS,
      .task_max_delay_ms = ESP_LV_ADAPTER_DEFAULT_TASK_MAX_DELAY_MS,
      .stack_in_psram = false,
      .auto_sleep = {
          .enable = false,
          .mode = ESP_LV_ADAPTER_AUTO_SLEEP_MODE_DISABLED,
          .idle_timeout_ms = ESP_LV_ADAPTER_DEFAULT_AUTO_SLEEP_TIMEOUT_MS,
          .callbacks = {},
      },
  };
}

// One-shot RTC token consumed before panel init. No persistent flash writes.
RTC_NOINIT_ATTR uint32_t display_profile_magic;
RTC_NOINIT_ATTR uint32_t display_profile_token;
RTC_NOINIT_ATTR uint32_t display_profile_inverse;
uint16_t display_profile_mhz = 30;
bool display_profile_early_te = false;
bool display_profile_paced = false;
bool display_profile_core1 = true;
bool display_profile_te_off = true;
bool display_profile_stationary_bench = false;
bool display_profile_dual_core = true;
bool display_profile_fine_dirty = false;
bool display_profile_compact_dirty = false;
bool display_profile_auto_bench = false;
bool lcd_staging_active = false;
std::atomic<uint32_t> pending_display_profile{0};
void consume_display_profile() {
  const uint32_t token = moto::display_profile::boot_profile(
      esp_reset_reason() == ESP_RST_SW, display_profile_magic,
      display_profile_token, display_profile_inverse);
  display_profile_magic = 0;
  display_profile_token = 0;
  display_profile_inverse = 0;
  display_profile_mhz = static_cast<uint16_t>(moto::display_profile::clock(token));
  display_profile_paced = moto::display_profile::paced(token);
  display_profile_core1 = moto::display_profile::core1(token);
  display_profile_te_off = moto::display_profile::te_off(token);
  display_profile_stationary_bench = moto::display_profile::bench(token);
  display_profile_dual_core = moto::display_profile::dual_core(token);
  display_profile_fine_dirty = moto::display_profile::fine_dirty(token);
  display_profile_compact_dirty = moto::display_profile::compact_dirty(token);
  display_profile_auto_bench = moto::display_profile::auto_bench(token);
  display_profile_early_te = (token & 1U) != 0;
  ESP_LOGI(kTag, "DISPLAY_PROFILE requested_mhz=%u te=%s pacing=%s affinity=%s TE_wait=%s stationary_bench=%s dual_core=%s dirty_grid=%s auto_bench=%s experimental=%d",
      static_cast<unsigned>(display_profile_mhz),
      display_profile_early_te ? "leading" : "trailing",
      display_profile_paced ? "2TE" : "legacy",
      display_profile_core1 ? "CPU1" : "auto", display_profile_te_off ? "off" : "on",
      display_profile_stationary_bench ? "on" : "off",
      display_profile_dual_core ? "on" : "off",
      display_profile_compact_dirty ? "8x8-compact" : (display_profile_fine_dirty ? "8x8" : "4x4"),
      display_profile_auto_bench ? "on" : "off",
      token != moto::display_profile::kReference);
}
// Step 4: compare 24-row internal buffers, 24-row PSRAM control, and
// the previous 120-row PSRAM baseline. All modes keep double buffering.
constexpr std::uint16_t kDrawBufferHeight = MOTO_ESP_DRAW_BUFFER_ROWS;
constexpr bool kDrawBuffersUsePsram = MOTO_ESP_DRAW_BUFFER_PSRAM != 0;
constexpr std::size_t kDrawBufferBytes =
    MOTO_DISPLAY_WIDTH * kDrawBufferHeight * MOTO_DISPLAY_BITS_PER_PIXEL / 8U;
static_assert(kDrawBufferHeight == 24 || kDrawBufferHeight == 120 ||
                  kDrawBufferHeight == 240 || kDrawBufferHeight == 320 || kDrawBufferHeight == 466,
              "Supported draw buffer heights");
static_assert(kDrawBufferHeight % 2 == 0, "CO5300 requires even row counts");
static_assert(kDrawBuffersUsePsram || kDrawBufferHeight == 24,
              "Only 24-row buffers may use internal SRAM");
#if defined(MOTO_ESP_LVGL_SINGLE_PSRAM)
static_assert(LV_MEM_SIZE == 2064U * 1024U && LV_MEM_ADR == 0,
              "L8B requires one dynamically supplied PSRAM pool");
#ifdef LV_MEM_POOL_EXPAND_SIZE
#error "L8B must not define the legacy expansion budget"
#endif
#else
constexpr std::size_t kLvglExtraPoolBytes = 2U * 1024U * 1024U;
static_assert(kLvglExtraPoolBytes <= LV_MEM_POOL_EXPAND_SIZE,
              "LVGL TLSF must support the board's extra PSRAM pool");
#endif
constexpr gpio_num_t kPowerButtonGpio = GPIO_NUM_3;
// J3 pin 11 in Waveshare's public schematic connects the CO5300 TE output
// directly to ESP32-S3 GPIO13.  DCS 0x35 (sent below) enables a short vertical
// blanking pulse on this line.
constexpr gpio_num_t kLcdTeGpio = GPIO_NUM_13;
constexpr std::uint32_t kTeMinimumPeriodUs = 8'000;
constexpr std::uint32_t kTeMaximumPeriodUs = 40'000;
constexpr std::uint32_t kTeMaximumEdgeIntervalUs = 100'000;
constexpr std::uint32_t kTePeriodToleranceFloorUs = 500;
constexpr std::uint8_t kTeStablePeriodCount = 8;
constexpr std::uint32_t kTeProbeReportDelayUs = 2'000'000;
constexpr std::uint32_t kTeWaitTimeoutUs = 25'000;
// Starting a transfer long after active scan began can make the following
// scan catch the QSPI writer.  A just-seen edge may be reused, but older edges
// are discarded and the first flush waits for the next one.
constexpr std::uint32_t kTeMaximumAcceptedEdgeAgeUs = 2'000;
constexpr std::uint8_t kTeMaximumConsecutiveTimeouts = 3;
constexpr std::uint16_t kAxp2101Address = 0x34;
constexpr std::uint8_t kAxp2101CommonConfigRegister = 0x10;
constexpr std::uint8_t kAxp2101SoftwarePowerOffMask = 0x01;
constexpr std::uint8_t kAxp2101PowerOffEnableRegister = 0x22;
constexpr std::uint8_t kAxp2101LongPressShutdownMask = 0x02;
constexpr std::uint8_t kAxp2101LongPressRestartMask = 0x01;
constexpr std::uint8_t kAxp2101KeyTimingRegister = 0x27;
constexpr std::uint8_t kAxp2101PowerOffTimingMask = 0x0C;
lv_display_t* display = nullptr;
esp_lcd_panel_handle_t panel = nullptr;
i2c_master_dev_handle_t pmic = nullptr;
bool display_revealed = false;
#if defined(MOTO_ESP_LVGL_SINGLE_PSRAM)
void* lvgl_single_pool_storage = nullptr;
bool lvgl_single_pool_claimed = false;
#else
void* lvgl_extra_pool_storage = nullptr;
#endif

struct TeSyncState {
  std::int64_t last_edge_us = 0;
  std::int64_t last_active_edge_us = 0;
  std::int64_t reveal_us = 0;
  std::uint32_t high_duration_us = 0;
  std::uint32_t low_duration_us = 0;
  std::uint32_t estimated_period_us = 0;
  std::uint32_t estimated_pulse_us = 0;
  std::uint32_t edge_count = 0;
  std::int8_t last_level = -1;
  std::int8_t candidate_active_level = -1;
  std::int8_t active_level = -1;
  std::uint8_t stable_periods = 0;
  std::uint8_t consecutive_timeouts = 0;
  bool panel_revealed = false;
  bool probe_stable = false;
  bool probe_reported = false;
  bool probe_timeout_reported = false;
  bool gate_enabled = false;
  bool gate_permanently_disabled = false;
  bool wait_first_flush = false;
#if defined(MOTO_ESP_TE_IRQ_DISARM)
  bool irq_disarmed = false;
  std::uint32_t disarm_edge_count = 0;
#endif
};

portMUX_TYPE te_sync_lock = portMUX_INITIALIZER_UNLOCKED;
TeSyncState te_sync_state{};
SemaphoreHandle_t te_active_edge_sem = nullptr;

#if defined(MOTO_ESP_TE_IRQ_DISARM)
bool te_irq_disarm_requested() {
  // Profiles are immutable for this boot; selecting another profile reboots.
  return display_profile_auto_bench && display_profile_te_off &&
         !display_profile_paced && display_profile_dual_core &&
         display_profile_mhz == 30;
}
#endif

// LVGL worker only. No ISR scheduling or additional timer/task.
int64_t pacing_last_edge_us = 0;
int64_t pacing_frame_edge_us = 0;
uint32_t pacing_period_us = 0;
uint32_t pacing_prepare_us = 0;
int64_t last_accepted_te_us = 0;
bool first_flush_observed = false;
uint32_t requested_refresh_ms = LV_DEF_REFR_PERIOD;

// All timing counters are owned by the LVGL worker, never touched in the TE
// ISR. These measure frames actually rendered, not the configured timer rate.
struct DisplayTiming {
  std::int64_t window_start_us = 0;
  std::int64_t render_start_us = 0;
  std::int64_t flush_wait_start_us = 0;
  std::int64_t flush_callback_start_us = 0;
  std::uint64_t render_total_us = 0;
  std::uint64_t te_wait_total_us = 0;
  std::uint64_t dma_wait_total_us = 0;
  std::uint64_t flush_callback_total_us = 0;
  std::uint32_t render_max_us = 0;
  std::uint32_t flush_callback_max_us = 0;
  std::uint32_t frames = 0;
  std::uint32_t flushes = 0;
  std::uint32_t over_budget_frames = 0;
  std::uint64_t interval_total_us = 0;
  std::uint32_t interval_count = 0;
  std::uint32_t interval_max_us = 0;
  std::uint32_t interval_over_34ms = 0;
  uint64_t phase_total_us = 0, prepare_total_us = 0, gap_total_us = 0;
  uint32_t phase_count = 0, prepare_count = 0, gap_count = 0;
  uint32_t te_one = 0, te_two = 0, te_three_plus = 0, te_timeouts = 0;
  uint32_t refresh_rearms = 0;
} display_timing;
std::int64_t last_display_ready_us = 0;
std::atomic<int> benchmark_phase{-1};
std::int64_t benchmark_start_us = 0;
DisplayTiming benchmark_display{};
struct BenchmarkRoads {
  uint32_t draw=0, spans=0, culled=0, seg=0, seg_skip=0, dirty=0, tiles=0, rects=0, full=0, scenes=0;
  uint64_t area=0;
} benchmark_roads;
struct BenchmarkRoadWork {
  uint32_t cache_draws=0, reference_draws=0, builds=0, overflows=0, geometry_updates=0;
  uint32_t line_calls=0, band_calls=0, dependency_clips=0, round_culls=0;
  uint64_t geometry_us=0, cache_us=0, callback_us=0;
} benchmark_road_work;
void accumulate_benchmark(const DisplayTiming& t, const moto_nav_ui_perf_stats_t& r) {
  if (benchmark_phase.load(std::memory_order_relaxed) < 0) return;
  auto &b = benchmark_display;
  b.frames += t.frames; b.flushes += t.flushes;
  b.render_total_us += t.render_total_us; b.te_wait_total_us += t.te_wait_total_us;
  b.dma_wait_total_us += t.dma_wait_total_us; b.flush_callback_total_us += t.flush_callback_total_us;
  if (t.render_max_us > b.render_max_us) b.render_max_us = t.render_max_us;
  b.interval_over_34ms += t.interval_over_34ms; b.te_timeouts += t.te_timeouts;
  benchmark_roads.draw += r.draw_calls; benchmark_roads.spans += r.spans_examined;
  benchmark_roads.culled += r.spans_culled; benchmark_roads.seg += r.segments_submitted;
  benchmark_roads.seg_skip += r.segments_culled; benchmark_roads.dirty += r.dirty_updates;
  benchmark_roads.tiles += r.dirty_tiles; benchmark_roads.rects += r.dirty_rects;
  benchmark_roads.full += r.dirty_full; benchmark_roads.area += r.dirty_area_px;
  benchmark_roads.scenes += r.scene_invalidations;
  auto &w = benchmark_road_work;
  w.cache_draws += r.road_cache_draws; w.reference_draws += r.road_reference_draws;
  w.builds += r.road_cache_builds; w.overflows += r.road_cache_overflows;
  w.geometry_updates += r.road_geometry_updates; w.geometry_us += r.road_geometry_us;
  w.cache_us += r.road_cache_us; w.callback_us += r.road_callback_us;
  w.line_calls += r.road_line_calls; w.band_calls += r.road_band_calls;
  w.dependency_clips += r.road_dependency_clips;
  w.round_culls += r.road_round_culls;
}

void display_timing_event(lv_event_t* event) {
  const lv_event_code_t code = lv_event_get_code(event);
  const std::int64_t now_us = esp_timer_get_time();
  auto& timing = display_timing;
  if (timing.window_start_us == 0) timing.window_start_us = now_us;
  if (code == LV_EVENT_RENDER_START) {
    timing.render_start_us = now_us;
    if (last_display_ready_us > 0 && now_us >= last_display_ready_us) {
      timing.gap_total_us += now_us - last_display_ready_us;
      ++timing.gap_count;
    }
    int64_t edge_us = 0;
    uint32_t period_us = 0;
    portENTER_CRITICAL(&te_sync_lock);
    if (te_sync_state.probe_stable
#if defined(MOTO_ESP_TE_IRQ_DISARM)
        && !te_sync_state.irq_disarmed
#endif
    ) {
      edge_us = te_sync_state.last_active_edge_us;
      period_us = te_sync_state.estimated_period_us;
    }
    portEXIT_CRITICAL(&te_sync_lock);
    const auto phase = moto::display_profile::render_phase_us(now_us, edge_us, period_us);
    if (phase >= 0) {
      timing.phase_total_us += phase;
      ++timing.phase_count;
    }
  } else if (code == LV_EVENT_FLUSH_START) {
    ++timing.flushes;
    // This observer is registered after the TE gate, so this interval isolates
    // flush_cb itself: byte swapping, cache work and panel/DMA submission.
    timing.flush_callback_start_us = now_us;
#if defined(MOTO_ESP_FLUSH_PROFILE)
    moto_flush_profile_begin(now_us);
#endif
  } else if (code == LV_EVENT_FLUSH_FINISH && timing.flush_callback_start_us != 0) {
#if defined(MOTO_ESP_FLUSH_PROFILE)
    moto_flush_profile_end(now_us);
#endif
    const auto duration = static_cast<std::uint32_t>(
        now_us - timing.flush_callback_start_us);
    timing.flush_callback_total_us += duration;
    if (duration > timing.flush_callback_max_us)
      timing.flush_callback_max_us = duration;
    timing.flush_callback_start_us = 0;
  } else if (code == LV_EVENT_FLUSH_WAIT_START) {
    timing.flush_wait_start_us = now_us;
  } else if (code == LV_EVENT_FLUSH_WAIT_FINISH && timing.flush_wait_start_us != 0) {
    timing.dma_wait_total_us += now_us - timing.flush_wait_start_us;
    timing.flush_wait_start_us = 0;
  } else if (code == LV_EVENT_RENDER_READY && timing.render_start_us != 0) {
    const auto duration = static_cast<std::uint32_t>(
        now_us - timing.render_start_us);
    timing.render_total_us += duration;
    if (last_display_ready_us != 0) {
      const auto interval = static_cast<std::uint32_t>(now_us - last_display_ready_us);
      timing.interval_total_us += interval;
      ++timing.interval_count;
      if (interval > timing.interval_max_us) timing.interval_max_us = interval;
      if (interval > 34'000U) ++timing.interval_over_34ms;
    }
    last_display_ready_us = now_us;
    if (duration > timing.render_max_us) timing.render_max_us = duration;
    if (duration > LV_DEF_REFR_PERIOD * 1'000U) ++timing.over_budget_frames;
    ++timing.frames;
    timing.render_start_us = 0;
    const auto window_us = now_us - timing.window_start_us;
    if (window_us >= 5'000'000) {
      ESP_LOGI(kTag,
               "display perf: %.1f fps, render %.1f/%.1f ms avg/max, "
               "TE/DMA wait %.1f/%.1f ms/frame, %.1f flushes/frame, over-%dms %lu/%lu",
               static_cast<double>(timing.frames) * 1'000'000.0 / window_us,
               static_cast<double>(timing.render_total_us) / timing.frames / 1'000.0,
               static_cast<double>(timing.render_max_us) / 1'000.0,
               static_cast<double>(timing.te_wait_total_us) / timing.frames / 1'000.0,
               static_cast<double>(timing.dma_wait_total_us) / timing.frames / 1'000.0,
               static_cast<double>(timing.flushes) / timing.frames,
               LV_DEF_REFR_PERIOD,
               static_cast<unsigned long>(timing.over_budget_frames),
               static_cast<unsigned long>(timing.frames));
      ESP_LOGI(kTag,
               "display flush cb: %.1f ms total, %.1f ms/flush avg, "
               "%.1f ms max, %.1f ms/frame (excludes TE)",
               static_cast<double>(timing.flush_callback_total_us) / 1'000.0,
               timing.flushes == 0 ? 0.0 :
                   static_cast<double>(timing.flush_callback_total_us) /
                       timing.flushes / 1'000.0,
               static_cast<double>(timing.flush_callback_max_us) / 1'000.0,
               static_cast<double>(timing.flush_callback_total_us) /
                   timing.frames / 1'000.0);
      // Aggregated at the same LVGL-worker 5-second FPS/flush boundary.
       moto_nav_ui_perf_stats_t roads{};
       moto_nav_ui_take_perf_stats(&roads);
       accumulate_benchmark(timing, roads);
       ESP_LOGI(kTag, "LVGL_ROADS draw=%lu spans=%lu culled=%lu seg=%lu seg_skip=%lu "
                      "dirty=%lu tiles=%lu rects=%lu full=%lu area_px=%lu scenes=%lu",
                static_cast<unsigned long>(roads.draw_calls),
                static_cast<unsigned long>(roads.spans_examined),
                static_cast<unsigned long>(roads.spans_culled),
                static_cast<unsigned long>(roads.segments_submitted),
                static_cast<unsigned long>(roads.segments_culled),
                static_cast<unsigned long>(roads.dirty_updates),
                static_cast<unsigned long>(roads.dirty_tiles),
                static_cast<unsigned long>(roads.dirty_rects),
                static_cast<unsigned long>(roads.dirty_full),
                static_cast<unsigned long>(roads.dirty_area_px),
                static_cast<unsigned long>(roads.scene_invalidations));
       ESP_LOGI(kTag, "LVGL_ROAD_WORK cache_draw=%lu ref_draw=%lu builds=%lu overflows=%lu geometry=%lu geometry_us=%lu cache_us=%lu callback_us=%lu line_calls=%lu band_calls=%lu dependency_clips=%lu round_culls=%lu",
                static_cast<unsigned long>(roads.road_cache_draws),
                static_cast<unsigned long>(roads.road_reference_draws),
                static_cast<unsigned long>(roads.road_cache_builds),
                static_cast<unsigned long>(roads.road_cache_overflows),
                static_cast<unsigned long>(roads.road_geometry_updates),
                static_cast<unsigned long>(roads.road_geometry_us),
                static_cast<unsigned long>(roads.road_cache_us),
                static_cast<unsigned long>(roads.road_callback_us),
                static_cast<unsigned long>(roads.road_line_calls),
                static_cast<unsigned long>(roads.road_band_calls),
                static_cast<unsigned long>(roads.road_dependency_clips),
                static_cast<unsigned long>(roads.road_round_culls));
       ESP_LOGI(kTag, "internal heap: free %lu KiB, minimum %lu KiB",
               static_cast<unsigned long>(heap_caps_get_free_size(
                   MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT) / 1024U),
               static_cast<unsigned long>(heap_caps_get_minimum_free_size(
                   MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT) / 1024U));
      const int profile = static_cast<int>(moto::display_profile::pack(
          display_profile_mhz, display_profile_early_te, display_profile_paced,
          display_profile_core1, display_profile_te_off, display_profile_stationary_bench, display_profile_dual_core, display_profile_fine_dirty, display_profile_compact_dirty, display_profile_auto_bench));
      bool gate_enabled = false;
      portENTER_CRITICAL(&te_sync_lock);
      gate_enabled = te_sync_state.gate_enabled;
      portEXIT_CRITICAL(&te_sync_lock);
      ESP_LOGI(kTag, "DISPLAY_CADENCE profile=%d frame_interval=%.1f/%.1f ms avg/max over34=%lu TE_gate=%d pacing_prepare_us=%lu",
          profile, timing.interval_count ? static_cast<double>(timing.interval_total_us) /
              timing.interval_count / 1000.0 : 0.0,
          timing.interval_max_us / 1000.0,
          static_cast<unsigned long>(timing.interval_over_34ms), gate_enabled,
          static_cast<unsigned long>(pacing_prepare_us));
      const int32_t phase_avg = timing.phase_count ? static_cast<int32_t>(
          timing.phase_total_us / timing.phase_count) : -1;
      const int32_t prepare_avg = timing.prepare_count ? static_cast<int32_t>(
          timing.prepare_total_us / timing.prepare_count) : -1;
      const int32_t gap_avg = timing.gap_count ? static_cast<int32_t>(
          timing.gap_total_us / timing.gap_count) : -1;
      ESP_LOGI(kTag, "DISPLAY_PHASE profile=%d phase_us=%ld n=%lu prep_us=%ld gap_us=%ld refresh_ms=%lu rearms=%lu",
          profile, static_cast<long>(phase_avg), static_cast<unsigned long>(timing.phase_count),
          static_cast<long>(prepare_avg), static_cast<long>(gap_avg),
          static_cast<unsigned long>(requested_refresh_ms),
          static_cast<unsigned long>(timing.refresh_rearms));
      ESP_LOGI(kTag, "DISPLAY_TE_CYCLES profile=%d one=%lu two=%lu three_plus=%lu timeouts=%lu",
          profile, static_cast<unsigned long>(timing.te_one),
          static_cast<unsigned long>(timing.te_two), static_cast<unsigned long>(timing.te_three_plus),
          static_cast<unsigned long>(timing.te_timeouts));
      if (moto_diag_mode() != 0) {
        moto_diag_event(MotoDiagEvent::DisplayPhase, profile, phase_avg, prepare_avg,
            gap_avg, static_cast<int32_t>(timing.refresh_rearms));
        moto_diag_event(MotoDiagEvent::DisplayTeCycles, profile, timing.te_one,
            timing.te_two, timing.te_three_plus, timing.te_timeouts);
        moto_diag_event(MotoDiagEvent::DisplayPerf, profile,
            static_cast<int32_t>(timing.frames * 1'000'000'000ULL / window_us),
            static_cast<int32_t>(timing.render_total_us / timing.frames),
            static_cast<int32_t>(timing.render_max_us),
            static_cast<int32_t>(timing.frames));
        moto_diag_event(MotoDiagEvent::DisplayWait, profile,
            static_cast<int32_t>(timing.te_wait_total_us / timing.frames),
            static_cast<int32_t>(timing.dma_wait_total_us / timing.frames),
            static_cast<int32_t>(timing.flush_callback_total_us / timing.frames),
            static_cast<int32_t>(heap_caps_get_minimum_free_size(
                MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)));
        moto_diag_event(MotoDiagEvent::DisplayCadence, profile,
            timing.interval_count ? static_cast<int32_t>(
                timing.interval_total_us / timing.interval_count) : 0,
            static_cast<int32_t>(timing.interval_max_us),
            static_cast<int32_t>(timing.interval_over_34ms), gate_enabled ? 1 : 0);
      }
      timing = {};
      timing.window_start_us = now_us;
    }
  }
}

// Waveshare's public bsp_display_new() currently sends both 0x51=0xff and
// DISPON as part of its private vendor sequence, then sends DISPON once more
// before returning.  Consequently, calling DISPOFF immediately after that API
// can only shorten the unwanted white frame; it cannot prevent it.  Keep the
// supplier's sequence here, but initialize at zero brightness and deliberately
// omit DISPON.  The panel is revealed only after LVGL has committed our black
// boot frame.
constexpr std::uint8_t kPage20[] = {0x20};
constexpr std::uint8_t kGateVoltage[] = {0x10};
constexpr std::uint8_t kSourceVoltage[] = {0xA0};
constexpr std::uint8_t kPage00[] = {0x00};
constexpr std::uint8_t kGammaControl[] = {0x80};
constexpr std::uint8_t kRgb565[] = {0x55};
constexpr std::uint8_t kTearingEffect[] = {0x00};
constexpr std::uint8_t kWriteControl[] = {0x20};
constexpr std::uint8_t kBrightnessOff[] = {0x00};
constexpr std::uint8_t kRegister63Value[] = {0xFF};
constexpr std::uint8_t kColumnRange[] = {0x00, 0x06, 0x01, 0xD7};
constexpr std::uint8_t kRowRange[] = {0x00, 0x00, 0x01, 0xD1};

const co5300_lcd_init_cmd_t kHiddenPanelInitCommands[] = {
    {0xFE, kPage20, sizeof(kPage20), 0},
    {0x19, kGateVoltage, sizeof(kGateVoltage), 0},
    {0x1C, kSourceVoltage, sizeof(kSourceVoltage), 0},
    {0xFE, kPage00, sizeof(kPage00), 0},
    {0xC4, kGammaControl, sizeof(kGammaControl), 0},
    {0x3A, kRgb565, sizeof(kRgb565), 0},
    {0x35, kTearingEffect, sizeof(kTearingEffect), 0},
    {0x53, kWriteControl, sizeof(kWriteControl), 0},
    {0x51, kBrightnessOff, sizeof(kBrightnessOff), 0},
    {0x63, kRegister63Value, sizeof(kRegister63Value), 0},
    {0x2A, kColumnRange, sizeof(kColumnRange), 0},
    {0x2B, kRowRange, sizeof(kRowRange), 600},
    {0x11, nullptr, 0, 600},
};

esp_err_t initialize_hidden_panel(std::size_t maximum_transfer_size,
                                  esp_lcd_panel_handle_t* panel_out,
                                  esp_lcd_panel_io_handle_t* panel_io_out) {
  // Assign fields explicitly because the vendor's C99 designated-initializer
  // macro does not follow spi_bus_config_t's declaration order and is rejected
  // when this board port is compiled as C++17.
  spi_bus_config_t bus_config{};
  bus_config.data0_io_num = BSP_LCD_DATA0;
  bus_config.data1_io_num = BSP_LCD_DATA1;
  bus_config.sclk_io_num = BSP_LCD_PCLK;
  bus_config.data2_io_num = BSP_LCD_DATA2;
  bus_config.data3_io_num = BSP_LCD_DATA3;
  bus_config.data4_io_num = -1;
  bus_config.data5_io_num = -1;
  bus_config.data6_io_num = -1;
  bus_config.data7_io_num = -1;
  bus_config.max_transfer_sz = maximum_transfer_size;
  ESP_RETURN_ON_ERROR(
      spi_bus_initialize(BSP_LCD_SPI_NUM, &bus_config, SPI_DMA_CH_AUTO), kTag,
      "CO5300 QSPI bus initialization failed");

#if defined(MOTO_ESP_GDMA_TX_PRIORITY)
  const bool gdma_priority_active = display_profile_auto_bench && display_profile_te_off &&
                                    display_profile_dual_core && display_profile_mhz == 30;
  if (gdma_priority_active) {
    ESP_RETURN_ON_ERROR(moto_lcd_gdma_raise_tx_priority(BSP_LCD_SPI_NUM), kTag,
                        "L8E3 LCD TX GDMA priority failed");
  } else {
    ESP_LOGI(kTag, "L8E3_GDMA active=0 priority=default");
  }
#endif

  esp_lcd_panel_io_spi_config_t io_config{};
  io_config.cs_gpio_num = static_cast<gpio_num_t>(BSP_LCD_CS);
  io_config.dc_gpio_num = GPIO_NUM_NC;
  io_config.spi_mode = 0;
  // Keep the BLE/RTC profile token unchanged for an isolated clock A/B.
  static_assert(MOTO_ESP_LCD_CLOCK_OVERRIDE == 0 || MOTO_ESP_LCD_CLOCK_OVERRIDE == 40);
#if defined(MOTO_ESP_L8D_QSPI40)
  // Never carry the unvalidated clock into normal navigation or radio.
  // Only the existing one-shot automatic benchmark token can select 40.
  static_assert(MOTO_ESP_LCD_CLOCK_OVERRIDE == 40);
  const bool l8d_active = display_profile_auto_bench && display_profile_te_off &&
                          display_profile_dual_core && display_profile_mhz == 30;
  const int requested_bus_mhz = l8d_active ? 40 : 30;
#if defined(MOTO_ESP_L8E4_QSPI40)
  // Fail closed: the clock and priority experiments must share the same gate.
  // gdma_priority_active is only true after successful priority setup here.
  if (l8d_active != gdma_priority_active) {
    ESP_LOGE(kTag, "L8E4 clock/priority gate mismatch");
    return ESP_ERR_INVALID_STATE;
  }
  ESP_LOGI(kTag, "L8E4_QSPI40 active=%d requested_mhz=%d tx_priority=%d",
      l8d_active, requested_bus_mhz, gdma_priority_active ? 5 : 0);
#endif
  ESP_LOGI(kTag, "L8D_QSPI40 active=%d requested_mhz=%d", l8d_active, requested_bus_mhz);
#else
  const int requested_bus_mhz = MOTO_ESP_LCD_CLOCK_OVERRIDE != 0
      ? MOTO_ESP_LCD_CLOCK_OVERRIDE : static_cast<int>(display_profile_mhz);
#endif
  io_config.pclk_hz = requested_bus_mhz * 1'000'000;
#if defined(MOTO_ESP_LCD_STAGING)
  lcd_staging_active = display_profile_auto_bench && display_profile_te_off &&
                       display_profile_dual_core && display_profile_mhz == 30;
  if (lcd_staging_active) {
    ESP_RETURN_ON_ERROR(moto_lcd_staging_begin(BSP_LCD_SPI_NUM), kTag,
                        "L8E2 SRAM staging reservation failed");
  }
  ESP_LOGI(kTag, "L8E2_STAGING active=%d mode=%s queue=%d",
      lcd_staging_active, lcd_staging_active ? "sram_pingpong" : "direct",
      lcd_staging_active ? 2 : MOTO_ESP_LCD_QUEUE_DEPTH);
#endif
  // Two descriptors match the two staged buffers; the upstream driver
  // recycles a descriptor before queuing a third chunk.
  io_config.trans_queue_depth = lcd_staging_active ? 2 : MOTO_ESP_LCD_QUEUE_DEPTH;
  ESP_LOGI(kTag, "LCD_QSPI requested_mhz=%d profile_mhz=%u override=%d queue=%d max_transfer_bytes=%u",
      requested_bus_mhz, static_cast<unsigned>(display_profile_mhz),
      MOTO_ESP_LCD_CLOCK_OVERRIDE, static_cast<int>(io_config.trans_queue_depth),
      static_cast<unsigned>(maximum_transfer_size));
  io_config.lcd_cmd_bits = 32;
  io_config.lcd_param_bits = 8;
  io_config.flags.quad_mode = true;
  // ESP32-S3 GPSPI can read an aligned PSRAM color buffer directly through
  // GDMA. Without this flag esp_lcd allocates and copies into a same-sized
  // internal bounce buffer for every flush, which caused the old large-buffer
  // configuration to fail once NimBLE was active.
  io_config.flags.psram_dma_direct = true;
  esp_lcd_panel_io_handle_t new_panel_io = nullptr;
  ESP_RETURN_ON_ERROR(
      esp_lcd_new_panel_io_spi(
          static_cast<esp_lcd_spi_bus_handle_t>(BSP_LCD_SPI_NUM),
          &io_config, &new_panel_io),
      kTag, "CO5300 QSPI panel IO initialization failed");

  co5300_vendor_config_t vendor_config{};
  vendor_config.init_cmds = kHiddenPanelInitCommands;
  vendor_config.init_cmds_size =
      sizeof(kHiddenPanelInitCommands) / sizeof(kHiddenPanelInitCommands[0]);
  vendor_config.flags.use_qspi_interface = 1;

  esp_lcd_panel_dev_config_t device_config{};
  device_config.reset_gpio_num = BSP_LCD_RST;
  device_config.rgb_ele_order = LCD_RGB_ELEMENT_ORDER_RGB;
  device_config.bits_per_pixel = BSP_LCD_BITS_PER_PIXEL;
  device_config.vendor_config = &vendor_config;

  esp_lcd_panel_handle_t new_panel = nullptr;
  ESP_RETURN_ON_ERROR(
      esp_lcd_new_panel_co5300(new_panel_io, &device_config, &new_panel), kTag,
      "CO5300 panel creation failed");
  ESP_RETURN_ON_ERROR(esp_lcd_panel_set_gap(new_panel, 0x06, 0), kTag,
                      "CO5300 panel gap setup failed");
  ESP_RETURN_ON_ERROR(esp_lcd_panel_reset(new_panel), kTag,
                      "CO5300 panel reset failed");
  ESP_RETURN_ON_ERROR(esp_lcd_panel_init(new_panel), kTag,
                      "CO5300 hidden initialization failed");
  ESP_RETURN_ON_ERROR(esp_lcd_panel_disp_on_off(new_panel, false), kTag,
                      "CO5300 could not remain hidden after initialization");

  *panel_out = new_panel;
  *panel_io_out = new_panel_io;
  return ESP_OK;
}

esp_err_t read_pmic_register(std::uint8_t reg, std::uint8_t* value) {
  return i2c_master_transmit_receive(pmic, &reg, 1, value, 1, 100);
}

esp_err_t write_pmic_register(std::uint8_t reg, std::uint8_t value) {
  const std::uint8_t command[2] = {reg, value};
  return i2c_master_transmit(pmic, command, sizeof(command), 100);
}

// Queue 10 is the road-tested baseline; queue 1 matches upstream and is
// deliberately an isolated experiment, not an assumed underflow fix.
static_assert(MOTO_ESP_LCD_QUEUE_DEPTH == 1 || MOTO_ESP_LCD_QUEUE_DEPTH == 10,
              "Supported CO5300 transaction queue depths");

void round_draw_area(lv_area_t* area, void*) {
  // CO5300 QSPI writes must begin/end on two-pixel boundaries. Keeping the
  // buffer height even guarantees a rounded strip still fits the draw buffer.
  area->x1 = (area->x1 >> 1) << 1;
  area->y1 = (area->y1 >> 1) << 1;
  area->x2 = ((area->x2 >> 1) << 1) + 1;
  area->y2 = ((area->y2 >> 1) << 1) + 1;
}

void IRAM_ATTR lcd_te_gpio_isr(void*) {
  const int current_level = gpio_get_level(kLcdTeGpio);
  const std::int64_t now_us = esp_timer_get_time();
  BaseType_t task_woken = pdFALSE;
  bool signal_active_edge = false;

  portENTER_CRITICAL_ISR(&te_sync_lock);
  TeSyncState& state = te_sync_state;
  if (!state.panel_revealed) {
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  ++state.edge_count;
  if (state.last_level < 0 || state.last_edge_us == 0) {
    state.last_level = static_cast<std::int8_t>(current_level);
    state.last_edge_us = now_us;
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  // ANYEDGE should alternate levels. Ignore a duplicate interrupt without
  // moving the timestamp; the next real edge will still measure the complete
  // preceding level duration.
  if (current_level == state.last_level) {
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  const std::int64_t elapsed_us = now_us - state.last_edge_us;
  state.last_level = static_cast<std::int8_t>(current_level);
  state.last_edge_us = now_us;
  if (elapsed_us <= 0 ||
      elapsed_us > static_cast<std::int64_t>(kTeMaximumEdgeIntervalUs)) {
    state.high_duration_us = 0;
    state.low_duration_us = 0;
    state.last_active_edge_us = 0;
    if (!state.probe_stable) {
      state.estimated_period_us = 0;
      state.estimated_pulse_us = 0;
      state.candidate_active_level = -1;
      state.stable_periods = 0;
    }
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  // At an edge, elapsed_us is the duration of the level that just ended.
  if (current_level != 0) {
    state.low_duration_us = static_cast<std::uint32_t>(elapsed_us);
  } else {
    state.high_duration_us = static_cast<std::uint32_t>(elapsed_us);
  }

  if (state.probe_stable) {
    if (current_level == state.active_level) {
      const std::int64_t measured_period_us =
          now_us - state.last_active_edge_us;
      if (measured_period_us >=
              static_cast<std::int64_t>(kTeMinimumPeriodUs) &&
          measured_period_us <=
              static_cast<std::int64_t>(kTeMaximumPeriodUs)) {
        if (state.estimated_period_us == 0) {
          state.estimated_period_us =
              static_cast<std::uint32_t>(measured_period_us);
        } else {
          state.estimated_period_us = static_cast<std::uint32_t>(
              (static_cast<std::uint64_t>(state.estimated_period_us) * 7U +
               static_cast<std::uint32_t>(measured_period_us)) /
              8U);
        }
      }
      state.last_active_edge_us = now_us;
      signal_active_edge = true;
    }
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    if (signal_active_edge && te_active_edge_sem != nullptr) {
      xSemaphoreGiveFromISR(te_active_edge_sem, &task_woken);
      if (task_woken == pdTRUE) {
        portYIELD_FROM_ISR();
      }
    }
    return;
  }

  if (state.high_duration_us == 0 || state.low_duration_us == 0) {
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  const std::uint32_t short_duration_us =
      state.high_duration_us < state.low_duration_us
          ? state.high_duration_us
          : state.low_duration_us;
  const std::uint32_t long_duration_us =
      state.high_duration_us < state.low_duration_us
          ? state.low_duration_us
          : state.high_duration_us;
  const std::uint32_t candidate_period_us =
      short_duration_us + long_duration_us;
  // 0x35 mode 0 is a pulse rather than a square wave. Requiring the short
  // level to occupy less than one third of a plausible frame rejects noise
  // and prevents choosing an arbitrary edge solely from the boot-time level.
  const bool pulse_shape_is_valid =
      candidate_period_us >= kTeMinimumPeriodUs &&
      candidate_period_us <= kTeMaximumPeriodUs &&
      static_cast<std::uint64_t>(short_duration_us) * 3U <
          candidate_period_us;
  if (!pulse_shape_is_valid) {
    state.estimated_period_us = 0;
    state.estimated_pulse_us = 0;
    state.last_active_edge_us = 0;
    state.candidate_active_level = -1;
    state.stable_periods = 0;
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  // Select either edge of the same automatically detected VBlank pulse.
  const bool high_is_short = state.high_duration_us < state.low_duration_us;
  const std::int8_t candidate_active_level =
      moto::display_profile::te_edge(high_is_short, display_profile_early_te);
  if (current_level != candidate_active_level) {
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  if (state.candidate_active_level != candidate_active_level) {
    state.candidate_active_level = candidate_active_level;
    state.last_active_edge_us = now_us;
    state.estimated_period_us = 0;
    state.estimated_pulse_us = short_duration_us;
    state.stable_periods = 0;
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  const std::int64_t measured_period_us = now_us - state.last_active_edge_us;
  state.last_active_edge_us = now_us;
  if (measured_period_us <
          static_cast<std::int64_t>(kTeMinimumPeriodUs) ||
      measured_period_us >
          static_cast<std::int64_t>(kTeMaximumPeriodUs)) {
    state.estimated_period_us = 0;
    state.stable_periods = 0;
    portEXIT_CRITICAL_ISR(&te_sync_lock);
    return;
  }

  const std::uint32_t measured_period =
      static_cast<std::uint32_t>(measured_period_us);
  if (state.estimated_period_us == 0) {
    state.estimated_period_us = measured_period;
    state.estimated_pulse_us = short_duration_us;
    state.stable_periods = 1;
  } else {
    const std::uint32_t period_delta =
        measured_period > state.estimated_period_us
            ? measured_period - state.estimated_period_us
            : state.estimated_period_us - measured_period;
    const std::uint32_t period_tolerance =
        state.estimated_period_us / 20U > kTePeriodToleranceFloorUs
            ? state.estimated_period_us / 20U
            : kTePeriodToleranceFloorUs;
    if (period_delta > period_tolerance) {
      state.estimated_period_us = measured_period;
      state.estimated_pulse_us = short_duration_us;
      state.stable_periods = 1;
    } else {
      state.estimated_period_us = static_cast<std::uint32_t>(
          (static_cast<std::uint64_t>(state.estimated_period_us) * 7U +
           measured_period) /
          8U);
      state.estimated_pulse_us = static_cast<std::uint32_t>(
          (static_cast<std::uint64_t>(state.estimated_pulse_us) * 7U +
           short_duration_us) /
          8U);
      if (state.stable_periods < kTeStablePeriodCount) {
        ++state.stable_periods;
      }
    }
  }

  if (state.stable_periods >= kTeStablePeriodCount) {
    state.probe_stable = true;
    state.active_level = candidate_active_level;
    signal_active_edge = true;
  }
  portEXIT_CRITICAL_ISR(&te_sync_lock);

  if (signal_active_edge && te_active_edge_sem != nullptr) {
    xSemaphoreGiveFromISR(te_active_edge_sem, &task_woken);
    if (task_woken == pdTRUE) {
      portYIELD_FROM_ISR();
    }
  }
}

bool wait_for_fresh_te_active_edge(int64_t earliest_us, int64_t& accepted_us) {
  const std::int64_t deadline_us =
      esp_timer_get_time() + static_cast<std::int64_t>(kTeWaitTimeoutUs);
  while (true) {
    const std::int64_t now_us = esp_timer_get_time();
    const std::int64_t remaining_us = deadline_us - now_us;
    if (remaining_us <= 0) {
      return false;
    }

    const std::uint32_t remaining_ms =
        static_cast<std::uint32_t>((remaining_us + 999) / 1'000);
    TickType_t wait_ticks = pdMS_TO_TICKS(remaining_ms);
    if (wait_ticks == 0) {
      wait_ticks = 1;
    }
    if (xSemaphoreTake(te_active_edge_sem, wait_ticks) != pdTRUE) {
      return false;
    }

    std::int64_t active_edge_us = 0;
    portENTER_CRITICAL(&te_sync_lock);
    active_edge_us = te_sync_state.last_active_edge_us;
    portEXIT_CRITICAL(&te_sync_lock);
    const std::int64_t edge_age_us = esp_timer_get_time() - active_edge_us;
    if (active_edge_us > 0 && active_edge_us >= earliest_us && edge_age_us >= 0 &&
        edge_age_us <=
            static_cast<std::int64_t>(kTeMaximumAcceptedEdgeAgeUs)) {
      accepted_us = active_edge_us;
      return true;
    }
    // A TE edge can arrive while LVGL is rendering the first strip. If that
    // work took too long, consuming the stale token and waiting for the next
    // active-scan edge is safer than beginning near the end of the frame.
  }
}

void display_te_event(lv_event_t* event) {
  const lv_event_code_t code = lv_event_get_code(event);
  if (code == LV_EVENT_REFR_READY && display_profile_paced) {
    // LVGL owns the refresh timer. Re-arm only following a real, synchronized
    // flush. Do not invalidate an idle display or block another TE cycle.
    if (pacing_frame_edge_us != 0) {
      auto* timer = lv_display_get_refr_timer(display);
      if (timer != nullptr) {
        requested_refresh_ms = moto::display_profile::next_refresh_ms(
            esp_timer_get_time(), pacing_frame_edge_us, pacing_period_us,
            pacing_prepare_us, LV_DEF_REFR_PERIOD);
        lv_timer_set_period(timer, requested_refresh_ms);
        lv_timer_reset(timer);
        ++display_timing.refresh_rearms;
      }
      pacing_frame_edge_us = 0;
    }
    return;
  }
  if (code == LV_EVENT_RENDER_START) {
    pacing_frame_edge_us = 0;
    first_flush_observed = false;
    while (xSemaphoreTake(te_active_edge_sem, 0) == pdTRUE) {
    }

    const std::int64_t now_us = esp_timer_get_time();
    bool report_lock = false;
    bool report_probe_timeout = false;
    bool gate_enabled_for_lock = false;
    std::uint32_t period_us = 0;
    std::uint32_t pulse_us = 0;
    std::uint32_t edge_count = 0;
    std::int8_t active_level = -1;

    portENTER_CRITICAL(&te_sync_lock);
    TeSyncState& state = te_sync_state;
    if (state.panel_revealed && state.probe_stable &&
        !state.probe_reported) {
      state.probe_reported = true;
      period_us = state.estimated_period_us;
      pulse_us = state.estimated_pulse_us;
      active_level = state.active_level;
      // A fixed 25 ms fail-open timeout cannot reliably gate a panel whose
      // own period is almost that long. Keep rendering unsynchronized rather
      // than introducing three guaranteed startup stalls in that case.
      state.gate_enabled =
          !display_profile_te_off && !state.gate_permanently_disabled &&
          state.estimated_period_us + 1'000U < kTeWaitTimeoutUs;
      gate_enabled_for_lock = state.gate_enabled;
      report_lock = true;
    }
    if (state.panel_revealed && !state.probe_stable &&
        !state.probe_timeout_reported && state.reveal_us > 0 &&
        now_us - state.reveal_us >=
            static_cast<std::int64_t>(kTeProbeReportDelayUs)) {
      state.probe_timeout_reported = true;
      edge_count = state.edge_count;
      report_probe_timeout = true;
    }
    state.wait_first_flush = state.gate_enabled;
    portEXIT_CRITICAL(&te_sync_lock);

    if (report_lock) {
      ESP_LOGI(kTag,
               "CO5300 TE locked: GPIO%d period=%lu us pulse=%lu us, "
               "%s VBlank %s edge; first-flush gate %s",
               static_cast<int>(kLcdTeGpio),
               static_cast<unsigned long>(period_us),
               static_cast<unsigned long>(pulse_us),
               display_profile_early_te ? "start" : "end",
               active_level != 0 ? "rising" : "falling",
               gate_enabled_for_lock ? "enabled" : "not enabled");
      if (display_profile_te_off) {
#if defined(MOTO_ESP_TE_IRQ_DISARM)
        if (te_irq_disarm_requested() && !gate_enabled_for_lock) {
          // Task context, outside te_sync_lock: do not uninstall the shared
          // GPIO ISR service or touch the CST9217 pin/handler. Keep the TE
          // semaphore alive for any in-flight ISR; the next boot re-arms TE.
          const esp_err_t err = gpio_intr_disable(kLcdTeGpio);
          std::uint32_t edges = 0;
          if (err == ESP_OK) {
            portENTER_CRITICAL(&te_sync_lock);
            te_sync_state.irq_disarmed = true;
            te_sync_state.disarm_edge_count = te_sync_state.edge_count;
            edges = te_sync_state.edge_count;
            portEXIT_CRITICAL(&te_sync_lock);
            // Do not mix startup phase samples with stale TE timestamps.
            // Other timing counters and the original callbacks stay intact.
            display_timing.phase_total_us = 0;
            display_timing.phase_count = 0;
            ESP_LOGI(kTag, "L8E5_TE_IRQ active=1 disarmed=1 gpio=%d edges=%lu period_us=%lu pulse_us=%lu result=ESP_OK",
                static_cast<int>(kLcdTeGpio), static_cast<unsigned long>(edges),
                static_cast<unsigned long>(period_us), static_cast<unsigned long>(pulse_us));
          } else {
            ESP_LOGE(kTag, "L8E5_TE_IRQ active=1 disarmed=0 gpio=%d result=%s; probe remains active",
                static_cast<int>(kLcdTeGpio), esp_err_to_name(err));
          }
        } else
#endif
        {
          ESP_LOGI(kTag, "TE wait disabled by diagnostic profile; probe remains active");
        }
      } else if (!gate_enabled_for_lock) {
        ESP_LOGW(kTag,
                 "TE period leaves insufficient margin for the 25 ms "
                 "fail-open timeout; keeping unsynchronized partial mode");
      }
    }
    if (report_probe_timeout) {
      ESP_LOGW(kTag,
               "CO5300 TE probe has not found a stable pulse after 2 s "
               "(%lu edges); keeping unsynchronized partial mode",
               static_cast<unsigned long>(edge_count));
    }
    return;
  }

  if (code != LV_EVENT_FLUSH_START) {
    return;
  }

  // Measure preparation even when the synchronization gate is disabled.
  if (!first_flush_observed) {
    first_flush_observed = true;
    const auto start_us = display_timing.render_start_us;
    const auto now_us = esp_timer_get_time();
    if (start_us > 0 && now_us >= start_us) {
      display_timing.prepare_total_us += now_us - start_us;
      ++display_timing.prepare_count;
    }
  }
  bool should_wait = false;
  uint32_t measured_period_us = 0;
  portENTER_CRITICAL(&te_sync_lock);
  should_wait = te_sync_state.wait_first_flush;
  measured_period_us = te_sync_state.estimated_period_us;
  te_sync_state.wait_first_flush = false;
  portEXIT_CRITICAL(&te_sync_lock);
  if (!should_wait) {
    return;
  }

  const std::int64_t wait_start_us = esp_timer_get_time();
  int64_t accepted_us = 0;
  const bool pacing_active = display_profile_paced &&
      moto::display_profile::usable_period(measured_period_us);
  const int64_t earliest_us = pacing_active ? moto::display_profile::earliest_edge(
      wait_start_us, pacing_last_edge_us, measured_period_us) : 0;
  const bool synchronized = wait_for_fresh_te_active_edge(earliest_us, accepted_us);
  display_timing.te_wait_total_us += esp_timer_get_time() - wait_start_us;
  if (synchronized) {
    const auto cycles = moto::display_profile::edge_cycles(last_accepted_te_us,
        accepted_us, measured_period_us);
    if (cycles == 1) ++display_timing.te_one;
    else if (cycles == 2) ++display_timing.te_two;
    else if (cycles >= 3) ++display_timing.te_three_plus;
    last_accepted_te_us = accepted_us;
  } else {
    ++display_timing.te_timeouts;
    last_accepted_te_us = 0;
  }
  if (pacing_active && synchronized) {
    const auto start_us = display_timing.render_start_us;
    if (start_us > 0 && wait_start_us >= start_us) {
      const auto elapsed_us = wait_start_us - start_us;
      const auto sample = static_cast<uint32_t>(elapsed_us > 12'000 ? 12'000 : elapsed_us);
      pacing_prepare_us = pacing_prepare_us == 0 ? sample :
          (pacing_prepare_us * 3U + sample) / 4U;
    }
    pacing_period_us = measured_period_us;
    pacing_frame_edge_us = accepted_us;
    pacing_last_edge_us = accepted_us;
  } else if (display_profile_paced) {
    pacing_last_edge_us = 0;
    auto* timer = lv_display_get_refr_timer(display);
    requested_refresh_ms = LV_DEF_REFR_PERIOD;
    if (timer != nullptr) lv_timer_set_period(timer, requested_refresh_ms);
  }
  std::uint8_t timeout_count = 0;
  bool gate_disabled = false;
  portENTER_CRITICAL(&te_sync_lock);
  TeSyncState& state = te_sync_state;
  if (synchronized) {
    state.consecutive_timeouts = 0;
  } else if (state.gate_enabled) {
    if (state.consecutive_timeouts < kTeMaximumConsecutiveTimeouts) {
      ++state.consecutive_timeouts;
    }
    timeout_count = state.consecutive_timeouts;
    if (state.consecutive_timeouts >= kTeMaximumConsecutiveTimeouts) {
      state.gate_enabled = false;
      state.gate_permanently_disabled = true;
      state.wait_first_flush = false;
      gate_disabled = true;
    }
  }
  portEXIT_CRITICAL(&te_sync_lock);

  if (!synchronized) {
    if (gate_disabled) {
      ESP_LOGW(kTag,
               "TE wait timed out 3 consecutive times; gate disabled for "
               "this boot and frame sent fail-open");
    } else {
      ESP_LOGW(kTag, "TE wait timeout %u/%u; frame sent fail-open",
               static_cast<unsigned>(timeout_count),
               static_cast<unsigned>(kTeMaximumConsecutiveTimeouts));
    }
  }
}

esp_err_t initialize_te_probe(lv_display_t* target_display, bool reuse_gpio_service = false) {
  te_active_edge_sem = xSemaphoreCreateBinary();
  if (te_active_edge_sem == nullptr) {
    ESP_LOGE(kTag, "CO5300 TE semaphore allocation failed");
    return ESP_ERR_NO_MEM;
  }

  gpio_config_t te_config{};
  te_config.pin_bit_mask = 1ULL << kLcdTeGpio;
  te_config.mode = GPIO_MODE_INPUT;
  te_config.pull_up_en = GPIO_PULLUP_DISABLE;
  te_config.pull_down_en = GPIO_PULLDOWN_DISABLE;
  te_config.intr_type = GPIO_INTR_ANYEDGE;
  esp_err_t result = gpio_config(&te_config);
  if (result != ESP_OK) {
    vSemaphoreDelete(te_active_edge_sem);
    te_active_edge_sem = nullptr;
    return result;
  }

  if (!reuse_gpio_service) {
    result = gpio_install_isr_service(ESP_INTR_FLAG_LOWMED);
    if (result != ESP_OK && result != ESP_ERR_INVALID_STATE) {
      vSemaphoreDelete(te_active_edge_sem);
      te_active_edge_sem = nullptr;
      return result;
    }
  }
  // With L8E6B, successful IRQ-mode touch registration owns the service.
  // Never uninstall it or swallow a genuine handler registration failure.
  result = gpio_isr_handler_add(kLcdTeGpio, lcd_te_gpio_isr, nullptr);
  if (result != ESP_OK) {
    vSemaphoreDelete(te_active_edge_sem);
    te_active_edge_sem = nullptr;
    return result;
  }

  lv_display_add_event_cb(target_display, display_te_event,
                          LV_EVENT_RENDER_START, nullptr);
  lv_display_add_event_cb(target_display, display_te_event,
                          LV_EVENT_FLUSH_START, nullptr);
  lv_display_add_event_cb(target_display, display_te_event,
                          LV_EVENT_REFR_READY, nullptr);
  lv_display_add_event_cb(target_display, display_timing_event,
                          LV_EVENT_RENDER_START, nullptr);
  lv_display_add_event_cb(target_display, display_timing_event,
                          LV_EVENT_FLUSH_START, nullptr);
  lv_display_add_event_cb(target_display, display_timing_event,
                          LV_EVENT_FLUSH_FINISH, nullptr);
  lv_display_add_event_cb(target_display, display_timing_event,
                          LV_EVENT_RENDER_READY, nullptr);
  lv_display_add_event_cb(target_display, display_timing_event,
                          LV_EVENT_FLUSH_WAIT_START, nullptr);
  lv_display_add_event_cb(target_display, display_timing_event,
                          LV_EVENT_FLUSH_WAIT_FINISH, nullptr);
  ESP_LOGI(kTag,
           "CO5300 TE probe armed on GPIO%d (ANYEDGE; starts after reveal)",
           static_cast<int>(kLcdTeGpio));
#if defined(MOTO_ESP_TE_IRQ_DISARM)
  ESP_LOGI(kTag, "L8E5_TE_IRQ active=%d disarmed=0 gpio=%d waiting_for_probe=%d",
      te_irq_disarm_requested(), static_cast<int>(kLcdTeGpio), te_irq_disarm_requested());
#endif
  return ESP_OK;
}

void start_te_probe_after_reveal() {
  while (xSemaphoreTake(te_active_edge_sem, 0) == pdTRUE) {
  }
  const int initial_level = gpio_get_level(kLcdTeGpio);
  const std::int64_t now_us = esp_timer_get_time();
  portENTER_CRITICAL(&te_sync_lock);
  te_sync_state = {};
  te_sync_state.panel_revealed = true;
  te_sync_state.reveal_us = now_us;
  te_sync_state.last_edge_us = now_us;
  te_sync_state.last_level = static_cast<std::int8_t>(initial_level);
  portEXIT_CRITICAL(&te_sync_lock);
  ESP_LOGI(kTag, "CO5300 TE startup probe started: GPIO%d initial level=%d",
           static_cast<int>(kLcdTeGpio), initial_level);
}

esp_err_t initialize_power_control() {
  gpio_config_t button_config{};
  button_config.pin_bit_mask = 1ULL << kPowerButtonGpio;
  button_config.mode = GPIO_MODE_INPUT;
  button_config.pull_up_en = GPIO_PULLUP_DISABLE;
  // GPIO3 previously floated when neither the AXP2101 SYS_OUT driver nor the
  // board's 10K pull-up had settled; a floating input can read high and arm
  // the 3-second hold-to-shutdown detector spontaneously. The internal
  // pull-down (~45K) keeps the line low in that window while the driven-high
  // level (10K pull-up path) still reaches a clear logic high.
  button_config.pull_down_en = GPIO_PULLDOWN_ENABLE;
  button_config.intr_type = GPIO_INTR_DISABLE;
  ESP_RETURN_ON_ERROR(gpio_config(&button_config), kTag,
                      "PWR SYS_OUT input configuration failed");

  i2c_device_config_t pmic_config{};
  pmic_config.dev_addr_length = I2C_ADDR_BIT_LEN_7;
  pmic_config.device_address = kAxp2101Address;
  pmic_config.scl_speed_hz = 400'000;
  ESP_RETURN_ON_ERROR(
      i2c_master_bus_add_device(bsp_i2c_get_handle(), &pmic_config, &pmic),
      kTag, "AXP2101 I2C device registration failed");

  // Normal operation shows the shutdown frame and requests software power-off
  // after three seconds. Configure the PMIC itself as a four-second fail-safe:
  // if the ESP task is wedged, continuing to hold PWR still switches the unit
  // off instead of restarting it. All writes are read/modify/write so unrelated
  // factory power and charging policy bits are preserved.
  // Program the duration before enabling the hardware action, so a press that
  // overlaps startup can never use a stale/default long-press policy.
  std::uint8_t key_timing = 0;
  ESP_RETURN_ON_ERROR(read_pmic_register(kAxp2101KeyTimingRegister,
                                         &key_timing),
                      kTag, "AXP2101 PWR timing read failed");
  key_timing = static_cast<std::uint8_t>(
      key_timing & ~kAxp2101PowerOffTimingMask);  // 00 = four seconds.
  ESP_RETURN_ON_ERROR(write_pmic_register(kAxp2101KeyTimingRegister,
                                          key_timing),
                      kTag, "AXP2101 PWR timing write failed");

  std::uint8_t key_timing_check = 0;
  ESP_RETURN_ON_ERROR(read_pmic_register(kAxp2101KeyTimingRegister,
                                         &key_timing_check),
                      kTag, "AXP2101 PWR timing readback failed");
  if ((key_timing_check & kAxp2101PowerOffTimingMask) != 0) {
    ESP_LOGE(kTag, "AXP2101 rejected four-second PWR timing: reg27=0x%02x",
             key_timing_check);
    return ESP_ERR_INVALID_RESPONSE;
  }

  std::uint8_t power_off_enable = 0;
  ESP_RETURN_ON_ERROR(
      read_pmic_register(kAxp2101PowerOffEnableRegister, &power_off_enable),
      kTag, "AXP2101 power-off policy read failed");
  power_off_enable = static_cast<std::uint8_t>(
      (power_off_enable | kAxp2101LongPressShutdownMask) &
      ~kAxp2101LongPressRestartMask);
  ESP_RETURN_ON_ERROR(
      write_pmic_register(kAxp2101PowerOffEnableRegister, power_off_enable),
      kTag, "AXP2101 power-off policy write failed");

  std::uint8_t power_off_enable_check = 0;
  ESP_RETURN_ON_ERROR(
      read_pmic_register(kAxp2101PowerOffEnableRegister,
                         &power_off_enable_check),
      kTag, "AXP2101 power-off policy readback failed");
  const std::uint8_t expected_power_off_policy =
      kAxp2101LongPressShutdownMask;
  if ((power_off_enable_check &
       (kAxp2101LongPressShutdownMask | kAxp2101LongPressRestartMask)) !=
      expected_power_off_policy) {
    ESP_LOGE(kTag, "AXP2101 rejected long-press shutdown policy: reg22=0x%02x",
             power_off_enable_check);
    return ESP_ERR_INVALID_RESPONSE;
  }

  ESP_LOGI(kTag,
           "PWR ready: GPIO3 hold 3 s software off, AXP2101 hold 4 s hard off");
  return ESP_OK;
}
}  // namespace

#if defined(MOTO_ESP_LVGL_SINGLE_PSRAM)
// Upstream LVGL does not handle a null return from LV_MEM_POOL_ALLOC.
// Reserve before adapter init; never silently fall back to another heap.
// Lifetime is the entire boot (GPS/radio mode switches reboot).
extern "C" void* moto_lvgl_preallocated_pool(size_t bytes) {
  if (bytes != LV_MEM_SIZE || !lvgl_single_pool_storage || lvgl_single_pool_claimed) {
    ESP_LOGE(kTag, "Unexpected LVGL single pool request");
    std::abort();
  }
  lvgl_single_pool_claimed = true;
  return lvgl_single_pool_storage;
}
#endif

extern "C" bool board_port_request_display_profile(uint16_t mhz, bool early_te, bool paced, bool core1, bool te_off, bool stationary_bench, bool dual_core, bool fine_dirty, bool compact_dirty, bool automatic_bench) {
#if !defined(MOTO_ESP_MAP_DIRTY_TILES_EXPERIMENT)
  if (fine_dirty || compact_dirty) return false;
#endif
  const auto token = moto::display_profile::pack(mhz, early_te, paced, core1, te_off, stationary_bench, dual_core, fine_dirty, compact_dirty, automatic_bench);
  if (token == 0) return false;
  uint32_t expected = 0;
  return pending_display_profile.compare_exchange_strong(expected, token);
}
extern "C" void board_port_service_display_profile(void) {
  // Grace period for the GATT write. Reboot outside the BLE callback.
  static int64_t restart_at_us = 0;
  const uint32_t token = pending_display_profile.load();
  if (token == 0) return;
  const int64_t now = esp_timer_get_time();
  if (restart_at_us == 0) {
    restart_at_us = now + 500'000;
    return;
  }
  if (now < restart_at_us) return;
  display_profile_token = token;
  display_profile_inverse = ~token;
  display_profile_magic = moto::display_profile::kMagic;
  ESP_LOGI(kTag, "DISPLAY_PROFILE restart requested_mhz=%lu te=%lu paced=%d",
      static_cast<unsigned long>(moto::display_profile::clock(token)),
      static_cast<unsigned long>(token & 1U), moto::display_profile::paced(token));
  esp_restart();
}
extern "C" uint16_t board_port_display_profile_mhz(void) { return display_profile_mhz; }
extern "C" bool board_port_display_profile_early_te(void) { return display_profile_early_te; }
extern "C" bool board_port_display_profile_paced(void) { return display_profile_paced; }
extern "C" bool board_port_display_profile_core1(void) { return display_profile_core1; }
extern "C" bool board_port_display_profile_te_off(void) { return display_profile_te_off; }
extern "C" bool board_port_display_profile_stationary_bench(void) { return display_profile_stationary_bench; }
extern "C" bool board_port_display_profile_dual_core(void) { return display_profile_dual_core; }
extern "C" bool board_port_display_profile_fine_dirty(void) { return display_profile_fine_dirty; }
extern "C" bool board_port_display_profile_compact_dirty(void) { return display_profile_compact_dirty; }
extern "C" bool board_port_display_profile_auto_bench(void) { return display_profile_auto_bench; }
extern "C" int board_port_benchmark_active_phase(void) { return benchmark_phase.load(std::memory_order_relaxed); }

extern "C" void board_port_benchmark_phase(int phase) {
  // Caller owns LVGL lock, at a phase boundary, never from an ISR.
  const auto now = esp_timer_get_time();
  const int previous = benchmark_phase.load(std::memory_order_relaxed);
#if defined(MOTO_ESP_FLUSH_PROFILE)
  moto_flush_profile_phase(previous, phase);
#endif
#if defined(MOTO_ESP_RASTER_PROFILE)
  moto_raster_profile_phase(previous, phase);
#endif
  moto_nav_ui_perf_stats_t roads{};
  moto_nav_ui_take_perf_stats(&roads);
  if (previous >= 0) {
    accumulate_benchmark(display_timing, roads);
    const auto &b = benchmark_display;
    const auto elapsed = now - benchmark_start_us;
    const auto n = b.frames ? b.frames : 1U;
    ESP_LOGI(kTag, "BENCH_DISPLAY phase=%d elapsed_ms=%lld frames=%lu fps=%.2f render_avg_us=%lu render_max_us=%lu te_avg_us=%lu dma_avg_us=%lu flush_per_frame=%.2f flush_avg_us=%lu over34=%lu te_timeouts=%lu",
        previous, static_cast<long long>(elapsed / 1000),
        static_cast<unsigned long>(b.frames), elapsed > 0 ? b.frames * 1000000.0 / elapsed : 0.0,
        static_cast<unsigned long>(b.render_total_us / n), static_cast<unsigned long>(b.render_max_us),
        static_cast<unsigned long>(b.te_wait_total_us / n), static_cast<unsigned long>(b.dma_wait_total_us / n),
        static_cast<double>(b.flushes) / n, static_cast<unsigned long>(b.flush_callback_total_us / n),
        static_cast<unsigned long>(b.interval_over_34ms), static_cast<unsigned long>(b.te_timeouts));
    ESP_LOGI(kTag, "BENCH_ROADS phase=%d draw=%lu spans=%lu culled=%lu seg=%lu seg_skip=%lu dirty=%lu tiles=%lu rects=%lu full=%lu area_px=%llu scenes=%lu",
        previous, static_cast<unsigned long>(benchmark_roads.draw),
        static_cast<unsigned long>(benchmark_roads.spans), static_cast<unsigned long>(benchmark_roads.culled),
        static_cast<unsigned long>(benchmark_roads.seg), static_cast<unsigned long>(benchmark_roads.seg_skip),
        static_cast<unsigned long>(benchmark_roads.dirty), static_cast<unsigned long>(benchmark_roads.tiles),
        static_cast<unsigned long>(benchmark_roads.rects), static_cast<unsigned long>(benchmark_roads.full),
        static_cast<unsigned long long>(benchmark_roads.area), static_cast<unsigned long>(benchmark_roads.scenes));
    const auto &w = benchmark_road_work;
    ESP_LOGI(kTag, "BENCH_ROAD_WORK phase=%d cache_draw=%lu ref_draw=%lu builds=%lu overflows=%lu geometry=%lu geometry_us=%llu cache_us=%llu callback_us=%llu line_calls=%lu band_calls=%lu dependency_clips=%lu round_culls=%lu",
        previous, static_cast<unsigned long>(w.cache_draws), static_cast<unsigned long>(w.reference_draws),
        static_cast<unsigned long>(w.builds), static_cast<unsigned long>(w.overflows),
        static_cast<unsigned long>(w.geometry_updates), static_cast<unsigned long long>(w.geometry_us),
        static_cast<unsigned long long>(w.cache_us), static_cast<unsigned long long>(w.callback_us),
        static_cast<unsigned long>(w.line_calls), static_cast<unsigned long>(w.band_calls),
        static_cast<unsigned long>(w.dependency_clips), static_cast<unsigned long>(w.round_culls));
  }
#if defined(MOTO_ESP_LCD_STAGING)
  if (lcd_staging_active) moto_lcd_staging_phase(previous, phase);
#endif
#if defined(MOTO_ESP_TE_IRQ_DISARM)
  if (te_irq_disarm_requested()) {
    // Counts remain live in the ISR; do not artificially freeze the counter.
    // The normal case is identical edge counts at all benchmark boundaries.
    bool disarmed = false;
    std::uint32_t edges = 0, at_disarm = 0;
    portENTER_CRITICAL(&te_sync_lock);
    disarmed = te_sync_state.irq_disarmed;
    edges = te_sync_state.edge_count;
    at_disarm = te_sync_state.disarm_edge_count;
    portEXIT_CRITICAL(&te_sync_lock);
    ESP_LOGI(kTag, "BENCH_TE_IRQ phase=%d next=%d disarmed=%d edges=%lu at_disarm=%lu",
        previous, phase, disarmed, static_cast<unsigned long>(edges),
        static_cast<unsigned long>(at_disarm));
  }
#endif
  // L8A: benchmark boundary only. The caller owns the LVGL lock and
  // refresh has drained draw tasks. Upstream lv_mem_monitor_core walks
  // TLSF pools without its own mutex; never call from a live draw worker.
  // Take the sample after the previous phase's elapsed time was captured
  // and before the next phase's display timing starts.
  if (display_profile_auto_bench && (previous >= 0 || phase >= 0)) {
    const auto sample_start = esp_timer_get_time();
    lv_mem_monitor_t pool{};
    lv_mem_monitor(&pool);
    multi_heap_info_t internal{}, dma{}, psram{};
    heap_caps_get_info(&internal, MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT);
    heap_caps_get_info(&dma, MALLOC_CAP_INTERNAL | MALLOC_CAP_DMA);
    heap_caps_get_info(&psram, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
    // Basis points retain sub-percent changes lost by integer frag_pct.
    const unsigned frag_bp = pool.free_size && pool.free_biggest_size <= pool.free_size
        ? static_cast<unsigned>(10000ULL * (pool.free_size - pool.free_biggest_size) / pool.free_size)
        : 0U;
    const auto sample_us = esp_timer_get_time() - sample_start;
    ESP_LOGI(kTag, "BENCH_MEMORY phase=%d next=%d total=%u free=%u largest=%u free_cnt=%u used_cnt=%u max_used=%u used_pct=%u frag_pct=%u frag_bp=%u sample_us=%lld",
        previous, phase, static_cast<unsigned>(pool.total_size),
        static_cast<unsigned>(pool.free_size), static_cast<unsigned>(pool.free_biggest_size),
        static_cast<unsigned>(pool.free_cnt), static_cast<unsigned>(pool.used_cnt),
        static_cast<unsigned>(pool.max_used), static_cast<unsigned>(pool.used_pct),
        static_cast<unsigned>(pool.frag_pct), frag_bp, static_cast<long long>(sample_us));
    ESP_LOGI(kTag, "BENCH_HEAP phase=%d next=%d internal_free=%u internal_largest=%u internal_min=%u internal_free_blocks=%u dma_free=%u dma_largest=%u dma_min=%u dma_free_blocks=%u psram_free=%u psram_largest=%u psram_min=%u psram_free_blocks=%u",
        previous, phase, static_cast<unsigned>(internal.total_free_bytes),
        static_cast<unsigned>(internal.largest_free_block), static_cast<unsigned>(internal.minimum_free_bytes),
        static_cast<unsigned>(internal.free_blocks), static_cast<unsigned>(dma.total_free_bytes),
        static_cast<unsigned>(dma.largest_free_block), static_cast<unsigned>(dma.minimum_free_bytes),
        static_cast<unsigned>(dma.free_blocks), static_cast<unsigned>(psram.total_free_bytes),
        static_cast<unsigned>(psram.largest_free_block), static_cast<unsigned>(psram.minimum_free_bytes),
        static_cast<unsigned>(psram.free_blocks));
  }
  benchmark_display = {};
  benchmark_roads = {};
  benchmark_road_work = {};
  display_timing = {};
  display_timing.window_start_us = esp_timer_get_time();
  last_display_ready_us = 0;
  benchmark_start_us = display_timing.window_start_us;
  benchmark_phase.store(phase, std::memory_order_relaxed);
}

extern "C" lv_color_format_t board_port_navigation_color_format(void) {
#if defined(MOTO_ESP_SWAPPED_RGB565)
  if (display_profile_te_off && display_profile_mhz == 30 &&
      display_profile_dual_core) {
    return LV_COLOR_FORMAT_RGB565_SWAPPED;
  }
#endif
  return LV_COLOR_FORMAT_RGB565;
}

static esp_err_t board_port_init_impl(bool navigation) {
  if (display != nullptr) {
    return ESP_OK;
  }
  consume_display_profile();
#if defined(MOTO_ESP_LOCK_DIAG)
  ESP_LOGI(kTag, "L8E6_LOCK_DIAG enabled=1 scope=board_port_lock");
#endif
  moto_nav_ui_set_fine_dirty_tiles(display_profile_compact_dirty ? 2 : (display_profile_fine_dirty ? 1 : 0));

  static_assert(MOTO_DISPLAY_WIDTH == BSP_LCD_H_RES,
                "Shared UI width must match the Waveshare panel");
  static_assert(MOTO_DISPLAY_HEIGHT == BSP_LCD_V_RES,
                "Shared UI height must match the Waveshare panel");
  static_assert(MOTO_DISPLAY_BITS_PER_PIXEL == BSP_LCD_BITS_PER_PIXEL,
                "Shared UI and Waveshare panel must both use RGB565");

  // Keep the official BSP's touch driver and pin map plus the supplier's
  // CO5300 command values. Panel creation itself uses the public esp_lcd APIs
  // so DISPON can be deferred. Both internal DMA buffers and the
  // aligned PSRAM direct-DMA baseline use the same panel and queue.
  // Step 3: move only the adapter's dispatcher stack, using its public
  // placement option. Keep the 8 KiB depth, priorities and affinity, and
  // leave the navigation producer and both LCD buffers unchanged.
  esp_lv_adapter_config_t adapter_config = default_adapter_config();
#if defined(MOTO_ESP_LVGL_DISPATCHER_INTERNAL)
  adapter_config.stack_in_psram = false;
#else
  adapter_config.stack_in_psram = true;
#endif
  if (display_profile_core1) adapter_config.task_core_id = 1;
  ESP_LOGI(kTag, "LVGL worker requested core=%d", static_cast<int>(adapter_config.task_core_id));
  ESP_LOGI(kTag, "LVGL worker stack requested in %s (%u bytes)",
           adapter_config.stack_in_psram ? "PSRAM" : "internal SRAM",
           static_cast<unsigned>(adapter_config.task_stack_size));
  static_assert(LVGL_VERSION_MAJOR == 9 && LVGL_VERSION_MINOR == 6 &&
                LVGL_VERSION_PATCH == 0, "experimental branch requires LVGL 9.6.0");
  ESP_LOGI(kTag, "LVGL_VERSION %d.%d.%d", LVGL_VERSION_MAJOR,
           LVGL_VERSION_MINOR, LVGL_VERSION_PATCH);
  // Version strings describe the manifest pins; inspect the IDF resolved
  // dependency list/lock for the actual downloaded components.
  ESP_LOGI(kTag, "LVGL_ADAPTER_BASELINE adapter_requested=0.8.0 bsp_requested=3.0.1 vendor_te=disabled custom_te_probe=enabled");
#if defined(MOTO_ESP_FLUSH_PROFILE)
  ESP_LOGI(kTag, "LVGL_FLUSH_PROFILE mode=on benchmark_only=1");
#else
  ESP_LOGI(kTag, "LVGL_FLUSH_PROFILE mode=off");
#endif
#if LV_DRAW_SW_COMPLEX
  // Check the linked entry point, rather than merely the compile flag.
  // This is a placement experiment, NOT a cache-disabled/ISR-safe path:
  // other called routines and data can still live in flash or PSRAM.
  const bool mask_in_iram =
      esp_ptr_in_iram(reinterpret_cast<const void *>(&lv_draw_sw_mask_apply));
#if defined(MOTO_ESP_IRAM_MASKS)
  constexpr bool mask_iram_requested = true;
#else
  constexpr bool mask_iram_requested = false;
#endif
  ESP_LOGI(kTag, "LVGL_IRAM_MASKS requested=%s actual=%s",
           mask_iram_requested ? "IRAM" : "reference",
           mask_in_iram ? "IRAM" : "mapped");
  if (mask_iram_requested != mask_in_iram) {
    ESP_LOGE(kTag, "LVGL mask placement does not match A/B configuration");
    return ESP_ERR_INVALID_STATE;
  }
#elif defined(MOTO_ESP_IRAM_MASKS)
#error "IRAM mask experiment requires LV_DRAW_SW_COMPLEX"
#endif
#if LV_USE_DRAW_SW && LV_DRAW_SW_SUPPORT_RGB565_SWAPPED
  // Verify actual linked addresses, not just the requested CMake option.
  // These are normal task-context functions, NOT cache-disabled/ISR-safe.
  const bool swapped_fill_in_iram = esp_ptr_in_iram(
      reinterpret_cast<const void *>(&lv_draw_sw_blend_color_to_rgb565_swapped));
  const bool swapped_image_in_iram = esp_ptr_in_iram(
      reinterpret_cast<const void *>(&lv_draw_sw_blend_image_to_rgb565_swapped));
#if defined(MOTO_ESP_IRAM_SWAPPED_FILL)
  constexpr bool swapped_fill_iram_requested = true;
#else
  constexpr bool swapped_fill_iram_requested = false;
#endif
  ESP_LOGI(kTag, "LVGL_IRAM_SWAPPED_FILL requested=%s actual=%s image=%s",
           swapped_fill_iram_requested ? "IRAM" : "reference",
           swapped_fill_in_iram ? "IRAM" : "mapped",
           swapped_image_in_iram ? "IRAM" : "mapped");
  if (swapped_fill_in_iram != swapped_fill_iram_requested || swapped_image_in_iram) {
    ESP_LOGE(kTag, "LVGL swapped fill/image placement does not match isolated L4A configuration");
    return ESP_ERR_INVALID_STATE;
  }
#elif defined(MOTO_ESP_IRAM_SWAPPED_FILL)
#error "L4A requires LVGL software swapped RGB565"
#endif
#if LV_USE_DRAW_SW
  // The actual optimized function contains the inlined line helpers.
  // Normal task-context placement only, NOT cache-disabled/ISR-safe.
  const bool line_in_iram = esp_ptr_in_iram(
      reinterpret_cast<const void *>(&lv_draw_sw_line));
#if defined(MOTO_ESP_IRAM_LINE_SKEW)
  constexpr bool line_iram_requested = true;
#else
  constexpr bool line_iram_requested = false;
#endif
  ESP_LOGI(kTag, "LVGL_IRAM_LINE requested=%s actual=%s symbol=lv_draw_sw_line",
           line_iram_requested ? "IRAM" : "reference",
           line_in_iram ? "IRAM" : "mapped");
  if (line_in_iram != line_iram_requested) {
    ESP_LOGE(kTag, "LVGL line placement does not match isolated L4B configuration");
    return ESP_ERR_INVALID_STATE;
  }
#elif defined(MOTO_ESP_IRAM_LINE_SKEW)
#error "L4B requires LVGL software draw"
#endif
  ESP_LOGI(kTag, "LVGL_DRAW_CONFIG os=%d software_workers=%d stack_bytes=%u",
           static_cast<int>(LV_USE_OS), static_cast<int>(LV_DRAW_SW_DRAW_UNIT_CNT),
           static_cast<unsigned>(LV_DRAW_THREAD_STACK_SIZE));
#if defined(MOTO_ESP_ADAPTIVE_ROAD_BANDS)
  ESP_LOGI(kTag, "LVGL_ROAD_BANDS mode=adaptive heights=32,64,96 setup_px=4096");
#else
  ESP_LOGI(kTag, "LVGL_ROAD_BANDS mode=fixed height=32");
#endif
#if defined(MOTO_ESP_ROAD_DEPENDENCY_CLIP)
  ESP_LOGI(kTag, "LVGL_ROAD_DEPENDENCIES mode=band_clip");
#else
  ESP_LOGI(kTag, "LVGL_ROAD_DEPENDENCIES mode=reference");
#endif
#if defined(MOTO_ESP_ROUND_ROAD_CULL)
  ESP_LOGI(kTag, "LVGL_ROUND_ROAD_CULL mode=on center=232.5 radius=240 stroke_pad=width+4");
#else
  ESP_LOGI(kTag, "LVGL_ROUND_ROAD_CULL mode=off");
#endif
#if defined(MOTO_ESP_RASTER_PROFILE)
  ESP_LOGI(kTag, "LVGL_RASTER_PROFILE mode=sampled sample_probability=1/8 clock=ccount benchmark_only=1");
#else
  ESP_LOGI(kTag, "LVGL_RASTER_PROFILE mode=off");
#endif
  // Log the actual compile-time pool and IDF heap before LVGL initializes.
  // BSS is already reserved at boot; the 48 KiB saving is visible here.
  const auto internal_caps = MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT;
  const auto dma_caps = MALLOC_CAP_INTERNAL | MALLOC_CAP_DMA | MALLOC_CAP_8BIT;
  ESP_LOGI(kTag, "LVGL_MEMORY stage=before_init pool_initial_bytes=%u internal_free=%u internal_largest=%u dma_free=%u dma_largest=%u psram_free=%u",
           static_cast<unsigned>(LV_MEM_SIZE),
           static_cast<unsigned>(heap_caps_get_free_size(internal_caps)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(internal_caps)),
           static_cast<unsigned>(heap_caps_get_free_size(dma_caps)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(dma_caps)),
           static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)));
#if defined(MOTO_ESP_LVGL_SINGLE_PSRAM)
  if (lvgl_single_pool_storage != nullptr) {
    ESP_LOGE(kTag, "LVGL single pool already reserved; reboot required");
    return ESP_ERR_INVALID_STATE;
  }
  lvgl_single_pool_storage = heap_caps_malloc(LV_MEM_SIZE, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
  if (!lvgl_single_pool_storage) {
    ESP_LOGE(kTag, "Cannot reserve LVGL single PSRAM pool");
    return ESP_ERR_NO_MEM;
  }
  const auto* pool_begin = static_cast<const uint8_t*>(lvgl_single_pool_storage);
  if (!esp_ptr_external_ram(pool_begin) || !esp_ptr_external_ram(pool_begin + LV_MEM_SIZE - 1)) {
    heap_caps_free(lvgl_single_pool_storage);
    lvgl_single_pool_storage = nullptr;
    return ESP_ERR_INVALID_STATE;
  }
#endif
  ESP_RETURN_ON_ERROR(esp_lv_adapter_init(&adapter_config), kTag,
                      "LVGL adapter initialization failed");
#if defined(MOTO_ESP_LVGL_SINGLE_PSRAM)
  if (!lvgl_single_pool_claimed) {
    ESP_LOGE(kTag, "LVGL single pool hook was not called");
    return ESP_ERR_INVALID_STATE;
  }
  void* probe = lv_malloc(32);
  if (!probe) return ESP_ERR_NO_MEM;
  const bool probe_external = esp_ptr_external_ram(probe);
  lv_free(probe);
  if (!probe_external) return ESP_ERR_INVALID_STATE;
  ESP_LOGI(kTag, "LVGL_POOL mode=single_psram bytes=%u allocation_probe=PSRAM", static_cast<unsigned>(LV_MEM_SIZE));
#else
  ESP_LOGI(kTag, "LVGL_POOL mode=split");
#endif
#if defined(MOTO_ESP_PARALLEL_DRAW)
  // The shim creates the two named tasks during lv_init(). LVGL ignores
  // lv_thread_init failure, so verify they actually exist before refreshing.
  if (xTaskGetHandle("swdraw0") == nullptr || xTaskGetHandle("swdraw1") == nullptr) {
    ESP_LOGE(kTag, "LVGL_DRAW_CONFIG missing software worker; do not start refresh");
    return ESP_ERR_NO_MEM;
  }
#endif

#if defined(MOTO_ESP_RGB565_FAST_BLEND)
  // Run while the draw workers are idle and before any display refresh.
  // Failure leaves both override hooks disabled for the whole boot.
  const int blend_cases = moto_rgb565_fast_selftest();
  if (blend_cases > 0) {
    ESP_LOGI(kTag, "LVGL_RGB565_FAST selftest=PASS cases=%d mode=mask16+pie_fill", blend_cases);
  } else {
    ESP_LOGW(kTag, "LVGL_RGB565_FAST selftest=FAIL case=%d mode=reference", -blend_cases);
  }
#else
  ESP_LOGI(kTag, "LVGL_RGB565_FAST mode=reference");
#endif

#if defined(MOTO_ESP_SWAPPED_MASK16)
  const int swapped_cases = moto_swapped_mask_selftest();
  if (swapped_cases > 0) {
    ESP_LOGI(kTag, "LVGL_SWAPPED_MASK16 selftest=PASS cases=%d mode=wide_mask16", swapped_cases);
  } else {
    ESP_LOGW(kTag, "LVGL_SWAPPED_MASK16 selftest=FAIL case=%d mode=reference", -swapped_cases);
  }
#else
  ESP_LOGI(kTag, "LVGL_SWAPPED_MASK16 mode=reference");
#endif

  // Before the extra pool is attached, this monitor measures only the
  // initial TLSF pool. No draw tasks can run until display registration.
  lv_mem_monitor_t pool_before{};
  lv_mem_monitor(&pool_before);
  ESP_LOGI(kTag, "LVGL_MEMORY stage=initial_pool total=%u free=%u largest=%u internal_free=%u internal_largest=%u",
           static_cast<unsigned>(pool_before.total_size),
           static_cast<unsigned>(pool_before.free_size),
           static_cast<unsigned>(pool_before.free_biggest_size),
           static_cast<unsigned>(heap_caps_get_free_size(internal_caps)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(internal_caps)));
  // LVGL's built-in heap is separate from the adapter's PSRAM draw buffers.
  // Keep the 2 MiB extra pool for intermediate layers and draw allocations.
  // A map-sized opacity/transform layer cannot fit in the initial pool.
  // Do not register a display or refresh until the extra pool is attached.
  static_assert(LV_USE_STDLIB_MALLOC == LV_STDLIB_BUILTIN,
                "Review the LVGL pool setup after changing allocators");
#if !defined(MOTO_ESP_LVGL_SINGLE_PSRAM)
  lvgl_extra_pool_storage = heap_caps_malloc(
      kLvglExtraPoolBytes, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
  if (lvgl_extra_pool_storage == nullptr ||
      lv_mem_add_pool(lvgl_extra_pool_storage, kLvglExtraPoolBytes) == nullptr) {
    heap_caps_free(lvgl_extra_pool_storage);
    lvgl_extra_pool_storage = nullptr;
    ESP_LOGE(kTag, "Could not reserve LVGL intermediate-layer PSRAM pool");
    return ESP_ERR_NO_MEM;
  }
  ESP_LOGI(kTag, "LVGL intermediate-layer pool: %u KiB PSRAM",
           static_cast<unsigned>(kLvglExtraPoolBytes / 1024U));
#endif
  lv_mem_monitor_t pool_after{};
  lv_mem_monitor(&pool_after);
  ESP_LOGI(kTag, "LVGL_MEMORY stage=combined_pool total=%u free=%u largest=%u internal_free=%u internal_largest=%u dma_free=%u dma_largest=%u psram_free=%u",
           static_cast<unsigned>(pool_after.total_size),
           static_cast<unsigned>(pool_after.free_size),
           static_cast<unsigned>(pool_after.free_biggest_size),
           static_cast<unsigned>(heap_caps_get_free_size(internal_caps)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(internal_caps)),
           static_cast<unsigned>(heap_caps_get_free_size(dma_caps)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(dma_caps)),
           static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)));

  esp_lcd_panel_io_handle_t panel_io = nullptr;
  ESP_RETURN_ON_ERROR(
      initialize_hidden_panel(kDrawBufferBytes, &panel, &panel_io),
      kTag, "hidden Waveshare CO5300 initialization failed");

  esp_lv_adapter_display_config_t display_config =
      {
          .panel = panel,
          .panel_io = panel_io,
          .profile = {
              ESP_LV_ADAPTER_DISPLAY_PROFILE_SPI_WITH_PSRAM_DEFAULT_CONFIG(
                  MOTO_DISPLAY_WIDTH, MOTO_DISPLAY_HEIGHT, ESP_LV_ADAPTER_ROTATE_0)
          },
          // Keep the existing partial-buffer path for the first A/B.
          // The custom TE probe/gate remains the only owner of GPIO13.
          .tear_avoid_mode = ESP_LV_ADAPTER_TEAR_AVOID_MODE_NONE,
          .te_sync = {
              .gpio_num = -1,
              .time_tvdl_ms = 0,
              .time_tvdh_ms = 0,
              .bus_freq_hz = 0,
              .data_lines = 0,
              .bits_per_pixel = 0,
              .intr_type = GPIO_INTR_DISABLE,
              .refresh_window_percent = 0,
              .pipeline = ESP_LV_ADAPTER_TE_PIPELINE_SYNC_FULL,
              .bounce_buffer_enabled = false,
              .bounce_buffer_rows = 0,
          },
      };
  display_config.profile.buffer_height = kDrawBufferHeight;
  display_config.profile.use_psram = kDrawBuffersUsePsram;
  display_config.profile.require_double_buffer = true;
  const std::size_t buffer_dma_before = heap_caps_get_free_size(dma_caps);
  const std::size_t buffer_dma_largest = heap_caps_get_largest_free_block(dma_caps);
  const std::size_t buffer_internal_before = heap_caps_get_free_size(internal_caps);
  ESP_LOGI(kTag, "LVGL_DRAW_BUFFERS stage=before_register requested=%s rows=%u bytes_each=%u dma_free=%u dma_largest=%u internal_free=%u",
           kDrawBuffersUsePsram ? "PSRAM" : "SRAM",
           static_cast<unsigned>(kDrawBufferHeight),
           static_cast<unsigned>(kDrawBufferBytes),
           static_cast<unsigned>(buffer_dma_before),
           static_cast<unsigned>(buffer_dma_largest),
           static_cast<unsigned>(buffer_internal_before));
  // Leave 32 KiB DMA headroom, plus the dispatcher stack if internal,
  // and a 4 KiB allowance for alignment and remaining startup allocations.
  // This is only a preflight: the allocator must still find two blocks.
  const std::size_t buffer_reserve = 36U * 1024U +
      (adapter_config.stack_in_psram ? 0U : adapter_config.task_stack_size);
  if (!kDrawBuffersUsePsram &&
      (buffer_dma_before < 2U * kDrawBufferBytes + buffer_reserve ||
       buffer_dma_largest < kDrawBufferBytes + 64U)) {
    ESP_LOGE(kTag, "LVGL_DRAW_BUFFERS insufficient DMA heap for two SRAM buffers");
    return ESP_ERR_NO_MEM;
  }
  display = esp_lv_adapter_register_display(&display_config);
  if (display == nullptr) {
    ESP_LOGE(kTag, "LVGL could not register the CO5300 display");
    return ESP_FAIL;
  }
  // Adapter registers native RGB565, 2 bytes/pixel, PARTIAL. The LVGL
  // dispatcher has not started yet and no pixels have been rendered.
  // LVGL 9.6 set_color_format updates the layer and both draw-buffer
  // headers. The adapter's partial bridge caches bytes/pixel (unchanged)
  // and checks the live display format before its conditional byte swap.
  const lv_color_format_t expected_format = navigation
      ? board_port_navigation_color_format() : LV_COLOR_FORMAT_RGB565;
  if (expected_format == LV_COLOR_FORMAT_RGB565_SWAPPED) {
    if (lv_display_get_color_format(display) != LV_COLOR_FORMAT_RGB565 ||
        lv_display_get_render_mode(display) != LV_DISPLAY_RENDER_MODE_PARTIAL ||
        lv_color_format_get_size(LV_COLOR_FORMAT_RGB565_SWAPPED) != 2U) {
      ESP_LOGE(kTag, "SWAPPED_RGB565 incompatible registered display");
      return ESP_ERR_INVALID_STATE;
    }
    lv_display_set_color_format(display, expected_format);
  }
#if defined(MOTO_ESP_SWAPPED_RGB565)
  else if (navigation) {
    ESP_LOGW(kTag, "SWAPPED_RGB565 inactive: requires TE OFF, QSPI30 and dual core");
  }
#endif
  ESP_LOGI(kTag, "LVGL_DISPLAY_FORMAT requested=%s actual=%s format=%d",
      expected_format == LV_COLOR_FORMAT_RGB565_SWAPPED ? "RGB565_SWAPPED" : "RGB565",
      lv_display_get_color_format(display) == LV_COLOR_FORMAT_RGB565_SWAPPED ? "RGB565_SWAPPED" : "RGB565",
      static_cast<int>(lv_display_get_color_format(display)));
  // Verify the actual allocated buffers, not just the requested profile.
  // No refresh has started, so the two descriptors are stable here.
  const auto *buf1 = display->buf_1;
  const auto *buf2 = display->buf_2;
  const auto buffer_location_ok = [expected_format](const lv_draw_buf_t *buf) {
    if (!buf || !buf->data || buf->data_size != kDrawBufferBytes ||
        buf->header.h != kDrawBufferHeight ||
        buf->header.cf != expected_format ||
        buf->header.stride != MOTO_DISPLAY_WIDTH * 2U) return false;
    const auto *last = buf->data + buf->data_size - 1U;
    if (kDrawBuffersUsePsram) {
      return esp_ptr_external_ram(buf->data) && esp_ptr_external_ram(last);
    }
    return esp_ptr_in_dram(buf->data) && esp_ptr_in_dram(last) &&
           esp_ptr_dma_capable(buf->data) && esp_ptr_dma_capable(last) &&
           (reinterpret_cast<std::uintptr_t>(buf->data) % 4U == 0);
  };
  if (!lv_display_is_double_buffered(display) || !buffer_location_ok(buf1) ||
      !buffer_location_ok(buf2) || buf1->data == buf2->data) {
    ESP_LOGE(kTag, "LVGL_DRAW_BUFFERS allocation/size/placement verification failed");
    return ESP_ERR_INVALID_STATE;
  }
  ESP_LOGI(kTag, "LVGL_DRAW_BUFFERS stage=registered actual=%s count=2 rows=%u bytes_each=%u stride=%u dma_free=%u dma_largest=%u internal_free=%u psram_free=%u",
           kDrawBuffersUsePsram ? "PSRAM" : "SRAM",
           static_cast<unsigned>(buf1->header.h),
           static_cast<unsigned>(buf1->data_size),
           static_cast<unsigned>(buf1->header.stride),
           static_cast<unsigned>(heap_caps_get_free_size(dma_caps)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(dma_caps)),
           static_cast<unsigned>(heap_caps_get_free_size(internal_caps)),
           static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)));
  // L5A: compare 1 vs 2 maximum internal LVGL horizontal tiles, not
  // the dirty-map grid or DMA buffers. More independent draw layers can
  // help scheduling but may duplicate callbacks/tasks. Set before the
  // adapter starts the timer worker; no concurrent refresh.
  static_assert(MOTO_ESP_LVGL_DRAW_TILES == 1 || MOTO_ESP_LVGL_DRAW_TILES == 2,
                "supported LVGL internal tile counts");
  const auto original_draw_tiles = lv_display_get_tile_cnt(display);
  constexpr std::uint32_t draw_tiles =
      LV_DRAW_SW_DRAW_UNIT_CNT > 1 ? MOTO_ESP_LVGL_DRAW_TILES : 1;
  lv_display_set_tile_cnt(display, draw_tiles);
  ESP_LOGI(kTag, "LVGL_DRAW_TILES previous=%u active=%u software_workers=%u",
           static_cast<unsigned>(original_draw_tiles),
           static_cast<unsigned>(lv_display_get_tile_cnt(display)),
           static_cast<unsigned>(LV_DRAW_SW_DRAW_UNIT_CNT));
  if (lv_display_get_tile_cnt(display) != draw_tiles ||
      (MOTO_ESP_LVGL_DRAW_TILES == 2 && LV_DRAW_SW_DRAW_UNIT_CNT != 2)) {
    ESP_LOGE(kTag, "LVGL internal tile/worker configuration mismatch");
    return ESP_ERR_INVALID_STATE;
  }
  ESP_RETURN_ON_ERROR(
      esp_lv_adapter_set_area_rounder_cb(display, round_draw_area, nullptr),
      kTag, "CO5300 area rounder registration failed");
#if !defined(MOTO_ESP_GPIO_ISR_REUSE)
  ESP_RETURN_ON_ERROR(initialize_te_probe(display), kTag,
                      "CO5300 TE probe initialization failed");
#endif

  bsp_display_cfg_t touch_board_config = {
      .lv_adapter_cfg = default_adapter_config(),
      .rotation = ESP_LV_ADAPTER_ROTATE_0,
      .tear_avoid_mode = ESP_LV_ADAPTER_TEAR_AVOID_MODE_NONE,
      .touch_flags = {
          .swap_xy = 0,
          .mirror_x = 1,
          .mirror_y = 1,
      },
  };
  esp_lcd_touch_handle_t touch = nullptr;
  ESP_RETURN_ON_ERROR(bsp_touch_new(&touch_board_config, &touch), kTag,
                      "official Waveshare CST9217 initialization failed");
#if defined(MOTO_ESP_GPIO_ISR_REUSE)
  ESP_RETURN_ON_FALSE(touch != nullptr && touch->config.int_gpio_num != kLcdTeGpio,
                      ESP_ERR_INVALID_STATE, kTag, "L8E6B invalid touch handle or TE pin conflict");
#endif
  const esp_lv_adapter_touch_config_t touch_config =
      {
          .disp = display,
          .handle = touch,
          .scale = {.x = 1.0f, .y = 1.0f},
          .multi_touch = {.mode = ESP_LV_ADAPTER_TOUCH_MODE_SINGLE, .pointers = 1},
          .callbacks = {},
      };
  if (esp_lv_adapter_register_touch(&touch_config) == nullptr) {
    ESP_LOGE(kTag, "LVGL could not register the CST9217 touch device");
    return ESP_FAIL;
  }
#if defined(MOTO_ESP_GPIO_ISR_REUSE)
  // Adapter 0.8.0 delegates IRQ registration to esp_lcd_touch. Only
  // reuse its service if the touch really has a registered callback.
  const bool touch_irq_registered = touch->config.int_gpio_num != GPIO_NUM_NC &&
                                    touch->config.interrupt_callback != nullptr;
  ESP_LOGI(kTag, "L8E6_GPIO touch_gpio=%d te_gpio=%d service=%s",
      static_cast<int>(touch->config.int_gpio_num), static_cast<int>(kLcdTeGpio),
      touch_irq_registered ? "reuse_touch" : "install_for_te");
  ESP_RETURN_ON_ERROR(initialize_te_probe(display, touch_irq_registered), kTag,
                      "L8E6B CO5300 TE probe initialization failed");
  ESP_LOGI(kTag, "L8E6_GPIO TE handler registered result=ESP_OK");
#endif
  ESP_RETURN_ON_ERROR(initialize_power_control(), kTag,
                      "PWR/AXP2101 control initialization failed");

  // Establish black before the display worker is allowed to perform its first
  // refresh.  The app replaces this with the animated boot scene while the
  // physical panel is still hidden.
  lv_obj_t* const startup_screen = lv_display_get_screen_active(display);
  lv_obj_set_style_bg_color(startup_screen, lv_color_black(), 0);
  lv_obj_set_style_bg_opa(startup_screen, LV_OPA_COVER, 0);
  lv_obj_set_scrollable(startup_screen, false);
  ESP_LOGI(kTag, "before LVGL worker: internal free=%u largest=%u, PSRAM free=%u",
           static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)),
           static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)));
  // A conservative preflight, not a guarantee of later BLE/radio memory.
  // Keep a 32 KiB total internal margin and allow 1 KiB for stack alignment
  // and task bookkeeping. The adapter still handles actual allocation.
  const std::size_t dispatcher_bytes = adapter_config.task_stack_size;
  const std::size_t dispatcher_internal_before = heap_caps_get_free_size(internal_caps);
  const std::size_t dispatcher_largest_before = heap_caps_get_largest_free_block(internal_caps);
  if (!adapter_config.stack_in_psram &&
      (dispatcher_bytes == 0 ||
       dispatcher_largest_before < dispatcher_bytes + 1024U ||
       dispatcher_internal_before < dispatcher_bytes + 33U * 1024U)) {
    ESP_LOGE(kTag, "LVGL_DISPATCHER_STACK insufficient internal heap: free=%u largest=%u stack=%u",
             static_cast<unsigned>(dispatcher_internal_before),
             static_cast<unsigned>(dispatcher_largest_before),
             static_cast<unsigned>(dispatcher_bytes));
    return ESP_ERR_NO_MEM;
  }
  ESP_RETURN_ON_ERROR(esp_lv_adapter_start(), kTag,
                      "LVGL worker task could not start");
  // Adapter 0.8.0 still creates a task named "lvgl". IDF's public extension
  // provides its stack base; confirm placement rather than assuming it.
  TaskHandle_t dispatcher = xTaskGetHandle("lvgl");
  const auto *dispatcher_stack = dispatcher ? pxTaskGetStackStart(dispatcher) : nullptr;
  const bool dispatcher_in_dram = dispatcher_stack && dispatcher_bytes &&
      esp_ptr_in_dram(dispatcher_stack) &&
      esp_ptr_in_dram(dispatcher_stack + dispatcher_bytes - 1);
  const bool dispatcher_in_psram = dispatcher_stack && dispatcher_bytes &&
      esp_ptr_external_ram(dispatcher_stack) &&
      esp_ptr_external_ram(dispatcher_stack + dispatcher_bytes - 1);
  ESP_LOGI(kTag, "LVGL_DISPATCHER_STACK requested=%s actual=%s bytes=%u internal_before=%u internal_after=%u largest_after=%u dma_free=%u dma_largest=%u psram_free=%u",
           adapter_config.stack_in_psram ? "PSRAM" : "SRAM",
           dispatcher_in_dram ? "SRAM" : (dispatcher_in_psram ? "PSRAM" : "unknown"),
           static_cast<unsigned>(dispatcher_bytes),
           static_cast<unsigned>(dispatcher_internal_before),
           static_cast<unsigned>(heap_caps_get_free_size(internal_caps)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(internal_caps)),
           static_cast<unsigned>(heap_caps_get_free_size(dma_caps)),
           static_cast<unsigned>(heap_caps_get_largest_free_block(dma_caps)),
           static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT)));
  if (!adapter_config.stack_in_psram && !dispatcher_in_dram) {
    ESP_LOGE(kTag, "LVGL dispatcher stack placement verification failed");
    return ESP_ERR_INVALID_STATE;
  }

  if (lv_display_get_horizontal_resolution(display) != MOTO_DISPLAY_WIDTH ||
      lv_display_get_vertical_resolution(display) != MOTO_DISPLAY_HEIGHT ||
      lv_display_get_color_format(display) != expected_format) {
    ESP_LOGE(kTag, "BSP display is %ldx%ld format=%d, expected %dx%d format=%d",
             static_cast<long>(lv_display_get_horizontal_resolution(display)),
             static_cast<long>(lv_display_get_vertical_resolution(display)),
             static_cast<int>(lv_display_get_color_format(display)),
             MOTO_DISPLAY_WIDTH, MOTO_DISPLAY_HEIGHT, static_cast<int>(expected_format));
    display = nullptr;
    return ESP_ERR_INVALID_SIZE;
  }

  ESP_LOGI(
      kTag,
      "CO5300 + CST9217 ready at %dx%d %s (dual %s %u-row buffers, "
      "%s DMA, QSPI queue depth %d)",
      MOTO_DISPLAY_WIDTH, MOTO_DISPLAY_HEIGHT,
      expected_format == LV_COLOR_FORMAT_RGB565_SWAPPED ? "RGB565_SWAPPED" : "RGB565",
      kDrawBuffersUsePsram ? "PSRAM" : "internal SRAM",
      static_cast<unsigned>(kDrawBufferHeight),
      lcd_staging_active ? "SRAM staged" : "direct",
      lcd_staging_active ? 2 : MOTO_ESP_LCD_QUEUE_DEPTH);
  return ESP_OK;
}

extern "C" esp_err_t board_port_init(void) {
  return board_port_init_impl(false);
}

extern "C" esp_err_t board_port_init_navigation(void) {
  return board_port_init_impl(true);
}

extern "C" lv_display_t* board_port_get_display(void) { return display; }

extern "C" esp_err_t board_port_reveal_display(void) {
  if (panel == nullptr || display == nullptr) {
    return ESP_ERR_INVALID_STATE;
  }
  if (display_revealed) {
    return ESP_OK;
  }

  // The first LVGL refresh has already queued the black boot background.  The
  // panel command and brightness write share that QSPI queue, so the visible
  // enable cannot overtake the framebuffer transfer.
  ESP_RETURN_ON_ERROR(esp_lcd_panel_disp_on_off(panel, true), kTag,
                      "could not reveal AMOLED");
  ESP_RETURN_ON_ERROR(esp_lcd_panel_co5300_set_brightness(panel, 100), kTag,
                      "could not restore AMOLED brightness");
  display_revealed = true;
  start_te_probe_after_reveal();
  return ESP_OK;
}

extern "C" esp_err_t board_port_set_display_awake(bool awake) {
  if (panel == nullptr || !display_revealed) return ESP_ERR_INVALID_STATE;
  // Keep DISPON/TE active: turning the panel controller completely off may
  // wedge the existing TE-synchronized QSPI flush path during wakeup.
  return esp_lcd_panel_co5300_set_brightness(panel, awake ? 100 : 0);
}

extern "C" bool board_port_lock(uint32_t timeout_ms) {
  if (display == nullptr) {
    return false;
  }
#if defined(MOTO_ESP_LOCK_DIAG)
  // Task context only. One timestamp on the successful path; do not
  // change timeouts, retry policy, ownership, or log successful locks.
  const int64_t start_us = esp_timer_get_time();
  const esp_err_t result = bsp_display_lock(timeout_ms);
  if (result != ESP_OK) {
    const int64_t elapsed_us = esp_timer_get_time() - start_us;
    const char* task_name = pcTaskGetName(nullptr);
    ESP_LOGW(kTag, "L8E6_LOCK_FAIL task=%s core=%d timeout_ms=%lu waited_us=%lld phase=%d err=%s",
        task_name ? task_name : "unknown", static_cast<int>(xPortGetCoreID()),
        static_cast<unsigned long>(timeout_ms), static_cast<long long>(elapsed_us),
        benchmark_phase.load(std::memory_order_relaxed), esp_err_to_name(result));
  }
  return result == ESP_OK;
#else
  return bsp_display_lock(timeout_ms) == ESP_OK;
#endif
}

extern "C" void board_port_unlock(void) {
  if (display != nullptr) {
    bsp_display_unlock();
  }
}

extern "C" bool board_port_power_button_pressed(void) {
  // Official schematic: PWRON -> R12/BSS138/R9 -> SYS_OUT -> GPIO3. The
  // inverter stage makes SYS_OUT high for the duration of a physical press.
  return gpio_get_level(kPowerButtonGpio) != 0;
}

extern "C" bool board_port_read_battery(int* percent, bool* charging) {
  if (!pmic || !percent || !charging) return false;
  std::uint8_t status = 0, charge = 0, soc = 0;
  if (read_pmic_register(0x00, &status) != ESP_OK ||
      read_pmic_register(0x01, &charge) != ESP_OK ||
      read_pmic_register(0xA4, &soc) != ESP_OK ||
      (status & 0x08) == 0 || soc > 100) return false;
  *percent = soc;
  *charging = ((charge >> 5) & 0x03) == 1;
  return true;
}

extern "C" esp_err_t board_port_power_off(void) {
  if (pmic == nullptr) {
    return ESP_ERR_INVALID_STATE;
  }

  if (panel != nullptr) {
    const esp_err_t display_result = esp_lcd_panel_disp_on_off(panel, false);
    if (display_result != ESP_OK) {
      ESP_LOGW(kTag, "could not blank AMOLED before power-off: %s",
               esp_err_to_name(display_result));
    }
  }

  std::uint8_t common_config = 0;
  ESP_RETURN_ON_ERROR(
      read_pmic_register(kAxp2101CommonConfigRegister, &common_config), kTag,
      "AXP2101 common config read failed");
  return write_pmic_register(
      kAxp2101CommonConfigRegister,
      static_cast<std::uint8_t>(common_config |
                                kAxp2101SoftwarePowerOffMask));
}

#include "moto_raster_profile.h"
#include "../moto_raster_profile_hooks.h"
#include "../../../third_party/lvgl/src/draw/sw/blend/lv_draw_sw_blend_private.h"

#include <algorithm>
#include <atomic>
#include <cstdint>
#include "esp_cpu.h"
#include "esp_log.h"

namespace {
constexpr char kTag[] = "RASTER_PROF";
struct Worker {
  std::uint32_t lines = 0, sampled = 0, diagonal = 0, sampled_diagonal = 0;
  std::uint32_t rng = 1;
  bool sampling = false;
  std::uint32_t mask_calls = 0, rgb_calls = 0, rgb_masked_calls = 0;
  std::uint32_t rgb_swapped_calls = 0;
  std::uint64_t line_cycles = 0, mask_cycles = 0, rgb_cycles = 0;
  std::uint64_t mask_px = 0, rgb_px = 0, rgb_masked_px = 0;
};
struct Dispatcher {
  std::uint32_t searches = 0, empty = 0, found = 0, line_tasks = 0;
  std::uint64_t search_cycles = 0, line_area_px = 0;
};
// The pinned LVGL workers are fixed to cores 0/1. Only each worker
// writes its own counters; the dispatcher alone writes scheduling stats.
// No per-row locks or atomics. Read/reset only under the LVGL phase lock
// after the previous refresh has joined both workers.
alignas(16) Worker workers[2]{};
Dispatcher dispatcher{};
std::atomic<bool> enabled{false};
static_assert(sizeof(workers) + sizeof(dispatcher) + sizeof(enabled) <= 256,
              "keep profile static footprint bounded");

inline Worker &worker() { return workers[esp_cpu_get_core_id()]; }
inline std::uint32_t cycles() {
  return static_cast<std::uint32_t>(esp_cpu_get_cycle_count());
}
inline unsigned long ul(std::uint32_t v) { return static_cast<unsigned long>(v); }
inline unsigned long long ull(std::uint64_t v) { return static_cast<unsigned long long>(v); }

std::uint64_t clipped_task_area(const lv_draw_task_t *t) {
  const auto x1 = std::max(t->area.x1, t->clip_area.x1);
  const auto y1 = std::max(t->area.y1, t->clip_area.y1);
  const auto x2 = std::min(t->area.x2, t->clip_area.x2);
  const auto y2 = std::min(t->area.y2, t->clip_area.y2);
  if(x2 < x1 || y2 < y1) return 0;
  return static_cast<std::uint64_t>(x2 - x1 + 1) *
         static_cast<std::uint64_t>(y2 - y1 + 1);
}
} // namespace

extern "C" void moto_profile_line(lv_draw_task_t *t, const lv_draw_line_dsc_t *dsc) {
  if(!enabled.load(std::memory_order_relaxed)) {
    lv_draw_sw_line(t, dsc);
    return;
  }
  auto &w = worker();
  ++w.lines;
  // Match LVGL's own horizontal/vertical test, not the geographic heading.
  const bool diagonal = static_cast<std::int32_t>(dsc->p1.x) != static_cast<std::int32_t>(dsc->p2.x) &&
                        static_cast<std::int32_t>(dsc->p1.y) != static_cast<std::int32_t>(dsc->p2.y);
  if(diagonal) ++w.diagonal;
  // Deterministic pseudo-random sampling avoids locking onto a recurring
  // road/task index. Approximately one in eight line invocations per core.
  w.rng ^= w.rng << 13;
  w.rng ^= w.rng >> 17;
  w.rng ^= w.rng << 5;
  if((w.rng & 7U) != 0) {
    lv_draw_sw_line(t, dsc);
    return;
  }
  ++w.sampled;
  if(diagonal) ++w.sampled_diagonal;
  w.sampling = true;
  const auto start = cycles();
  lv_draw_sw_line(t, dsc);
  w.line_cycles += static_cast<std::uint32_t>(cycles() - start);
  w.sampling = false;
}

extern "C" lv_draw_sw_mask_res_t moto_profile_mask(void *masks[], lv_opa_t *buf,
                                                  int32_t x, int32_t y, int32_t len) {
  // Remapped only from lv_draw_sw_line.c. Real mask remains in IRAM.
  auto &w = worker();
  if(!w.sampling) return lv_draw_sw_mask_apply(masks, buf, x, y, len);
  const auto start = cycles();
  const auto result = lv_draw_sw_mask_apply(masks, buf, x, y, len);
  w.mask_cycles += static_cast<std::uint32_t>(cycles() - start);
  ++w.mask_calls;
  if(len > 0) w.mask_px += static_cast<unsigned>(len);
  return result;
}

namespace {
// Compile-time selection: call the exact original blend implementation
// in both the sampled and unsampled paths. Count only color fills inside
// sampled lines; image blends and unrelated fills are not profiled.
template<bool Swapped>
inline void profile_rgb_fill(lv_draw_sw_blend_fill_dsc_t *dsc) {
  auto blend = [](lv_draw_sw_blend_fill_dsc_t *fill) {
    if constexpr (Swapped) {
      lv_draw_sw_blend_color_to_rgb565_swapped(fill);
    } else {
      lv_draw_sw_blend_color_to_rgb565(fill);
    }
  };
  auto &w = worker();
  if(!w.sampling) {
    blend(dsc);
    return;
  }
  const auto start = cycles();
  blend(dsc);
  w.rgb_cycles += static_cast<std::uint32_t>(cycles() - start);
  ++w.rgb_calls;
  if constexpr (Swapped) ++w.rgb_swapped_calls;
  if(dsc->dest_w > 0 && dsc->dest_h > 0) {
    const auto px = static_cast<std::uint64_t>(dsc->dest_w) * static_cast<unsigned>(dsc->dest_h);
    w.rgb_px += px;
    if(dsc->mask_buf != nullptr) {
      ++w.rgb_masked_calls;
      w.rgb_masked_px += px;
    }
  }
}
} // namespace

extern "C" void moto_profile_rgb565(lv_draw_sw_blend_fill_dsc_t *dsc) {
  profile_rgb_fill<false>(dsc);
}

extern "C" void moto_profile_rgb565_swapped(lv_draw_sw_blend_fill_dsc_t *dsc) {
  profile_rgb_fill<true>(dsc);
}

extern "C" lv_draw_task_t *moto_profile_next_task(lv_layer_t *layer, lv_draw_task_t *prev,
                                                uint8_t unit_id) {
  if(!enabled.load(std::memory_order_relaxed))
    return lv_draw_get_next_available_task(layer, prev, unit_id);
  const auto start = cycles();
  auto *t = lv_draw_get_next_available_task(layer, prev, unit_id);
  dispatcher.search_cycles += static_cast<std::uint32_t>(cycles() - start);
  ++dispatcher.searches;
  if(t == nullptr) {
    ++dispatcher.empty;
  } else {
    ++dispatcher.found;
    if(t->type == LV_DRAW_TASK_TYPE_LINE) {
      ++dispatcher.line_tasks;
      dispatcher.line_area_px += clipped_task_area(t);
    }
  }
  return t;
}

void moto_raster_profile_phase(int previous, int next) {
  enabled.store(false, std::memory_order_relaxed);
  if(previous >= 0) {
    for(unsigned core = 0; core < 2; ++core) {
      const auto &w = workers[core];
      ESP_LOGI(kTag,
        "BENCH_RASTER phase=%d core=%u lines=%lu diagonal=%lu sampled=%lu sampled_diagonal=%lu line_cycles=%llu mask_calls=%lu mask_px=%llu mask_cycles=%llu rgb_calls=%lu rgb_px=%llu rgb_cycles=%llu rgb_masked_calls=%lu rgb_masked_px=%llu rgb_swapped_calls=%lu",
        previous, core, ul(w.lines), ul(w.diagonal), ul(w.sampled), ul(w.sampled_diagonal),
        ull(w.line_cycles), ul(w.mask_calls), ull(w.mask_px), ull(w.mask_cycles),
        ul(w.rgb_calls), ull(w.rgb_px), ull(w.rgb_cycles), ul(w.rgb_masked_calls),
        ull(w.rgb_masked_px), ul(w.rgb_swapped_calls));
    }
    ESP_LOGI(kTag,
      "BENCH_DISPATCH phase=%d searches=%lu empty=%lu found=%lu search_cycles=%llu line_tasks=%lu line_area_px=%llu",
      previous, ul(dispatcher.searches), ul(dispatcher.empty), ul(dispatcher.found),
      ull(dispatcher.search_cycles), ul(dispatcher.line_tasks), ull(dispatcher.line_area_px));
  }
  workers[0] = {};
  workers[1] = {};
  workers[0].rng = 0x243f6a88U;
  workers[1].rng = 0x85a308d3U;
  dispatcher = {};
  enabled.store(next >= 0, std::memory_order_relaxed);
}

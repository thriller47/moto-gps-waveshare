#include "moto_flush_profile.h"

#include <cstddef>
#include <cstdint>
#include "sdkconfig.h"
#include "esp_attr.h"
#include "esp_cache.h"
#include "esp_lcd_panel_ops.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "lvgl.h"

#if !CONFIG_ESP_TIMER_IN_IRAM
#error "Flush profiler cache hook needs esp_timer_get_time in IRAM"
#endif
#if defined(CONFIG_FREERTOS_PLACE_FUNCTIONS_INTO_FLASH) || defined(CONFIG_FREERTOS_PLACE_ISR_FUNCTIONS_INTO_FLASH)
#error "Flush profiler cache hook needs its FreeRTOS guards in IRAM"
#endif

namespace {
constexpr char kTag[] = "FLUSH_PROF";
struct Stats {
  uint64_t flush_us, swap_us, swap_px, panel_us, panel_bytes, cache_us, cache_bytes;
  uint32_t flushes, swap_calls, panel_calls, panel_errors, cache_calls, cache_errors, unpaired;
};
// Explicitly internal: the SPI wrapper can run in a cache-sensitive caller.
// Only the active LVGL flush task writes counters; phase changes own LVGL lock.
DRAM_ATTR Stats stats{};
DRAM_ATTR TaskHandle_t flush_owner = nullptr;
DRAM_ATTR TaskHandle_t cache_owner = nullptr;
DRAM_ATTR int64_t flush_started = 0;
DRAM_ATTR bool enabled = false;
// Xtensa GCC does not guarantee pointer-sized __atomic operations are
// lock-free. Use IDF's native cross-core spinlock, not libatomic. Keep
// sections limited to owner reads/writes; NEVER hold across cache sync,
// panel submission, timers or logging. The ISR path bypasses this lock.
DRAM_ATTR portMUX_TYPE owner_lock = portMUX_INITIALIZER_UNLOCKED;
static_assert(sizeof(Stats) + 2 * sizeof(TaskHandle_t) +
              sizeof(flush_started) + sizeof(enabled) + sizeof(owner_lock) <= 128,
              "keep profiler internal data footprint bounded");

TaskHandle_t IRAM_ATTR read_owner(const TaskHandle_t* slot) {
  portENTER_CRITICAL(&owner_lock);
  const auto owner = *slot;
  portEXIT_CRITICAL(&owner_lock);
  return owner;
}

void write_owner(TaskHandle_t* slot, TaskHandle_t owner) {
  portENTER_CRITICAL(&owner_lock);
  *slot = owner;
  portEXIT_CRITICAL(&owner_lock);
}

bool is_flush_task() {
  if (xPortInIsrContext()) return false;
  const auto owner = read_owner(&flush_owner);
  return owner != nullptr && owner == xTaskGetCurrentTaskHandle();
}
unsigned long ul(uint32_t n) { return static_cast<unsigned long>(n); }
unsigned long long ull(uint64_t n) { return static_cast<unsigned long long>(n); }
}

void moto_flush_profile_phase(int previous, int next) {
  // At a phase boundary the caller owns the LVGL lock; panel submission has
  // returned. Physical DMA may still be running, but it does not write stats.
  if (read_owner(&flush_owner) != nullptr)
    ++stats.unpaired;
  write_owner(&flush_owner, nullptr);
  write_owner(&cache_owner, nullptr);
  flush_started = 0;
  if (previous >= 0) {
    ESP_LOGI(kTag, "BENCH_FLUSH_PROFILE phase=%d flushes=%lu flush_us=%llu swap_calls=%lu swap_px=%llu swap_us=%llu panel_calls=%lu panel_bytes=%llu panel_us=%llu panel_errors=%lu cache_calls=%lu cache_bytes=%llu cache_us=%llu cache_errors=%lu unpaired=%lu",
        previous, ul(stats.flushes), ull(stats.flush_us),
        ul(stats.swap_calls), ull(stats.swap_px), ull(stats.swap_us),
        ul(stats.panel_calls), ull(stats.panel_bytes), ull(stats.panel_us), ul(stats.panel_errors),
        ul(stats.cache_calls), ull(stats.cache_bytes), ull(stats.cache_us), ul(stats.cache_errors),
        ul(stats.unpaired));
  }
  stats = {};
  enabled = next >= 0;
}

void moto_flush_profile_begin(int64_t now_us) {
  if (!enabled) return;
  if (read_owner(&flush_owner) != nullptr)
    ++stats.unpaired;
  flush_started = now_us;
  write_owner(&flush_owner, xTaskGetCurrentTaskHandle());
}

void moto_flush_profile_end(int64_t now_us) {
  if (!enabled) return;
  if (!is_flush_task() || flush_started == 0) {
    ++stats.unpaired;
  } else {
    ++stats.flushes;
    stats.flush_us += static_cast<uint64_t>(now_us - flush_started);
  }
  flush_started = 0;
  write_owner(&flush_owner, nullptr);
}

extern "C" void moto_profile_rgb565_swap(void *buf, uint32_t pixels) {
  if (!is_flush_task()) {
    lv_draw_rgb565_swap(buf, pixels);
    return;
  }
  const int64_t start = esp_timer_get_time();
  lv_draw_rgb565_swap(buf, pixels);
  stats.swap_us += static_cast<uint64_t>(esp_timer_get_time() - start);
  ++stats.swap_calls;
  stats.swap_px += pixels;
}

extern "C" esp_err_t moto_profile_panel_draw_bitmap(esp_lcd_panel_handle_t panel,
                                                     int x1, int y1, int x2, int y2,
                                                     const void *color_data) {
  if (!is_flush_task())
    return esp_lcd_panel_draw_bitmap(panel, x1, y1, x2, y2, color_data);
  const int64_t start = esp_timer_get_time();
  write_owner(&cache_owner, xTaskGetCurrentTaskHandle());
  const esp_err_t result = esp_lcd_panel_draw_bitmap(panel, x1, y1, x2, y2, color_data);
  write_owner(&cache_owner, nullptr);
  stats.panel_us += static_cast<uint64_t>(esp_timer_get_time() - start);
  ++stats.panel_calls;
  if (x2 > x1 && y2 > y1)
    stats.panel_bytes += static_cast<uint64_t>(x2 - x1) * (y2 - y1) * 2U;
  if (result != ESP_OK) ++stats.panel_errors;
  return result;
}

extern "C" esp_err_t IRAM_ATTR moto_profile_spi_cache_msync(void *addr, size_t size, int flags) {
  // The disabled/other-task/ISR path never accesses profile counters or calls
  // a flash-resident logging helper. Real esp_cache_msync, flags, address,
  // length and result are always preserved. Only time synchronous cache
  // calls within this exact task's panel submission; not arbitrary BLE/IMU
  // or other SPI work, and not asynchronous completion.
  if (xPortInIsrContext())
    return esp_cache_msync(addr, size, flags);
  const auto owner = read_owner(&cache_owner);
  if (!owner || owner != xTaskGetCurrentTaskHandle())
    return esp_cache_msync(addr, size, flags);
  const int64_t start = esp_timer_get_time();
  const esp_err_t result = esp_cache_msync(addr, size, flags);
  stats.cache_us += static_cast<uint64_t>(esp_timer_get_time() - start);
  stats.cache_bytes += size;
  ++stats.cache_calls;
  if (result != ESP_OK) ++stats.cache_errors;
  return result;
}

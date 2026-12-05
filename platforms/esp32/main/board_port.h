#pragma once

#include <stdbool.h>
#include <stdint.h>

#include "esp_err.h"
#include "lvgl.h"
#include "moto_nav_ui.h"

#ifdef __cplusplus
extern "C" {
#endif

enum {
  MOTO_DISPLAY_WIDTH = MOTO_UI_CANVAS_WIDTH,
  MOTO_DISPLAY_HEIGHT = MOTO_UI_CANVAS_HEIGHT,
  MOTO_DISPLAY_BITS_PER_PIXEL = 16,
};

/**
 * Initialize only board/platform facilities required by the shared UI.
 *
 * A real implementation must:
 * - initialize LVGL exactly once;
 * - create one display matching MOTO_UI_CANVAS_WIDTH x
 *   MOTO_UI_CANVAS_HEIGHT using RGB565 (native or swapped byte order);
 * - attach the physical panel flush callback and compatible draw buffers;
 * - provide LVGL's millisecond tick;
 * - run lv_timer_handler from one board-owned FreeRTOS task; and
 * - serialize all other LVGL access through board_port_lock/unlock.
 *
 * It must not contain route parsing, navigation, rerouting, or UI layout logic.
 */
esp_err_t board_port_init(void);  // Native RGB565 for non-navigation callers.
// GPS-only init; selects the validated byte order before the first refresh.
esp_err_t board_port_init_navigation(void);
// Expected GPS format for the consumed runtime profile (after init).
lv_color_format_t board_port_navigation_color_format(void);
// Test profile survives one controlled software reboot only.
bool board_port_request_display_profile(uint16_t mhz, bool early_te, bool paced, bool core1, bool te_off, bool stationary_bench, bool dual_core, bool fine_dirty, bool compact_dirty, bool automatic_bench);
void board_port_service_display_profile(void);
uint16_t board_port_display_profile_mhz(void);
bool board_port_display_profile_early_te(void);
bool board_port_display_profile_paced(void);
bool board_port_display_profile_core1(void);
bool board_port_display_profile_te_off(void);
bool board_port_display_profile_stationary_bench(void);
bool board_port_display_profile_dual_core(void);
bool board_port_display_profile_fine_dirty(void);
bool board_port_display_profile_compact_dirty(void);
bool board_port_display_profile_auto_bench(void);
// Caller owns LVGL lock. Finish previous phase, reset counters, start next.
void board_port_benchmark_phase(int phase);
int board_port_benchmark_active_phase(void);

/** Return the initialized LVGL display, or NULL before successful init. */
lv_display_t *board_port_get_display(void);

/**
 * Reveal the AMOLED after the caller has drawn the first intentional frame.
 * board_port_init keeps the panel dark so the LVGL default white screen can
 * never appear between panel reset and the boot animation.
 */
esp_err_t board_port_reveal_display(void);

/** Blank/unblank AMOLED for coffee pause. Call under board_port_lock().
 * Keep panel initialized and TE synchronization alive for an instant wake. */
esp_err_t board_port_set_display_awake(bool awake);

/**
 * Lock LVGL for calls made outside the board-owned LVGL task.
 * timeout_ms == UINT32_MAX means wait indefinitely.
 */
bool board_port_lock(uint32_t timeout_ms);

/** Release a lock previously acquired with board_port_lock. */
void board_port_unlock(void);

/** GPIO3/SYS_OUT is high while the case PWR key is physically held. */
bool board_port_power_button_pressed(void);

/** GPIO0 is low while the physical BOOT key is pressed. */

/**
 * Request AXP2101 software power-off. Keep a deep-sleep fallback in the caller
 * for the USB-powered case until all three supply combinations are bench-tested.
 */
esp_err_t board_port_power_off(void);
/** AXP2101 fuel gauge, valid only with a detected battery. */
bool board_port_read_battery(int* percent, bool* charging);

#ifdef __cplusplus
}
#endif

#pragma once
/* Forced include ONLY in adapter 0.8.0 LVGL9 bridge.
 * Read the real declarations first. LVGL 9.6 maps the old swap name to
 * lv_draw_rgb565_swap; override the old name only in this caller. */
#include "lvgl.h"
#include "esp_lcd_panel_ops.h"

#ifdef __cplusplus
extern "C" {
#endif
void moto_profile_rgb565_swap(void *buf, uint32_t pixels);
esp_err_t moto_profile_panel_draw_bitmap(esp_lcd_panel_handle_t panel,
                                         int x1, int y1, int x2, int y2,
                                         const void *color_data);
#ifdef __cplusplus
}
#endif

#undef lv_draw_sw_rgb565_swap
#define lv_draw_sw_rgb565_swap moto_profile_rgb565_swap
#define esp_lcd_panel_draw_bitmap moto_profile_panel_draw_bitmap

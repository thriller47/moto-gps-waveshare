#pragma once
/* Forced include ONLY for LVGL 9.6 RGB565 blend translation unit. */
#include "../../third_party/lvgl/src/draw/sw/blend/lv_draw_sw_blend_private.h"
lv_result_t moto_rgb565_fast_fill(lv_draw_sw_blend_fill_dsc_t *dsc);
lv_result_t moto_rgb565_fast_mask(lv_draw_sw_blend_fill_dsc_t *dsc);
#define LV_DRAW_SW_COLOR_BLEND_TO_RGB565(dsc) moto_rgb565_fast_fill(dsc)
#define LV_DRAW_SW_COLOR_BLEND_TO_RGB565_WITH_MASK(dsc) moto_rgb565_fast_mask(dsc)

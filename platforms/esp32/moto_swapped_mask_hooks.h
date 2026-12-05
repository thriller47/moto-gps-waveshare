#pragma once
/* L3: forced include only in the pinned swapped fill implementation. */
#include "../../third_party/lvgl/src/draw/sw/blend/lv_draw_sw_blend_private.h"
lv_result_t moto_swapped_mask_fill(lv_draw_sw_blend_fill_dsc_t *dsc);
#define LV_DRAW_SW_COLOR_BLEND_TO_RGB565_SWAPPED_WITH_MASK(dsc) moto_swapped_mask_fill(dsc)

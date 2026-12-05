#pragma once
/* Forced include ONLY in the pinned LVGL callers, not the implementations.
 * All declarations are seen before defining the call-site aliases. */
#include "../../third_party/lvgl/src/draw/sw/lv_draw_sw.h"
#include "../../third_party/lvgl/src/draw/sw/lv_draw_sw_mask.h"
#include "../../third_party/lvgl/src/draw/sw/blend/lv_draw_sw_blend_to_rgb565.h"
#include "../../third_party/lvgl/src/draw/sw/blend/lv_draw_sw_blend_to_rgb565_swapped.h"

#ifdef __cplusplus
extern "C" {
#endif
void moto_profile_line(lv_draw_task_t *t, const lv_draw_line_dsc_t *dsc);
lv_draw_sw_mask_res_t moto_profile_mask(void *masks[], lv_opa_t *buf,
                                        int32_t x, int32_t y, int32_t len);
void moto_profile_rgb565(lv_draw_sw_blend_fill_dsc_t *dsc);
void moto_profile_rgb565_swapped(lv_draw_sw_blend_fill_dsc_t *dsc);
lv_draw_task_t *moto_profile_next_task(lv_layer_t *layer, lv_draw_task_t *prev,
                                      uint8_t unit_id);
#ifdef __cplusplus
}
#endif

#if defined(MOTO_PROFILE_DISPATCH_CALLS)
#define lv_draw_sw_line moto_profile_line
#define lv_draw_get_next_available_task moto_profile_next_task
#elif defined(MOTO_PROFILE_MASK_CALLS)
#define lv_draw_sw_mask_apply moto_profile_mask
#elif defined(MOTO_PROFILE_BLEND_CALLS)
#define lv_draw_sw_blend_color_to_rgb565 moto_profile_rgb565
#define lv_draw_sw_blend_color_to_rgb565_swapped moto_profile_rgb565_swapped
#endif

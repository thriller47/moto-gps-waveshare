#pragma once
#include "lvgl.h"
#include "../../../third_party/lvgl/src/draw/lv_draw_private.h"
#include "../../../third_party/lvgl/src/draw/sw/lv_draw_sw.h"
#include <algorithm>
#include <cstdint>
#include <cstring>

// Pinned LVGL 9.6 only. Do not edit the vendor dispatcher: it already
// schedules non-overlapping _real_area rectangles independently. The SW
// line renderer uses the saved clip_area for ALL writes (including caps).
// A gray-road band already has a conservative, non-overlapping clip; use
// that as the scheduling footprint rather than the uncut line bounds.
namespace moto_road_dependency {
static_assert(LVGL_VERSION_MAJOR == 9 && LVGL_VERSION_MINOR == 6 &&
              LVGL_VERSION_PATCH == 0, "Review private LVGL line task API on upgrade");

inline bool submit_band(lv_layer_t *layer, const lv_draw_line_dsc_t &line) {
#if LV_USE_DRAW_SW && !LV_DRAW_TRANSFORM_USE_MATRIX && !LV_USE_PARALLEL_DRAW_DEBUG && LV_USE_DRAW_SW_ASM == LV_DRAW_SW_ASM_NONE
    // Do not assume other draw units, custom blend handlers, intermediate
    // layers, transforms, debug overlays or task-added event callbacks honor
    // the same footprint. Keep those on the standard LVGL path.
    if(!layer || layer->parent != nullptr ||
       layer->color_format != LV_COLOR_FORMAT_RGB565 ||
       lv_draw_get_unit_count() != 1 ||
       lv_draw_sw_get_blend_handler(layer->color_format) != nullptr ||
       line.points != nullptr || line.base.drop_shadow_opa ||
       (line.base.obj && lv_obj_is_send_draw_task_events(line.base.obj)) ||
       line.width == 0 || line.opa <= LV_OPA_MIN) return false;

    const lv_area_t clip = layer->_clip_area;
    if(clip.x1 > clip.x2 || clip.y1 > clip.y2) return false;

    // Same integer conversion and width expansion as lv_draw_line in 9.6.
    // Keep 'area' original: other LVGL decisions may use that rectangle.
    const lv_area_t bounds{
        static_cast<int32_t>(std::min(line.p1.x, line.p2.x)) - static_cast<int32_t>(line.width),
        static_cast<int32_t>(std::min(line.p1.y, line.p2.y)) - static_cast<int32_t>(line.width),
        static_cast<int32_t>(std::max(line.p1.x, line.p2.x)) + static_cast<int32_t>(line.width),
        static_cast<int32_t>(std::max(line.p1.y, line.p2.y)) + static_cast<int32_t>(line.width)
    };

    // No dispatch occurs inside lv_draw_add_task. Set the dependency box
    // and descriptor BEFORE finalize publishes the task to a draw worker.
    lv_draw_task_t *task = lv_draw_add_task(layer, &bounds, LV_DRAW_TASK_TYPE_LINE);
    std::memcpy(task->draw_dsc, &line, sizeof(line));
    task->_real_area = clip;
    lv_draw_finalize_task_creation(layer, task);
    return true;
#else
    (void)layer;
    (void)line;
    return false;
#endif
}
} // namespace moto_road_dependency

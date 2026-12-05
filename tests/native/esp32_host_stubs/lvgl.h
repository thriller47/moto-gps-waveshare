#pragma once

typedef struct lv_display_t lv_display_t;

// Host bridge tests never instantiate an LVGL display or inspect pixel formats.
// This type-only stand-in lets them include the board interface without
// importing the hardware renderer or claiming to simulate its color formats.
typedef int lv_color_format_t;

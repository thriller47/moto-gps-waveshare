#ifndef LV_CONF_H
#define LV_CONF_H

/* Keep this file shared by WebAssembly and ESP32 builds. Platform-specific
 * drivers belong outside LVGL and outside the shared UI. */
/* LVGL 9.6: explicit native format; CO5300 byte swap stays in adapter. */
#define LV_COLOR_FORMAT_DEFAULT LV_COLOR_FORMAT_RGB565
/* Compatibility for adapter 0.6.4 and existing clipping code. */
#define LV_USE_PRIVATE_API 1
/* Older sdkconfig files set CONFIG_LV_ASSERT_HANDLER_INCLUDE="assert.h".
 * The 9.6 Kconfig bridge runs before this header and maps that to the
 * deprecated macro. No custom assert handler was installed: retain LVGL's
 * default handler, not the legacy include (even on incremental builds). */
#ifdef LV_ASSERT_HANDLER_INCLUDE
#undef LV_ASSERT_HANDLER_INCLUDE
#endif
/* Keep ESP32 LVGL and map-motion cadence aligned. The K3 experiment
 * changes only ESP32; native and WebAssembly retain their 25 ms refresh. */
#if defined(ESP_PLATFORM)
#define LV_DEF_REFR_PERIOD 16
#else
#define LV_DEF_REFR_PERIOD 25
#endif
#define LV_DPI_DEF 130

#define LV_USE_LOG 1
#define LV_LOG_LEVEL LV_LOG_LEVEL_WARN

/* ESP32 branch experiment only; every ESP component sees the same LVGL
 * ABI via the project-wide definition. Host and Web keep synchronous draw. */
#if defined(ESP_PLATFORM) && defined(MOTO_ESP_PARALLEL_DRAW)
#define LV_USE_OS LV_OS_FREERTOS
#define LV_DRAW_SW_DRAW_UNIT_CNT 2
#define LV_DRAW_THREAD_STACK_SIZE (8 * 1024)
/* The Espressif adapter already owns task notification slot 0 for wakeups.
 * LVGL draw synchronization must not consume those notifications. */
#define LV_USE_FREERTOS_TASK_NOTIFY 0
#else
#define LV_USE_OS LV_OS_NONE
#define LV_DRAW_SW_DRAW_UNIT_CNT 1
#endif
#define LV_USE_STDLIB_MALLOC LV_STDLIB_BUILTIN
/* Memory-placement A/B: only ESP initial internal pool changes.
 * Host/WASM keep 64 KiB. Board attaches the same 2 MiB PSRAM pool
 * after lv_init and before any display registration or refresh.
 * LVGL 9.6 still uses the deprecated expansion macro to size TLSF bins.
 * Do not replace LV_MEM_SIZE with the combined capacity: that would
 * allocate the entire pool in internal BSS.
 */
#if defined(ESP_PLATFORM) && defined(MOTO_ESP_LVGL_SINGLE_PSRAM)
#include <stddef.h>
#ifdef __cplusplus
extern "C" {
#endif
void *moto_lvgl_preallocated_pool(size_t bytes);
#ifdef __cplusplus
}
#endif
#ifdef LV_MEM_POOL_EXPAND_SIZE
#undef LV_MEM_POOL_EXPAND_SIZE
#endif
#ifdef LV_MEM_ADR
#undef LV_MEM_ADR
#endif
#define LV_MEM_ADR 0
#define LV_MEM_SIZE (2064U * 1024U)
#define LV_MEM_POOL_ALLOC(bytes) moto_lvgl_preallocated_pool(bytes)
#elif defined(ESP_PLATFORM) && defined(MOTO_ESP_LVGL_POOL_KIB)
#if MOTO_ESP_LVGL_POOL_KIB != 16 && MOTO_ESP_LVGL_POOL_KIB != 32 && MOTO_ESP_LVGL_POOL_KIB != 64
#error "Unsupported initial LVGL pool size"
#endif
#define LV_MEM_SIZE (MOTO_ESP_LVGL_POOL_KIB * 1024U)
#else
#define LV_MEM_SIZE (64U * 1024U)
#endif
#if !defined(ESP_PLATFORM) || !defined(MOTO_ESP_LVGL_SINGLE_PSRAM)
#define LV_MEM_POOL_EXPAND_SIZE (2U * 1024U * 1024U)
#endif
#define LV_USE_STDLIB_STRING LV_STDLIB_BUILTIN
#define LV_USE_STDLIB_SPRINTF LV_STDLIB_BUILTIN

#define LV_FONT_MONTSERRAT_16 1
#define LV_FONT_MONTSERRAT_20 1
#define LV_FONT_MONTSERRAT_28 1
#define LV_FONT_MONTSERRAT_48 1
#define LV_FONT_SOURCE_HAN_SANS_SC_16_CJK 0

#define LV_USE_ARC 1
#define LV_USE_ARCLABEL 1
#define LV_USE_LABEL 1
#define LV_USE_LINE 1
#define LV_USE_BUTTON 1
#define LV_USE_ANIMIMG 0
#define LV_USE_CANVAS 0
#define LV_USE_LOTTIE 0
#define LV_USE_THORVG 0
#define LV_USE_THORVG_INTERNAL 0
#define LV_USE_LZ4 0
#define LV_USE_LZ4_INTERNAL 0
#define LV_USE_GIF 0

#if defined(__EMSCRIPTEN__)
#define LV_USE_SDL 1
#define LV_SDL_AUTO_BACKEND 0
#define LV_SDL_BACKEND LV_SDL_BACKEND_SW
#define LV_SDL_INCLUDE_PATH <SDL2/SDL.h>
#else
#define LV_USE_SDL 0
#endif

#define LV_BUILD_EXAMPLES 0
#define LV_BUILD_DEMOS 0

#endif /* LV_CONF_H */

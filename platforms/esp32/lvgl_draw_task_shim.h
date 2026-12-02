#pragma once
/* Private forced include for the pinned LVGL src/osal/lv_freertos.c only.
 * Keep the upstream scheduler and thread lifecycle. The two renderer tasks
 * live until software reboot; static allocation also permits ordinary
 * vTaskDelete, unlike xTaskCreateWithCaps. No global xTaskCreate remapping. */
#include "sdkconfig.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/idf_additions.h"
#include "esp_attr.h"
#include "esp_log.h"
#include "esp_memory_utils.h"
#include <stdbool.h>
#include <string.h>

#ifndef MOTO_ESP_DRAW_STACK_INTERNAL
#define MOTO_ESP_DRAW_STACK_INTERNAL 0
#endif
#if !configSUPPORT_STATIC_ALLOCATION
#error "Parallel LVGL requires static FreeRTOS tasks"
#endif
#if !MOTO_ESP_DRAW_STACK_INTERNAL && (!CONFIG_FREERTOS_TASK_CREATE_ALLOW_EXT_MEM || !CONFIG_SPIRAM_ALLOW_BSS_SEG_EXTERNAL_MEMORY)
#error "PSRAM stack fallback requires external static task memory"
#endif
#if CONFIG_FREERTOS_NUMBER_OF_CORES != 2
#error "Parallel LVGL experiment requires both ESP32-S3 cores"
#endif

enum { MOTO_DRAW_WORKERS = 2, MOTO_DRAW_STACK_BYTES = 8192 };
#ifndef MOTO_ESP_DRAW0_FAIR_PRIORITY
#define MOTO_ESP_DRAW0_FAIR_PRIORITY 0
#endif
/* Match moto_ui_render's existing priority. Do not raise a worker if
 * upstream ever requests a lower priority. */
enum { MOTO_NAV_RENDER_PRIORITY = 2 };
_Static_assert(sizeof(StackType_t) == 1, "ESP-IDF stack sizes are bytes");

/* 16-byte alignment preserves Xtensa ABI and the stack top alignment.
 * The internal variant reserves the full 16 KiB at link time, not from
 * a fragmented runtime heap. Explicit DRAM placement, checked at boot.
 * The fallback retains the original external BSS placement. */
#if MOTO_ESP_DRAW_STACK_INTERNAL
DRAM_ATTR
#else
EXT_RAM_BSS_ATTR
#endif
__attribute__((aligned(16)))
static StackType_t moto_draw_stack[MOTO_DRAW_WORKERS][MOTO_DRAW_STACK_BYTES];
static StaticTask_t moto_draw_tcb[MOTO_DRAW_WORKERS];
static unsigned moto_draw_next_slot;

static inline BaseType_t moto_lvgl_create_task(TaskFunction_t entry,
    const char *name, configSTACK_DEPTH_TYPE depth, void *arg,
    UBaseType_t priority, TaskHandle_t *out) {
    if(name == NULL || strcmp(name, "swdraw") != 0)
        return xTaskCreate(entry, name, depth, arg, priority, out);
    if(moto_draw_next_slot >= MOTO_DRAW_WORKERS || depth != MOTO_DRAW_STACK_BYTES || out == NULL) {
        ESP_LOGE("LVGL_DRAW_WORKER", "unexpected draw worker count/stack: slot=%u depth=%u",
            moto_draw_next_slot, (unsigned)depth);
        return pdFAIL;
    }
    const unsigned slot = moto_draw_next_slot;
    const char *task_name = slot == 0 ? "swdraw0" : "swdraw1";
    const StackType_t *stack_first = &moto_draw_stack[slot][0];
    const StackType_t *stack_last = &moto_draw_stack[slot][MOTO_DRAW_STACK_BYTES - 1];
#if MOTO_ESP_DRAW_STACK_INTERNAL
    const bool placement_ok = esp_ptr_in_dram(stack_first) && esp_ptr_in_dram(stack_last);
#else
    const bool placement_ok = esp_ptr_external_ram(stack_first) && esp_ptr_external_ram(stack_last);
#endif
    if(!placement_ok) {
        ESP_LOGE("LVGL_DRAW_WORKER", "unexpected stack placement core=%u", slot);
        return pdFAIL;
    }
    const UBaseType_t worker_priority =
        (MOTO_ESP_DRAW0_FAIR_PRIORITY && slot == 0 && priority > MOTO_NAV_RENDER_PRIORITY)
        ? (UBaseType_t)MOTO_NAV_RENDER_PRIORITY : priority;
    *out = xTaskCreateStaticPinnedToCore(entry, task_name, depth, arg, worker_priority,
        moto_draw_stack[slot], &moto_draw_tcb[slot], (BaseType_t)slot);
    if(*out == NULL) {
        ESP_LOGE("LVGL_DRAW_WORKER", "create failed core=%u", slot);
        return pdFAIL;
    }
    ++moto_draw_next_slot;
#if MOTO_ESP_DRAW_STACK_INTERNAL
    ESP_LOGI("LVGL_DRAW_WORKER", "name=%s core=%u stack_internal_bytes=%u prio=%u requested_prio=%u",
        task_name, slot, (unsigned)depth, (unsigned)worker_priority, (unsigned)priority);
#else
    ESP_LOGI("LVGL_DRAW_WORKER", "name=%s core=%u stack_psram_bytes=%u prio=%u requested_prio=%u",
        task_name, slot, (unsigned)depth, (unsigned)worker_priority, (unsigned)priority);
#endif
    return pdPASS;
}

/* task.h has already been included; substitution is limited to this TU. */
#define xTaskCreate moto_lvgl_create_task

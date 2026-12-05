#pragma once
/* Forced include via moto_lcd_clock_probe.h, only in the IDF LCD SPI TU.
 * No ISR modifications. The original driver owns transaction descriptors,
 * CS continuation, queue recycling, and the final color callback. */
#include <inttypes.h>
#include <stdbool.h>
#include <string.h>
#include "driver/spi_master.h"
#include "esp_cpu.h"
#include "esp_heap_caps.h"
#include "esp_memory_utils.h"
#include "esp_system.h"
#include "esp_log.h"

enum { MOTO_STAGE_BYTES = 4096, MOTO_STAGE_SLOTS = 2 };
typedef struct {
    uint8_t *data;
    spi_transaction_t *owner;
} moto_stage_slot_t;
static moto_stage_slot_t moto_stage_slots[MOTO_STAGE_SLOTS];
static bool moto_stage_enabled;
static spi_host_device_t moto_stage_host;
static spi_device_handle_t moto_stage_device;
static unsigned moto_stage_pending, moto_stage_max_pending;
static uint64_t moto_stage_chunks, moto_stage_bytes, moto_stage_recycled;
static uint64_t moto_stage_copy_cycles, moto_stage_recycle_cycles;

static void __attribute__((noreturn)) moto_stage_fail(const char *where, esp_err_t err)
{
    ESP_LOGE("moto_lcd_stage", "L8E2_FAIL where=%s err=%s pending=%u; rebooting direct",
             where, esp_err_to_name(err), moto_stage_pending);
    /* One-shot benchmark token has already been consumed before panel init.
     * Do not release/reuse a buffer whose transaction did not return OK. */
    esp_restart();
}

esp_err_t moto_lcd_staging_begin(spi_host_device_t host)
{
    if (moto_stage_enabled) return ESP_ERR_INVALID_STATE;
    const uint32_t caps = MALLOC_CAP_INTERNAL | MALLOC_CAP_DMA | MALLOC_CAP_8BIT;
    for (unsigned i = 0; i < MOTO_STAGE_SLOTS; ++i) {
        moto_stage_slots[i].data = heap_caps_aligned_alloc(32, MOTO_STAGE_BYTES, caps);
        const uint8_t *p = moto_stage_slots[i].data;
        if (!p || !esp_ptr_internal(p) || !esp_ptr_dma_capable(p) ||
            !esp_ptr_internal(p + MOTO_STAGE_BYTES - 1) || ((uintptr_t)p & 31U)) {
            for (unsigned j = 0; j <= i; ++j) {
                heap_caps_free(moto_stage_slots[j].data);
                moto_stage_slots[j].data = NULL;
            }
            return ESP_ERR_NO_MEM;
        }
    }
    moto_stage_host = host;
    moto_stage_enabled = true;
    ESP_LOGI("moto_lcd_stage", "LCD_STAGING_READY slots=%u bytes_each=%u alignment=32 internal_dma_free=%u",
             (unsigned)MOTO_STAGE_SLOTS, (unsigned)MOTO_STAGE_BYTES,
             (unsigned)heap_caps_get_free_size(caps));
    return ESP_OK;
}

static void moto_lcd_staging_bind(spi_host_device_t host,
                                  const spi_device_interface_config_t *config,
                                  spi_device_handle_t device)
{
    if (!moto_stage_enabled || host != moto_stage_host) return;
    if (moto_stage_device || config->queue_size != MOTO_STAGE_SLOTS ||
        config->clock_speed_hz != 30000000) {
        moto_stage_fail("bind", ESP_ERR_INVALID_STATE);
    }
    moto_stage_device = device;
}

static esp_err_t moto_stage_max_len(spi_host_device_t host, size_t *bytes)
{
    esp_err_t err = spi_bus_get_max_transaction_len(host, bytes);
    if (err == ESP_OK && moto_stage_enabled && host == moto_stage_host) {
        if (!moto_stage_device || *bytes < MOTO_STAGE_BYTES)
            moto_stage_fail("max_len", ESP_ERR_INVALID_SIZE);
        *bytes = MOTO_STAGE_BYTES;
    }
    return err;
}

static TickType_t moto_stage_wait(TickType_t ticks)
{
    const TickType_t limit = pdMS_TO_TICKS(500);
    return ticks > limit ? limit : ticks;
}

static esp_err_t moto_stage_queue(spi_device_handle_t device,
                                 spi_transaction_t *trans, TickType_t ticks)
{
    if (!moto_stage_enabled || device != moto_stage_device)
        return spi_device_queue_trans(device, trans, ticks);
    if ((trans->length & 7U) || trans->length / 8U > MOTO_STAGE_BYTES ||
        trans->rx_buffer || trans->rxlength || (trans->flags & SPI_TRANS_USE_TXDATA))
        moto_stage_fail("color_descriptor", ESP_ERR_INVALID_ARG);
    moto_stage_slot_t *slot = NULL;
    for (unsigned i = 0; i < MOTO_STAGE_SLOTS; ++i) {
        if (moto_stage_slots[i].owner == trans)
            moto_stage_fail("duplicate_owner", ESP_ERR_INVALID_STATE);
        if (!moto_stage_slots[i].owner && !slot) slot = &moto_stage_slots[i];
    }
    if (!slot) moto_stage_fail("no_free_slot", ESP_ERR_INVALID_STATE);
    const size_t bytes = trans->length / 8U;
    if (bytes) {
        if (!trans->tx_buffer) moto_stage_fail("missing_color", ESP_ERR_INVALID_ARG);
        uint32_t start = esp_cpu_get_cycle_count();
        memcpy(slot->data, trans->tx_buffer, bytes);
        moto_stage_copy_cycles += (uint32_t)(esp_cpu_get_cycle_count() - start);
        trans->tx_buffer = slot->data;
        /* Never fall back to a hidden bounce allocation: alignment errors
         * are experimental failures. Preserve all QIO/CS/callback flags. */
        trans->flags &= ~SPI_TRANS_DMA_USE_PSRAM;
        trans->flags |= SPI_TRANS_DMA_BUFFER_ALIGN_MANUAL;
    }
    slot->owner = trans;
    esp_err_t err = spi_device_queue_trans(device, trans, moto_stage_wait(ticks));
    if (err != ESP_OK) moto_stage_fail("queue", err);
    ++moto_stage_chunks;
    moto_stage_bytes += bytes;
    ++moto_stage_pending;
    if (moto_stage_pending > moto_stage_max_pending)
        moto_stage_max_pending = moto_stage_pending;
    return err;
}

static esp_err_t moto_stage_recycle(spi_device_handle_t device,
                                   spi_transaction_t **trans, TickType_t ticks)
{
    if (!moto_stage_enabled || device != moto_stage_device)
        return spi_device_get_trans_result(device, trans, ticks);
    uint32_t start = esp_cpu_get_cycle_count();
    esp_err_t err = spi_device_get_trans_result(device, trans, moto_stage_wait(ticks));
    moto_stage_recycle_cycles += (uint32_t)(esp_cpu_get_cycle_count() - start);
    if (err != ESP_OK) moto_stage_fail("recycle", err);
    for (unsigned i = 0; i < MOTO_STAGE_SLOTS; ++i) {
        if (moto_stage_slots[i].owner && moto_stage_slots[i].owner == *trans) {
            if (!moto_stage_pending) moto_stage_fail("pending", ESP_ERR_INVALID_STATE);
            moto_stage_slots[i].owner = NULL;
            --moto_stage_pending;
            ++moto_stage_recycled;
            return err;
        }
    }
    moto_stage_fail("unknown_owner", ESP_ERR_INVALID_STATE);
}

/* Caller holds LVGL lock at benchmark boundary. Counters are cumulative;
 * pending is descriptor ownership, not a claim that DMA is still active. */
void moto_lcd_staging_phase(int previous, int next)
{
    if (!moto_stage_enabled) return;
    ESP_LOGI("moto_lcd_stage",
             "BENCH_STAGING phase=%d next=%d chunks=%" PRIu64 " bytes=%" PRIu64
             " recycled=%" PRIu64 " pending=%u max_pending=%u copy_cycles=%" PRIu64
             " recycle_cycles=%" PRIu64,
             previous, next, moto_stage_chunks, moto_stage_bytes,
             moto_stage_recycled, moto_stage_pending, moto_stage_max_pending,
             moto_stage_copy_cycles, moto_stage_recycle_cycles);
}

#define spi_bus_get_max_transaction_len moto_stage_max_len
#define spi_device_queue_trans moto_stage_queue
#define spi_device_get_trans_result moto_stage_recycle

/* L8E3: explicitly version-bound use of ESP-IDF private SPI/GDMA API.
 * No global register changes, no ISR hooks, no other channel modifications. */
#include "sdkconfig.h"
#include "esp_idf_version.h"
#include "esp_err.h"
#include "esp_log.h"
#include "driver/spi_master.h"
#include "esp_private/spi_common_internal.h"
#include "esp_private/gdma.h"

#if !CONFIG_IDF_TARGET_ESP32S3 || ESP_IDF_VERSION != ESP_IDF_VERSION_VAL(5, 5, 6)
#error "L8E3 private SPI/GDMA API requires ESP32-S3 and ESP-IDF 5.5.6; review before porting"
#endif
#if MOTO_ESP_GDMA_TX_PRIORITY != 5
#error "L8E3 expected experimental GDMA TX priority 5"
#endif

esp_err_t moto_lcd_gdma_raise_tx_priority(spi_host_device_t host)
{
    if (host != SPI2_HOST) {
        ESP_LOGE("moto_lcd_gdma", "L8E3 unexpected LCD host=%d", (int)host);
        return ESP_ERR_INVALID_ARG;
    }
    const spi_dma_ctx_t *ctx = spi_bus_get_dma_ctx(host);
    if (!ctx || !ctx->tx_dma_chan || !ctx->rx_dma_chan ||
        ctx->tx_dma_chan == ctx->rx_dma_chan) {
        ESP_LOGE("moto_lcd_gdma", "L8E3 invalid LCD DMA context");
        return ESP_ERR_INVALID_STATE;
    }
    int group = -1, channel = -1;
    esp_err_t result = gdma_get_group_channel_id(ctx->tx_dma_chan, &group, &channel);
    if (result == ESP_OK) {
        result = gdma_set_priority(ctx->tx_dma_chan, MOTO_ESP_GDMA_TX_PRIORITY);
    }
    ESP_LOGI("moto_lcd_gdma", "L8E3_GDMA active=1 host=%d group=%d channel=%d priority=%d result=%s",
             (int)host, group, channel, MOTO_ESP_GDMA_TX_PRIORITY, esp_err_to_name(result));
    return result;
}

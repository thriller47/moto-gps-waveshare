#pragma once
#include "driver/spi_master.h"
#include "esp_log.h"
#if defined(MOTO_ESP_LCD_STAGING)
#include "moto_lcd_staging_hooks.h"
#endif

/* Included only by the IDF LCD SPI panel IO TU, after the API declaration.
 * Never log per transaction or change the device configuration/result. */
static inline esp_err_t moto_lcd_clock_probe_add_device(
    spi_host_device_t host, const spi_device_interface_config_t *config,
    spi_device_handle_t *device)
{
    esp_err_t result = spi_bus_add_device(host, config, device);
    if (result == ESP_OK) {
#if defined(MOTO_ESP_LCD_STAGING)
        moto_lcd_staging_bind(host, config, *device);
#endif
        int actual_khz = 0;
        esp_err_t probe = spi_device_get_actual_freq(*device, &actual_khz);
        ESP_LOGI("moto_lcd_clock",
                 "LCD_SPI_CLOCK host=%d requested_hz=%d actual_khz=%d queue=%d result=%s",
                 (int)host, config->clock_speed_hz, actual_khz,
                 config->queue_size, esp_err_to_name(probe));
    }
    return result;
}
#define spi_bus_add_device moto_lcd_clock_probe_add_device

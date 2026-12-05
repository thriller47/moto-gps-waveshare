#pragma once
/* Forced include ONLY in IDF 5.5.6 spi_master.c. Preserve the declaration
 * and keep the forwarding wrapper in IRAM because the SPI TU has IRAM paths.
 * No global --wrap, and no replacement of the cache implementation. */
#include "esp_cache.h"

#ifdef __cplusplus
extern "C" {
#endif
esp_err_t moto_profile_spi_cache_msync(void *addr, size_t size, int flags);
#ifdef __cplusplus
}
#endif

#define esp_cache_msync moto_profile_spi_cache_msync

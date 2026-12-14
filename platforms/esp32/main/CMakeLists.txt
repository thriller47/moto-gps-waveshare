set(MOTO_REPOSITORY_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../..")
set(MOTO_SHARED_UI_SOURCE
    "${MOTO_REPOSITORY_ROOT}/shared/nav_ui/src/moto_nav_ui.cpp")
set(MOTO_SHARED_UI_FONT
    "${MOTO_REPOSITORY_ROOT}/shared/nav_ui/assets/moto_font_nav_16.c")
set(MOTO_SHARED_UI_INCLUDE
    "${MOTO_REPOSITORY_ROOT}/shared/nav_ui/include")
set(MOTO_SHARED_NAV_PRESENTER_SOURCE
    "${MOTO_REPOSITORY_ROOT}/shared/nav_presenter/src/moto_nav_presenter.cpp")
set(MOTO_SHARED_BLE_PROTOCOL_SOURCE
    "${MOTO_REPOSITORY_ROOT}/shared/ble_protocol/src/ble_protocol.cpp")

# Diagnostics use a bounded PSRAM ring, controlled from Android. The flash
# logger remains out of the firmware in ALL build configurations.

# The shared UI source is compiled directly into this ESP-IDF component. Do not
# copy it into platforms/esp32: Web and firmware must execute the same code.
set(moto_l4_ldfragments "")
if(MOTO_ESP_IRAM_SWAPPED_FILL)
    list(APPEND moto_l4_ldfragments "moto_iram_swapped_fill.lf")
endif()
if(MOTO_ESP_IRAM_LINE_SKEW)
    list(APPEND moto_l4_ldfragments "moto_iram_line_skew.lf")
endif()
idf_component_register(
    LDFRAGMENTS ${moto_l4_ldfragments}
    SRCS
        "app_main.cpp"
        "ble_nav_transport_nimble.cpp"
        "board_port_waveshare_1_75c.cpp"
        "motion_heading_sensor.cpp"
        "moto_diagnostics_ram.cpp"
        "moto_perf_telemetry.cpp"
        "phone_nav_bridge.cpp"
        "signal_audio_output.cpp"
        "signal_es8311_codec.cpp"
        "signal_radio_audio.cpp"
        "signal_audio_selftest.cpp"
        "signal_wifi.cpp"
        "signal_wifi_console.cpp"
        "signal_radio_stream.cpp"
        "signal_radio_ui.cpp"
        "${MOTO_SHARED_BLE_PROTOCOL_SOURCE}"
        "${MOTO_SHARED_NAV_PRESENTER_SOURCE}"
        "${MOTO_SHARED_UI_FONT}"
        "${MOTO_SHARED_UI_SOURCE}"
    INCLUDE_DIRS
        "."
        "${MOTO_REPOSITORY_ROOT}/shared"
        "${MOTO_REPOSITORY_ROOT}/shared/ble_protocol/include"
        "${MOTO_REPOSITORY_ROOT}/shared/nav_presenter/include"
        "${MOTO_SHARED_UI_INCLUDE}"
    REQUIRES
        esp_timer
        esp_mm
        esp_driver_gpio
        esp_driver_i2c
        esp_driver_i2s
        esp_driver_spi
        esp_codec_dev
        esp_audio_codec
        esp_http_client
        esp-tls
        esp_wifi
        esp_event
        esp_netif
        esp_hw_support
        freertos
        log
        lvgl
        esp_lcd_co5300
        nvs_flash
        spi_flash
        bt
        esp32_s3_touch_amoled_1_75c
)

# Do not define or link the old flash logger, even in debug builds.

target_compile_features(${COMPONENT_LIB} PUBLIC cxx_std_17)
target_compile_options(${COMPONENT_LIB} PRIVATE
    -Wall
    -Wextra
    # Vendor LVGL adapter headers use partial aggregate initializers that
    # ESP-IDF 6.1's compiler warns about. Keep the warning visible but nonfatal.
    $<$<COMPILE_LANGUAGE:CXX>:-Wno-error=missing-field-initializers>
    # ESP-IDF 6.1 uses GCC #include_next in esp_libc/assert.h.
    # -Wpedantic flags that SDK header and becomes fatal with -Werror.
    # Retain -Wall/-Wextra without enforcing pedantic on vendor headers.
    $<$<COMPILE_LANGUAGE:CXX>:-fno-exceptions>
    $<$<COMPILE_LANGUAGE:CXX>:-fno-rtti>
)

# Integrated GPS / radio boot: GPS starts on cold boot; the RADIO/GPS touch
# buttons select the alternate isolated mode through software restart.
# The radio-only lab boot is preserved as an explicit opt-in fallback.
option(MOTO_SIGNAL_MODE_SWITCH "Enable isolated GPS/radio mode switching with controlled restart" ON)
option(MOTO_SIGNAL_WIFI_LAB_BOOT "Boot into radio Wi-Fi lab console instead of GPS UI" OFF)
if(MOTO_SIGNAL_MODE_SWITCH)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_SIGNAL_MODE_SWITCH=1 MOTO_SIGNAL_WIFI_LAB_BOOT=1 MOTO_SIGNAL_RADIO_TOUCH_UI=1)
endif()
# Touch radio UI is enabled automatically when switching modes.
# This option still applies to isolated radio-lab builds.
option(MOTO_SIGNAL_RADIO_TOUCH_UI "Start radio touch UI in lab mode" OFF)
if(MOTO_SIGNAL_RADIO_TOUCH_UI AND MOTO_SIGNAL_WIFI_LAB_BOOT AND NOT MOTO_SIGNAL_MODE_SWITCH)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_SIGNAL_RADIO_TOUCH_UI=1)
endif()
if(MOTO_SIGNAL_WIFI_LAB_BOOT AND NOT MOTO_SIGNAL_MODE_SWITCH)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_SIGNAL_WIFI_LAB_BOOT=1)
endif()

# Experimental navigation rendering for the ESP32 test branch. These are
# Enabled by default after 12 Nov 2026 hardware validation on the test branch.
# Keep curve zoom and subpixel geometry consistent between local and CI images.
option(MOTO_ESP_CURVE_ZOOM_EXPERIMENT
    "Opt in to the simulator's hairpin zoom on ESP32" ON)
option(MOTO_ESP_SUBPIXEL_EXPERIMENT
    "Opt in to float subpixel route/context vertices on ESP32" ON)
if(MOTO_ESP_CURVE_ZOOM_EXPERIMENT)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_CURVE_ZOOM_EXPERIMENT=1)
endif()
if(MOTO_ESP_SUBPIXEL_EXPERIMENT)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_SUBPIXEL_EXPERIMENT=1)
endif()

# Validated swept-tile redraw: now enabled on valhalla as well as test images.
option(MOTO_ESP_MAP_DIRTY_TILES_EXPERIMENT
    "Use conservative 4x4 swept tile invalidation for map motion" ON)
if(MOTO_ESP_MAP_DIRTY_TILES_EXPERIMENT)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_MAP_DIRTY_TILES_EXPERIMENT=1)
endif()

# Reversible road geometry preparation experiment. Keep the same LVGL
# rasterizer, RDP tolerance, clipping, banding, antialias and draw ordering.
# New option name intentionally ignores the old cached ON setting in local
# build/CMakeCache.txt. Hardware A/B showed no benefit from the cache.
option(MOTO_ESP_ROAD_CACHE_RETEST
    "Retest prepared gray-road segment cache" OFF)
if(NOT MOTO_ESP_ROAD_CACHE_RETEST)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_ROAD_CACHE_DISABLED=1)
endif()

# MOTO_DISPLAY_CONSOLIDATED_DEFAULTS: validated L2/L4A/L8B candidate.
# Explicit OFF remains available for rollback and profiler A/B.
option(MOTO_ESP_ROUND_ROAD_CULL "Cull gray segments wholly outside padded round panel" ON)
if(MOTO_ESP_ROUND_ROAD_CULL)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_ROUND_ROAD_CULL=1)
endif()

# Isolate adaptive gray-road band sizing from the other experiments.
option(MOTO_ESP_ADAPTIVE_ROAD_BANDS
    "Choose 32/64/96px diagonal gray-road bands using a cost heuristic" ON)
if(MOTO_ESP_ADAPTIVE_ROAD_BANDS)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_ADAPTIVE_ROAD_BANDS=1)
endif()

# Narrow ONLY the scheduling footprint of clipped gray-road band tasks.
# Retain the original LVGL line descriptor and pixel clip.
option(MOTO_ESP_ROAD_DEPENDENCY_CLIP
    "Use the actual clip for gray-road band task dependencies" ON)
if(MOTO_ESP_ROAD_DEPENDENCY_CLIP AND MOTO_ESP_PARALLEL_DRAW AND NOT MOTO_ESP_RGB565_FAST_BLEND_RETEST)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_ROAD_DEPENDENCY_CLIP=1)
endif()

# Memory-placement A/B step 3: only the adapter's LVGL dispatcher task.
option(MOTO_ESP_LVGL_DISPATCHER_INTERNAL
    "Place the LVGL adapter worker stack in internal SRAM" ON)
if(MOTO_ESP_LVGL_DISPATCHER_INTERNAL)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_LVGL_DISPATCHER_INTERNAL=1)
endif()

# SRAM24 regressed on hardware. New cache key ignores the old cached SRAM24.
# Retain the same-size control and internal mode for optional retests.
set(MOTO_ESP_DRAW_BUFFER_RETEST_MODE "PSRAM320" CACHE STRING "Draw buffer experiment (SRAM24, PSRAM24, PSRAM120, PSRAM240, PSRAM320, PSRAM466)")
set_property(CACHE MOTO_ESP_DRAW_BUFFER_RETEST_MODE PROPERTY STRINGS SRAM24 PSRAM24 PSRAM120 PSRAM240 PSRAM320 PSRAM466)
if(MOTO_ESP_DRAW_BUFFER_RETEST_MODE STREQUAL "SRAM24")
    set(moto_draw_buffer_rows 24)
    set(moto_draw_buffer_psram 0)
elseif(MOTO_ESP_DRAW_BUFFER_RETEST_MODE STREQUAL "PSRAM24")
    set(moto_draw_buffer_rows 24)
    set(moto_draw_buffer_psram 1)
elseif(MOTO_ESP_DRAW_BUFFER_RETEST_MODE STREQUAL "PSRAM120")
    set(moto_draw_buffer_rows 120)
    set(moto_draw_buffer_psram 1)
elseif(MOTO_ESP_DRAW_BUFFER_RETEST_MODE MATCHES "^PSRAM(240|320|466)$")
    set(moto_draw_buffer_rows ${CMAKE_MATCH_1})
    set(moto_draw_buffer_psram 1)
else()
    message(FATAL_ERROR "MOTO_ESP_DRAW_BUFFER_RETEST_MODE must be SRAM24, PSRAM24, PSRAM120, PSRAM240, PSRAM320 or PSRAM466")
endif()
target_compile_definitions(${COMPONENT_LIB} PRIVATE
    MOTO_ESP_DRAW_BUFFER_ROWS=${moto_draw_buffer_rows}
    MOTO_ESP_DRAW_BUFFER_PSRAM=${moto_draw_buffer_psram})
message(STATUS "Moto LCD draw buffer mode: ${MOTO_ESP_DRAW_BUFFER_RETEST_MODE}")

# Isolated queue A/B. The BSP setting is retained for compatibility; only
# our hidden-panel SPI IO uses this override. Default stays road-tested 10.
set(MOTO_ESP_LCD_QUEUE_DEPTH "10" CACHE STRING "CO5300 transaction queue experiment (1 or 10)")
set_property(CACHE MOTO_ESP_LCD_QUEUE_DEPTH PROPERTY STRINGS 1 10)
if(NOT MOTO_ESP_LCD_QUEUE_DEPTH MATCHES "^(1|10)$")
    message(FATAL_ERROR "MOTO_ESP_LCD_QUEUE_DEPTH must be 1 or 10")
endif()
target_compile_definitions(${COMPONENT_LIB} PRIVATE
    MOTO_ESP_LCD_QUEUE_DEPTH=${MOTO_ESP_LCD_QUEUE_DEPTH})
message(STATUS "Moto LCD transaction queue: ${MOTO_ESP_LCD_QUEUE_DEPTH}")

# Physical SPI clock override for controlled A/B without changing BLE tokens.
# 0 preserves the runtime profile clock; 40 forces the upstream request.
set(MOTO_ESP_LCD_CLOCK_OVERRIDE "0" CACHE STRING "Experimental LCD QSPI clock override (0 or 40 MHz)")
set_property(CACHE MOTO_ESP_LCD_CLOCK_OVERRIDE PROPERTY STRINGS 0 40)
if(NOT MOTO_ESP_LCD_CLOCK_OVERRIDE MATCHES "^(0|40)$")
    message(FATAL_ERROR "MOTO_ESP_LCD_CLOCK_OVERRIDE must be 0 or 40")
endif()
target_compile_definitions(${COMPONENT_LIB} PRIVATE
    MOTO_ESP_LCD_CLOCK_OVERRIDE=${MOTO_ESP_LCD_CLOCK_OVERRIDE})
message(STATUS "Moto LCD clock override MHz (0=profile): ${MOTO_ESP_LCD_CLOCK_OVERRIDE}")

# Isolated complex-scene A/B; preserve the original grid and reference drawing.
set(MOTO_ESP_BENCH_SCENE "GRID" CACHE STRING "Benchmark scene (GRID, DENSE or private REPLAY)")
set_property(CACHE MOTO_ESP_BENCH_SCENE PROPERTY STRINGS GRID DENSE REPLAY)
if(NOT MOTO_ESP_BENCH_SCENE MATCHES "^(GRID|DENSE|REPLAY)$")
    message(FATAL_ERROR "MOTO_ESP_BENCH_SCENE must be GRID, DENSE or REPLAY")
endif()
if(MOTO_ESP_BENCH_SCENE STREQUAL "DENSE")
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_BENCH_DENSE=1)
elseif(MOTO_ESP_BENCH_SCENE STREQUAL "REPLAY")
    if(NOT EXISTS "${CMAKE_BINARY_DIR}/moto_replay.generated.hpp")
        message(FATAL_ERROR "Missing private replay fixture. Use moto-esp32 -BenchScene Replay -ReplayFile <ZIP or JSONL>.")
    endif()
    target_include_directories(${COMPONENT_LIB} PRIVATE "${CMAKE_BINARY_DIR}")
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_BENCH_REPLAY=1)
endif()
message(STATUS "Moto benchmark scene: ${MOTO_ESP_BENCH_SCENE}")

# J: select byte order for GPS display initialization, before first refresh.
# AUTO promotes the validated I format only on the tested build profile.
# New cache key intentionally ignores the historical replay-only option.
set(MOTO_ESP_SWAPPED_RGB565 "ON" CACHE STRING "GPS display RGB565 byte order (AUTO, ON or OFF)")
set_property(CACHE MOTO_ESP_SWAPPED_RGB565 PROPERTY STRINGS AUTO ON OFF)
if(NOT MOTO_ESP_SWAPPED_RGB565 MATCHES "^(AUTO|ON|OFF)$")
    message(FATAL_ERROR "MOTO_ESP_SWAPPED_RGB565 must be AUTO, ON or OFF")
endif()
# L8D: only the L8B single-pool configuration may retest swapped QSPI40.
# The later L8B guard still requires every L6 O2 setting.
# Keep the known failing clock override out of the candidate.
if(NOT MOTO_ESP_LCD_CLOCK_OVERRIDE STREQUAL "0")
    message(FATAL_ERROR "Consolidated display requires QSPI30 build override0; use display-render-l for historical clock trials")
endif()
set(moto_l8d_clock OFF)
if(MOTO_ESP_LVGL_SINGLE_PSRAM AND MOTO_ESP_LCD_CLOCK_OVERRIDE STREQUAL "40")
    if(NOT MOTO_ESP_SWAPPED_RGB565 STREQUAL "ON")
        message(FATAL_ERROR "L8D requires explicit SwappedRGB565 ON")
    endif()
    set(moto_l8d_clock ON)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_L8D_QSPI40=1)
    message(STATUS "L8D: QSPI40 only for automatic TE-OFF dual-core benchmark; normal boot QSPI30")
endif()
set(moto_swapped_supported ON)
# RasterProfile supports both byte orders (L1); keep all other J guards.
if(MOTO_ESP_RGB565_FAST_BLEND_RETEST
   OR NOT MOTO_ESP_DRAW_BUFFER_RETEST_MODE STREQUAL "PSRAM320"
   OR NOT MOTO_ESP_LCD_QUEUE_DEPTH STREQUAL "10"
   OR (NOT MOTO_ESP_LCD_CLOCK_OVERRIDE STREQUAL "0" AND NOT moto_l8d_clock))
    set(moto_swapped_supported OFF)
endif()
set(moto_swapped_enabled OFF)
if(MOTO_ESP_SWAPPED_RGB565 STREQUAL "ON" AND NOT moto_swapped_supported)
    message(FATAL_ERROR "Swapped RGB565 requires reference blend, PSRAM320, queue10 and QSPI30 (except isolated L8D)")
elseif(NOT MOTO_ESP_SWAPPED_RGB565 STREQUAL "OFF" AND moto_swapped_supported)
    set(moto_swapped_enabled ON)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_SWAPPED_RGB565=1)
endif()
if(MOTO_ESP_SWAPPED_MASK16 AND (NOT moto_swapped_enabled OR MOTO_ESP_ROUND_ROAD_CULL OR NOT MOTO_ESP_PARALLEL_DRAW))
    message(FATAL_ERROR "L3 requires swapped RGB565, parallel draw and RoundRoadCull OFF")
endif()
# L6 explicitly permits the two measured candidates together. All other
# L4A requirements (including masks, original blend and profiler guards
# in top-level CMake) remain unchanged.
if(MOTO_ESP_IRAM_SWAPPED_FILL AND (NOT moto_swapped_enabled OR NOT MOTO_ESP_PARALLEL_DRAW))
    message(FATAL_ERROR "L4A/L6 requires swapped RGB565 and parallel draw")
endif()
if(MOTO_ESP_IRAM_SWAPPED_FILL AND MOTO_ESP_ROUND_ROAD_CULL)
    message(STATUS "Moto L6: combined round-road culling + IRAM swapped fill")
endif()
if(MOTO_ESP_IRAM_LINE_SKEW AND (NOT moto_swapped_enabled OR MOTO_ESP_ROUND_ROAD_CULL OR NOT MOTO_ESP_PARALLEL_DRAW))
    message(FATAL_ERROR "L4B requires swapped RGB565, parallel draw and RoundRoadCull OFF")
endif()
# MOTO_ESP_SWAPPED_MASK16 is defined in the top-level CMake for L3.
message(STATUS "Moto GPS RGB565 swapped: ${MOTO_ESP_SWAPPED_RGB565} (build enabled=${moto_swapped_enabled}; runtime profile checked at boot)")
if(MOTO_ESP_RASTER_PROFILE)
    target_sources(${COMPONENT_LIB} PRIVATE "moto_raster_profile.cpp")
endif()
if(MOTO_ESP_FLUSH_PROFILE)
    target_sources(${COMPONENT_LIB} PRIVATE "moto_flush_profile.cpp")
endif()

# Independent of the map's dirty tile policy and the QSPI buffer height.
# LVGL defaults to one internal tile per software draw worker. Test a
# single tile to avoid duplicating road callbacks across horizontal bands.
set(MOTO_ESP_LVGL_DRAW_TILES "1" CACHE STRING "LVGL internal draw tiles (1 or 2)")
set_property(CACHE MOTO_ESP_LVGL_DRAW_TILES PROPERTY STRINGS 1 2)
if(NOT MOTO_ESP_LVGL_DRAW_TILES MATCHES "^[12]$")
    message(FATAL_ERROR "MOTO_ESP_LVGL_DRAW_TILES must be 1 or 2")
endif()
# L5A: isolate LVGL's own tile partition from prior L experiments.
# Default 1 is unchanged; two workers, road bands, priorities and buffers
# remain the same. Profilers can be revisited in a separate experiment.
if(MOTO_ESP_LVGL_DRAW_TILES STREQUAL "2")
    if(NOT MOTO_ESP_PARALLEL_DRAW OR NOT moto_swapped_enabled
       OR MOTO_ESP_ROUND_ROAD_CULL OR MOTO_ESP_SWAPPED_MASK16
       OR MOTO_ESP_IRAM_SWAPPED_FILL OR MOTO_ESP_IRAM_LINE_SKEW
       OR MOTO_ESP_RASTER_PROFILE OR MOTO_ESP_FLUSH_PROFILE
       OR MOTO_ESP_RGB565_FAST_BLEND_RETEST)
        message(FATAL_ERROR "L5A Tile2 requires the K3 swapped parallel reference; disable L2/L3/L4 and profilers")
    endif()
endif()
target_compile_definitions(${COMPONENT_LIB} PRIVATE
    MOTO_ESP_LVGL_DRAW_TILES=${MOTO_ESP_LVGL_DRAW_TILES})
message(STATUS "Moto LVGL internal draw tiles: ${MOTO_ESP_LVGL_DRAW_TILES}")

# L5B: change only the NAV producer's pinned core in the dual-core profile.
# Preserve priority 2, the stack, renderer lifecycle and unpinned fallback.
set(MOTO_ESP_NAV_PRODUCER_CORE "0" CACHE STRING "NAV producer core in dual-core profile (0 or 1)")
set_property(CACHE MOTO_ESP_NAV_PRODUCER_CORE PROPERTY STRINGS 0 1)
if(NOT MOTO_ESP_NAV_PRODUCER_CORE MATCHES "^[01]$")
    message(FATAL_ERROR "MOTO_ESP_NAV_PRODUCER_CORE must be 0 or 1")
endif()
if(MOTO_ESP_NAV_PRODUCER_CORE STREQUAL "1")
    if(NOT MOTO_ESP_PARALLEL_DRAW OR NOT moto_swapped_enabled
       OR NOT MOTO_ESP_LVGL_DRAW_TILES STREQUAL "1"
       OR MOTO_ESP_ROUND_ROAD_CULL OR MOTO_ESP_SWAPPED_MASK16
       OR MOTO_ESP_IRAM_SWAPPED_FILL OR MOTO_ESP_IRAM_LINE_SKEW
       OR MOTO_ESP_RASTER_PROFILE OR MOTO_ESP_FLUSH_PROFILE
       OR MOTO_ESP_RGB565_FAST_BLEND_RETEST)
        message(FATAL_ERROR "L5B requires the Tile1 swapped parallel reference; disable L2/L3/L4 and profilers")
    endif()
endif()
target_compile_definitions(${COMPONENT_LIB} PRIVATE
    MOTO_ESP_NAV_PRODUCER_CORE=${MOTO_ESP_NAV_PRODUCER_CORE})
message(STATUS "Moto NAV producer core (dual-core profile): ${MOTO_ESP_NAV_PRODUCER_CORE}")

# L5C uses the pre-existing OSAL shim's original worker priority, not a
# new scheduling algorithm. Disallow stacking with other experiments.
if(NOT MOTO_ESP_DRAW0_FAIR_PRIORITY)
    if(NOT MOTO_ESP_PARALLEL_DRAW OR NOT moto_swapped_enabled
       OR NOT MOTO_ESP_LVGL_DRAW_TILES STREQUAL "1"
       OR NOT MOTO_ESP_NAV_PRODUCER_CORE STREQUAL "0"
       OR MOTO_ESP_ROUND_ROAD_CULL OR MOTO_ESP_SWAPPED_MASK16
       OR MOTO_ESP_IRAM_SWAPPED_FILL OR MOTO_ESP_IRAM_LINE_SKEW
       OR MOTO_ESP_RASTER_PROFILE OR MOTO_ESP_FLUSH_PROFILE
       OR MOTO_ESP_RGB565_FAST_BLEND_RETEST)
        message(FATAL_ERROR "L5C requires Tile1, NavCore 0, original swapped parallel draw and L2/L3/L4/profilers OFF")
    endif()
endif()

# L8B isolates placement with the measured L6 O2 configuration.
if(MOTO_ESP_LVGL_SINGLE_PSRAM)
    if(NOT MOTO_ESP_LVGL_OPT STREQUAL "O2"
       OR NOT moto_swapped_enabled OR NOT MOTO_ESP_PARALLEL_DRAW
       OR NOT MOTO_ESP_ROUND_ROAD_CULL OR NOT MOTO_ESP_IRAM_SWAPPED_FILL
       OR NOT MOTO_ESP_IRAM_MASKS OR NOT MOTO_ESP_DRAW0_FAIR_PRIORITY
       OR NOT MOTO_ESP_LVGL_DRAW_TILES STREQUAL "1"
       OR NOT MOTO_ESP_NAV_PRODUCER_CORE STREQUAL "0"
       OR MOTO_ESP_IRAM_LINE_SKEW OR MOTO_ESP_SWAPPED_MASK16
       OR MOTO_ESP_RGB565_FAST_BLEND_RETEST
       OR MOTO_ESP_RASTER_PROFILE OR MOTO_ESP_FLUSH_PROFILE)
        message(FATAL_ERROR "L8B requires the complete L6 O2 reference configuration")
    endif()
endif()

# L8E2 first proves staging at the existing clock, not a new QSPI40 trial.
if(MOTO_ESP_LCD_STAGING)
    if(NOT MOTO_ESP_LVGL_SINGLE_PSRAM
       OR NOT MOTO_ESP_LCD_CLOCK_OVERRIDE STREQUAL "0"
       OR NOT MOTO_ESP_SWAPPED_RGB565 STREQUAL "ON"
       OR NOT MOTO_ESP_LCD_QUEUE_DEPTH STREQUAL "10")
        message(FATAL_ERROR "L8E2 requires L8B, QSPI30, explicit swapped ON and baseline queue10")
    endif()
    message(STATUS "L8E2: automatic TE-OFF benchmark only, 2 x 4096B SRAM, staged queue2; normal boot direct queue10")
endif()

# L8E3: raise only the initialized LCD SPI bus TX GDMA channel priority.
# Private IDF API isolated in a C translation unit, version checked there.
set(MOTO_ESP_GDMA_TX_PRIORITY "0" CACHE STRING "L8E3 LCD GDMA TX priority (0 or 5)")
set_property(CACHE MOTO_ESP_GDMA_TX_PRIORITY PROPERTY STRINGS 0 5)
if(NOT MOTO_ESP_GDMA_TX_PRIORITY MATCHES "^(0|5)$")
    message(FATAL_ERROR "MOTO_ESP_GDMA_TX_PRIORITY must be 0 or 5")
endif()
if(NOT MOTO_ESP_GDMA_TX_PRIORITY STREQUAL "0")
    if(NOT MOTO_ESP_LVGL_SINGLE_PSRAM
       OR MOTO_ESP_LCD_STAGING
       OR (NOT MOTO_ESP_LCD_CLOCK_OVERRIDE STREQUAL "0" AND NOT moto_l8d_clock)
       OR NOT MOTO_ESP_SWAPPED_RGB565 STREQUAL "ON"
       OR NOT MOTO_ESP_LCD_QUEUE_DEPTH STREQUAL "10")
        message(FATAL_ERROR "L8E3 requires L8B direct DMA, QSPI30 (or isolated L8E4 QSPI40), swapped ON and queue10")
    endif()
    target_sources(${COMPONENT_LIB} PRIVATE "moto_lcd_gdma_priority.c")
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_GDMA_TX_PRIORITY=5)
    message(STATUS "L8E3: LCD GDMA TX priority 5 only during automatic TE-OFF benchmark")
    if(moto_l8d_clock)
        target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_L8E4_QSPI40=1)
        message(STATUS "L8E4: QSPI40 plus LCD GDMA TX priority5 only in automatic benchmark")
    endif()
endif()

# L8E5: disarm only GPIO13 after the stable TE startup probe.
# Keep the original ISR service, touch handler, semaphore and callbacks.
option(MOTO_ESP_TE_IRQ_DISARM "L8E5 disable TE GPIO IRQ after stable probe in automatic benchmark" ON)
if(MOTO_ESP_TE_IRQ_DISARM)
    if(NOT MOTO_ESP_LVGL_SINGLE_PSRAM
       OR MOTO_ESP_LCD_STAGING
       OR NOT MOTO_ESP_GDMA_TX_PRIORITY STREQUAL "0"
       OR NOT MOTO_ESP_LCD_CLOCK_OVERRIDE STREQUAL "0"
       OR NOT MOTO_ESP_SWAPPED_RGB565 STREQUAL "ON"
       OR NOT MOTO_ESP_LCD_QUEUE_DEPTH STREQUAL "10")
        message(FATAL_ERROR "L8E5 requires L8B direct DMA, QSPI30, GDMA default, swapped ON and queue10")
    endif()
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_TE_IRQ_DISARM=1)
    message(STATUS "L8E5: disarm only TE GPIO after stable probe, automatic TE-OFF non-paced benchmark")
endif()

# L8E6: independent diagnostics and GPIO initialization ownership.
option(MOTO_ESP_LOCK_DIAG "L8E6A log failed board LVGL lock acquisitions" ON)
option(MOTO_ESP_GPIO_ISR_REUSE "L8E6B register TE after the touch-owned ISR service" ON)
if(MOTO_ESP_LOCK_DIAG)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_LOCK_DIAG=1)
    message(STATUS "L8E6A: board LVGL lock failure attribution enabled")
endif()
if(MOTO_ESP_GPIO_ISR_REUSE)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_GPIO_ISR_REUSE=1)
    message(STATUS "L8E6B: touch first, reuse GPIO ISR service for TE")
endif()

# Fail closed on rejected alternatives even if an old build cache requested
# them. Other diagnostic rollback modes are still explicitly selectable.
if(NOT MOTO_ESP_GDMA_TX_PRIORITY STREQUAL "0"
   OR NOT MOTO_ESP_LVGL_DRAW_TILES STREQUAL "1"
   OR NOT MOTO_ESP_NAV_PRODUCER_CORE STREQUAL "0")
    message(FATAL_ERROR "Rejected L experiment: use display-render-l for historical A/B")
endif()

# L7A is deliberately based on the measured L6 combination.
if(MOTO_ESP_LVGL_OPT STREQUAL "O3")
    if(NOT moto_swapped_enabled OR NOT MOTO_ESP_PARALLEL_DRAW
       OR NOT MOTO_ESP_ROUND_ROAD_CULL OR NOT MOTO_ESP_IRAM_SWAPPED_FILL
       OR NOT MOTO_ESP_IRAM_MASKS OR NOT MOTO_ESP_DRAW0_FAIR_PRIORITY
       OR NOT MOTO_ESP_LVGL_DRAW_TILES STREQUAL "1"
       OR NOT MOTO_ESP_NAV_PRODUCER_CORE STREQUAL "0"
       OR NOT MOTO_ESP_LVGL_POOL_KIB STREQUAL "16"
       OR MOTO_ESP_IRAM_LINE_SKEW OR MOTO_ESP_SWAPPED_MASK16
       OR MOTO_ESP_RGB565_FAST_BLEND_RETEST
       OR MOTO_ESP_RASTER_PROFILE OR MOTO_ESP_FLUSH_PROFILE)
        message(FATAL_ERROR "L7A requires the complete L6 reference configuration")
    endif()
endif()

# Keep 5s FreeRTOS runtime telemetry enabled for the upcoming LVGL tuning.
# Requires sdkconfig.perf.defaults in addition to sdkconfig.defaults.
option(MOTO_ESP_PERF_TELEMETRY_EXPERIMENT
    "Enable optional serial CPU0/CPU1 and per-task runtime logger" ON)
if(MOTO_ESP_PERF_TELEMETRY_EXPERIMENT)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_PERF_TELEMETRY_EXPERIMENT=1)
endif()

# Reversible on-road experiment: conservative turn-aware POSITION prediction.
# Road-tested 19 November 2026: enabled by default after integration.
# The previous predictor is retained with -DMOTO_ESP_TURN_ASSIST_EXPERIMENT=OFF.
# The QMI8658 yaw fusion and absolute phone course are NOT modified.
option(MOTO_ESP_TURN_ASSIST_EXPERIMENT
    "Enable road-tested curve-aware position predictor (reversible)" ON)
if(MOTO_ESP_TURN_ASSIST_EXPERIMENT)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE
        MOTO_ESP_TURN_ASSIST_EXPERIMENT=1)
endif()

# Verified speaker test (Waveshare BSP); only used in GPS-integrated builds.
option(MOTO_SIGNAL_AUDIO_BOOT_TEST "Run one-shot speaker test with GPS UI" OFF)
if(MOTO_SIGNAL_AUDIO_BOOT_TEST AND NOT MOTO_SIGNAL_WIFI_LAB_BOOT)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_SIGNAL_AUDIO_BOOT_TEST=1)
endif()

# Opt-in transport-only experiment. Display remains legacy, even if a
# phone sends valid RenderScene/Camera. No 2.5D or clock changes.
option(MOTO_ESP_RENDER_SHADOW "Receive experimental render V1 shadow stream" OFF)
option(MOTO_ESP_REPLAY_ONLY "Bench-only reconstructed local projection without legacy oracle" OFF)
option(MOTO_ESP_REPLAY_PROTECTED "Bench-only qualified offload with periodic parity and legacy fallback" OFF)
option(MOTO_ESP_LIVE_PROTECTED "Experimental live qualified offload, explicit firmware opt-in" OFF)
if(MOTO_ESP_LIVE_PROTECTED)
    if(NOT MOTO_ESP_RENDER_SHADOW OR MOTO_ESP_BENCH_SCENE STREQUAL "REPLAY" OR MOTO_ESP_REPLAY_ONLY OR MOTO_ESP_REPLAY_PROTECTED)
        message(FATAL_ERROR "LiveProtected requires RenderShadow and cannot be combined with replay")
    endif()
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_LIVE_PROTECTED=1)
    message(STATUS "Moto LiveProtected: EXPERIMENTAL, bit20 stream, audit 500ms, bounded 2D only")
endif()
if(MOTO_ESP_REPLAY_PROTECTED)
    if(MOTO_ESP_REPLAY_ONLY OR NOT MOTO_ESP_RENDER_SHADOW OR NOT MOTO_ESP_BENCH_SCENE STREQUAL "REPLAY")
        message(FATAL_ERROR "ReplayProtected requires RenderShadow and private REPLAY benchmark, without ReplayOnly")
    endif()
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_REPLAY_PROTECTED=1)
    message(STATUS "Moto ReplayProtected: BENCH ONLY, audit every 500ms/new geometry, legacy fallback")
endif()
if(MOTO_ESP_REPLAY_ONLY)
    if(NOT MOTO_ESP_RENDER_SHADOW OR NOT MOTO_ESP_BENCH_SCENE STREQUAL "REPLAY")
        message(FATAL_ERROR "ReplayOnly requires RenderShadow and private REPLAY benchmark")
    endif()
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_REPLAY_ONLY=1)
    message(STATUS "Moto ReplayOnly: BENCH ONLY, blank invalid scene, no legacy projection during replay")
endif()
if(MOTO_ESP_RENDER_SHADOW)
    target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_RENDER_SHADOW=1)
    if(MOTO_ESP_BENCH_SCENE STREQUAL "REPLAY")
        target_compile_definitions(${COMPONENT_LIB} PRIVATE MOTO_ESP_REPLAY_PARITY=1)
        message(STATUS "Moto replay parity: reconstructed offline stream, no live BLE/IMU")
    endif()
endif()

cmake_minimum_required(VERSION 3.20)

# This is an ESP-IDF project, intentionally separate from the host/Web CMake
# entry point at the repository root.
get_filename_component(MOTO_REPOSITORY_ROOT "${CMAKE_CURRENT_LIST_DIR}/../.." ABSOLUTE)
set(MOTO_LVGL_COMPONENT_DIR "${MOTO_REPOSITORY_ROOT}/third_party/lvgl")
set(MOTO_LV_CONF_PATH "${MOTO_REPOSITORY_ROOT}/config/lv_conf.h")

# Adapter 0.8.0 supports local LVGL discovery and the explicit LVGL_VERSION
# override. Keep the existing override during this isolated migration so the
# early requirements pass and actual bridge select the pinned LVGL 9.6 checkout.
set(ENV{LVGL_VERSION} "9.6.0")

if(NOT EXISTS "${MOTO_LVGL_COMPONENT_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "LVGL submodule is missing. Run: git submodule update --init --recursive")
endif()

if(NOT EXISTS "${MOTO_LV_CONF_PATH}")
    message(FATAL_ERROR "Shared LVGL configuration not found: ${MOTO_LV_CONF_PATH}")
endif()

if(NOT DEFINED ENV{IDF_PATH} OR
   NOT EXISTS "$ENV{IDF_PATH}/tools/cmake/project.cmake")
    message(FATAL_ERROR
        "ESP-IDF is not exported. Source ESP-IDF's export.sh before configuring.")
endif()

# main/idf_component.yml overrides lvgl/lvgl to this exact checkout. Keeping
# the source selection in the Component Manager prevents the Waveshare BSP
# from resolving a second LVGL component while Web and firmware still share
# one lv_conf.h.
add_compile_definitions(LV_CONF_PATH="${MOTO_LV_CONF_PATH}")

# Compile-time A/B: the shared config overrides generated LVGL Kconfig
# values consistently for LVGL, BSP, adapter and main. Do not edit the
# submodule or rely on changing a local cached sdkconfig.
option(MOTO_ESP_PARALLEL_DRAW "Enable two LVGL software draw workers" ON)
if(MOTO_ESP_PARALLEL_DRAW)
    add_compile_definitions(MOTO_ESP_PARALLEL_DRAW=1)
endif()

# New cache key deliberately ignores the former cached ON option.
# Hardware A/B showed a small regression; retain sources for optional retest.
option(MOTO_ESP_RGB565_FAST_BLEND_RETEST "Retest exact RGB565 masked/opaque fast paths" OFF)
if(MOTO_ESP_RGB565_FAST_BLEND_RETEST)
    add_compile_definitions(MOTO_ESP_RGB565_FAST_BLEND=1)
endif()

# L3 is independent of the historical native RGB565/PIE experiment.
option(MOTO_ESP_SWAPPED_MASK16 "Retest exact wide swapped masked fill" OFF)
if(MOTO_ESP_SWAPPED_MASK16)
    if(MOTO_ESP_RGB565_FAST_BLEND_RETEST)
        message(FATAL_ERROR "L3 cannot be combined with native RGB565 fast blend")
    endif()
    add_compile_definitions(MOTO_ESP_SWAPPED_MASK16=1)
endif()

# Memory-placement A/B step 1: reduce ONLY the initial internal LVGL pool.
# All ESP translation units must see the same LV_MEM_SIZE via lv_conf.h.
set(MOTO_ESP_LVGL_POOL_KIB "16" CACHE STRING "Initial internal LVGL pool (16, 32 or 64 KiB)")
set_property(CACHE MOTO_ESP_LVGL_POOL_KIB PROPERTY STRINGS 16 32 64)
if(NOT MOTO_ESP_LVGL_POOL_KIB MATCHES "^(16|32|64)$")
    message(FATAL_ERROR "MOTO_ESP_LVGL_POOL_KIB must be 16, 32 or 64")
endif()
add_compile_definitions(MOTO_ESP_LVGL_POOL_KIB=${MOTO_ESP_LVGL_POOL_KIB})
option(MOTO_ESP_LVGL_SINGLE_PSRAM "Single 2064 KiB LVGL PSRAM pool (L8B)" ON)
if(MOTO_ESP_LVGL_SINGLE_PSRAM)
    if(NOT MOTO_ESP_LVGL_POOL_KIB STREQUAL "16")
        message(FATAL_ERROR "L8B requires the 16 KiB baseline")
    endif()
    add_compile_definitions(MOTO_ESP_LVGL_SINGLE_PSRAM=1)
    message(STATUS "Moto LVGL: single 2064 KiB PSRAM pool")
else()
    message(STATUS "Moto LVGL: initial internal pool ${MOTO_ESP_LVGL_POOL_KIB} KiB; extra PSRAM pool unchanged")
endif()

# L8E2: stage color data only during one-shot automatic benchmarks.
option(MOTO_ESP_LCD_STAGING "L8E2 two 4096-byte internal DMA staging buffers" OFF)
if(MOTO_ESP_LCD_STAGING)
    if(NOT MOTO_ESP_LVGL_SINGLE_PSRAM)
        message(FATAL_ERROR "L8E2 requires L8B single PSRAM pool")
    endif()
    add_compile_definitions(MOTO_ESP_LCD_STAGING=1)
endif()

# Step 5: use the upstream fast-memory annotation ONLY in the mask TU.
# Do not enable the global LVGL IRAM Kconfig option: its footprint is much
# larger and would prevent a meaningful isolated A/B comparison.
option(MOTO_ESP_IRAM_MASKS "Place LVGL software mask hot functions in IRAM" ON)
if(MOTO_ESP_IRAM_MASKS)
    add_compile_definitions(MOTO_ESP_IRAM_MASKS=1)
endif()

# L4A: placement only; registered via main's linker fragment before
# the IDF linker generator runs. Leave the existing mask placement alone.
option(MOTO_ESP_IRAM_SWAPPED_FILL "Place only the original swapped color-fill in IRAM" ON)
if(MOTO_ESP_IRAM_SWAPPED_FILL)
    if(MOTO_ESP_SWAPPED_MASK16 OR MOTO_ESP_RGB565_FAST_BLEND_RETEST OR NOT MOTO_ESP_IRAM_MASKS)
        message(FATAL_ERROR "L4A requires original blending and existing IRAM masks")
    endif()
    add_compile_definitions(MOTO_ESP_IRAM_SWAPPED_FILL=1)
endif()

# L4B: independent of L4A. Keep the original algorithm and the existing
# IRAM mask annotation, without forcing a different inlining policy.
option(MOTO_ESP_IRAM_LINE_SKEW "Place the original optimized lv_draw_sw_line in IRAM (L4B)" OFF)
if(MOTO_ESP_IRAM_LINE_SKEW)
    if(MOTO_ESP_IRAM_SWAPPED_FILL OR MOTO_ESP_SWAPPED_MASK16 OR MOTO_ESP_RGB565_FAST_BLEND_RETEST OR NOT MOTO_ESP_IRAM_MASKS)
        message(FATAL_ERROR "L4B requires L4A OFF, original blending and existing IRAM masks")
    endif()
    add_compile_definitions(MOTO_ESP_IRAM_LINE_SKEW=1)
endif()

# Opt-in serial raster profiling. Scoped call-site shims leave the vendor
# implementations and the IRAM mask placement unchanged.
option(MOTO_ESP_RASTER_PROFILE "Sample software line/mask/RGB565 and dispatcher cost" OFF)
if(MOTO_ESP_RASTER_PROFILE)
    if(NOT MOTO_ESP_PARALLEL_DRAW OR MOTO_ESP_RGB565_FAST_BLEND_RETEST OR MOTO_ESP_SWAPPED_MASK16 OR MOTO_ESP_IRAM_SWAPPED_FILL OR MOTO_ESP_IRAM_LINE_SKEW)
        message(FATAL_ERROR "Raster profiling requires reference RGB565 and parallel draw")
    endif()
    add_compile_definitions(MOTO_ESP_RASTER_PROFILE=1)
endif()

# Opt-in flush profiler. Only call sites in the pinned adapter and SPI
# driver are remapped; no vendor source edits or global linker wrapping.
option(MOTO_ESP_FLUSH_PROFILE "Measure RGB565 swap, panel submission and SPI cache sync" OFF)
if(MOTO_ESP_FLUSH_PROFILE)
    if(MOTO_ESP_RASTER_PROFILE OR MOTO_ESP_SWAPPED_MASK16 OR MOTO_ESP_IRAM_SWAPPED_FILL OR MOTO_ESP_IRAM_LINE_SKEW)
        message(FATAL_ERROR "Run flush, raster, L3, L4A and L4B separately")
    endif()
    add_compile_definitions(MOTO_ESP_FLUSH_PROFILE=1)
endif()

if(NOT DEFINED IDF_TARGET)
    set(IDF_TARGET "esp32s3" CACHE STRING "ESP-IDF chip target")
endif()

# The standard local ESP32 configuration now includes FreeRTOS runtime stats,
# matching the road-tested firmware and the valhalla CI command. Existing
# sdkconfig files must be checked/reconfigured: defaults do not override them.
if(NOT DEFINED SDKCONFIG_DEFAULTS)
    set(SDKCONFIG_DEFAULTS "sdkconfig.defaults;sdkconfig.perf.defaults")
endif()

set(PROJECT_VER "0.2.1")
include($ENV{IDF_PATH}/tools/cmake/project.cmake)
# L5C: expose the existing fair-priority policy before component registration.
# ON preserves K3 (worker0 capped at NAV priority 2); OFF restores the
# original upstream priority 3, without changing the shim or scheduler.
option(MOTO_ESP_DRAW0_FAIR_PRIORITY
    "Run CPU0 software draw worker at navigation task priority" ON)
# L7A: opt-in compiler experiment on the LVGL component only.
set(MOTO_ESP_LVGL_OPT "O2" CACHE STRING "LVGL optimization experiment (O2 or O3)")
set_property(CACHE MOTO_ESP_LVGL_OPT PROPERTY STRINGS O2 O3)
if(NOT MOTO_ESP_LVGL_OPT MATCHES "^O[23]$")
    message(FATAL_ERROR "MOTO_ESP_LVGL_OPT must be O2 or O3")
endif()
# The rejected L trials remain in the historical test branch. Do not
# compile their paths into this consolidation candidate, even with stale cache.
if(MOTO_ESP_SWAPPED_MASK16 OR MOTO_ESP_IRAM_LINE_SKEW
   OR MOTO_ESP_LCD_STAGING OR MOTO_ESP_LVGL_OPT STREQUAL "O3"
   OR NOT MOTO_ESP_DRAW0_FAIR_PRIORITY)
    message(FATAL_ERROR "Rejected L experiment: use display-render-l for historical A/B")
endif()
project(moto_gps_esp32)

# L8E1: read the actual configured LCD SPI device clock using the public
# IDF API, at device creation only. No private handles or GDMA changes.
if(MOTO_ESP_LVGL_SINGLE_PSRAM)
    idf_component_get_property(moto_lcd_lib esp_lcd COMPONENT_LIB)
    idf_component_get_property(moto_lcd_dir esp_lcd COMPONENT_DIR)
    set(moto_lcd_spi_tu "${moto_lcd_dir}/spi/esp_lcd_panel_io_spi.c")
    if(NOT EXISTS "${moto_lcd_spi_tu}")
        message(FATAL_ERROR "L8E: LCD SPI source missing")
    endif()
    file(READ "${moto_lcd_spi_tu}" moto_lcd_spi_source)
    string(FIND "${moto_lcd_spi_source}" "spi_bus_add_device((spi_host_device_t)bus, &devcfg, &spi_panel_io->spi_dev)" moto_l8e_site)
    if(moto_l8e_site EQUAL -1)
        message(FATAL_ERROR "L8E: LCD SPI device creation changed; inspect IDF")
    endif()
    if(MOTO_ESP_LCD_STAGING)
        # Reuse the pinned driver's descriptor recycling, CS continuation,
        # and final-chunk-only callback, not a second panel driver.
        foreach(moto_site IN ITEMS
                "spi_bus_get_max_transaction_len((spi_host_device_t)bus, &max_trans_bytes)"
                "spi_device_queue_trans(spi_panel_io->spi_dev, &lcd_trans->base, portMAX_DELAY)"
                "spi_device_get_trans_result(spi_panel_io->spi_dev, &spi_trans, portMAX_DELAY)"
                "spi_panel_io->num_trans_inflight < spi_panel_io->queue_size"
                "lcd_trans->flags.en_trans_done_cb = 1"
                "chunk_size = spi_panel_io->spi_trans_max_bytes"
                "lcd_trans->base.flags |= SPI_TRANS_CS_KEEP_ACTIVE")
            string(FIND "${moto_lcd_spi_source}" "${moto_site}" moto_l8e_site)
            if(moto_l8e_site EQUAL -1)
                message(FATAL_ERROR "L8E2: LCD SPI staging call site changed: ${moto_site}")
            endif()
        endforeach()
    endif()
    set_property(SOURCE "${moto_lcd_spi_tu}" TARGET_DIRECTORY ${moto_lcd_lib}
        APPEND PROPERTY COMPILE_OPTIONS "-include" "${CMAKE_CURRENT_LIST_DIR}/moto_lcd_clock_probe.h")
endif()

# Keep the known upstream warning about the legacy expansion budget visible
# but nonfatal ONLY in TLSF. 9.6 still uses the macro to size its bins for
# our configurable initial internal + 2 MiB PSRAM pools. All other translation units keep
# ESP-IDF's warning-as-error policy; no change to vendor sources or allocator.
idf_component_get_property(moto_lvgl_target lvgl COMPONENT_LIB)
if(MOTO_ESP_LVGL_OPT STREQUAL "O3")
    if(NOT CONFIG_COMPILER_OPTIMIZATION_PERF OR NOT CONFIG_COMPILER_OPTIMIZATION_ASSERTIONS_ENABLE)
        message(FATAL_ERROR "L7A requires the original ESP-IDF performance optimization and assertions enabled")
    endif()
    # Append only to the pinned LVGL component, not IDF global flags or
    # consumers of its headers. The launcher checks the effective last -O
    # in compile_commands.json rather than assuming flag order.
    target_compile_options(${moto_lvgl_target} PRIVATE
        "$<$<COMPILE_LANGUAGE:C,CXX>:-O3>")
endif()
message(STATUS "Moto LVGL optimization: ${MOTO_ESP_LVGL_OPT} (O2 = inherited IDF performance baseline)")
set(moto_lvgl_tlsf "${MOTO_LVGL_COMPONENT_DIR}/src/stdlib/builtin/lv_tlsf.c")
if(NOT EXISTS "${moto_lvgl_tlsf}")
    message(FATAL_ERROR "Pinned LVGL TLSF source missing")
endif()
set_property(SOURCE "${moto_lvgl_tlsf}" TARGET_DIRECTORY ${moto_lvgl_target}
    APPEND PROPERTY COMPILE_OPTIONS "-Wno-error=cpp")

if(CONFIG_LV_ATTRIBUTE_FAST_MEM_USE_IRAM)
    message(FATAL_ERROR "Disable global CONFIG_LV_ATTRIBUTE_FAST_MEM_USE_IRAM for isolated Moto IRAM A/B")
endif()
if(MOTO_ESP_IRAM_MASKS)
    set(moto_mask_tu "${MOTO_LVGL_COMPONENT_DIR}/src/draw/sw/lv_draw_sw_mask.c")
    if(NOT EXISTS "${moto_mask_tu}")
        message(FATAL_ERROR "Pinned LVGL software mask source missing")
    endif()
    set_property(SOURCE "${moto_mask_tu}" TARGET_DIRECTORY ${moto_lvgl_target}
        APPEND PROPERTY COMPILE_OPTIONS "-include" "esp_attr.h")
    set_property(SOURCE "${moto_mask_tu}" TARGET_DIRECTORY ${moto_lvgl_target}
        APPEND PROPERTY COMPILE_DEFINITIONS "LV_ATTRIBUTE_FAST_MEM=IRAM_ATTR")
    message(STATUS "Moto LVGL: IRAM fast-memory annotations only in software mask TU")
endif()

if(MOTO_ESP_RASTER_PROFILE)
    # L1: validate both byte-order implementations and exact fill call sites.
    # No aliases in the implementations themselves and no altered pixel math.
    if(NOT CONFIG_LV_DRAW_SW_SUPPORT_RGB565 OR NOT CONFIG_LV_DRAW_SW_SUPPORT_RGB565_SWAPPED)
        message(FATAL_ERROR "Raster profiling requires native and swapped RGB565 support")
    endif()
    set(moto_profile_blend_tu "${MOTO_LVGL_COMPONENT_DIR}/src/draw/sw/blend/lv_draw_sw_blend.c")
    file(READ "${moto_profile_blend_tu}" moto_profile_blend_source)
    string(FIND "${moto_profile_blend_source}" "lv_draw_sw_blend_color_to_rgb565(fill_dsc);" moto_profile_native_site)
    string(FIND "${moto_profile_blend_source}" "lv_draw_sw_blend_color_to_rgb565_swapped(fill_dsc);" moto_profile_swapped_site)
    if(moto_profile_native_site LESS 0 OR moto_profile_swapped_site LESS 0)
        message(FATAL_ERROR "Raster profile RGB565 fill call sites changed")
    endif()
    # Include real declarations before remapping ONLY calls from these
    # three TUs. In particular do not remap the address checked at boot
    # or the implementation of the IRAM mask function itself.
    foreach(moto_profile_entry IN ITEMS
        "src/draw/sw/lv_draw_sw.c|MOTO_PROFILE_DISPATCH_CALLS"
        "src/draw/sw/lv_draw_sw_line.c|MOTO_PROFILE_MASK_CALLS"
        "src/draw/sw/blend/lv_draw_sw_blend.c|MOTO_PROFILE_BLEND_CALLS")
        string(REPLACE "|" ";" moto_profile_pair "${moto_profile_entry}")
        list(GET moto_profile_pair 0 moto_profile_relative)
        list(GET moto_profile_pair 1 moto_profile_define)
        set(moto_profile_tu "${MOTO_LVGL_COMPONENT_DIR}/${moto_profile_relative}")
        if(NOT EXISTS "${moto_profile_tu}")
            message(FATAL_ERROR "Pinned LVGL profiler call site missing: ${moto_profile_tu}")
        endif()
        set_property(SOURCE "${moto_profile_tu}" TARGET_DIRECTORY ${moto_lvgl_target}
            APPEND PROPERTY COMPILE_OPTIONS "-include" "${CMAKE_CURRENT_LIST_DIR}/moto_raster_profile_hooks.h")
        set_property(SOURCE "${moto_profile_tu}" TARGET_DIRECTORY ${moto_lvgl_target}
            APPEND PROPERTY COMPILE_DEFINITIONS "${moto_profile_define}=1")
    endforeach()
    message(STATUS "Moto LVGL: sampled raster profile enabled (benchmark only)")
endif()

if(MOTO_ESP_FLUSH_PROFILE)
    if(NOT CONFIG_IDF_TARGET_ESP32S3 OR NOT CONFIG_ESP_TIMER_IN_IRAM
       OR CONFIG_FREERTOS_PLACE_FUNCTIONS_INTO_FLASH
       OR CONFIG_FREERTOS_PLACE_ISR_FUNCTIONS_INTO_FLASH)
        message(FATAL_ERROR "Flush profile requires the ESP32-S3 baseline with timer and FreeRTOS guard functions in IRAM")
    endif()
    idf_component_get_property(moto_adapter_lib espressif__esp_lvgl_adapter COMPONENT_LIB)
    idf_component_get_property(moto_adapter_dir espressif__esp_lvgl_adapter COMPONENT_DIR)
    idf_component_get_property(moto_spi_lib esp_driver_spi COMPONENT_LIB)
    idf_component_get_property(moto_spi_dir esp_driver_spi COMPONENT_DIR)
    set(moto_bridge_tu "${moto_adapter_dir}/src/display/bridge/v9/lvgl_bridge_v9.c")
    set(moto_spi_tu "${moto_spi_dir}/src/gpspi/spi_master.c")
    if(NOT EXISTS "${moto_bridge_tu}" OR NOT EXISTS "${moto_spi_tu}")
        message(FATAL_ERROR "Pinned adapter 0.8.0 / IDF SPI profiler call sites missing")
    endif()
    file(READ "${moto_bridge_tu}" moto_bridge_source)
    file(READ "${moto_spi_tu}" moto_spi_source)
    string(FIND "${moto_bridge_source}" "lv_draw_sw_rgb565_swap(color_map, lv_area_get_size(area))" moto_swap_site)
    string(FIND "${moto_bridge_source}" "esp_lcd_panel_draw_bitmap(panel_handle, offsetx1, offsety1, offsetx2 + 1, offsety2 + 1, color_map)" moto_panel_site)
    string(FIND "${moto_spi_source}" "esp_cache_msync((void *)buffer, need_malloc ? align_len : len, sync_flags)" moto_cache_site)
    if(moto_swap_site LESS 0 OR moto_panel_site LESS 0 OR moto_cache_site LESS 0)
        message(FATAL_ERROR "Flush profiler call sites changed; inspect resolved adapter/IDF before profiling")
    endif()
    set_property(SOURCE "${moto_bridge_tu}" TARGET_DIRECTORY ${moto_adapter_lib}
        APPEND PROPERTY COMPILE_OPTIONS "-include" "${CMAKE_CURRENT_LIST_DIR}/moto_flush_bridge_hooks.h")
    set_property(SOURCE "${moto_spi_tu}" TARGET_DIRECTORY ${moto_spi_lib}
        APPEND PROPERTY COMPILE_OPTIONS "-include" "${CMAKE_CURRENT_LIST_DIR}/moto_flush_spi_hooks.h")
    message(STATUS "Moto flush profile: adapter RGB565/panel + SPI cache writeback call sites, benchmark only")
endif()

if(MOTO_ESP_IRAM_LINE_SKEW)
    if(NOT CONFIG_IDF_TARGET_ESP32S3 OR NOT CONFIG_LV_DRAW_SW_COMPLEX OR NOT CONFIG_LV_DRAW_SW_SUPPORT_RGB565_SWAPPED)
        message(FATAL_ERROR "L4B requires ESP32-S3 complex software draw with swapped RGB565")
    endif()
    set(moto_l4b_tu "${MOTO_LVGL_COMPONENT_DIR}/src/draw/sw/lv_draw_sw_line.c")
    file(READ "${moto_l4b_tu}" moto_l4b_source)
    string(FIND "${moto_l4b_source}" "void lv_draw_sw_line(" moto_l4b_symbol)
    if(moto_l4b_symbol LESS 0)
        message(FATAL_ERROR "L4B pinned line rasterizer entrypoint changed")
    endif()
    message(STATUS "Moto L4B: request IRAM placement of lv_draw_sw_line with inlined helpers; verify linked ELF")
endif()

if(MOTO_ESP_IRAM_SWAPPED_FILL)
    if(NOT CONFIG_IDF_TARGET_ESP32S3 OR NOT CONFIG_LV_DRAW_SW_SUPPORT_RGB565_SWAPPED)
        message(FATAL_ERROR "L4A requires ESP32-S3 swapped software RGB565")
    endif()
    set(moto_l4_tu "${MOTO_LVGL_COMPONENT_DIR}/src/draw/sw/blend/lv_draw_sw_blend_to_rgb565_swapped.c")
    file(READ "${moto_l4_tu}" moto_l4_source)
    string(FIND "${moto_l4_source}" "void LV_ATTRIBUTE_FAST_MEM lv_draw_sw_blend_color_to_rgb565_swapped(" moto_l4_symbol)
    if(moto_l4_symbol LESS 0)
        message(FATAL_ERROR "L4A pinned swapped fill entrypoint changed")
    endif()
    message(STATUS "Moto L4A: link only lv_draw_sw_blend_color_to_rgb565_swapped in IRAM")
endif()

if(MOTO_ESP_SWAPPED_MASK16)
    if(NOT CONFIG_IDF_TARGET_ESP32S3 OR NOT CONFIG_LV_DRAW_SW_SUPPORT_RGB565_SWAPPED)
        message(FATAL_ERROR "L3 requires ESP32-S3 swapped RGB565")
    endif()
    set(moto_swapped_tu "${MOTO_LVGL_COMPONENT_DIR}/src/draw/sw/blend/lv_draw_sw_blend_to_rgb565_swapped.c")
    file(READ "${moto_swapped_tu}" moto_swapped_source)
    string(FIND "${moto_swapped_source}" "LV_RESULT_INVALID == LV_DRAW_SW_COLOR_BLEND_TO_RGB565_SWAPPED_WITH_MASK(dsc)" moto_swapped_hook)
    if(moto_swapped_hook LESS 0)
        message(FATAL_ERROR "Pinned LVGL swapped masked fill hook changed")
    endif()
    set_property(SOURCE "${moto_swapped_tu}" TARGET_DIRECTORY ${moto_lvgl_target}
        APPEND PROPERTY COMPILE_OPTIONS "-include" "${CMAKE_CURRENT_LIST_DIR}/moto_swapped_mask_hooks.h")
    target_sources(${moto_lvgl_target} PRIVATE "${CMAKE_CURRENT_LIST_DIR}/moto_swapped_mask.c")
endif()

if(MOTO_ESP_RGB565_FAST_BLEND_RETEST)
    if(NOT CONFIG_IDF_TARGET_ESP32S3)
        message(FATAL_ERROR "RGB565 PIE experiment requires ESP32-S3")
    endif()
    # Only the RGB565 TU sees the two override macros. All other formats,
    # image blends, mask+opacity and vendor LVGL files are untouched.
    set(moto_rgb565_tu "${MOTO_LVGL_COMPONENT_DIR}/src/draw/sw/blend/lv_draw_sw_blend_to_rgb565.c")
    if(NOT EXISTS "${moto_rgb565_tu}")
        message(FATAL_ERROR "Pinned LVGL RGB565 blend source missing")
    endif()
    set_property(SOURCE "${moto_rgb565_tu}" TARGET_DIRECTORY ${moto_lvgl_target}
        APPEND PROPERTY COMPILE_OPTIONS
        "-include" "${CMAKE_CURRENT_LIST_DIR}/moto_rgb565_fast_hooks.h")
    target_sources(${moto_lvgl_target} PRIVATE
        "${CMAKE_CURRENT_LIST_DIR}/moto_rgb565_fast.c")
endif()

if(MOTO_ESP_PARALLEL_DRAW)
    # A/B: share CPU0 fairly with moto_ui_render (priority 2). Keep
    # CPU1 at LVGL's original priority. No changes to BLE, IMU, dispatcher,
    # tick frequency, locks or renderer geometry.
    if(MOTO_ESP_DRAW0_FAIR_PRIORITY)
        set(moto_draw0_fair_priority 1)
    else()
        set(moto_draw0_fair_priority 0)
    endif()
    # SRAM placement A/B: same static tasks, core affinity, stack depth,
    # and priority. Only the two raster worker stacks change location.
    option(MOTO_ESP_DRAW_STACK_INTERNAL
        "Place both 8 KiB LVGL software worker stacks in internal DRAM" ON)
    if(MOTO_ESP_DRAW_STACK_INTERNAL)
        set(moto_draw_stack_internal 1)
        set(moto_draw_stack_location "internal SRAM")
    else()
        set(moto_draw_stack_internal 0)
        set(moto_draw_stack_location "PSRAM")
    endif()
    # Scope the static-stack shim ONLY to the pinned LVGL FreeRTOS OSAL TU.
    # Includes task.h before remapping xTaskCreate; other components and
    # LVGL's actual dispatcher/rasterizer remain unmodified.
    set(moto_lvgl_osal "${MOTO_LVGL_COMPONENT_DIR}/src/osal/lv_freertos.c")
    if(NOT EXISTS "${moto_lvgl_osal}")
        message(FATAL_ERROR "Pinned LVGL FreeRTOS OSAL missing")
    endif()
    set_property(SOURCE "${moto_lvgl_osal}" TARGET_DIRECTORY ${moto_lvgl_target}
        APPEND PROPERTY COMPILE_OPTIONS
        "-include" "${CMAKE_CURRENT_LIST_DIR}/lvgl_draw_task_shim.h")
    set_property(SOURCE "${moto_lvgl_osal}" TARGET_DIRECTORY ${moto_lvgl_target}
        APPEND PROPERTY COMPILE_DEFINITIONS
        "MOTO_ESP_DRAW0_FAIR_PRIORITY=${moto_draw0_fair_priority}"
        "MOTO_ESP_DRAW_STACK_INTERNAL=${moto_draw_stack_internal}")
    message(STATUS "Moto LVGL: 2 software draw threads, static ${moto_draw_stack_location} stacks, core0/core1; CPU0 fair priority=${moto_draw0_fair_priority}")
endif()

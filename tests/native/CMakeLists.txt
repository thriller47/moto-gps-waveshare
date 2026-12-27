cmake_minimum_required(VERSION 3.16)

if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
  project(moto_nav_native_tests LANGUAGES CXX)
endif()

enable_testing()

if(NOT TARGET moto_nav_core)
  add_subdirectory(
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_core"
    "${CMAKE_CURRENT_BINARY_DIR}/nav_core"
  )
endif()

if(NOT TARGET moto_coordinates)
  add_subdirectory(
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/coordinates"
    "${CMAKE_CURRENT_BINARY_DIR}/coordinates"
  )
endif()

if(NOT TARGET moto_nav_app)
  add_subdirectory(
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_app"
    "${CMAKE_CURRENT_BINARY_DIR}/nav_app"
  )
endif()

set(MOTO_USING_NAV_UI_TEST_STUB OFF)
if(NOT TARGET moto_nav_ui)
  # Mapping tests do not need an LVGL display. This ABI-compatible stub keeps
  # the standalone native test build small and lets apply_to_lvgl() be probed.
  add_library(moto_nav_ui STATIC moto_nav_ui_stub.cpp)
  target_include_directories(
    moto_nav_ui PUBLIC
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_ui/include"
  )
  target_compile_features(moto_nav_ui PUBLIC cxx_std_17)
  set(MOTO_USING_NAV_UI_TEST_STUB ON)
endif()

if(NOT TARGET moto_nav_presenter)
  add_subdirectory(
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_presenter"
    "${CMAKE_CURRENT_BINARY_DIR}/nav_presenter"
  )
endif()

if(NOT TARGET moto_ble_protocol)
  add_subdirectory(
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/ble_protocol"
    "${CMAKE_CURRENT_BINARY_DIR}/ble_protocol"
  )
endif()

add_executable(nav_core_tests nav_core_tests.cpp)
target_link_libraries(nav_core_tests PRIVATE moto_nav_core moto_coordinates)
target_compile_features(nav_core_tests PRIVATE cxx_std_17)

# The full LVGL target exists in the project build, but not when this test
# directory is configured standalone with its lightweight UI stub.
if(TARGET lvgl)
  set(MOTO_NATIVE_LVGL_HEAP_BYTES "8388608" CACHE STRING
      "LVGL internal heap for native render tests; use 65536 for board parity")
  target_compile_definitions(lvgl PRIVATE
    CONFIG_LV_MEM_SIZE=${MOTO_NATIVE_LVGL_HEAP_BYTES})
  add_executable(nav_ui_render_tests nav_ui_render_tests.cpp)
  target_link_libraries(nav_ui_render_tests PRIVATE moto_nav_ui lvgl)
  target_compile_features(nav_ui_render_tests PRIVATE cxx_std_17)

  # Re-run the same pixel-exact render suite against the ESP32-only dirty
  # tiles experiment. Independent static UI library: baseline remains unchanged.
  add_library(moto_nav_ui_dirty_test STATIC
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_ui/assets/moto_font_nav_16.c"
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_ui/src/moto_nav_ui.cpp"
  )
  target_include_directories(moto_nav_ui_dirty_test PUBLIC
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_ui/include")
  target_link_libraries(moto_nav_ui_dirty_test PUBLIC lvgl)
  target_compile_features(moto_nav_ui_dirty_test PUBLIC cxx_std_17)
  target_compile_definitions(moto_nav_ui_dirty_test PRIVATE
    MOTO_ESP_MAP_DIRTY_TILES_EXPERIMENT=1)
  add_executable(nav_ui_render_dirty_tests nav_ui_render_tests.cpp)
  target_compile_features(nav_ui_render_dirty_tests PRIVATE cxx_std_17)
  target_compile_definitions(nav_ui_render_dirty_tests PRIVATE
    MOTO_UI_DIRTY_TILE_TEST=1)
  target_link_libraries(nav_ui_render_dirty_tests PRIVATE
    moto_nav_ui_dirty_test lvgl)
endif()

add_executable(nav_core_fixture_demo nav_core_fixture_demo.cpp)
target_link_libraries(nav_core_fixture_demo PRIVATE moto_nav_core moto_coordinates)
target_compile_features(nav_core_fixture_demo PRIVATE cxx_std_17)

add_executable(nav_app_tests nav_app_tests.cpp)
target_link_libraries(nav_app_tests PRIVATE moto_nav_app)
target_compile_features(nav_app_tests PRIVATE cxx_std_17)

add_executable(nav_presenter_tests nav_presenter_tests.cpp)
target_link_libraries(nav_presenter_tests PRIVATE moto_nav_presenter)
target_compile_features(nav_presenter_tests PRIVATE cxx_std_17)
if(MOTO_USING_NAV_UI_TEST_STUB)
  target_compile_definitions(nav_presenter_tests PRIVATE
    MOTO_NAV_UI_TEST_STUB=1
  )
endif()

add_executable(ble_protocol_tests ble_protocol_tests.cpp)
target_link_libraries(ble_protocol_tests PRIVATE moto_ble_protocol)
target_compile_features(ble_protocol_tests PRIVATE cxx_std_17)
target_compile_definitions(ble_protocol_tests PRIVATE
  "MOTO_BLE_GOLDEN_FIXTURE=\"${CMAKE_CURRENT_LIST_DIR}/../../shared/protocol/fixtures/ble-navigation-v1.golden.txt\""
)

add_executable(coffee_pause_policy_tests coffee_pause_policy_tests.cpp)
target_include_directories(coffee_pause_policy_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main"
)
target_compile_features(coffee_pause_policy_tests PRIVATE cxx_std_17)
add_test(NAME coffee_pause_policy_tests COMMAND coffee_pause_policy_tests)

add_executable(connection_epoch_gate_tests connection_epoch_gate_tests.cpp)
target_include_directories(connection_epoch_gate_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main"
)
target_compile_features(connection_epoch_gate_tests PRIVATE cxx_std_17)

add_executable(map_origin_predictor_tests map_origin_predictor_tests.cpp)
target_include_directories(map_origin_predictor_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main"
)
target_compile_features(map_origin_predictor_tests PRIVATE cxx_std_17)

add_executable(moto_perf_math_tests moto_perf_math_tests.cpp)
target_include_directories(moto_perf_math_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main")
target_compile_features(moto_perf_math_tests PRIVATE cxx_std_17)

add_executable(motion_heading_fusion_tests motion_heading_fusion_tests.cpp)
target_include_directories(motion_heading_fusion_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main"
)
target_compile_features(motion_heading_fusion_tests PRIVATE cxx_std_17)

find_package(Threads REQUIRED)
# Both configurations exercise the real bridge with lightweight platform stubs.
foreach(bridge_target IN ITEMS phone_nav_bridge_tests phone_nav_bridge_live_tests)
  add_executable(${bridge_target}
    phone_nav_bridge_tests.cpp
    esp32_host_stubs/phone_nav_bridge_platform_stubs.cpp
    "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main/phone_nav_bridge.cpp"
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_presenter/src/moto_nav_presenter.cpp"
  )
  target_include_directories(${bridge_target} PRIVATE
    "${CMAKE_CURRENT_LIST_DIR}/esp32_host_stubs"
    "${CMAKE_CURRENT_LIST_DIR}"
    "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main"
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_presenter/include"
    "${CMAKE_CURRENT_LIST_DIR}/../../shared/nav_ui/include"
  )
  target_link_libraries(${bridge_target} PRIVATE
    moto_ble_protocol
    moto_nav_core
    Threads::Threads
  )
  target_compile_features(${bridge_target} PRIVATE cxx_std_17)
  # Exercise shadow receive/ACK and prove it cannot replace the legacy UI.
  target_compile_definitions(${bridge_target} PRIVATE MOTO_ESP_RENDER_SHADOW=1)
endforeach()
target_compile_definitions(phone_nav_bridge_live_tests PRIVATE MOTO_ESP_LIVE_PROTECTED=1)
add_test(NAME phone_nav_bridge_live_tests COMMAND phone_nav_bridge_live_tests)

add_test(NAME moto_perf_math_tests COMMAND moto_perf_math_tests)
add_test(NAME nav_core_tests COMMAND nav_core_tests)
if(TARGET nav_ui_render_tests)
  add_test(NAME nav_ui_render_tests COMMAND nav_ui_render_tests)
endif()
if(TARGET nav_ui_render_dirty_tests)
  add_test(NAME nav_ui_render_dirty_tests COMMAND nav_ui_render_dirty_tests)
endif()
add_test(NAME nav_app_tests COMMAND nav_app_tests)
add_test(NAME nav_presenter_tests COMMAND nav_presenter_tests)
add_test(NAME ble_protocol_tests COMMAND ble_protocol_tests)
add_test(NAME connection_epoch_gate_tests COMMAND connection_epoch_gate_tests)
add_test(NAME motion_heading_fusion_tests COMMAND motion_heading_fusion_tests)
add_test(NAME map_origin_predictor_tests COMMAND map_origin_predictor_tests)
add_test(NAME phone_nav_bridge_tests COMMAND phone_nav_bridge_tests)

# SIGNAL experiment: policy test stays independent of hardware and LVGL.
add_executable(signal_mode_controller_tests signal_mode_controller_tests.cpp)
target_include_directories(signal_mode_controller_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main"
)
target_compile_features(signal_mode_controller_tests PRIVATE cxx_std_17)
add_test(NAME signal_mode_controller_tests COMMAND signal_mode_controller_tests)

add_executable(signal_codec_clock_tests signal_codec_clock_tests.cpp)
target_include_directories(signal_codec_clock_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main")
target_compile_features(signal_codec_clock_tests PRIVATE cxx_std_17)
add_test(NAME signal_codec_clock_tests COMMAND signal_codec_clock_tests)

# Regression tests for fragmented USB Serial/JTAG input (no ESP-IDF deps).
add_executable(signal_serial_line_tests signal_serial_line_tests.cpp)
target_include_directories(signal_serial_line_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main")
target_compile_features(signal_serial_line_tests PRIVATE cxx_std_17)
add_test(NAME signal_serial_line_tests COMMAND signal_serial_line_tests)

add_executable(render_scene_cache_tests render_scene_cache_tests.cpp)
target_include_directories(render_scene_cache_tests PRIVATE "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main")
target_link_libraries(render_scene_cache_tests PRIVATE moto_ble_protocol Threads::Threads)
target_compile_features(render_scene_cache_tests PRIVATE cxx_std_17)
add_test(NAME render_scene_cache_tests COMMAND render_scene_cache_tests)

add_executable(render_local_2d_tests render_local_2d_tests.cpp)
target_include_directories(render_local_2d_tests PRIVATE "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main")
target_link_libraries(render_local_2d_tests PRIVATE moto_ble_protocol moto_nav_presenter Threads::Threads)
target_compile_features(render_local_2d_tests PRIVATE cxx_std_17)
add_test(NAME render_local_2d_tests COMMAND render_local_2d_tests)

add_executable(render_local_motion_tests render_local_motion_tests.cpp)
target_include_directories(render_local_motion_tests PRIVATE "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main")
target_link_libraries(render_local_motion_tests PRIVATE moto_ble_protocol Threads::Threads)
target_compile_features(render_local_motion_tests PRIVATE cxx_std_17)
add_test(NAME render_local_motion_tests COMMAND render_local_motion_tests)

add_executable(render_local_perspective_tests render_local_perspective_tests.cpp)
target_include_directories(render_local_perspective_tests PRIVATE "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main")
target_link_libraries(render_local_perspective_tests PRIVATE moto_ble_protocol moto_nav_presenter)
target_compile_features(render_local_perspective_tests PRIVATE cxx_std_17)
add_test(NAME render_local_perspective_tests COMMAND render_local_perspective_tests)

# RC1: PSRAM buffer lifetime on early exits (allocator fakes, no hardware).
add_executable(signal_radio_buffers_tests signal_radio_buffers_tests.cpp)
target_include_directories(signal_radio_buffers_tests PRIVATE
  "${CMAKE_CURRENT_LIST_DIR}/../../platforms/esp32/main")
target_compile_features(signal_radio_buffers_tests PRIVATE cxx_std_17)
add_test(NAME signal_radio_buffers_tests COMMAND signal_radio_buffers_tests)

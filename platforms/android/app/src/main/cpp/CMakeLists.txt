cmake_minimum_required(VERSION 3.22.1)

project("motogps_jni")

# Include the shared directories
set(SHARED_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../../shared)

# Set up shared core build flags
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Add the shared ble protocol target
add_subdirectory(${SHARED_DIR}/ble_protocol ${CMAKE_CURRENT_BINARY_DIR}/ble_protocol)

add_library(
        motogps_jni
        SHARED
        moto_ble_protocol_bridge.cpp)

target_link_libraries(
        motogps_jni
        moto_ble_protocol
        log)

# Required for 16 KiB memory-page Android devices. This protects our
# libmotogps_jni.so independent of whichever NDK a developer has locally;
# third-party prebuilt .so files must be built separately with this support.
target_link_options(motogps_jni PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

# Android owns projection; no LVGL dependency in this experimental path.
target_sources(motogps_jni PRIVATE
    moto_render_scene_bridge.cpp
    ${SHARED_DIR}/nav_presenter/src/moto_nav_presenter.cpp)
target_include_directories(motogps_jni PRIVATE
    ${SHARED_DIR}
    ${SHARED_DIR}/nav_presenter/include
    ${SHARED_DIR}/nav_ui/include)
target_compile_definitions(motogps_jni PRIVATE MOTO_NAV_PRESENTER_HEADLESS=1)

#pragma once

#include <stdint.h>

// Browser visual experiment only. Navigation snapshot/BLE capacity remains 24.
#ifdef __EMSCRIPTEN__
#define MOTO_UI_ROUTE_POINT_CAPACITY 48
#else
#define MOTO_UI_ROUTE_POINT_CAPACITY 24
#endif
#define MOTO_UI_WAYPOINT_MARKER_CAPACITY 9
#define MOTO_UI_ROAD_POINT_CAPACITY 192
#define MOTO_UI_ROAD_POLYLINE_CAPACITY 24
#define MOTO_UI_CANVAS_WIDTH 466
#define MOTO_UI_CANVAS_HEIGHT 466

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    MOTO_UI_ACQUIRING_FIX = 0,
    MOTO_UI_NAVIGATING,
    MOTO_UI_REROUTING,
    MOTO_UI_OFFLINE,
    MOTO_UI_ARRIVED,
} moto_ui_mode_t;

/**
 * Phone transport lifecycle is deliberately independent from internet
 * availability.  A phone can remain paired while its mobile network is
 * offline, so the empty navigation page must never infer BLE state from the
 * route provider's online flag.
 */
typedef enum {
    MOTO_UI_PHONE_OFFLINE = 0,
    MOTO_UI_PHONE_CONNECTING,
    MOTO_UI_PHONE_ONLINE,
} moto_ui_phone_connection_t;

typedef enum {
    MOTO_MANEUVER_STRAIGHT = 0,
    MOTO_MANEUVER_LEFT,
    MOTO_MANEUVER_RIGHT,
    MOTO_MANEUVER_SLIGHT_LEFT,
    MOTO_MANEUVER_SLIGHT_RIGHT,
    MOTO_MANEUVER_UTURN,
    MOTO_MANEUVER_ROUNDABOUT,
    MOTO_MANEUVER_ARRIVE,
} moto_maneuver_t;

typedef enum {
    MOTO_TRAFFIC_UNKNOWN = 0,
    MOTO_TRAFFIC_CLEAR,
    MOTO_TRAFFIC_SLOW,
    MOTO_TRAFFIC_CONGESTED,
    MOTO_TRAFFIC_SEVERE,
} moto_traffic_t;

typedef enum {
    MOTO_UI_PAGE_NAVIGATION = 0,
    MOTO_UI_PAGE_SPEED,
    MOTO_UI_PAGE_COMPASS,
    MOTO_UI_PAGE_MUSIC,
    MOTO_UI_PAGE_COUNT,
} moto_ui_page_t;

typedef enum {
    MOTO_MUSIC_PREVIOUS = 0,
    MOTO_MUSIC_TOGGLE_PLAYBACK,
    MOTO_MUSIC_NEXT,
    MOTO_MUSIC_LIKE,
} moto_music_command_t;

typedef struct {
    /* Native pixel coordinates in the single 466 x 466 shared canvas. */
    int16_t x;
    int16_t y;
} moto_ui_point_t;
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
/* Fractional route vertices in the browser or in an explicitly opt-in ESP32
 * firmware. The default ESP32 state/ABI stays integer and unchanged. */
typedef struct {
    float x;
    float y;
} moto_ui_web_precise_point_t;
#endif

/**
 * A span inside moto_ui_state_t::road_points. Background roads are kept as
 * separate polylines so unrelated streets are never joined by a fake line.
 */
typedef struct {
    uint8_t first_point_index;
    uint8_t point_count;
    uint8_t road_class;
} moto_ui_polyline_span_t;

typedef struct {
    const char *source_name;
    const char *track_title;
    const char *artist_name;
    uint8_t connected;
    uint8_t playing;
    uint8_t like_available;
    uint8_t liked;
} moto_music_state_t;

typedef void (*moto_music_command_callback_t)(moto_music_command_t command,
                                               void *context);
typedef void (*moto_page_change_callback_t)(moto_ui_page_t page,
                                             void *context);
typedef void (*moto_waypoint_skip_callback_t)(void *context);
typedef struct {
    moto_ui_page_t page;
    moto_ui_mode_t mode;
    moto_maneuver_t maneuver;
    moto_traffic_t traffic;
    uint32_t distance_to_maneuver_m;
    uint8_t has_next_maneuver;
    /* 1 when the maneuver map replaces the large turn arrow. */
    uint8_t maneuver_map_zoom_active;
#ifdef __EMSCRIPTEN__
    /* Browser-only view setting, not a BLE or navigation field. */
    uint8_t perspective_percent;
#endif
    uint32_t remaining_distance_m;
    uint32_t remaining_time_s;
    uint8_t route_progress_percent;
    uint8_t gps_accuracy_m;
    uint8_t online;
    uint8_t has_destination;
    /* True for any intermediate stop remaining, even outside visible map. */
    uint8_t has_pending_waypoints;
    uint8_t route_request_in_flight;
    /* Geometry identity, used only to distinguish a reroute/map replacement
       from ordinary high-rate heading and position motion. */
    uint32_t route_identity;
    uint32_t route_generation;
    /* Hash of the geographic window, independent of camera motion. */
    uint32_t route_geometry_signature;
    uint32_t map_scene_revision;
    uint16_t speed_kph;
    uint16_t speed_limit_kph;
    uint16_t heading_deg;
    uint8_t route_point_count;
    moto_ui_point_t route_points[MOTO_UI_ROUTE_POINT_CAPACITY];
    uint8_t waypoint_marker_count;
    moto_ui_point_t waypoint_markers[MOTO_UI_WAYPOINT_MARKER_CAPACITY];
    uint8_t waypoint_marker_indices[MOTO_UI_WAYPOINT_MARKER_CAPACITY];
    uint8_t has_speed_alert;
    uint8_t has_speed_alert_marker;
    uint16_t speed_alert_distance_m;
    moto_ui_point_t speed_alert_marker;
    uint8_t road_point_count;
    moto_ui_point_t road_points[MOTO_UI_ROAD_POINT_CAPACITY];
#if defined(__EMSCRIPTEN__) || defined(MOTO_ESP_SUBPIXEL_EXPERIMENT)
    moto_ui_web_precise_point_t web_route_points[MOTO_UI_ROUTE_POINT_CAPACITY];
    moto_ui_web_precise_point_t web_road_points[MOTO_UI_ROAD_POINT_CAPACITY];
#endif
    uint8_t road_polyline_count;
    moto_ui_polyline_span_t
        road_polylines[MOTO_UI_ROAD_POLYLINE_CAPACITY];
    const char *road_name;
    const char *next_road_name;
} moto_ui_state_t;

/** Workload accumulated on LVGL worker; segment counts are submissions,
 * not unique OSM geometries. Reset every display perf logging window. */
typedef struct {
    uint32_t draw_calls, spans_examined, spans_culled, segments_submitted;
    uint32_t segments_culled;
    uint32_t dirty_updates, dirty_tiles, dirty_rects, dirty_full;
    uint32_t dirty_area_px, scene_invalidations;
    uint32_t road_cache_draws, road_reference_draws, road_cache_builds, road_cache_overflows;
    uint32_t road_geometry_updates, road_geometry_us, road_cache_us, road_callback_us;
    uint32_t road_line_calls, road_band_calls, road_dependency_clips;
    uint32_t road_round_culls;
} moto_nav_ui_perf_stats_t;
void moto_nav_ui_take_perf_stats(moto_nav_ui_perf_stats_t *out);
/* Native regression only: compare cache with the reference renderer. ESP32
 * selects it at build time; this function is a no-op on production targets. */
void moto_nav_ui_set_road_cache_enabled(uint8_t enabled);
/* Native regression A/B only; ESP selects the policy at build time. */
void moto_nav_ui_set_adaptive_road_bands(uint8_t enabled);
/* Native regression only: physical round-panel gray-road A/B. */
void moto_nav_ui_set_round_road_cull_enabled(uint8_t enabled);
uint32_t moto_nav_ui_native_round_road_cull_count(void);
/* Native A/B only; counter proves the experimental task path was exercised. */
void moto_nav_ui_set_road_dependency_clip_enabled(uint8_t enabled);
uint32_t moto_nav_ui_native_dependency_clip_count(void);

void moto_nav_ui_create(void);
/** Draw the monochrome power-on wordmark before the full UI is created. */
void moto_nav_ui_show_boot_screen(void);
/** Draw the final monochrome frame before the PMIC removes power. */
void moto_nav_ui_show_power_off_screen(void);
void moto_nav_ui_set_state(const moto_ui_state_t *state);
/** Seven-second, non-blocking intermediate-stop confirmation; never arrival. */
void moto_nav_ui_show_waypoint_reached(uint8_t index, uint8_t total);
void moto_nav_ui_clear_waypoint_reached(void);
/** Double long-press on the next-stop marker; callback only after confirmation. */
void moto_nav_ui_set_waypoint_skip_callback(
    moto_waypoint_skip_callback_t callback, void *context);
/** Apply only high-rate route/heading motion to the currently visible page. */
void moto_nav_ui_set_motion_state(const moto_ui_state_t *state);
/** Drive the full-screen connection/ready lifecycle on the navigation page. */
void moto_nav_ui_set_phone_connection(
    moto_ui_phone_connection_t connection);
/** Local ESP32 battery level, not phone battery; -1 means unavailable. */
void moto_nav_ui_set_battery(int percentage, uint8_t charging);
// Diagnostic startup setting; call before LVGL worker starts (or on its UI thread).
// 0=4x4, 1=8x8 adaptive, 2=8x8 compact (at most three rectangles).
void moto_nav_ui_set_fine_dirty_tiles(uint8_t mode);
void moto_nav_ui_set_reduce_motion(uint8_t reduce_motion);
/** Legacy page/media ABI: navigation is the only page; setters below are no-ops. */
void moto_nav_ui_set_page(moto_ui_page_t page);
moto_ui_page_t moto_nav_ui_get_page(void);
void moto_nav_ui_set_page_change_callback(
    moto_page_change_callback_t callback,
    void *context);
void moto_nav_ui_set_music_state(const moto_music_state_t *state);
void moto_nav_ui_set_music_page_enabled(uint8_t enabled);
void moto_nav_ui_set_music_command_callback(
    moto_music_command_callback_t callback,
    void *context);

#ifdef __cplusplus
}
#endif

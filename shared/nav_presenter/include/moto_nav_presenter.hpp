#pragma once

#include "moto_nav_ui.h"
#include "moto_curve_zoom.hpp"
#include "nav_core/nav_core.hpp"

#include <string>

namespace moto::nav {

#ifdef MOTO_NAV_PRESENTER_HEADLESS
// Full route projection for Android; independent segments prevent false
// connections when a route leaves and later re-enters the viewport.
std::vector<float> project_full_route_segments(
    Gcj02Point origin, double heading, const std::vector<Gcj02Point>& points);
#endif

// Deterministic bridge between the shared navigation model and the shared
// LVGL view. The char pointers in ui_state() remain valid until the next
// update() call or destruction of this presenter.
class NavPresenter {
 public:
  NavPresenter();
  NavPresenter(const NavPresenter&) = delete;
  NavPresenter& operator=(const NavPresenter&) = delete;
  NavPresenter(NavPresenter&&) = delete;
  NavPresenter& operator=(NavPresenter&&) = delete;

  void update(const NavSnapshot& snapshot);
  // Shared contextual zoom and HUD, without geographic map projection.
  void update_zoom_only(const NavSnapshot& snapshot);
  // Complete metadata/projection for the SAME snapshot after update_zoom_only.
  // Do not advance the spatial zoom hysteresis a second time on fallback.
  void prepare_geometry_metadata(const NavSnapshot& snapshot);
  void project_current_geometry(const NavSnapshot& snapshot);
  // Protected hybrid render after update_zoom_only: exact legacy overlays.
  // Active speed alerts snap against the exact legacy route, which is also
  // retained by the caller. No projection of expensive context roads.
  void project_current_overlays(const NavSnapshot& snapshot);
  // Offload: map authoritative HUD only, without geographic fingerprint,
  // projection or local zoom policy. Caller supplies complete map geometry.
  void update_hud_only(const NavSnapshot& snapshot);
  // Diagnostic-only fixed scale; zero restores normal contextual zoom.
  void set_benchmark_zoom(double factor) noexcept { benchmark_zoom_ = factor; }
  // Simulator-only A/B experiment; default OFF on every target (including ESP32).
  void set_experimental_curve_zoom_enabled(bool enabled) noexcept;
  void set_geometry_aware_zoom_enabled(bool enabled) noexcept {
    geometry_aware_zoom_enabled_ = enabled;
  }
  [[nodiscard]] double applied_zoom_factor() const noexcept;
  [[nodiscard]] const moto_ui_state_t& ui_state() const;

  // Applies the last mapped state to the platform-independent LVGL UI API.
  // LVGL initialization remains the responsibility of the platform adapter.
  void apply_to_lvgl() const;

 private:
  void map_hud(const NavSnapshot& snapshot);
  std::string road_name_;
  std::string next_road_name_;
  moto_ui_state_t ui_state_{};
  bool experimental_curve_zoom_enabled_ = false;
  bool geometry_aware_zoom_enabled_ = false;
  double applied_zoom_factor_ = 1.0;
  double benchmark_zoom_ = 0.0;
  // Simulator-only spatial hysteresis. Distance, not snapshot count, prevents
  // an irregular GPS cadence from releasing a hairpin in its middle.
  double curve_zoom_held_ = 1.0;
  double curve_distance_since_detection_m_ = 0.0;
  double curve_prev_lat_ = 0.0;
  double curve_prev_lon_ = 0.0;
  std::uint32_t curve_route_identity_ = 0;
  bool curve_prev_fix_ = false;

  // Navigation can temporarily report no upcoming maneuver while the rider is
  // still inside a roundabout. Retain the last close-approach zoom using actual
  // distance travelled, then release it gradually; never hold across routes.
  double roundabout_zoom_held_ = 1.0;
  double roundabout_distance_since_apex_m_ = 0.0;
  double roundabout_prev_lat_ = 0.0;
  double roundabout_prev_lon_ = 0.0;
  std::uint32_t roundabout_route_identity_ = 0;
  std::uint32_t roundabout_route_generation_ = 0;
  bool roundabout_prev_fix_ = false;
};

}  // namespace moto::nav

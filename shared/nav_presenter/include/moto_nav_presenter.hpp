#pragma once

#include "moto_nav_ui.h"
#ifdef __EMSCRIPTEN__
#include "moto_map_perspective.hpp"
#endif
#include "moto_curve_zoom.hpp"
#include "nav_core/nav_core.hpp"

#include <string>

namespace moto::nav {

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
  // Diagnostic-only fixed scale; zero restores normal contextual zoom.
  void set_benchmark_zoom(double factor) noexcept { benchmark_zoom_ = factor; }
  // Simulator-only A/B experiment; default OFF on every target (including ESP32).
  void set_experimental_curve_zoom_enabled(bool enabled) noexcept;
  void set_geometry_aware_zoom_enabled(bool enabled) noexcept {
    geometry_aware_zoom_enabled_ = enabled;
  }
#ifdef __EMSCRIPTEN__
  void set_perspective(unsigned percent, bool flatten) noexcept {
    perspective_percent_ = std::min(
        percent, moto::ui::perspective::kMaxPerspectivePercent);
    perspective_flatten_ = flatten;
  }
  void set_perspective_adaptive(bool enabled) noexcept { perspective_adaptive_=enabled; }
  void clear_replay_extension() noexcept { replay_extension_count_ = 0; }
  void add_replay_extension_point(Gcj02Point point) noexcept {
    if(replay_extension_count_<replay_extension_.size())
      replay_extension_[replay_extension_count_++]=point;
  }
#endif
  [[nodiscard]] double applied_zoom_factor() const noexcept;
  [[nodiscard]] const moto_ui_state_t& ui_state() const;

  // Applies the last mapped state to the platform-independent LVGL UI API.
  // LVGL initialization remains the responsibility of the platform adapter.
  void apply_to_lvgl() const;

 private:
  std::string road_name_;
  std::string next_road_name_;
  moto_ui_state_t ui_state_{};
  bool experimental_curve_zoom_enabled_ = false;
  bool geometry_aware_zoom_enabled_ = false;
  double applied_zoom_factor_ = 1.0;
  double benchmark_zoom_ = 0.0;
#ifdef __EMSCRIPTEN__
  unsigned perspective_percent_ = 0;
  bool perspective_flatten_ = false;
  bool perspective_adaptive_ = false;
  std::array<Gcj02Point, MOTO_UI_ROUTE_POINT_CAPACITY> replay_extension_{};
  std::size_t replay_extension_count_ = 0;
#endif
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

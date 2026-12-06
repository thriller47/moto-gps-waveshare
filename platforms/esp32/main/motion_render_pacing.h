#pragma once

#include <cmath>
#include <cstdint>

// Pure pacing policy shared by the ESP32 render task and host regression tests.
// Only IMU/motion renders are throttled. Navigation, route, scene, connection,
// media, and waypoint events bypass this policy.
namespace moto::nav {
constexpr std::uint32_t kMovingMotionPeriodMs = 16;   // nominal 62.5 Hz; display/TE can coalesce
constexpr std::uint32_t kIdleMotionPeriodMs = 250;     // at most 4 Hz
constexpr float kIdleSpeedThresholdMps = 0.5F;
constexpr float kIdleHeadingDeltaDeg = 1.5F;

inline float shortest_heading_delta_deg(float previous, float current) {
  float delta = std::fmod(std::abs(current - previous), 360.0F);
  if(delta > 180.0F) delta = 360.0F - delta;
  return delta;
}

inline std::uint32_t motion_render_period_ms(float speed_mps,
                                              float last_heading_deg,
                                              float next_heading_deg) {
  const bool stationary = std::isfinite(speed_mps) &&
      speed_mps >= 0.0F && speed_mps < kIdleSpeedThresholdMps;
  const bool heading_stable = std::isfinite(last_heading_deg) &&
      std::isfinite(next_heading_deg) &&
      shortest_heading_delta_deg(last_heading_deg, next_heading_deg) <
          kIdleHeadingDeltaDeg;
  return stationary && heading_stable ? kIdleMotionPeriodMs
                                      : kMovingMotionPeriodMs;
}

inline std::uint32_t remaining_motion_wait_ms(std::uint64_t last_render_ms,
                                               std::uint64_t now_ms,
                                               std::uint32_t period_ms) {
  if(last_render_ms == 0 || now_ms < last_render_ms ||
     now_ms - last_render_ms >= period_ms) return 0;
  return static_cast<std::uint32_t>(period_ms - (now_ms - last_render_ms));
}
// The moving period is start-to-start, not completion-to-start. Keep the
// idle throttle completion-based so stationary power behaviour is unchanged.
// Only a successful UI apply advances either clock. A timeout/retry or an
// empty request must not consume a motion slot or change the applied heading.
class MotionRenderPacingClock {
 public:
  std::uint32_t wait_ms(std::uint64_t now_ms, std::uint32_t period_ms) const {
    const auto reference = period_ms == kIdleMotionPeriodMs
        ? last_complete_ms_ : last_start_ms_;
    return remaining_motion_wait_ms(reference, now_ms, period_ms);
  }

  float last_heading_deg() const { return last_heading_deg_; }

  void record_result(bool applied, std::uint64_t start_ms,
                     std::uint64_t complete_ms, float heading_deg) {
    if (!applied) return;
    last_start_ms_ = start_ms;
    last_complete_ms_ = complete_ms;
    last_heading_deg_ = heading_deg;
  }

 private:
  std::uint64_t last_start_ms_ = 0;
  std::uint64_t last_complete_ms_ = 0;
  float last_heading_deg_ = 0.0F;
};

}  // namespace moto::nav

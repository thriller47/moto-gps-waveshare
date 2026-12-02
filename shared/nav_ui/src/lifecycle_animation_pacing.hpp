#pragma once

#include <cstdint>

namespace moto_lifecycle_animation {
constexpr std::uint32_t kFramePeriodMs = 33;
constexpr std::uint32_t kPhaseUnitsPerDegree = 40;
constexpr std::uint32_t kFullPhase = 360 * kPhaseUnitsPerDegree;

// Preserve the original angular rates (5 or 9 degrees per 40 ms),
// independent of LVGL timer jitter; keep fractional degrees across ticks.
constexpr std::uint16_t advance_phase(std::uint16_t phase_units,
                                     std::uint32_t elapsed_ms,
                                     bool connecting) {
    const std::uint32_t rate = connecting ? 9U : 5U;
    return static_cast<std::uint16_t>(
        (phase_units + (elapsed_ms % kFullPhase) * rate) % kFullPhase);
}

constexpr std::uint16_t degrees(std::uint16_t phase_units) {
    return static_cast<std::uint16_t>(phase_units / kPhaseUnitsPerDegree);
}
}  // namespace moto_lifecycle_animation

#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include "moto_nav_ui.h"

// Road-only screen-plane homography. Inputs already heading-up and zoomed.
namespace moto::ui::perspective {
constexpr float kWidth = static_cast<float>(MOTO_UI_CANVAS_WIDTH);
constexpr float kScale = kWidth / 360.0F;
constexpr float kBaseAnchorY = 196.0F * kScale;
constexpr unsigned kMaxPerspectivePercent = 250U;
static_assert(kMaxPerspectivePercent <= UINT8_MAX, "Perspective telemetry must fit in uint8_t");
struct Point { float x; float y; };
inline float anchor_y(unsigned percent) noexcept {
    // Keep the rider inside the existing map viewport above the HUD.
    // More perspective beyond 100 changes optics, not the marker position.
    return kBaseAnchorY + 14.0F * kScale *
        (static_cast<float>(std::min(percent, 100U)) / 100.0F);
}
inline unsigned effective_percent(unsigned requested, double zoom,
                                  bool flatten, bool usable, bool adaptive=false) noexcept {
    if (!usable || !std::isfinite(zoom)) return 0;
    requested = std::min(requested, kMaxPerspectivePercent);
    if (!flatten && !adaptive) return requested;
    // Legacy flatten-to-2D has precedence. Adaptive retains at least
    // two thirds of the selected perspective (150 -> 100 at strong zoom).
    const double max_zoom=flatten?2.0:2.5;
    const double t = std::clamp((zoom - 1.15) / (max_zoom - 1.15), 0.0, 1.0);
    const double amount=flatten?1.0:1.0/3.0;
    return static_cast<unsigned>(std::lround(requested * (1.0 - amount*t*t*(3.0-2.0*t))));
}
inline Point project(float right, float forward, unsigned percent) noexcept {
    const float strength = static_cast<float>(
        std::min(percent, kMaxPerspectivePercent)) / 100.0F;
    // Floor only reached far below viewport, preventing a pole/inverted roads.
    const float w = std::max(0.55F, 1.0F + (0.55F/kWidth)*strength*forward);
    return {std::clamp(kWidth/2.0F + right/w, -2000.0F, 2000.0F),
            std::clamp(anchor_y(percent) - forward*(1.0F-0.22F*strength)/w,
                       -2000.0F, 2000.0F)};
}
} // namespace moto::ui::perspective

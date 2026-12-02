#pragma once
#include <cstdint>

namespace moto::display_profile {
constexpr std::uint32_t kMagic = 0x44504631U;
constexpr bool valid_clock(std::uint32_t mhz) noexcept {
  return mhz == 30 || mhz == 40 || mhz == 60 || mhz == 80;
}
constexpr std::uint32_t kPacingBit = 0x100U;
constexpr std::uint32_t clock(std::uint32_t token) noexcept {
  return (token & ~kPacingBit) >> 1;
}
constexpr bool paced(std::uint32_t token) noexcept { return (token & kPacingBit) != 0; }
constexpr std::uint32_t pack(std::uint32_t mhz, bool early, bool pace = false) noexcept {
  return valid_clock(mhz) && (!pace || mhz == 30)
      ? (mhz << 1) | (early ? 1U : 0U) | (pace ? kPacingBit : 0U) : 0;
}
constexpr std::uint32_t kReference = pack(30, false);
constexpr std::uint32_t boot_profile(bool software_reset, std::uint32_t magic,
                                    std::uint32_t token,
                                    std::uint32_t inverse) noexcept {
  return software_reset && magic == kMagic && inverse == ~token &&
      token != 0 && pack(clock(token), (token & 1U) != 0, paced(token)) == token
      ? token : kReference;
}
// Pace the normal LVGL refresh timer relative to the last accepted TE edge.
// Estimate preparation (render start -> first flush), allow scheduling margin,
// never busy-wait or force a redraw. Late frames re-anchor at the next edge.
constexpr bool usable_period(std::uint32_t period_us) noexcept {
  return period_us >= 15'000 && period_us <= 18'500;
}
constexpr std::uint32_t prepare_lead(std::uint32_t prepare_us) noexcept {
  return prepare_us > 12'000 ? 15'000 : prepare_us < 2'000 ? 5'000 : prepare_us + 3'000;
}
constexpr std::uint32_t next_refresh_ms(std::int64_t now, std::int64_t edge,
    std::uint32_t period_us, std::uint32_t prepare_us, std::uint32_t fallback) noexcept {
  if (edge <= 0 || !usable_period(period_us) || now < edge ||
      now - edge > static_cast<std::int64_t>(period_us) * 3) return fallback;
  const auto remaining = edge + static_cast<std::int64_t>(period_us) * 2 -
      prepare_lead(prepare_us) - now;
  return remaining <= 1'000 ? 1U : static_cast<std::uint32_t>(remaining / 1'000);
}
// Reject a too-early pulse only when the intended second pulse is within
// the existing bounded TE wait budget; otherwise keep the normal gate.
constexpr std::int64_t earliest_edge(std::int64_t now, std::int64_t edge,
    std::uint32_t period_us) noexcept {
  if (edge <= 0 || now < edge || !usable_period(period_us)) return 0;
  const auto target = edge + static_cast<std::int64_t>(period_us) * 2;
  return target >= now && target - now <= 20'000
      ? target - static_cast<std::int64_t>(period_us) / 2 : 0;
}
// GPIO polarity is inferred from pulse durations, not hardcoded.
__attribute__((always_inline)) inline constexpr int te_edge(bool high_is_short, bool early) noexcept {
  return early ? (high_is_short ? 1 : 0) : (high_is_short ? 0 : 1);
}
} // namespace moto::display_profile

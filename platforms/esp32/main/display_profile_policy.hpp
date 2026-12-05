#pragma once
#include <cstdint>

namespace moto::display_profile {
constexpr std::uint32_t kMagic = 0x44504631U;
constexpr bool valid_clock(std::uint32_t mhz) noexcept {
  return mhz == 30 || mhz == 40 || mhz == 60 || mhz == 80;
}
constexpr std::uint32_t kPacingBit = 0x100U;
constexpr std::uint32_t kCore1Bit = 0x200U;
constexpr std::uint32_t kTeOffBit = 0x400U;
constexpr std::uint32_t kBenchBit = 0x800U;
constexpr std::uint32_t kDualCoreBit = 0x1000U;
constexpr std::uint32_t kFineDirtyBit = 0x2000U;
constexpr std::uint32_t kCompactDirtyBit = 0x4000U;
constexpr std::uint32_t kAutoBenchBit = 0x8000U;
constexpr std::uint32_t clock(std::uint32_t token) noexcept {
  return (token & ~(kPacingBit | kCore1Bit | kTeOffBit | kBenchBit | kDualCoreBit | kFineDirtyBit | kCompactDirtyBit | kAutoBenchBit)) >> 1;
}
constexpr bool paced(std::uint32_t token) noexcept { return (token & kPacingBit) != 0; }
constexpr bool core1(std::uint32_t token) noexcept { return (token & kCore1Bit) != 0; }
constexpr bool te_off(std::uint32_t token) noexcept { return (token & kTeOffBit) != 0; }
constexpr bool bench(std::uint32_t token) noexcept { return (token & kBenchBit) != 0; }
constexpr bool dual_core(std::uint32_t token) noexcept { return (token & kDualCoreBit) != 0; }
constexpr bool fine_dirty(std::uint32_t token) noexcept { return (token & kFineDirtyBit) != 0; }
constexpr bool compact_dirty(std::uint32_t token) noexcept { return (token & kCompactDirtyBit) != 0; }
constexpr bool auto_bench(std::uint32_t token) noexcept { return (token & kAutoBenchBit) != 0; }
constexpr std::uint32_t pack(std::uint32_t mhz, bool early, bool pace = false,
    bool pin_core1 = false, bool disable_te = false, bool stationary_bench = false, bool separate_cores = false, bool fine_tiles = false, bool compact_tiles = false, bool automatic_bench = false) noexcept {
  return valid_clock(mhz) && (!(pace || pin_core1 || disable_te || stationary_bench || separate_cores || fine_tiles || compact_tiles || automatic_bench) || mhz == 30)
      && !(pace && disable_te) && (!separate_cores || pin_core1) && (!compact_tiles || fine_tiles) && !(automatic_bench && stationary_bench)
      ? (mhz << 1) | (early ? 1U : 0U) | (pace ? kPacingBit : 0U) |
        (pin_core1 ? kCore1Bit : 0U) | (disable_te ? kTeOffBit : 0U) |
        (stationary_bench ? kBenchBit : 0U) |
        (separate_cores ? kDualCoreBit : 0U) |
        (fine_tiles ? kFineDirtyBit : 0U) |
        (compact_tiles ? kCompactDirtyBit : 0U) |
        (automatic_bench ? kAutoBenchBit : 0U) : 0;
}
// Road-tested normal profile; diagnostic tokens remain one-shot.
constexpr std::uint32_t kReference = pack(30, false, false, true, true, false, true);
static_assert(kReference == 5692U);
constexpr std::uint32_t boot_profile(bool software_reset, std::uint32_t magic,
                                    std::uint32_t token,
                                    std::uint32_t inverse) noexcept {
  return software_reset && magic == kMagic && inverse == ~token &&
      token != 0 && pack(clock(token), (token & 1U) != 0, paced(token), core1(token), te_off(token), bench(token), dual_core(token), fine_dirty(token), compact_dirty(token), auto_bench(token)) == token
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
// Phase of render start relative to a recent selected TE edge. No estimate
// if the probe has gone stale. -1 denotes no usable observation.
constexpr std::int64_t render_phase_us(std::int64_t start, std::int64_t edge,
    std::uint32_t period) noexcept {
  return usable_period(period) && edge > 0 && start >= edge &&
      start - edge < static_cast<std::int64_t>(period) * 2
      ? (start - edge) % period : -1;
}
// Nearest whole panel period between accepted flush gates. A long idle
// interval is still an interval, not proof of a missed rendering deadline.
constexpr std::uint32_t edge_cycles(std::int64_t previous, std::int64_t current,
    std::uint32_t period) noexcept {
  return previous > 0 && current > previous && usable_period(period)
      ? static_cast<std::uint32_t>((current - previous + period / 2) / period) : 0;
}
// GPIO polarity is inferred from pulse durations, not hardcoded.
__attribute__((always_inline)) inline constexpr int te_edge(bool high_is_short, bool early) noexcept {
  return early ? (high_is_short ? 1 : 0) : (high_is_short ? 0 : 1);
}
} // namespace moto::display_profile

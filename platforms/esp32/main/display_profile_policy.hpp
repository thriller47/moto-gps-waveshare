#pragma once
#include <cstdint>

namespace moto::display_profile {
constexpr std::uint32_t kMagic = 0x44504631U;
constexpr bool valid_clock(std::uint32_t mhz) noexcept {
  return mhz == 30 || mhz == 40 || mhz == 60 || mhz == 80;
}
constexpr std::uint32_t pack(std::uint32_t mhz, bool early) noexcept {
  return valid_clock(mhz) ? (mhz << 1) | (early ? 1U : 0U) : 0;
}
constexpr std::uint32_t kReference = pack(30, false);
constexpr std::uint32_t boot_profile(bool software_reset, std::uint32_t magic,
                                    std::uint32_t token,
                                    std::uint32_t inverse) noexcept {
  return software_reset && magic == kMagic && inverse == ~token &&
      valid_clock(token >> 1) ? token : kReference;
}
// GPIO polarity is inferred from pulse durations, not hardcoded.
__attribute__((always_inline)) inline constexpr int te_edge(bool high_is_short, bool early) noexcept {
  return early ? (high_is_short ? 1 : 0) : (high_is_short ? 0 : 1);
}
} // namespace moto::display_profile

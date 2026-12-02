#pragma once
#include <cstdint>
namespace moto_auto_benchmark {
struct Phase { const char* name; unsigned zoom; unsigned rate_dps; std::uint32_t duration_ms; };
inline constexpr Phase phases[] = {
    {"static",1,0,10000}, {"slow",1,30,20000}, {"normal",1,60,20000},
    {"fast",1,120,20000}, {"roundabout_scale",2,60,20000}, {"hairpin_scale",4,90,20000},
};
inline constexpr int kPhaseCount = sizeof(phases) / sizeof(phases[0]);
// Use the absolute phase time, never accumulate per-tick rounding or scheduler drift.
constexpr float heading_deg(const Phase& p, std::uint64_t elapsed_ms) {
    return static_cast<float>((elapsed_ms * p.rate_dps) % 360000ULL) / 1000.0F;
}
constexpr std::uint32_t duration_ms() {
    std::uint32_t sum = 0;
    for (const auto& p : phases) sum += p.duration_ms;
    return sum;
}
static_assert(kPhaseCount == 6 && duration_ms() == 110000, "benchmark duration");
static_assert(heading_deg(phases[2], 6000) == 0.0F && heading_deg(phases[3], 1000) == 120.0F, "heading wrap");
} // namespace moto_auto_benchmark

#pragma once
#include <cstdint>
namespace moto_auto_benchmark {
struct Phase { const char* name; unsigned zoom; unsigned rate_dps; std::uint32_t duration_ms; };
inline constexpr Phase phases[] = {
    {"static",1,0,10000}, {"slow",1,30,20000}, {"normal",1,60,20000},
    {"fast",1,120,20000}, {"roundabout_scale",2,60,20000}, {"hairpin_scale",4,90,20000},
};
inline constexpr int kPhaseCount = sizeof(phases) / sizeof(phases[0]);
// Dense-v1: deterministic synthetic scene, not a GPS replay. Same timing
// and route as grid-v1. Mix straight streets, bends, a ring and exits.
inline constexpr int kDenseRoadCount = 20;
inline constexpr int kDenseVertices = 8;
struct LocalPoint { int east; int north; };
constexpr LocalPoint dense_point(int road, int vertex) {
    constexpr LocalPoint ring[] = {
        {0, 65}, {51, 49}, {64, -3}, {28, -59},
        {-28, -59}, {-64, -3}, {-51, 49}, {0, 65}
    };
    if (road == 0) return ring[vertex];
    if (road <= 4) {
        const auto start = ring[(road - 1) * 2];
        constexpr int distances[] = {0, 18, 38, 65, 100, 145, 202, 270};
        const int d = distances[vertex];
        const int bend = vertex > 2 ? (vertex - 2) * (road % 2 ? 3 : -3) : 0;
        return {start.east + (start.east > 0 ? d : start.east < 0 ? -d : 0) + bend,
                start.north + (start.north > 0 ? d : -d)};
    }
    constexpr int along[] = {-315, -245, -161, -76, 14, 105, 208, 326};
    const int cross = ((road - 5) % 8 - 4) * 68 + (road % 3) * 11;
    const int shift = (road % 5 - 2) * 19;
    const int bend = road % 3 == 0 ? 0 : road % 3 == 1
        ? ((vertex * 3 + road) % 7 - 3) * 5
        : (vertex < 4 ? vertex * 5 : 20 - (vertex - 4) * 8);
    return road < 13 ? LocalPoint{along[vertex] + shift, cross + bend}
                     : LocalPoint{cross + bend, along[vertex] + shift};
}
static_assert(kDenseRoadCount * kDenseVertices == 160, "Android scene budget");
static_assert(dense_point(0, 0).east == dense_point(0, 7).east &&
              dense_point(0, 0).north == dense_point(0, 7).north, "closed ring");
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

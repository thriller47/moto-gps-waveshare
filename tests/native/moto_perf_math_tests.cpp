#include "moto_perf_math.hpp"
#include "../../platforms/esp32/main/display_profile_policy.hpp"
#include "../../platforms/esp32/main/auto_benchmark_policy.hpp"
#include <cstdint>
#include <cstdio>
#include <initializer_list>

int main() {
  // Dense-v1 stays within the Android scene budget; consecutive vertices
  // differ and exits start on ring vertices.
  for(int road = 0; road < moto_auto_benchmark::kDenseRoadCount; ++road) {
    for(int vertex = 1; vertex < moto_auto_benchmark::kDenseVertices; ++vertex) {
      const auto a = moto_auto_benchmark::dense_point(road, vertex - 1);
      const auto b = moto_auto_benchmark::dense_point(road, vertex);
      if(a.east == b.east && a.north == b.north) return 80;
    }
  }
  for(int road = 1; road <= 4; ++road) {
    const auto a = moto_auto_benchmark::dense_point(0, (road - 1) * 2);
    const auto b = moto_auto_benchmark::dense_point(road, 0);
    if(a.east != b.east || a.north != b.north) return 81;
  }
  std::uint64_t d = 999;
  if(!moto_perf::delta(100, 5100, d) || d != 5000) return 1;
  if(moto_perf::delta(5100, 100, d) || d != 0) return 2;
  if(moto_perf::percentage(0, 5000000) != 0) return 3;
  if(moto_perf::percentage(2500000, 5000000) != 50) return 4;
  if(moto_perf::percentage(5000000, 5000000) != 100) return 5;
  if(moto_perf::percentage(6000000, 5000000) != 100) return 6;
  if(moto_perf::busy_from_idle(4000000, 5000000) != 20) return 7;
  if(moto_perf::busy_from_idle(0, 5000000) != 100) return 8;
  using namespace moto::display_profile;
  if (kReference != 5692U || clock(kReference) != 30 ||
      !core1(kReference) || !dual_core(kReference) || !te_off(kReference) ||
      paced(kReference) || bench(kReference) || auto_bench(kReference) ||
      fine_dirty(kReference) || compact_dirty(kReference) || (kReference & 1U)) return 35;
  const auto te_on = pack(30, false, false, true, false, false, true);
  if (te_on != 4668U || boot_profile(true, kMagic, te_on, ~te_on) != te_on ||
      boot_profile(false, kMagic, te_on, ~te_on) != kReference) return 36;
  for (std::uint32_t mhz : {30U, 40U, 60U, 80U}) {
    for (bool early : {false, true}) {
      auto token = pack(mhz, early);
      if (token != mhz * 2 + early) return 9;
      if (boot_profile(true, kMagic, token, ~token) != token) return 10;
      if (boot_profile(false, kMagic, token, ~token) != kReference) return 11;
      if (boot_profile(true, 0, token, ~token) != kReference) return 12;
      if (boot_profile(true, kMagic, token, token) != kReference) return 13;
    }
  }
  if (pack(50, true) != 0 ||
      boot_profile(true, kMagic, 101, ~101U) != kReference) return 14;
  if (te_edge(true, false) != 0 || te_edge(true, true) != 1 ||
      te_edge(false, false) != 1 || te_edge(false, true) != 0) return 15;
  const auto paced_token = pack(30, true, true);
  if (paced_token != 317U || clock(paced_token) != 30 || !paced(paced_token) ||
      pack(40, false, true) != 0) return 16;
  if (boot_profile(true, kMagic, paced_token, ~paced_token) != paced_token ||
      boot_profile(false, kMagic, paced_token, ~paced_token) != kReference) return 17;
  // 60.18 Hz: last flush edge=100ms, ready=103ms, prep=6ms -> next
  // start at ~124ms, next intended flush at 133.232ms.
  if (next_refresh_ms(103000, 100000, 16616, 6000, 25) != 21) return 18;
  if (next_refresh_ms(135000, 100000, 16616, 6000, 25) != 1) return 19;
  if (next_refresh_ms(103000, 100000, 25000, 6000, 25) != 25) return 20;
  if (earliest_edge(125000, 100000, 16616) != 124924 ||
      earliest_edge(101000, 100000, 16616) != 0 ||
      earliest_edge(140000, 100000, 16616) != 0) return 21;
  const auto isolated = pack(30, false, false, true, true);
  if (isolated != 1596U || clock(isolated) != 30 || !core1(isolated) || !te_off(isolated) ||
      pack(30, false, true, true, true) != 0 || pack(40, false, false, true, false) != 0) return 22;
  if (boot_profile(true, kMagic, isolated, ~isolated) != isolated ||
      boot_profile(false, kMagic, isolated, ~isolated) != kReference) return 23;
  const auto bench_token = pack(30, false, false, false, false, true);
  if (bench_token != 2108U || !bench(bench_token) || clock(bench_token) != 30 ||
      bench(kReference) || pack(40, false, false, false, false, true) != 0 ||
      boot_profile(true, kMagic, bench_token, ~bench_token) != bench_token ||
      boot_profile(false, kMagic, bench_token, ~bench_token) != kReference) return 30;
  const auto dual_token = pack(30, false, false, true, false, true, true);
  if (dual_token != 6716U || !dual_core(dual_token) || !core1(dual_token) ||
      !bench(dual_token) || clock(dual_token) != 30 || !dual_core(kReference) ||
      pack(30, false, false, false, false, true, true) != 0 ||
      pack(40, false, false, true, false, false, true) != 0 ||
      boot_profile(true, kMagic, dual_token, ~dual_token) != dual_token ||
      boot_profile(false, kMagic, dual_token, ~dual_token) != kReference) return 31;
  const auto fine_token = pack(30, false, false, true, false, true, true, true);
  if (fine_token != 14908U || !fine_dirty(fine_token) || !dual_core(fine_token) ||
      clock(fine_token) != 30 || fine_dirty(kReference) ||
      pack(40, false, false, false, false, false, false, true) != 0 ||
      boot_profile(true, kMagic, fine_token, ~fine_token) != fine_token ||
      boot_profile(false, kMagic, fine_token, ~fine_token) != kReference) return 32;
  const auto compact_token = pack(30, false, false, true, false, true, true, true, true);
  if (compact_token != 31292U || !compact_dirty(compact_token) || !fine_dirty(compact_token) ||
      clock(compact_token) != 30 || compact_dirty(fine_token) || compact_dirty(kReference) ||
      pack(30, false, false, false, false, false, false, false, true) != 0 ||
      pack(40, false, false, false, false, false, false, true, true) != 0 ||
      boot_profile(true, kMagic, compact_token, ~compact_token) != compact_token ||
      boot_profile(false, kMagic, compact_token, ~compact_token) != kReference) return 33;
  const auto auto_token = pack(30, false, false, true, true, false, true, false, false, true);
  if (auto_token != 38460U || !auto_bench(auto_token) || bench(auto_token) ||
      clock(auto_token) != 30 || auto_bench(kReference) ||
      pack(30, false, false, true, true, true, true, false, false, true) != 0 ||
      pack(40, false, false, false, false, false, false, false, false, true) != 0 ||
      boot_profile(true, kMagic, auto_token, ~auto_token) != auto_token ||
      boot_profile(false, kMagic, auto_token, ~auto_token) != kReference) return 34;
  if (render_phase_us(106000, 100000, 16600) != 6000 ||
      render_phase_us(120000, 100000, 16600) != 3400 ||
      render_phase_us(140000, 100000, 16600) != -1) return 24;
  if (edge_cycles(100000, 133200, 16600) != 2 ||
      edge_cycles(100000, 149800, 16600) != 3 ||
      edge_cycles(0, 149800, 16600) != 0) return 25;
  std::puts("moto perf interval math and display profile policy passed");
  return 0;
}

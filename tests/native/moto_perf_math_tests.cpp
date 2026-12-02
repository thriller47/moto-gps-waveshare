#include "moto_perf_math.hpp"
#include "../../platforms/esp32/main/display_profile_policy.hpp"
#include <cstdint>
#include <cstdio>
#include <initializer_list>

int main() {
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
  std::puts("moto perf interval math and display profile policy passed");
  return 0;
}

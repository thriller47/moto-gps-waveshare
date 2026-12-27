#include "signal_radio_buffers.h"
#include <cstdlib>

using moto::signal::RadioBuffer;
static int live = 0;
static void check(bool ok) { if (!ok) std::abort(); }
static uint8_t* allocate(std::size_t n, bool fail) {
  if (fail) return nullptr;
  auto* p = static_cast<uint8_t*>(std::malloc(n));
  check(p);
  ++live;
  return p;
}
static void release(void* p) { check(p); --live; std::free(p); }
static void play(bool fail_encoded, bool fail_pcm, bool cancelled) {
  RadioBuffer encoded(allocate(4096, fail_encoded), release);
  RadioBuffer pcm(allocate(16384, fail_pcm), release);
  if (!encoded || !pcm) return;
  if (cancelled) return;
  encoded.get()[0] = 1;
  pcm.get()[16383] = 2;
}

int main() {
  for (int i = 0; i < 100; ++i) {
    play(false, false, true); check(live == 0);
    play(false, false, false); check(live == 0);
    play(true, false, false); check(live == 0);
    play(false, true, false); check(live == 0);
    play(true, true, false); check(live == 0);
  }
}

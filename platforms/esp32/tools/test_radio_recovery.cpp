// Host only: g++ -std=c++17 -Wall -Wextra -Werror test_radio_recovery.cpp -o test_radio
#include "../main/signal_radio_recovery.h"
#include <cassert>
#include <initializer_list>
using Radio = moto::signal::RadioRecovery;
using Action = Radio::Action;

int main() {
  Radio r;
  assert(r.poll(0, true, false) == Action::Wait);
  r.select(4);
  assert(r.poll(0, true, false) == Action::Play);
  assert(r.defer(0, true) == 1);
  assert(r.poll(999, false, false) == Action::Wait);
  assert(r.poll(1000, false, false) == Action::Connect);
  int now = 1000;
  for (int delay : {2, 4, 8, 15, 15, 15}) {
    now += 20;
    assert(r.poll(now, false, false) == Action::Wait);
    now += delay * 1000;
    assert(r.poll(now - 1, false, false) == Action::Wait);
    assert(r.poll(now, false, false) == Action::Connect);
  }
  r.select(7);
  assert(r.poll(now + 1, false, true) == Action::Wait);
  assert(r.poll(now + 2, true, false) == Action::Play);
  assert(r.station() == 7);
  assert(r.defer(now, true) == 1);
  // Dropped HTTP stream while Wi-Fi remains connected.
  assert(r.poll(now + 999, true, false) == Action::Wait);
  assert(r.poll(now + 1000, true, false) == Action::Play);
  assert(r.defer(now + 1000) == 2);
  r.cancel();
  assert(r.poll(now + 90000, true, false) == Action::Wait);
  assert(!r.active());

  // A missing DHCP response must neither spin nor block stop.
  r.select(1);
  assert(r.poll(0, false, false) == Action::Connect);
  assert(r.poll(14999, false, true) == Action::Wait);
  assert(r.poll(15000, false, true) == Action::AbortConnect);
  assert(r.poll(15999, false, false) == Action::Wait);
  assert(r.poll(16000, false, false) == Action::Connect);
  r.cancel();
  assert(r.poll(17000, true, false) == Action::Wait);
  r.select(2);
  assert(r.poll(17001, true, false) == Action::Play);
  assert(r.station() == 2);
}

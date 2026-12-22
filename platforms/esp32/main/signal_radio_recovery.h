#pragma once
#include <cstdint>

namespace moto::signal {
// Only the console task owns this state. All deadlines use monotonic milliseconds.
class RadioRecovery {
 public:
  enum class Action { Wait, Connect, AbortConnect, Play };
  int station() const { return station_; }
  bool active() const { return station_ >= 0; }
  void cancel() { *this = RadioRecovery{}; }
  void select(int station) {
    // Switching preset does not restart an association already in progress.
    station_ = station;
    if (!connecting_) { due_ = 0; step_ = 0; }
  }
  int defer(std::int64_t now, bool played = false) {
    if (played) step_ = 0;
    const int seconds = step_ < 4 ? (1 << step_) : 15;
    if (step_ < 4) ++step_;
    connecting_ = false;
    due_ = now + seconds * 1000;
    return seconds;
  }
  Action poll(std::int64_t now, bool has_ip, bool pending) {
    if (!active()) return Action::Wait;
    if (connecting_) {
      if (has_ip) {
        connecting_ = false;
        due_ = now;
      } else {
        if (pending && now < due_) return Action::Wait;
        defer(now);
        return pending ? Action::AbortConnect : Action::Wait;
      }
    }
    if (now < due_) return Action::Wait;
    if (has_ip) return Action::Play;
    connecting_ = true;
    due_ = now + 15000;
    return pending ? Action::Wait : Action::Connect;
  }

 private:
  int station_ = -1;
  int step_ = 0;
  bool connecting_ = false;
  std::int64_t due_ = 0;
};
}  // namespace moto::signal

#pragma once
#include "signal_serial_line.h"
#include <atomic>
#include <cstddef>
#include <cstdint>

// Single-producer (LVGL task), single-consumer (radio console / decoder task)
// control channel. No LVGL calls from the audio task.
namespace moto::signal {
struct RadioUiControl {
  std::atomic<int> play_station{-1};
  std::atomic<bool> stop{false};
  std::atomic<bool> leaving{false};
  std::atomic<int> volume{-1};
  std::atomic<int> wifi_request{0}; // +1 connect saved Wi-Fi, -1 disconnect
};
bool radio_ui_start(RadioUiControl& control);
enum class RadioStatus { Off, Starting, Recovering, Playing };
void radio_ui_status(const char* station, RadioStatus status, int volume);
void radio_ui_wifi_status(bool connected);
}  // namespace moto::signal

class SignalWifi;
using RadioInput = moto::signal::SerialLine<160>;
enum class RadioResult { End, Retry, RetryAfterAudio };
RadioResult signal_radio_play_test(std::size_t station_index, moto::signal::RadioUiControl* ui,
                                   const SignalWifi& wifi, int& volume, RadioInput& input);

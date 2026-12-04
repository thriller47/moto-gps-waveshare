#pragma once
#include <cstdint>

// All phase/begin/end calls are made under the existing LVGL lock.
// No active profiling during splash, radio, or normal navigation.
void moto_flush_profile_phase(int previous, int next);
void moto_flush_profile_begin(std::int64_t now_us);
void moto_flush_profile_end(std::int64_t now_us);

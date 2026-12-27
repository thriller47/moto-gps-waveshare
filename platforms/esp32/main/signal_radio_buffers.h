#pragma once
#include <cstdint>
#include <memory>

namespace moto::signal {
// The deleter is supplied by the allocator (heap_caps_free on ESP32).
using RadioBuffer = std::unique_ptr<uint8_t, void (*)(void*)>;
}  // namespace moto::signal

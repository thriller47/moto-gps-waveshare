#pragma once
#include <cstdint>
#include "moto/ble_protocol/ble_protocol.hpp"

// Diagnostic events are deliberately numeric: no GPS coordinates or streets.
enum class MotoDiagEvent : std::uint16_t {
  Boot = 1, Link = 2, Snapshot = 3, MapScene = 4, Render = 5,
  RenderPhase = 6, RenderLockTimeout = 7,
  DisplayPerf = 8, DisplayWait = 9, DisplayCadence = 10,
  DisplayPhase = 11, DisplayTeCycles = 12,
  RenderParity = 13, RenderShadowRx = 14, RenderShadowProbe = 15,
  RenderParityZoom = 16, RenderAligned = 17, RenderPoseDelta = 18, RenderHandoff = 19, RenderCameraAge = 20, RenderPrediction = 21, DiagnosticQueue = 22,
  RenderLiveProtected = 23, RenderLiveFallback = 24
};

// Runtime OFF is the default: no flash, no queueing, no BLE traffic and
// no frame-by-frame work except the producer's atomic enabled check.
#ifdef ESP_PLATFORM
void moto_diag_init() noexcept;
void moto_diag_set_mode(std::uint8_t mode) noexcept;
std::uint8_t moto_diag_mode() noexcept;
void moto_diag_event(MotoDiagEvent event, std::int32_t a = 0,
                     std::int32_t b = 0, std::int32_t c = 0,
                     std::int32_t d = 0, std::int32_t e = 0) noexcept;
bool moto_diag_take_batch(moto::ble::DiagnosticBatch& batch) noexcept;
struct MotoDiagQueueState { std::uint32_t count, oldest_ms, generation; };
MotoDiagQueueState moto_diag_queue_state() noexcept;
/** Cumulative PSRAM events overwritten since DEBUG/BASE activation. */
std::uint32_t moto_diag_overwritten_records() noexcept;
#else
inline void moto_diag_init() noexcept {}
inline void moto_diag_set_mode(std::uint8_t) noexcept {}
inline std::uint8_t moto_diag_mode() noexcept { return 0; }
inline void moto_diag_event(MotoDiagEvent, std::int32_t = 0,
                            std::int32_t = 0, std::int32_t = 0,
                            std::int32_t = 0, std::int32_t = 0) noexcept {}
struct MotoDiagQueueState { std::uint32_t count, oldest_ms, generation; };
inline MotoDiagQueueState moto_diag_queue_state() noexcept { return {}; }
inline bool moto_diag_take_batch(moto::ble::DiagnosticBatch&) noexcept {
  return false;
}
inline std::uint32_t moto_diag_overwritten_records() noexcept { return 0; }
#endif

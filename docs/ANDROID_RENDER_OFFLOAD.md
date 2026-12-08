# Android render offload — phase A
Experimental branch; stable firmware, BLE and MotoPack remain unchanged.
The Android native library compiles the existing NavPresenter without LVGL and
exports explicit integer pixels, never the C struct ABI or its string pointers.
The diagnostic preview uses a synthetic route and three roads, with heading
control. It is not a live navigation mode. The presenter is stateless per call
for this first smoke test; persistent state, manoeuvre/roundabout hysteresis,
waypoints, speed alerts, live snapshot feed, interpolation, 2.5D and adaptive
viewport are later work. The current 466-square limits are intentional for
comparison. No new transport message or cartography format is introduced.

Validation: build Android for arm64-v8a and x86_64; check 16 KiB ELF audit;
open diagnostics and rotate heading 0/90/180/270; roads and route must remain
aligned; test with BLE disconnected. Compare native results with existing
presenter fixture tests. No production navigation behavior should change.
Next: feed the same immutable snapshot/route-window/scene into JNI before BLE
gating, maintain presenter per navigation session and reset on reroute/replay seek.
Measure projection, rasterization, BLE backlog and end-to-end latency separately.

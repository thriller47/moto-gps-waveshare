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

## Phase B
The existing navigation loop publishes local immutable frame inputs before BLE
transmission. The local renderer reuses the bounded route window and cached road
scene, and projects from the latest accepted GPS fix. It is shown in the existing
route card during active navigation. The screen does not require BLE. Old route
tokens/generations and stale GPS are rejected. No prediction, maneuver zoom,
waypoint/alert rendering, persistent presenter, or 2.5D yet. The preview/planning
map stays unchanged. Test a real route with BLE off, then with BLE on, including
reroute, stop, GPS loss and arrival. No performance claim until measured.

## Phase C
Dedicated Android navigation view, default during an active route. The route
overview remains accessible (including waypoint skip and tour pause).
The view keeps the screen awake only while displayed. Day/night reuses the
existing preference. Speed alert distance reuses the existing device alert
eligibility policy before BLE transmission, including its opt-in. The map uses
the existing square projection translated into the rectangular viewport, with
the rider at 72% of map height; no expanded geographic window yet. Status bars
remain visible. No 2.5D, interpolation, or projected camera markers yet.
Test portrait/landscape, GPS loss, arrival, overview/back, stop confirmation,
screen sleep after exit, day/night, and enabled/disabled speed alerts.

### Full Android route
Android now projects the complete current route (including traversed portions)
using the same 1x camera transform as road context. The JNI worker clips true
segments to a generous canonical rectangle and emits independent line segments;
no artificial joins across offscreen gaps. Packed coordinates are reused until
the route list changes. BLE retains the 24-point/550m window. The full route is
scanned at snapshot cadence, not display refresh; profile long tours before
adding 60Hz interpolation. The view still follows the rider, not fit-to-route.

### Adaptive landscape layout
Wide viewports use a full-height map and a compact 192–280 dp right panel (target 30% width), independently scrollable for small heights or large fonts. Portrait keeps stacked guidance/map/summary. The landscape map anchor is 65% of its height. Test rotation during navigation, GPS loss, arrival, large fonts and stop confirmation; no changes to route state or BLE.

### Adaptive route preview
Wide available viewports (at least 480 dp) use a full-height route map and a 220–420 dp right panel (target 42% width). Existing route alternatives, weather, Road DNA, waypoint and options actions share the existing scroll owner; start/stop stays pinned below. Portrait retains its stacked layout. Verify route fit after rotation, variant selection, start/corridor confirmation, waypoint long press, and overview during navigation.

### Global adaptive layout — first pass
Shared AdaptiveTwoPane used by route preview, home and both Road DNA result maps. Home controls scroll independently in landscape; portrait reserves map height. Offline map management splits summary and controls in wide dialogs. Road DNA search parameters scroll on short screens. Route preference, waypoint and voice sheets permit a wider landscape surface. Existing live navigation layout is retained. Diagnostics, info and AI test already have scrollable bodies; they still require device verification, as do the center picker, SpeedPack map, small dialogs, keyboard and large-font layouts. No routing, BLE or firmware changes. Test actual landscape and portrait before merge.

### Landscape dialog bounds follow-up
Samsung landscape screenshots showed dialogs shifted right/down with footer over the gesture bar after manual MATCH_PARENT window sizing. SafeCenteredDialog removes manual Window.setLayout/setGravity, uses decor-fitting Compose Dialog with a centered root and safeDrawing/IME padding. Settings cards use at most 86% of the measured landscape height and 92% of width (680 dp cap), with bounded existing scroll bodies and a fixed footer. Info reuses the same root. Device verification is still required; screenshots establish the symptom, not the exact platform cause.

### D1 — Display-clock camera interpolation
Keep JNI projection and full-route scan on the existing snapshot worker. Android Canvas rebases to each projected frame and interpolates a geographic display camera over 160 ms using withFrameNanos; the fixed rider is not transformed. Translation/rotation correct the cached projected geometry, no JNI invocation or full-route scan at display cadence. No extrapolation; snap on route identity change, lost/stale GPS or displacement above 55 m. The JNI projection is explicitly fixed at 1x until D3. Five pure camera math unit tests added. This is a vsync-driven target (60 Hz on a 60 Hz screen), not measured FPS. Interpolation adds bounded visual lag; at 90 km/h 160 ms corresponds to 4 m. Existing road-window/quantization limits remain for D2. Verify on device, including stationary GPS, heading wrap, curves, roundabouts, reroute, GPS loss/recovery, long itineraries and rotation. BLE and ESP32 are unchanged.

### D2 — Metric Android viewport and independent road cache
The live Android path no longer consumes the BLE route window or scene. It loads original, deduplicated MotoMap/OFM roads within a separate 1.5 km half-width geographic cache, refreshed at existing context triggers with a 180 m/25 s reuse policy and a 3 s minimum retry interval. Old context is discarded beyond 1.2 km, on navigation stop/start, and on session mismatch. BLE context selection, map query and packet sizes remain unchanged. The full route and road lists are indexed in 64-edge bounding-box blocks; only intersecting blocks are projected. Metric float paths are prepared on the worker, with conservative guard-band clipping and actual rectangular Canvas clipping. D1 animates the cached paths via Canvas transforms. The 1x scale retains ~820 m across the shorter viewport dimension, with no 466px projection in the live path. The original C++ JNI presenter remains available for diagnostics and later D3 zoom-policy reuse; the Android metric viewport math is currently Kotlin, not yet a unified cross-device renderer. The block index still scans block bounds on snapshot updates; extreme aspect ratios or sparse map data can exceed road-cache coverage. No new map files, protocol or firmware changes. Four geometry tests added, existing motion tests updated to metres. Test density, landscape, route redraw and long routes before D3.

### D2.5 — Shared render projection core
Header-only moto_render_core.hpp is used by NavPresenter (ESP32/WASM/native) and Android JNI metric projection. It owns heading-up coordinate projection, anchor/scale/zoom parameters and segment clipping. Android retains geographic block selection, viewport/animation and Canvas; selected independent blocks are packed into JNI batches. No fixed BLE point capacity in the Android path. Native presenter preserves legacy quantization/clamp and the existing zoom policy; BLE payloads and ESP32 rasterization are unchanged. Kotlin animation correction is still separate; D3/D4 must extract shared zoom/perspective before the new BLE scene protocol. Native core tests and Kotlin packing tests added/updated. No actual FPS gain on ESP32 expected yet. One simultaneous road test compares Android against installed stable ESP32; reflash experimental ESP32 separately if testing the refactored native core on hardware. Check both builds and native regression suite before using new ESP firmware.

### D3/D4 — Stateful shared zoom and rectangular road-only perspective
Android owns one NavPresenter per render worker through a scoped JNI ZoomSession, reusing maneuver zoom, optional geometry-aware bends, experimental hairpin zoom and distance-based roundabout hold. The existing BLE route window is only a zoom-policy input (identity and distance checked); the map still uses the full indexed route and independent original road cache. Zoom and pose interpolate together at display cadence. No ESP firmware zoom flags or BLE payload changes. D4 recovers the 0.55 depth and 0.22 vertical optical coefficients from display-perspective-3d (3b6afef), adapts vertical optics to the rectangular viewport, and uses a shared C++ homography description applied after pose/zoom on the Android Canvas. 200% default, bottom-right selector cycles 200/250/0, survives configuration change. No flattening during zoom; full route query guard grows to 6 km in perspective, surrounding roads still depend on the 1.5 km cache. Behind-plane clip prevents pole crossing in visible region. Hardware Canvas perspective/stroke rendering and actual road FPS require device validation. The simulator experiment is retained separately; new optics helper is portable but ESP is still flat until scene offload work. Added native optics regression test; existing native zoom suite covers underlying policy. Native and Android builds not executed here.

### D5 road feedback and first corrective pass — 08/12/2026
User reports ESP32 consolidated, no issues; Android map good, rotation jerky, occasional straight grey stripes crossing map. No trace/video or mode-specific reproduction supplied, so cause is not confirmed. Code inspection found fixed 160 ms interpolation restarted per projected snapshot (GPS heading only updates with accepted fixes), and projective Canvas stroke/clip could receive segments extending past the pole. Corrective pass: display-clock exponential follower (position tau 55 ms, heading tau 160 ms, zoom tau 100 ms; no extrapolation), repeated targets do not restart and idle suspends; 2.5D uses shared C++ screen-segment clipping before perspective division and viewport clipping, batched ordinary screen-space lines with four approximate thickness bands. Flat 2D retains affine Path rendering. Geometry remains cached, but 2.5D now transforms local segments every draw via JNI; measure frame time, GC and energy, no measured benefit claimed. Native pole-crossing and Kotlin follower tests added, not run here. Verify 2D/200/250 separately with replay or safe stopped setup and road test; collect trace/video if stripes remain (OSM geometry or driver issue still possible). No firmware, BLE, routing or MotoPack changes. Do not start E until Android rotation/artifacts pass.

### D5b — Android camera-only GPS + relative game rotation vector (08/12)
Opt-in GPS/GPS+IMU switch beside the perspective selector; GPS default, mounted-phone only. Request TYPE_GAME_ROTATION_VECTOR at 100 Hz (actual rate device dependent), no magnetometer or absolute phone azimuth. Relative world-vertical rotation comes from successive attitude matrices, with GPS as the sole absolute course reference. LocalRenderFrame carries the accepted course and elapsed-realtime timestamp, not a BLE field. A short yaw history aligns the correction to the fix time, smoothing bounded correction rather than undoing ongoing turns. Each course anchored once; 2.5 s GPS course / 250 ms sensor age, speed >=2 m/s, route/session/stale/offroute resets, fallback to GPS, lifecycle unregister. Frame loop uses fused heading without the additional GPS-only 160 ms filter; position and zoom unchanged. Six pure unit tests for heading sign, upright mount, tilt, delayed fixes, duplicate anchors and timeout/discontinuity. Diagnostic ANDROID_HEADING_SOURCE / ANDROID_HEADING (bounded rate, no coordinates). This is an Android adaptation of the ESP fusion strategy, not the same C++ Kalman implementation. No raw gyro fallback if game sensor unavailable; no guarantee of better motion response until road test. Toggle only stopped, test fixed phone, compare 2D and 2.5D, no ESP32/BLE/routing changes. Builds/tests not executed here.

### D5c/D5d — Road feedback 09/12: position prediction and stable zoom
User confirms GPS+IMU rotation works and grey stripes are gone in every 2D/2.5D mode. Remaining: translational stutter and zoom in/out/in approaching maneuvers. Add display-only RenderPositionPredictor inspired by ESP32 MapOriginPredictor, driven by real accepted fix elapsed time rather than repeating snapshots; integrate speed and displayed course, attenuate movement on turns, 1.6 s / 45 m maximum from fix, bounded age compensation on straight, 320 ms residual correction; reset on discontinuities, reroute or unusable navigation. The same geometry worker and 2.5D clipping remain. RenderZoomStabilizer wraps the existing shared native zoom with a maneuver-ID peak hold, progressive-distance release, explicit approaching-turn floor, 55 m roundabout/18 m turn exit hold and geometry peak envelope. These are experimental policy parameters, not measured optimum. JVM tests added, not executed here. Verify real position lag, stop/restart, GPS dropout, route changes, turns and roundabout exits; no change to authoritative GPS/routing/BLE/ESP32. No claim that all jitter is solved without road validation.

### D5e — Keep camera alive after arrival; perceptual zoom easing (09/12)
User confirms smooth guided navigation; zoom still needs refinement; position and rotation stutter resumes after arrival. Existing camera guards required navigating although the navigation loop still publishes GPS in arrived. Shared Android RenderCameraPolicy allows fresh-fix arrived tracking and moving IMU fusion while keeping guided off-route/stale guards, preserving the existing route identity and camera state across arrival. No change to navigation completion, HUD, routing or BLE. Zoom follower now uses logarithmic scale with 300 ms approach / 450 ms release and relative-rate limits 2.4/1.8 log units/s; no changes to target policy or hysteresis. New JVM tests for policy and zoom. Not built/tested here. Future free navigation must have an independent camera/context producer, optional route layer, explicit session lifecycle and separate zoom/HUD policy; current feed still requires active route, so free navigation is not implemented. Verify continuity after arrival, motion/stop, GPS stale, next route, turns and roundabouts before E.

### D5f — Remaining route only (09/12)
Use exact RouteProgressMatcher shape chainage in the Android frame. Cached 64-edge blocks retain cumulative chainage; skip travelled blocks and interpolate the first partially travelled edge. Keep future loop legs and full forward extent, no BLE point cap. Display-only head cut on the initial contiguous prefix compensates for predicted camera advance and the rounded cap (7/zoom metres), bounded and disabled offroute/unmatched. Both 2D and 2.5D use the same cut. Hide green immediately on arrival; road context and camera stay active. Preview, routing, BLE, ESP32 unchanged. Added pure Kotlin regression tests, not run here. Verify tail, near-arrival, loops, U-turns, reroutes and FPS; a large cross-track mismatch deliberately prevents extra visual trimming.

### D5g — Remaining travel time (09/12)
User reports distance decreases but duration remains the initial estimate except after reroute. updateManeuverAndDistance did not update remainingDurationS. The shared online/local Valhalla adapter now retains maneuver time/end index for all steps. An immutable route-time profile uses the same shape-distance coordinate as guidance and distributes the original trip summary time by remaining step durations, interpolating the active step; incomplete/invalid coverage falls back to original total times remaining-distance fraction. No wall-clock countdown, live traffic/speed adaptation, new routing requests, BLE schema or firmware changes. Existing snapshot value updates for Android and BLE. New route creates new plan/profile. Unit tests added, not executed here. Verify minutes decreasing, stable while stopped, via points, reroute and arrival.

### D6a — Free Android map and automatic GPS+IMU (09/12)
User confirms build/road test D5g OK, approves free navigation and automatic GPS+IMU with map perspective selector retained. Separate local-only free-map feed and loop, no destination, route or BLE protocol state; legacy idle telemetry stays separate. Home button opens full-screen road map; free camera follows accepted fixes and relative IMU, default GPS fallback if unavailable. Existing perspective selector 2D/200/250 remains; no manual GPS toggle. Free zoom 1–1.65x across 85–20 km/h, existing smoothing, nearest cached road speed limit within 50m (not directional matching), no route alert/remaining ETA. Pause refresh when Activity paused, stop/back clears session. No firmware, routing or BLE changes. Unit tests added, not run here. Verify lifecycle, empty cache, GPS reacquisition, free/guided switching, offline, speed-limit ambiguity. Free SpeedPack matching and ESP32 free map remain future work.

### D6b — Map markers and free SpeedPack (09/12)
Guided map displays cached pending snapped waypoint badges (amber, numbered), blue arrival A, existing verified next SpeedPack alert (amber camera). Free map shows nearby spots within 1.5 km in light blue with SpeedPack analysis enabled; active amber and distance require existing alert enable, fresh accurate moving GPS/course, two consistent fixes, unambiguous current MotoMap OSM way, candidate on the same ordered fragment ahead within 550 m, eligible road evidence and exact segment trace with IT admin for rider/camera. Local graph can be loaded on demand without routing. Failed/missing verification stays informational; no prediction across intersections/tile gaps. Dedup uses existing reciprocal hints only. Asynchronous worker, bounded calls, cache, age/heading/movement guards. Both views use same camera transform/optics, upright glyphs, rider on top. No BLE or ESP32 changes. Unit tests added, not run; verify actual markers, stops/arrival/reroutes, parallel roads and junctions, cold offline start, performance/energy. Current free matching deliberately conservative; not a guarantee of camera operation or all future road alerts.

# Render Offload V1 — E1a wire contract (11 dicembre 2026)

Status: specification frozen for E1b implementation and golden tests, not
implemented or advertised. Existing V1 frame, GATT service and payloads
remain unchanged. Source of truth for legacy is shared/ble_protocol code,
not older prose descriptions. Android remains the navigation authority.

## Negotiation and mode

Reserve capability bit 18 (0x00040000) RenderOffloadV1 and message types
0x16 RenderScene, 0x17 RenderCamera, 0x18 RenderReset, phone to device only.
Both peers must explicitly advertise the capability in ConnectionStatus
and complete the existing encrypted/subscribed Starting/Ready handshake.
The device checks the phone's Ready capabilities, session and connection
epoch. Android currently populates capabilities with GATT requirements;
E1b must add the new explicit bit on both Starting and Ready, not interpret
those old low bits as offload support. No new type sent to a legacy peer.
Legacy remains default; advertisement is not permission to switch.
E1b codecs must not enable advertisement in production until consumer
and fallback integration is complete. E3a adds opt-in selector.

Three messages use revision 1, all integer fields little-endian, signed
two's complement. No C struct ABI, floats, pointers or padding on wire.
Existing frame magic B7/version 1/header 10/CRC16 CCITT-FALSE 2 bytes,
16-bit nonzero sequence, max message 4096 and 1000 ms reassembly timeout.
CRC is not authentication; use existing BLE encryption/bond.

## Coordinates and camera

Scene is a fixed local tangent plane, east positive X, south positive Y,
origin selected by Android and immutable for scene revision. Coordinates
are signed int16 in 1/8 metre (range -4096 to +4095.875 m); never clamp
overflow into a false line. Use shared render-core tangent convention
(6371000 m earth radius, cosine at scene origin) and same source CRS
for all layers and camera. Geographic origin is not transmitted; no
device geographic projection. A scene replacement changes coordinate
basis atomically. Quantization error <=0.0625 m per axis before scaling.
At 4x legacy scale (~2.278 px/m), <=0.143 px per axis; total screen
error including transforms/clipping is to be measured, not guaranteed.

Phone targets 466x466 canvas; anchor derived from legacy presenter
(233, 196*466/360), transmitted as unsigned Q12.4 pixels. Scale as
unsigned Q4.12 pixels/metre (nonzero, max 4.0); heading clockwise from
north in centidegrees 0..35999. For scene-local point (x,y) in metres,
camera (cx,cy), c=cos(heading), s=sin(heading):
  right = ((x-cx)*c + (y-cy)*s)*scale
  down  = (-(x-cx)*s + (y-cy)*c)*scale
  screen = anchor + (right,down)
No geographic math per motion frame. Compute sine/cosine once per frame.
2.5D uses shared render_core optics AFTER local rotation/translation,
clip before denominator floor (0.55) and viewport clipping. E2b accepts
only perspective=0; E2d adds 200/250 after parity tests. Until then phone
must send 0. No affine correction of already perspective-divided points.
Device IMU may apply bounded relative heading correction with existing
freshness gates, not run a competing zoom/route policy.

## RenderScene (0x16), full replacement, ACK requested

| Field | Type |
| --- | --- |
| revision | u8 = 1 |
| session_id | u32 nonzero, current negotiated session |
| stream_epoch | u32 nonzero |
| scene_revision | u32 nonzero |
| route_token | u32 |
| route_generation | u32 |
| mode | u8: 1 guided, 2 free (reserved until E free integration) |
| safe_min_x, safe_min_y, safe_max_x, safe_max_y | 4 i16 |
| route_count, road_point_count, road_span_count, waypoint_count, alert_count | 5 u8 |
| route points | route_count * (i16 x, i16 y) |
| road points | road_point_count * (i16 x, i16 y) |
| spans | road_span_count * (u8 first, u8 count, u8 class) |
| waypoints | waypoint_count * (u8 index, i16 x, i16 y) |
| alert points | alert_count * (i16 x, i16 y) |

Fixed header 35 bytes. Caps route 24 (0 or >=2), roads 192, spans 24,
waypoints 9 (index 0 final, 1..8 intermediates, unique), alert 1.
Road class existing MapRoadClass 0..5. Each span >=2 points, contiguous
packed nonoverlapping coverage of road array in increasing order; no
orphan vertices. Empty road array iff spans empty. Guided token and
generation must match accepted legacy snapshot/route identity (token
nonzero; generation may be zero); free requires both zero, no route or
waypoints, no fake itinerary. Free mode not enabled in E2b.
No buildings. Alert geometry is not authorization: existing valid
SpeedAlert and route/session identity govern HUD and visibility; if
geometry/alert identity cannot be paired, hide marker. E1c must bind
marker to the exact accepted SpeedAlert (e.g. scene replacement and
legacy alert point equality on producer, synchronized invalidation
on consumer); until this is proven do not enable offload alert marker.
Likewise route line must be remaining geometry only, not traveled
prefix: E1c must preserve progress-driven trimming through scene
updates or explicit cut position in a future revision; do not activate
offload if required visual semantics cannot be preserved.

Safe bounds are inclusive camera-centre envelope in scene units,
min<=max, nondegenerate. They are NOT vertex bounding box and do not
prove coverage. Producer must compute a conservative guard band for
the viewport over supported heading/scale/perspective and movement
during scene replacement; do not claim coverage if input road context
is incomplete. Clip retained geometry outside guard band only with
correct segment intersection and span separation; no invented
connections, preserve roundabout exits. If scene cannot fit caps
without quality loss, remain legacy. Full payload max
35+96+768+72+45+4=1020 bytes. Validate counts and exact total length
before allocation; decode to staging then atomic swap; no partial apply.
Commit scene only when route identity/current epoch agree. ACK Ok after
commit, not just receipt. New scene has no valid camera until matching
camera arrives; legacy remains visible during handover. Scene_revision
strictly increasing within epoch, never wrap; identical same revision
can be idempotently ACKed only if payload identical, conflict reject.

## RenderCamera (0x17), latest-only, no ACK

| Field | Type |
| --- | --- |
| revision | u8 = 1 |
| session_id, stream_epoch, scene_revision | 3 u32 |
| route_token, route_generation | 2 u32 |
| camera_serial | u32 nonzero |
| fix_age_ms | u16 (0..1500) |
| cx, cy | 2 i16 in scene units |
| heading_cdeg | u16 (0..35999) |
| scale_q12 | u16 (1..16384) |
| anchor_x_q4, anchor_y_q4 | 2 u16 (0..7440) |
| perspective_percent | u8 (0 initially; 200/250 in E2d) |
| flags | u8 bit0 usable_fix, bit1 maneuver_zoom; other bits zero |

Exactly 41 bytes. Camera serial strictly increases in epoch, no wrap.
Accept only matching committed scene/session/epoch/route and usable fix,
camera centre inside safe bounds. Producer calculates fix_age using
monotonic clock at send, never wall clock; receiver adds local elapsed
since receipt, rejects if >1500 ms. No clock sync assumption. Cap
interpolation/prediction by remaining freshness budget; never extrapolate
beyond safe bounds. Local IMU correction must obey existing freshness
limits. If stale, missing scene, invalid flags or coverage, immediately
use coherent current legacy geometry/HUD, otherwise hide map geometry
and show existing acquiring/offline state. Never leave stale green
route displayed as valid. Serial comparison and route consistency
are independent of V1 transport sequence wrap.

## RenderReset (0x18), ACK requested

revision u8=1, session_id u32, stream_epoch u32, reason u8.
Exactly 10 bytes. Reasons 0 disable, 1 route change, 2 mode change,
3 resync, 4 coverage loss. Reset invalidates scene/camera and selects
legacy; epoch must be strictly newer than current (first nonzero
accepted). Same epoch reset idempotent only for same reset payload
before any new scene has been committed; delayed duplicate cannot
invalidate a newer scene. Phone waits for ACK Ok before scene for
new epoch. Reset on disconnect/new handshake/stop/power lifecycle
locally regardless of whether packet arrives. Epoch counters reset
on connection; never wrap within session.

## Scheduling, reliability and fallback

Keep legacy navigation snapshot, RouteGeometry, MapScene, speed alert,
heartbeat, touch/skip and lifecycle authoritative throughout E1/E2.
Initially send graphic extension in addition to legacy; measure actual
overhead before deciding any suppression. Device renderer switches only
when enabled locally/negotiated and both scene and fresh camera are
coherent with live snapshot. Route generation changes invalidate
offload immediately even before Reset arrives. No changes to coffee
pause, auto-off, radio or BLE reconnect.

Current Android queue is a FIFO of frames, with replacement helpers.
E1b/c must add logical-message ownership: once START is submitted,
finish all its fragments or abort the whole message and explicitly
resync; never insert heartbeat/urgent/snapshot between its fragments.
Use one pending scene/reset ACK per direction; ACK command_id=0,
match sequence, session and connection epoch. ESP transport currently
caches last RX ACK only and otherwise emits Duplicate; Android JNI
does not populate inbound jAck and manager does not consume it.
Implement ACK delivery and bounded pending state. Treat only explicit
Ok as commit evidence (Duplicate alone is not success). On timeout
750 ms after final successful GATT write, retry same complete payload
with NEW sequence (max two attempts) and idempotent application identity,
not old sequence after intervening traffic. If failed/unsupported/
InvalidState/ambiguous duplicate, stop offload, keep legacy, reset with
new epoch before any later retry. No ACK-requested flag on Ack itself.
No blocking UI/GATT callback waiting for ACK. Purge on disconnect.

Camera latest-only at ~5 Hz; replace pending unsent complete camera
before encoding/sequence assignment; never cut active fragments.
Scene latest pending replacement only (coalesce), max one active and one
pending bounded object, no unbounded history. Reset/heartbeat/legacy
control prioritized at logical-message boundaries. If negotiated
frame is too small to finish scene within heartbeat budget under measured
throughput, disable offload; do not assume MTU 185 everywhere.

Observed MTU185 -> characteristic182 -> payload fragment170.
Max scene1020 => 6 frames, 1092 bytes characteristic payload including
frame overhead; camera41 => 53 bytes. At one max scene/3s +5 cameras/s
~629 B/s, excluding ACK, ATT/L2CAP, retransmissions and legacy traffic.
At MTU23 payload8 => 128 frames scene, 2556 bytes; camera 6 frames.
Initial E1c gate frame>=100 bytes and measured queue latency, not
a universal BLE performance claim. Track queue bytes, active sequence,
send/ACK latency, drops/coalescing, bytes/s, scene revision, camera age,
fallback reason; no GPS/coordinates in persistent diagnostic logs.

## E1b validation gates

- C++ and Kotlin/JNI golden byte vectors for all three types, 182 and
  20-byte frames, CRC, exact length, signed coordinates and boundary caps.
- Reject reserved bits/revision, wrong session/route/epoch, stale
  serial, malformed spans, duplicate marker indices, bad envelope,
  out-of-range scale/heading/fix age, trailing and truncated payloads.
- Fault tests: missing/duplicate/conflicting fragment, timeout,
  ACK lost/rejected, duplicate payload, conflicting revision, disconnect,
  legacy peer, reset while scene pending, sequence wrap.
- Keep existing golden fixtures unchanged, native + Android tests
  and ESP32 compile; no production capability advertisement before
  complete integration. E1c/E2a must prove scene coverage, progress
  trimming, alert identity, atomic scene publication and legacy fallback.
- E0 reference is local replay without BLE; E3 must also benchmark live
  BLE traffic and battery runtime. No claimed energy saving yet.

## E2d implementation checkpoint (11 dicembre)

The isolated receiver now optionally accepts 200/250 on a per-connection
explicit experimental enable (default false). The new local perspective
projection uses shared `screen_segment` optics on the corrected camera,
producing bounded independent screen segments with width_factor, not a
reconstructed continuous polyline. A distinct perspective coverage proof
is required. LVGL's existing single route polyline and fixed stroke widths
are not a compatible final adapter; implement segment rendering, widths
and dirty/cache invalidation before activation. E1c remains 2D-only.
The 550 m route window and 500 m nominal road radius do not guarantee
far-field coverage. The V1 +/-4096 m per-axis range and point caps must be
checked explicitly, not assumed to represent the Android 6 km query.
If coverage or parity cannot be demonstrated, stay legacy. No capability
advertisement, live BLE integration, build or hardware validation yet.

## E-INT1 shadow transport checkpoint

Experimental capability bit19 (`CapabilityRenderShadow`, 0x00080000),
not bit18: this explicitly means diagnostic-only, never displayed.
Both peers must opt in and complete Starting/Ready, with frame size >=100.
The phone offers bounded guided legacy geometry with a diagnostic motion
envelope (NOT viewport coverage proof), zoom fixed at 1x, camera at most
5 Hz, no 2.5D. A shadow candidate is NOT a live candidate. `build()` retains
its strict coverage and ordered route-cut gates; `buildShadow()` is only
used by the separate shadow stream. Existing HUD and legacy raster remain
unchanged. Never enable bit18 on the strength of shadow measurements.

Windows launcher: `moto-esp32 android-render-offload COM4 -RenderShadow`.
Without the flag explicitly restores OFF, even with cached CMake. Android:
Diagnostica e replay GPS > Offload shadow BLE (sperimentale), then reconnect.
Toggle off stops new shadow data; active writes drain and receiver expires.
This mode requires live BLE, not embedded replay. Build/test not yet run.
Android log RENDER_SHADOW (messages/bytes/queue/reason); ESP serial
RENDER_SHADOW_RX / RENDER_SHADOW_PROBE (local motion + vertex projection
counts/time only). Probe executes alongside legacy, not full offload HUD,
marker snapping, raster or energy benchmark. No private coordinates logged.

Next: verify native/JVM and opt-in firmware compilation, measure actual
transport, establish coverage and exact live progress/marker identities,
real zoom policy, atomic publication/fallback and LVGL adapters. The bit18
live mode and E3a selector are still disabled. Only after parity and full
integration run the controlled replay A/B at 240 MHz.

## E-INT2a guarded 2D display trial

Capability bit20 `CapabilityRenderParityTrial` (0x00100000) is distinct
from bit19 diagnostics-only and bit18 autonomous renderer. The experimental
`-RenderShadow` firmware advertises bits19 and20 as available features;
phone Starting and Ready explicitly select exactly one or neither. Both
bits at once or bit18 are rejected for the experimental stream. No new
wire payload type, no production capability advertisement. Existing
shadow packets remain diagnostic-only when bit19 is selected. Android
mode selection stops new offers immediately and requires reconnect to
negotiate the new mode; queued fragments drain and camera freshness
expires. Legacy is the default at app launch.

Bit20 may publish LOCAL PIXEL GEOMETRY ONLY when independently compared
against the exact legacy frame being applied: all route/road vertices
(including offscreen), counts, order, span classes, waypoint indices,
alert visibility/position, zoom flag; integer tolerance <=1 pixel per
axis (fractional builds additionally <=0.5px). Preserve authoritative
HUD, heading and cache identities. The strict live proof API remains
unchanged: this test is not a geographic coverage/progress/alert proof.
The render owner uses a retained scratch frame and checks cache freshness,
connection/mode, current route/geometry/map revisions and pending nav
changes immediately before LVGL publication. Try-lock state, never wait
for it while holding display lock; release before LVGL. As the selected
geometry matches that same legacy frame, the trial cannot introduce a
new independent route lifecycle. A concurrent change is still handled
by the ordinary legacy update; true autonomous publication requires a
separate design. Invalid candidate or handoff selects legacy.

Use the existing Shadow firmware launcher, no reinstall needed. Android
Diagnostica e replay GPS > Renderer ESP32 sperimentale > Legacy / Shadow
BLE / Offload 2D prova di parità; reconnect. `RENDER_PARITY` serial logs
accepted/fallback per window and last comparison result (0 ok, 1 invalid,
2 counts, 3 route, 4 roads, 5 spans, 6 waypoints, 7 alert, 8 zoom); applied
0 with result0 means final handoff declined. Fixed 1x nominal diagnostic
producer, guided 2D only. Both engines still execute. Do not compare these
FPS/power figures as an autonomous A/B. Verify native/JVM and opt-in
firmware build before any hardware trial. Bit18 and 2.5D remain gated.

## E-INT2b.1 dynamic zoom and diagnostic export

First hardware test: both builds OK, successful camera RX ~5 Hz, fix age 539–587ms; no accepted frame, last8 (legacy3.58x, phone1x). User confirmed forced reconnects. Phone now owns a native ZoomSession per stream with bounded BLE window, native zoom flag, no screen-specific stabilizer, release on invalidation/disconnect. Missing JNI/unusable zoom => fallback. Offer limit 200ms. Stateful zoom may still differ by pose, cadence, holds and window; strict comparison unchanged.

Existing PSRAM/BLE diagnostic event values: 13 parity (accepted,fallback,last_result,applied,camera_serial), 14 RX (camera_serial,status,ready,fix_age_ms,scale_q12), 15 probe (frames,avg_us,vertices,0,0), 16 zoom (legacy_x100,target_scale_q12,local_scale_q12,flags,camera_serial). Flags bits0/1/2 legacy/phone/local. Q12 = px/m*4096; divide by (0.44*466/360)*4096 for zoom. Local scale0 means no corrected camera. BASE/DEBUG required. Sparse ~2s windows, guided only parity counters, last_result not histogram; partial final windows may not export, bounded ring is not lossless. README legend in ZIP. No wire layout change, no additional coordinates. Rebuild both and test guided navigation at rest >=30s. No bit18/2.5D/clock change.

## E-INT2b.2a embedded zoom profile

The first dynamic zoom trial accepted 62 local frames (last five windows all accepted), with 285 fallbacks overall. Initially legacy 3.46x vs target 4x; after convergence to 3.55x, local geometry passed. Source audit: current ESP32 app_main enables experimental curve zoom (boot curve=1) but leaves the separate Nov17 geometry-aware local-bend detector disabled. Android JNI previously enabled both. Parameterize native ZoomSession creation: UI default remains geometryAware=true, experimental BLE stream explicitly false, both retain experimental curve zoom. Zoom uses the RouteGeometry viewOrigin and its bounded points, not a possibly later LocalRenderFrame origin. Actual camera/fix/pose unchanged. This matches the qualified curve=1 firmware's algorithm switches, not its entire stateful input history; pose/hold/cadence may still differ. Other firmware profiles need explicit qualification/negotiation before autonomous use. No firmware or wire change. Strict comparison unchanged. Diagnostic decoder now accepts events 1–16, reserved=0. Rebuild Android only and repeat parity with BASE ZIP. Synthetic native profile regression added, not executed.

## E-INT2c.1 aligned-pose diagnostic checkpoint

Stationary qualification report: 405/425 frames, 97.8% after initialization. Morning moving test report: 11/31649 accepted. Do not activate autonomous mode or relax pixel thresholds. The additional diagnostic compares the sampled failed frame at the legacy predicted center, fused heading, applied scale, anchor and zoom flag (quantized to V1 camera representation); no changes to the normal camera, comparator or publication. Only BASE/DEBUG, at ~2s parity reporting cadence, after LVGL unlock, scratch never published. Retain MapScene revision/origin with the legacy render snapshot. V1 RenderScene has no geographic basis: require ordered road spans/classes and all road vertices to be compatible with the current legacy basis at 1/8m quantization before alignment. Nearby origins may alias; this is not provenance/coverage proof. Reject unknown basis, differing roads or outside envelope; do not infer pose error from those cases. Also compare ordered raw route points in that basis. Aligned comparison retains camera quantization error and the original strict pixel comparator. A failed aligned comparison does not alone identify its cause.

Event17 RENDER_ALIGNED values: status, normal parity result, aligned result (-1 not tested), raw route (0 unknown,1 counts,2 points,3 quantized match), camera serial. Status 1 invalid nav,2 basis unavailable,3 road layout mismatch,4 road/basis point mismatch,5 aligned pose outside envelope,6 compared,7 normal applied,8 handoff rejected; 11 disabled,12 invalid nav,13 epoch unarmed,14 no scene,15 awaiting/rejected camera,16 expired,17 clock invalid. Event18 RENDER_POSE_DELTA (when aligned and motion camera available): center magnitude cm, signed local-minus-legacy heading cdeg shortest arc, signed scale Q12, speed deci-kph, serial. No origin, raw coordinates or new identifiers logged. Cache status reporting does not alter validity limits; expired reason retained until replacement. BASE/DEBUG only, sampled last frame, not frame histogram; bounded existing diagnostics queue, no guarantee of lossless capture. Tests added for shifted camera, differing raw route/counts/spans, unverified basis, outside envelope, cache expiry and Android event filtering; not run. Rebuild both only at coordinated checkpoint. Existing embedded replay and Shadow are not compatible; adapt replay before relying on it. No change to zoom, motion, scene churn, BLE scheduling, clock, wire ABI or autonomous bit18.

## E-INT2c.4a reconstructed embedded replay

Replay-v1 provides route windows, road vertices, phone snapshots and fix events, not original offload messages, MapScene basis, raw IMU, complete waypoint/alert payloads or exact GNSS/BLE timing. The generator records the elapsed time since the last recorded fix event in each snapshot (65535 if unknown); this proxy is not the original camera fix age. Fixture hash changes because the new field is included. `-BenchScene Replay -RenderShadow` opts into `MOTO_ESP_REPLAY_PARITY`. ReplayParityAdapter owns its own cache, zoom presenter and motion follower, separate from the negotiated stream. Reconstructs local scenes using a synthetic basis from the recorded route anchor when a map revision is first observed, quantized ordered geometry, +/-120m envelope; offers cameras at most every200ms from recorded phone position/heading and embedded zoom policy. No actual producer Kotlin, GATT fragmentation, ACK delay or gyro reconstruction. No fake freshness if no fix. Normal strict comparison per eligible render and aligned sample ~2s, serial cumulative `REPLAY_PARITY` and `REPLAY_PARITY_DONE` counts (matched/mismatched/missing, aligned_tested/matched, scene/camera counts). Display remains legacy. Reconstructed producer and diagnostic overhead mean this is not an energy/performance comparison. Fixed input and timing policy; scheduling remains real-time, so exact frame counts need not repeat. Native adapter/fixture regressions added but not executed. Morning archive verified locally: monotonic timestamps, max24 route vertices,147 road vertices,20 spans; coarse full estimate508552B within1MiB. Start with Standard 120s. The private generated header is confined to ignored build directory; restore non-replay firmware before road use. No real GPS data committed. Rebuild Android with decoder17/18 before subsequent live diagnostic test.


**E-INT2c.2a — shared pose trial (12/12):** replay fdbf454: 168/4681 independent, 57/59 aligned, zero missing, 606/606 events, 120021ms. Bit20 now uses the existing ESP32 predicted origin, fused heading and applied legacy zoom; received camera is still freshness/identity gate, all ordered roads/basis and raw route match required, strict pixel comparator and handoff unchanged. Bit19 independent probe unchanged. Replay adapter uses same shared-pose policy, no independent motion follower; display remains legacy. Event17 now reports shared-pose result, event18 no longer emitted in bit20. No wire or Android change. Full legacy projection and per-frame basis checks remain in this qualification step; not autonomous nor a performance benchmark. Future separate pose/zoom from projection, validate scene at commit, preserve fallback. Replay reconstructed, no actual BLE or IMU. Native bridge regression uses deliberately different phone pose; tests not executed. Repeat same Standard replay, then rebuild non-replay ESP32 and Android for road BASE. No stable merge, skip CI.


**E-INT2c.2b — geometry memo:** replay 75c033d: 3795/4120 (92.11%), 325 mismatches, 0 missing, 54/54 eligible aligned samples, 606/606 events, 32.95 FPS, projection+diagnostic 8415us. Separate static ordered geometry validation from dynamic pose validation. Render-task memo retains immutable scene shared ownership, route sequence, map mutation serial, basis/revision/counts; caches positive and negative geometric results only. Invalidates on replacement, no view, replay reset; freshness, navigation validity, pose bounds, full pixel comparator and handoff remain per frame. Replay uses same memo and emits REPLAY_GEOMETRY_MEMO checks/hits. No protocol change, no autonomous permission, no change to motion or scene cadence. Regression tests updated, not executed. Repeat identical Standard replay to quantify overhead reduction; no Android rebuild or launcher reinstall for replay. [skip ci].


**E-INT2c.3a — scene change scheduling:** c.2b replay 4307/4696 (91.72%), 216 checks/4480 hits, 4321us, 34.60 FPS, 606/606. Bit20 Android geometry changes (ordered route/markers or map content/basis) bypass 200ms camera-only offer throttle on next navigation offer. Same producer key deduplicates unchanged geometry. Sender stages newest matching camera before scene ACK, dispatches only after matching committed identity, clears staged camera on replacement/reset, retains fix age at actual send, legacy FIFO/control priority unchanged. Bit19 behavior unchanged. Replay bypasses camera throttle on route/map mutation serial change; retries bounded by cadence, same freshness and strict comparator. Reconstructed replay does not test actual BLE ACK latency. No new wire fields, no geometry truncation or tolerance changes, no autonomous mode. Tests added/updated, not run. Repeat Standard replay (ESP32 only), then update Android and flash non-replay ESP32 for live BASE test. Further wire revision synchronization/priority changes deferred until actual live evidence; no stable merge. [skip ci].


**E-INT2c.5a/5b (13/12):** User's 2D and 250% return trip prompted route-revision and transport work. 5a keeps the original GPS anchor sequence (including repeated anchor receipts) for prediction and final handoff; a separate monotonic content serial changes only for ordered route points, marker indices/coordinates/counts, route token/generation or explicit invalidation. The live geometry memo keys on content serial; handoff reason 5 now means changed content, reason 9 means raced anchor receipt with unchanged content. All previous acceptance predicates retained. 5b: negotiated bit21 (`CapabilityRenderRoadReuse`), RenderScene mode3 carries route, markers and alerts, with zero roads/spans; implicit base is ACKed consecutive revision N-1 of the same session/epoch/route and equal bounds. Sender only compacts against full ACKed scene with exact equal ordered road vertices/spans and nonempty roads; revision gaps, changed roads/bounds, reset/reconnect, old peer use full mode1. Receiver reconstructs owned full mode1 before publication, checks capability/bounds/identity/consecutive revision; identical retries idempotent and preserve camera, conflicting retries rejected. Camera remains gated by matching ACK and 1500 ms age; legacy and final pixel parity unchanged. No autonomous renderer. Payload saving is exactly 4 bytes per omitted road point plus 3 per omitted span (max 840 B, not measured BLE savings). Tests added for route serial, compact codec, ACKed predecessor, gap, changed roads, receiver reset/retry/negotiation. Not built or tested in this session. Next: compile both, verify mode3 in RENDER_TX_DISPATCH and compare scene bytes/frame counts, camera age, reason5/9 and real road parity. No stable merge. Offload-only benchmark proposed as separate bench-only opt-in (not implemented): hide invalid map, no legacy projection, compare same replay and quantify availability/FPS/CPU, never use on road before safe fallback validation. [skip ci].


**E-INT2c.5e/5f (14/12, android-render-offload):** Road test 5a/5b reported 50.82% applied (11,177/21,994 counted frames); 626/784 compact scenes, median write 52 ms compact vs 231 ms full, camera RX age median 875 ms; five reroutes intentional (user confirmed). Coverage of delivered ESP diagnostics was shorter than Android capture, so reported counts are not full-ride denominators. 5e raises diagnostic drain rate adaptively (4 records/batch, 1/2/4 batches/s at backlog <8/8–15/≥16; no blocking drain, pending command ACK/RX queue deferral). Generation clears pending prior capture; event22 every 10 s reports queued records, oldest queued age, overwritten, sent, deferred. 5f retains one camera paired with in-flight scene until matching ACK, then gives it priority over newer offload scene, at legacy idle message boundary only. Real fix age still re-evaluated on dispatch, stale pair dropped/logged. Cache separates accepted scene (ACK/reuse base) from published scene; in negotiated bit21 stream stages new geometry and publishes matching camera+scene together under cache mutex. Old pair may remain eligible for existing full pixel comparison only until original 1500 ms age; no old revision camera refresh, invalid matching camera/reset/route lifecycle invalidate view. All original legacy geometry, pending navigation and final handoff guards remain; this is atomic offload pair publication, not atomic legacy navigation transaction or autonomous proof. One extra retained immutable scene may cost memory. Wire format/capability unchanged; old clients remain supported. Added native cache and Kotlin sender regression cases, codec event22, logs paired and camera drop. No builds/tests executed here; no stable merge. Next road test same TE OFF/240 MHz/BASE/parity and complete capture, compare event22 backlog/age/loss, scene ACK times, waiting-camera fallback, reason5/8/9/13, heap, FPS. Then consider autonomous protected render only after validation.


**E-INT2c.5g — ReplayProtected (14/12/2026, experimental android-render-offload).** 5e road validation: event22 70 samples, median queue 6, maximum sampled 13, median oldest age 1.11 s, max 2.50 s, zero overwritten, 3,981 consecutive records, approx. 99.5% temporal coverage. 5f road test: 11,876/25,564 applied (46.46%), 6,046 positive parity candidates rejected at handoff; 80.97% compact scenes, no observed negative ACK; performance benefit not established. Rider reported no unusual display behaviour and deliberate reroute. Do not equate different road runs with controlled A/B.

5g is PRIVATE BENCH ONLY, not live autonomous authorization. With RenderShadow+BenchScene Replay and ReplayProtected (mutually exclusive with ReplayOnly), use one authoritative predicted pose and zoom/HUD update. Check fresh camera, immutable scene, ordered legacy geometry via memo, route identity, bounds, no unsupported marker/alert. First eligible frame for each new scene/connection/route-content or map serial/zoom-mode and at least every 500 ms while eligible: full legacy projection + existing pixel parity oracle. Between audits project local geometry only; preserve legacy route signature/map revision/heading/HUD. Missing/invalid geometry, expired camera, unsupported features or mismatch clears qualification and renders full legacy using already-computed zoom; no blank-map optimization. Final handoff rechecks navigation/geometry/map/anchor/pending state and cache freshness; on failure unlock display, project legacy and reacquire (timeout retries normally). No live flags/protocol changed. A periodic audit does not prove pixel equivalence at unaudited poses or real BLE geographic provenance.

REPLAY_PROTECTED_DONE counts applied render iterations: guided=fast+audit_ok+no_view+geometry+unsupported+projection+audit_mismatch+late; other non-guided. fast skips legacy geographic projection; audit_ok performs both. Other guided categories publish legacy. checks/hits are raw geometry memo counters. Compare to BENCH_DISPLAY, BENCH_NAV, BENCH_HEAP and REPLAY_DONE. Late fallback projection included in BENCH_NAV projection timing; combined lock waiting excludes that projection. Tests added for first audit, fast path, timed re-audit, changed raw route, unsupported alert, pose outside, expiry and lifecycle invalidation. Existing pixel mismatch regressions retained. No build/test run by connector.

Reinstall launcher once from current branch, then in new PowerShell run:
```powershell
moto-esp32 android-render-offload COM4 -RenderShadow -ReplayProtected -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa (1)(3).zip" -ReplayMode Standard
```
Same TE OFF, 240 MHz, automatic bench and 320-row buffers as prior A/B. Compare previous parity (34.37 FPS, 4356 us, 4676/4676 parity) and ReplayOnly (34.50 FPS, 3408 us, 4815/4815 visible). Repeat full parity on same commit if controlled comparison needed. For road use restore normal firmware without ReplayProtected/ReplayOnly/BenchScene Replay. Android unchanged in 5g. Next step after bench evidence: design live proof and safe fallback with explicit provenance and marker/alert qualification; no autonomous road mode yet.


**E-INT2c.5g.2 — protected handoff diagnostics (14/12/2026).** First 5g hardware replay (Standard, fixture efd844b7…, 240 MHz, TE OFF, 320 rows) delivered 606/606 events, 4702 applied guided iterations: 3677 fast (78.20%), 495 audit_ok (10.53%), 530 late fallback (11.27%), no other fallback categories. 34.41 FPS, 3673 us projection avg, 39.17 Hz, minimum internal heap 41128 bytes, zero lock/TE timeouts. Audit samples matched, not proof for every intermediate frame or real BLE. A 291.6 ms display interval recurred around replay 100 s; cause not established.

5g.2 keeps all handoff guards and the 500 ms audit interval; every rejected candidate still revokes qualification. Separate first-failure reason counters use live parity numbering: state lock, invalid navigation, route identity/content, anchor, map revision/geometry, pending navigation, cache invalid, scene/camera replacement, clock or expiry. On a rejected AuditMatch frame, the full legacy projection already exists in the presenter for the same captured snapshot; reuse it under the acquired display lock. Fast rejection still unlocks, projects full legacy without a second zoom update and reacquires. No retry loop or guard relaxation. Added tests for reason ordering, expiration/clock status and retained legacy state. Live road mode unchanged.

REPLAY_PROTECTED_HANDOFF and REPLAY_PROTECTED_HANDOFF_DONE report cumulative late_fast, late_audit, each first-failure count (sum = applied late; failed relocks excluded), relock_timeout (attempts), first_wait_max_us, late_wait_max_us, relock_wait_max_us, reproject_total_us (applied fast late fallback only). Late audit reuses existing legacy without additional projection/relock. Periodic logs every ~2 s allow time-window correlation with DISPLAY_CADENCE; no cause asserted for the isolated long interval. BENCH_NAV and NAV_EXP lock accounting exclude added fallback projection; timings are wall durations, not pure CPU. No Android or launcher changes. No builds/tests executed by connector. Repeat same command and same replay before any live autonomous implementation:
```powershell
moto-esp32 android-render-offload COM4 -RenderShadow -ReplayProtected -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa (1)(3).zip" -ReplayMode Standard
```
Keep TE OFF, automatic benchmark ON, 240 MHz, BLE disconnected during replay. Compare both DONE lines, BENCH_DISPLAY/NAV/HEAP and REPLAY_DONE. Continue to require actual live provenance and fallback qualification before road autonomy.


**E-INT2c.5g.3 — LiveProtected, experimental (14/12/2026).** 5g.2 completed Standard and two Full hardware replays (24m29s combined Full, all 7639 events consumed, zero audit mismatches and LVGL timeouts). These results do not prove live BLE provenance or every unaudited pose.

LiveProtected is an explicit separate firmware opt-in, OFF by default, incompatible with private replay builds and disabled during automatic benchmarks. Android still uses its existing Offload Parity toggle to enable the negotiated bit20 stream (bit21 reuse when supported); no new capability or UI setting. Regular firmware built without LiveProtected retains full parity. Boot marker LIVE_PROTECTED_BUILD confirms the experimental image. Turning the stream off or disconnecting restores legacy. No ESP perspective, clocks, IMU, route prediction, LVGL, BLE write policy or freshness changes.

Live protection checks the real independently received legacy MapScene basis, ordered E6 route and road vertices quantized to Q3, span layout, route identity, immutable scene pointer, connection, route/map serials, predicted pose and valid camera. It explicitly rejects markers/alerts on either side. An additional conservative numerical envelope estimates point/centre quantization, latitude scale change, scale and heading quantization and anchor error, with FP reserve; rejects estimated error >=0.49px. This is a conservative engineering guard, not a formal numerical proof, nor proof of geographic coverage beyond the legacy windows. Each new qualification (scene, connection, content, map/basis or zoom mode) requires full independent pixel audit; repeat within 500ms, including final deadline at handoff. Fast path calls the protected local projection API, restores legacy metadata/HUD, and keeps all existing final state/cache guards. Late failed audit reuses legacy; late failed fast projects legacy outside display mutex and reacquires. No blank map fallback. The capture-to-publication scheduling semantics remain those of live parity; not a new atomic navigation/display transaction. A mismatch revokes qualification.

New BASE numeric events 23 fast_applied,audit_applied,fallback_total,late_fallback,audit_mismatch; 24 no_view,geometry,unsupported_marker_or_alert,envelope,projection (per window). Event19 counts rejected live handoffs only, reason10 audit deadline; event20 sampled camera ages. Live autonomous frames are not counted as pixel parity via event13. Export logs with updated Android decoder. Native and Android regression cases added; no build/CI run by connector.

Initial **stationary bench only** with real phone BLE, no riding until reviewed: reinstall launcher from android-render-offload, open a new PowerShell, build Android and ESP32:
```powershell
moto-android android-render-offload
moto-esp32 android-render-offload COM4 -RenderShadow -LiveProtected
```
TE OFF, 240MHz, automatic benchmark OFF, Android Offload Parity ON (stream switch), BASE + full capture. Test navigation start, route updates, reroute, stopping navigation, BLE disconnect/reconnect, toggle stream off/on; test alert/waypoint fallback if legitimately observable, otherwise leave pending. Compare events23/24, 19/20, queue age, FPS, heap; expect conservative envelope to reduce fast availability versus replay. Restore regular parity firmware via same command without -LiveProtected. No road authorization from replay or first build. valhalla unchanged.

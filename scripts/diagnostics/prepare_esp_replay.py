#!/usr/bin/env python3
"""Build a private, bounded, deterministic ESP32 display replay fixture.

No network, no route calculation. Only recorded outgoing route/scene/snapshot
and waypoint events are played, in original order and at original time.
The generated C++ header belongs in the ignored ESP32 build directory.
"""
import argparse
import bisect
import hashlib
import json
import math
from pathlib import Path
import zipfile

STATES = dict(zip(("idle", "acquiring", "planning", "navigating", "rerouting", "arrived"), range(6)))
NETWORKS = dict(zip(("offline", "connecting", "online"), range(3)))
MANEUVERS = {"unknown": 0, "none": 0, "continue": 1, "keep_left": 2,
             "slight_left": 2, "turn_left": 3, "sharp_left": 4,
             "u_turn": 5, "u_turn_left": 5, "keep_right": 6,
             "slight_right": 6, "turn_right": 7, "sharp_right": 8,
             "u_turn_right": 9, "roundabout": 10, "exit": 11, "arrive": 12}
LIMIT_BYTES = 100 * 1024 * 1024
MAX_FIXTURE_BYTES = 1024 * 1024
KINDS = {"route": 0, "scene": 1, "snapshot": 2, "waypoint": 3}


def number(x, low, high, label):
    if isinstance(x, bool) or not isinstance(x, (int, float)) or not math.isfinite(x) or not low <= x <= high:
        raise ValueError(f"invalid {label}")
    return x


def integer(x, low, high, label):
    if type(x) is not int:
        raise ValueError(f"invalid integer {label}")
    return int(number(x, low, high, label))


def u32(x, label):
    return integer(x, 0, 0xFFFFFFFF, label)


def coordinate(p):
    if not isinstance(p, list) or len(p) != 2:
        raise ValueError("invalid point")
    return (number(p[0], -90, 90, "latitude"), number(p[1], -180, 180, "longitude"))


def point(p):
    return tuple(round(v * 1_000_000) for v in coordinate(p))


def route_key(e):
    return (u32(e["route_token"], "route token"), u32(e["generation"], "generation"))


def read_trace(path):
    if zipfile.is_zipfile(path):
        with zipfile.ZipFile(path) as z:
            names = [i for i in z.infolist() if not i.is_dir()
                     and Path(i.filename).name == "motogps-replay.jsonl"]
            if len(names) != 1:
                raise ValueError("ZIP must contain exactly one motogps-replay.jsonl; extract the wanted part first")
            if names[0].file_size > LIMIT_BYTES:
                raise ValueError("trace exceeds 100 MiB")
            data = z.read(names[0])
    else:
        if path.stat().st_size > LIMIT_BYTES:
            raise ValueError("trace exceeds 100 MiB")
        data = path.read_bytes()
    events = []
    last_t = -1
    accuracy = -1.0
    last_fix_t = None
    meta = False
    for line_no, line in enumerate(data.splitlines(), 1):
        if not line.strip():
            continue
        try:
            e = json.loads(line)
            t = u32(e["t_ms"], "timestamp")
            if t < last_t:
                raise ValueError("timestamps decrease; use a single original replay part")
            last_t = t
            kind = e["type"]
            if kind == "meta":
                if meta or e.get("schema") != "moto-replay-v1":
                    raise ValueError("expected one moto-replay-v1 header")
                meta = True
            elif kind == "fix":
                accuracy = number(e.get("accuracy_m", -1), -1, 100000, "accuracy")
                last_fix_t = t
            elif kind in KINDS:
                if kind == "snapshot":
                    coordinate([e["lat"], e["lon"]])
                    route_key(e)
                    e["_accuracy"] = max(0.0, accuracy)
                    # Recorder event age, NOT the original GNSS or BLE timestamp.
                    e["_fix_age"] = min(65535, t - last_fix_t) if last_fix_t is not None else 65535
                elif kind == "route":
                    route_key(e)
                    point(e["origin"])
                    if not 2 <= len(e["points"]) <= 24:
                        raise ValueError("route window outside 2..24 points")
                    for p in e["points"]:
                        point(p)
                elif kind == "scene":
                    u32(e["revision"], "scene revision")
                    roads = e["roads"]
                    if len(roads) > 24 or sum(len(r["points"]) for r in roads) > 192:
                        raise ValueError("road scene exceeds firmware capacity")
                    for r in roads:
                        integer(r["road_class"], 0, 5, "road class")
                        if not 2 <= len(r["points"]) <= 192:
                            raise ValueError("invalid road span")
                        for p in r["points"]:
                            point(p)
                else:
                    reached = integer(e["reached"], 1, 99, "waypoint index")
                    integer(e["total"], reached, 99, "waypoint total")
                events.append(e)
        except (ValueError, KeyError, TypeError, OverflowError) as exc:
            raise ValueError(f"trace line {line_no}: {exc}") from exc
    if not meta:
        raise ValueError("missing moto-replay-v1 header")
    return events


def select_window(events, mode, start_sec=-1):
    """Select a CONTIGUOUS interval; seed matching route, scene and snapshot.
    Never speed up, stitch unrelated clips, or synthesize missing road geometry.
    Automatic scoring favors density, moving snapshots and near maneuvers.
    """
    latest_route = {}
    scene_i = None
    candidates = []
    times = []
    prefix = [0.0]
    for i, e in enumerate(events):
        kind = e["type"]
        if kind == "route":
            latest_route[route_key(e)] = i
        elif kind == "scene":
            scene_i = i
        elif kind == "snapshot":
            route_i = latest_route.get(route_key(e))
            if route_i is None or scene_i is None:
                continue
            t = e["t_ms"]
            moving = e["speed_mps"] >= 1.5
            near = bool(e["has_turn"]) and e["turn_m"] <= 150
            density = sum(len(r["points"]) for r in events[scene_i]["roads"]) / 192.0
            score = density * (1.0 if moving else 0.25) + 0.25 * moving + 0.35 * near
            candidates.append((i, route_i, scene_i))
            times.append(t)
            prefix.append(prefix[-1] + score)
    if not candidates:
        raise ValueError("no snapshot with prior matching route and road scene")
    last_snapshot_t = max(e["t_ms"] for e in events if e["type"] == "snapshot")
    duration = {"Quick": 30000, "Standard": 120000, "Full": None}[mode]
    if start_sec >= 0:
        k = bisect.bisect_left(times, start_sec * 1000)
        if k == len(times):
            raise ValueError("start is after last usable snapshot")
    elif duration is None:
        k = 0
    else:
        best = None
        next_candidate_t = 0
        for j, t in enumerate(times):
            if t < next_candidate_t:
                continue
            next_candidate_t = t + 1000
            if t + duration > last_snapshot_t + 250:
                break
            end_j = bisect.bisect_left(times, t + duration)
            if end_j <= j:
                continue
            score = (prefix[end_j] - prefix[j]) / (end_j - j)
            if best is None or score > best[0]:
                best = (score, j)
        if best is None:
            raise ValueError("recording too short for requested mode; use Quick or Full")
        k = best[1]
    i, route_i, scene_i = candidates[k]
    start = times[k]
    if duration is None:
        duration = last_snapshot_t + 250 - start
    if duration <= 0 or duration > 1800000 or start + duration > last_snapshot_t + 250:
        raise ValueError("window outside recorded navigation (Full is capped at 30 minutes)")
    # Prefix in original order, at zero, plus all subsequent events strictly
    # inside the interval. Route and scene remain independent event streams.
    selected = [(0, events[j]) for j in sorted((route_i, scene_i, i))]
    for e in events[i + 1:]:
        if e["t_ms"] >= start + duration:
            break
        selected.append((e["t_ms"] - start, e))
    return start, duration, selected


def make_header(events, mode, start_sec=-1):
    start, duration, selected = select_window(events, mode, start_sec)
    points, spans, routes, scenes, snapshots, timeline = [], [], [], [], [], []
    def append_points(seq):
        first = len(points)
        points.extend(point(p) for p in seq)
        return first
    def fl(x):
        return repr(float(x)) + "F"
    for t, e in selected:
        kind = e["type"]
        if kind == "route":
            token, generation = route_key(e)
            first = append_points(e["points"])
            idx = len(routes)
            routes.append((token, generation, first, len(e["points"]), *point(e["origin"])))
        elif kind == "scene":
            idx = len(scenes)
            first_point, first_span = len(points), len(spans)
            for r in e["roads"]:
                first = append_points(r["points"])
                spans.append((first - first_point, len(r["points"]), r["road_class"]))
            scenes.append((e["revision"], first_point, first_span,
                           len(points) - first_point, len(spans) - first_span))
        elif kind == "snapshot":
            idx = len(snapshots)
            token, generation = route_key(e)
            lat, lon = coordinate([e["lat"], e["lon"]])
            heading = number(e["heading_deg"], 0, 360, "heading") % 360
            speed = number(e["speed_mps"], 0, 150, "speed")
            if type(e["has_turn"]) is not bool:
                raise ValueError("invalid has_turn")
            snapshots.append((repr(float(lat)), repr(float(lon)), fl(heading), fl(speed),
                              fl(e["_accuracy"]), token, generation,
                              *(u32(e[k], k) for k in ("turn_m", "remaining_m", "total_m", "progress_m", "duration_s")),
                              integer(e["speed_limit"], 0, 65535, "speed limit"),
                              STATES[e["state"]], NETWORKS[e["network"]], MANEUVERS[e["maneuver"]],
                              integer(e["exit"], 0, 255, "roundabout exit"),
                              int(e["has_turn"]), integer(e.get("_fix_age", 65535), 0, 65535, "recorded fix age")))
        else:
            idx = (e["reached"] << 8) | e["total"]
        timeline.append((t, KINDS[kind], idx))
    # Conservative ABI-independent estimate; ESP uses fewer bytes. This
    # deliberately bounds XIP/PSRAM growth even in Full mode.
    estimate = (len(points)*8 + len(spans)*4 + len(routes)*24 +
                len(scenes)*20 + len(snapshots)*80 + len(timeline)*12)
    if estimate > MAX_FIXTURE_BYTES:
        raise ValueError("fixture exceeds 1 MiB budget; use a shorter window")
    digest = hashlib.sha256(json.dumps([mode, start, duration, selected],
                            separators=(",", ":"), sort_keys=True, allow_nan=False).encode()).hexdigest()
    lines = [
        "// PRIVATE GENERATED FILE. Never commit or distribute this firmware.",
        "#pragma once", "#include <cstdint>", "namespace moto_road_replay {",
        "struct Point { int32_t lat, lon; };",
        "struct Span { uint8_t first, count, road_class; };",
        "struct Route { uint32_t token, generation, first, count; int32_t lat, lon; };",
        "struct Scene { uint32_t revision, first_point, first_span, points, spans; };",
        "struct Snapshot { double lat, lon; float heading, speed, accuracy;",
        "  uint32_t token, generation, turn, remaining, total, progress, duration;",
        "  uint16_t limit; uint8_t state, network, maneuver, exit, has_turn; uint16_t fix_age_ms; };",
        "struct Event { uint32_t ms, kind, index; };",
        f'inline constexpr char mode[] = "{mode}";',
        f'inline constexpr char hash[] = "{digest}";',
        f"inline constexpr uint32_t source_start_ms = {start};",
        f"inline constexpr uint32_t duration_ms = {duration};",
    ]
    for typ, name, rows in (("Point", "points", points), ("Span", "spans", spans),
                            ("Route", "routes", routes), ("Scene", "scenes", scenes),
                            ("Snapshot", "snapshots", snapshots), ("Event", "events", timeline)):
        lines.append(f"inline constexpr {typ} {name}[] = {{")
        # Standard C++ disallows zero-length arrays (e.g. empty scene).
        for row in rows or [()]:
            lines.append("  {" + ", ".join(map(str, row)) + "},")
        lines.append("};")
        lines.append(f"inline constexpr uint32_t {name}_count = {len(rows)};")
    lines.append("} // namespace moto_road_replay")
    summary = dict(mode=mode, start_ms=start, duration_ms=duration, events=len(timeline),
                   snapshots=len(snapshots), routes=len(routes), scenes=len(scenes),
                   points=len(points), max_estimated_bytes=estimate, sha256=digest)
    return "\n".join(lines) + "\n", summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--mode", choices=("Quick", "Standard", "Full"), default="Standard")
    parser.add_argument("--start-sec", type=int, default=-1)
    args = parser.parse_args()
    if args.start_sec < -1:
        parser.error("--start-sec must be -1 or a nonnegative offset")
    try:
        header, summary = make_header(read_trace(args.input), args.mode, args.start_sec)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        temporary = args.output.with_suffix(".tmp")
        temporary.write_text(header, encoding="ascii", newline="\n")
        temporary.replace(args.output)
    except (ValueError, KeyError, TypeError, OverflowError, OSError, zipfile.BadZipFile) as exc:
        parser.exit(2, f"Replay preparation failed: {exc}\n")
    print("MOTO_REPLAY " + json.dumps(summary, sort_keys=True))


if __name__ == "__main__":
    main()

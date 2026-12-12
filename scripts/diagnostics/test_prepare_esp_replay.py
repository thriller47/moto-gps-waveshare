import json
from pathlib import Path
import tempfile
import unittest
import zipfile

from prepare_esp_replay import make_header, read_trace, select_window


def fixture():
    route = dict(type="route", t_ms=0, origin=[45, 7], route_token=1,
                 generation=1, points=[[45, 7], [45.001, 7]])
    scene = dict(type="scene", t_ms=0, revision=1,
                 roads=[dict(road_class=2, points=[[45, 7], [45, 7.001]])])
    snap = dict(type="snapshot", lat=45, lon=7, state="navigating", network="online",
                maneuver="roundabout", has_turn=True, exit=2, heading_deg=90,
                speed_mps=10, turn_m=100, remaining_m=1000, total_m=1200,
                progress_m=200, duration_s=80, speed_limit=50, route_token=1,
                generation=1, _accuracy=3)
    return [route, scene] + [dict(snap, t_ms=i*1000) for i in range(151)]


class ReplayTest(unittest.TestCase):
    def test_contiguous_window_and_prefix(self):
        start, duration, events = select_window(fixture(), "Standard", 10)
        self.assertEqual((start, duration), (10000, 120000))
        self.assertEqual([(t, e["type"]) for t, e in events[:3]],
                         [(0, "route"), (0, "scene"), (0, "snapshot")])
        self.assertEqual(events[3][0], 1000)
        self.assertEqual(events[-1][0], 119000)

    def test_modes_and_reproducibility(self):
        for mode, duration in (("Quick", 30000), ("Standard", 120000), ("Full", 150250)):
            a = make_header(fixture(), mode)
            self.assertEqual(a, make_header(fixture(), mode))
            self.assertEqual(a[1]["duration_ms"], duration)
            self.assertIn("PRIVATE GENERATED FILE", a[0])
        with self.assertRaises(ValueError):
            make_header(fixture(), "Standard", 100)

    def test_recorded_fix_age_not_invented(self):
        rows = [dict(type="meta", schema="moto-replay-v1", t_ms=0)] + fixture()
        rows.insert(4, dict(type="fix", t_ms=500, accuracy_m=4))
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "trace.jsonl"
            p.write_text("\n".join(map(json.dumps, rows)), encoding="utf-8")
            snapshots = [e for e in read_trace(p) if e["type"] == "snapshot"]
            self.assertEqual([e["_fix_age"] for e in snapshots[:3]], [65535, 500, 1500])

    def test_original_zip_and_bad_capacity(self):
        rows = [dict(type="meta", schema="moto-replay-v1", t_ms=0)] + fixture()
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "diagnostics.zip"
            def write():
                with zipfile.ZipFile(p, "w") as z:
                    z.writestr("gps/motogps-replay.jsonl", "\n".join(map(json.dumps, rows)))
            write()
            self.assertEqual(len(read_trace(p)), len(rows)-1)
            rows[1]["points"] *= 13
            write()
            with self.assertRaisesRegex(ValueError, "route window"):
                read_trace(p)


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""Regression tests for the synthetic corpus; no ML dependencies required."""
import collections
import json
import random
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from generate_dataset import sample, SERVICES
from validate_dataset import validate

ROOT = Path(__file__).resolve().parent


class DatasetGenerationTest(unittest.TestCase):
    def test_nearby_capacity_and_balance(self):
        for split, count in (("train", 25), ("validation", 8)):
            rows = [sample(random.Random(47), split, "nearby", i) for i in range(count)]
            self.assertEqual(len({r["text"].casefold() for r in rows}), count)
            categories = collections.Counter(
                t for r in rows for t in r["tags"] if t.startswith("POI_")
            )
            self.assertEqual(len(categories), len(SERVICES))
            self.assertLessEqual(max(categories.values()) - min(categories.values()), 1)

    def test_full_dataset_multiple_seeds(self):
        for seed in (47, 1, 2026):
            with self.subTest(seed=seed), tempfile.TemporaryDirectory() as tmp:
                out = Path(tmp) / "dataset.jsonl"
                cmd = [sys.executable, str(ROOT / "generate_dataset.py"),
                       "--out", str(out), "--seed", str(seed)]
                subprocess.run(cmd, check=True, capture_output=True, text=True)
                self.assertEqual(validate(ROOT / "schema.json", out),
                                 {"train": 400, "validation": 95, "regression": 5})
                original = [json.loads(l) for l in
                            (ROOT / "seed.jsonl").read_text(encoding="utf-8").splitlines()]
                rows = [json.loads(l) for l in out.read_text(encoding="utf-8").splitlines()]
                self.assertEqual(rows[:len(original)], original)
                expected = [r for r in original if r["split"] == "regression"]
                self.assertEqual([r for r in rows if r["split"] == "regression"], expected)
                previous = out.read_bytes()
                subprocess.run(cmd, check=True, capture_output=True, text=True)
                self.assertEqual(out.read_bytes(), previous)


if __name__ == "__main__":
    unittest.main()

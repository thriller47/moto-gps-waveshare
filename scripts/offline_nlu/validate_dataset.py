#!/usr/bin/env python3
"""Validate the MotoNLU seed contract (stdlib only; no training)."""
import argparse
import collections
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def validate(schema_path, dataset_path):
    schema = json.loads(schema_path.read_text(encoding="utf-8"))
    roles = set(schema["span_roles"])
    allowed = set(schema["tags"])
    groups = schema["exclusive_tag_groups"]
    ids, phrases, group_splits = set(), set(), {}
    counts = collections.Counter()
    for lineno, line in enumerate(dataset_path.read_text(encoding="utf-8").splitlines(), 1):
        try:
            row = json.loads(line)
            text, tags, spans = row["text"], row["tags"], row["entities"]
            split = row["split"]
            assert split in {"train", "validation", "regression"}, "unknown split"
            assert row["id"] not in ids, "duplicate ID"
            phrase = " ".join(text.casefold().split())
            assert phrase and phrase not in phrases, "empty or duplicate utterance"
            assert group_splits.get(row["group"], split) == split, "group crosses splits"
            ids.add(row["id"])
            phrases.add(phrase)
            group_splits[row["group"]] = split
            assert len(tags) == len(set(tags)) and set(tags) <= allowed, "invalid tags"
            assert len(set(tags) & set(groups[0])) == 1, "exactly one route mode required"
            assert all(len(set(tags) & set(group)) <= 1 for group in groups), "conflicting tags"
            assert ("NO_ACTION" not in tags or (len(tags) == 1 and not spans)), "no-action carries route data"
            prev_end = 0
            counts_by_role = collections.Counter()
            for span in spans:
                start, end = span["start"], span["end"]
                assert span["role"] in roles, "invalid role"
                assert type(start) is int and type(end) is int, "invalid offset type"
                assert prev_end <= start < end <= len(text), "overlapping or invalid offsets"
                assert text[start:end] == span["text"], "span does not match source"
                prev_end = end
                counts_by_role[span["role"]] += 1
            assert counts_by_role["DESTINATION"] == int("POINT_TO_POINT" in tags), "destination/mode mismatch"
            assert counts_by_role["DURATION"] <= 1 and counts_by_role["STOP_LOCATION"] <= 1, "duplicate single slot"
            assert not ("MIDPOINT" in tags and counts_by_role["STOP_LOCATION"]), "conflicting service anchors"
            assert not ("HIGHWAY_THRESHOLD" in tags and (not counts_by_role["DURATION"] or "AVOID_HIGHWAYS" not in tags)), "invalid highway threshold"
            if row["group"].startswith("real-"):
                assert split == "regression", "real regression must not train"
            counts[split] += 1
        except (AssertionError, KeyError, TypeError, ValueError) as exc:
            raise ValueError(f"{dataset_path}:{lineno}: {exc}") from exc
    assert all(counts[s] > 0 for s in ("train", "validation", "regression")), "empty split"
    return dict(counts)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--schema", type=Path, default=ROOT / "schema.json")
    parser.add_argument("--dataset", type=Path, default=ROOT / "seed.jsonl")
    args = parser.parse_args()
    print(json.dumps(validate(args.schema, args.dataset), sort_keys=True))

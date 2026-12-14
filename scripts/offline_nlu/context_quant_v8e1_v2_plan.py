"""Deterministic screening and selective quantization plan (no ML dependencies)."""
import re
import random

BASE = [
    dict(name="A-reduced-range", signed=True, per_channel=True, reduce_range=True, scope="all"),
    dict(name="B-unsigned", signed=False, per_channel=True, reduce_range=False, scope="all"),
    dict(name="C-per-tensor", signed=True, per_channel=False, reduce_range=True, scope="all"),
]
LAYER = re.compile(r"/layer\.(\d+)/")


def select_nodes(names, scope):
    layers = {n: LAYER.search(n) for n in names}
    if not names or len(set(names)) != len(names) or not all(layers.values()):
        raise ValueError("Unexpected encoder node names")
    if set(int(m[1]) for m in layers.values()) != set(range(6)):
        raise ValueError("Expected the six frozen encoder layers")
    if any(sum(int(m[1]) == i for m in layers.values()) != 6 for i in range(6)):
        raise ValueError("Expected six weight MatMuls per layer")
    if scope == "all":
        selected = list(names)
    elif scope == "ffn":
        selected = [n for n in names if "/ffn/" in n]
    elif scope == "first3":
        selected = [n for n in names if int(layers[n][1]) < 3]
    elif scope == "first1":
        selected = [n for n in names if int(layers[n][1]) == 0]
    elif scope == "last1":
        selected = [n for n in names if int(layers[n][1]) == 5]
    else:
        raise ValueError("Unknown quantization scope")
    expected = dict(all=36, ffn=12, first3=18, first1=6, last1=6)[scope]
    if len(selected) != expected:
        raise ValueError("Unexpected selected node count")
    return selected


def screen_rows(rows):
    rng = random.Random(47)
    validation = [r for r in rows if r["split"] == "validation"]
    actions = sorted({r["action"] for r in validation})
    selected = []
    for action in actions:
        pool = sorted((r for r in validation if r["action"] == action), key=lambda r: r["id"])
        selected.extend(rng.sample(pool, min(len(pool), 20 if action == "REJECT" else 10)))
    selected.extend(sorted((r for r in rows if r["split"] == "regression"), key=lambda r: r["id"]))
    if len(selected) != 122 or len({r["id"] for r in selected}) != 122:
        raise ValueError("Unexpected frozen screening set")
    return selected


def screen_gate(fp, q, changes, regression_correct):
    checks = dict(no_new_wrong=changes.get("new_wrong", 0) == 0,
                  no_index_change=changes.get("accepted_index_changed", 0) == 0,
                  regression_4_of_4=regression_correct == 4,
                  coverage_loss_at_most_5pp=(fp["correct"]-q["correct"])/fp["valid"] <= .05 + 1e-12)
    return dict(passed=all(checks.values()), checks=checks)


def fallback_configs(base):
    return [dict(base, name="D-" + scope + "-" + base["name"][0], scope=scope)
            for scope in ("first3", "ffn", "first1", "last1")]

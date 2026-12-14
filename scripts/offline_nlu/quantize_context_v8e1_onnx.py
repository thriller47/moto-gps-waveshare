#!/usr/bin/env python3
"""Quantize frozen V8e.1 ONNX and compare all evaluation rows without training."""
import argparse
from collections import Counter
import gc
import json
from pathlib import Path
import platform
import random
import shutil
import subprocess
import sys
import tempfile

from context_quant_v8e1_metrics import (THRESHOLD, HISTORICAL, signature, accepted,
                                        count_case, compare_case, summarize, gates)
from replay_context_v8e1 import CHECKPOINT, DATASET, SPLITS


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write(path, obj):
    path.write_text(json.dumps(obj, ensure_ascii=False, indent=2, allow_nan=False) + "\n",
                    encoding="utf-8")


def verify(work, replay_dir, digest, actions, bio):
    bundle = work / "onnx-experimental-v8e1"
    meta = read(work / "metadata.json")
    cal = read(work / "calibration.json")
    manifest = read(bundle / "manifest.json")
    replay = read(replay_dir / "summary.json")
    fp = bundle / "contextual-fp32.onnx"
    if (meta["experiment"] != "v8e-contextual" or meta["dataset_sha256"] != DATASET
            or digest(work / "dataset.jsonl") != DATASET or digest(work / "best.pt") != CHECKPOINT
            or meta["actions"] != actions or meta["bio"] != bio):
        raise ValueError("Expected the frozen V8e training run")
    if (cal["checkpoint_sha256"] != CHECKPOINT or cal["split"] != "validation"
            or cal["score"] != "joint" or cal["selected"]["threshold"] != THRESHOLD):
        raise ValueError("Unexpected V8e calibration")
    parity = manifest["parity"]
    if (manifest["policy"] != "v8e.1" or manifest["checkpoint_sha256"] != CHECKPOINT
            or manifest["model_file"] != fp.name or manifest["model_sha256"] != digest(fp)
            or manifest["actions"] != actions or manifest["bio"] != bio
            or manifest["max_length"] != meta["length"] or parity["checkpoint_sha256"] != CHECKPOINT
            or parity["precision"] != "fp32" or parity["opset"] != 17
            or parity["threshold"] != THRESHOLD or parity["cases"] != 1230 or parity["mismatch_count"] != 0
            or read(bundle / "metadata.json") != meta or read(bundle / "calibration.json") != cal):
        raise ValueError("FP32 bundle provenance/parity mismatch")
    if (replay["policy"] != "v8e.1" or replay["checkpoint_sha256"] != CHECKPOINT
            or replay["dataset_sha256"] != DATASET or replay["threshold"] != THRESHOLD
            or replay["new"] != dict(total=5094, valid=4114, accepted=3964, correct=3963,
                                     wrong=1, false_accept=1)):
        raise ValueError("Run the verified V8e.1 replay first")
    return fp, bundle, meta, cal, manifest, replay


def quantize(fp, target):
    import onnx
    from onnxruntime.quantization import quantize_dynamic, QuantType
    model = onnx.load(str(fp), load_external_data=False)
    initializers = {i.name for i in model.graph.initializer}
    if any(i.external_data for i in model.graph.initializer):
        raise ValueError("Expected a self-contained FP32 ONNX")
    # Keep embeddings, output heads, attention activation-only products and
    # non-linear operations in FP32. Select only constant-weight encoder MatMuls.
    eligible = [n for n in model.graph.node if n.op_type == "MatMul" and len(n.input) == 2
                and n.input[1] in initializers]
    names = [n.name for n in eligible if "encoder" in n.name.lower()
             and "action_head" not in n.name.lower() and "token_head" not in n.name.lower()]
    if not names or any(not n for n in names) or len(set(names)) != len(names):
        raise ValueError("Cannot identify unique encoder weight MatMuls; inspect the exported graph")
    all_constant_matmuls = len(eligible)
    del eligible, model
    gc.collect()
    quantize_dynamic(str(fp), str(target), per_channel=True, reduce_range=False,
                     weight_type=QuantType.QInt8, op_types_to_quantize=["MatMul"],
                     nodes_to_quantize=names, extra_options={"MatMulConstBOnly": True},
                     use_external_data_format=False)
    onnx.checker.check_model(str(target))
    model = onnx.load(str(target), load_external_data=False)
    counts = Counter(n.op_type for n in model.graph.node)
    if not counts["MatMulInteger"]:
        raise ValueError("Quantizer produced no MatMulInteger nodes")
    if any(i.external_data for i in model.graph.initializer):
        raise ValueError("Expected a self-contained INT8 ONNX")
    del model
    gc.collect()
    return dict(method="ORT dynamic per-channel signed INT8 weights; dynamic activations",
                selected_encoder_matmuls=names, selected_count=len(names),
                all_constant_matmuls=all_constant_matmuls, matmul_integer_count=counts["MatMulInteger"],
                quantized_graph_ops=dict(counts), embeddings_and_heads="FP32 by selection")


def bench_fixture(rows, tok, length, encode, path):
    import numpy as np
    rng = random.Random(47)
    chosen = []
    for split in ("manual", "v8d_manual", "regression"):
        pool = [r for r in rows if r["split"] == split]
        chosen.extend(rng.sample(pool, min(20, len(pool))))
    pool = [r for r in rows if r["split"] not in ("manual", "v8d_manual", "regression")]
    chosen.extend(rng.sample(pool, 120 - len(chosen)))
    rng.shuffle(chosen)
    enc = [encode(r, tok, length) for r in chosen]
    np.savez(path, ids=np.stack([e["input_ids"].numpy() for e in enc]),
             mask=np.stack([e["attention_mask"].numpy() for e in enc]),
             lengths=np.array([int(e["attention_mask"].sum()) for e in enc], dtype=np.int64))
    return [r["id"] for r in chosen]


def benchmark(model, fixture, threads, repeats):
    cmd = [sys.executable, str(Path(__file__).with_name("benchmark_context_v8e1_ort.py")),
           "--model", str(model), "--fixture", str(fixture), "--threads", str(threads),
           "--repeats", str(repeats)]
    p = subprocess.run(cmd, capture_output=True, text=True)
    if p.stderr:
        print(p.stderr, file=sys.stderr, end="")
    if p.returncode:
        raise RuntimeError(f"ORT benchmark failed for {model.name}: {p.returncode}")
    return json.loads(p.stdout)


def delta_stats(values):
    import numpy as np
    return dict(mean_abs=float(np.mean(values)), p95_abs=float(np.percentile(values, 95)),
                max_abs=float(np.max(values)))


def neural_metrics(rows, preds, metrics, project, split):
    score, _ = metrics(rows, [project(p) if split in HISTORICAL else p for p in preds])
    result = {k: score[k] for k in ("action_accuracy", "full_exact", "span_f1", "role_f1")}
    if split in HISTORICAL:
        result["role_f1"].pop("PREVIOUS_PLACE", None)
    return result


def evaluate(rows, tok, length, encode, metrics, project, prediction,
             fp_session, q_session, replay_dir, stage):
    import numpy as np
    from benchmark_context_v8e1_ort import run
    splits = {}
    totals = {"fp32": Counter(), "int8": Counter()}
    all_changes = Counter()
    cache_diffs = Counter()
    differences, errors, cache_details = [], [], []
    joint_deltas, action_deltas = [], []
    max_action = max_token = 0.
    with (stage / "predictions.jsonl").open("w", encoding="utf-8") as file:
        for split in SPLITS:
            suite = [r for r in rows if r["split"] == split]
            cache_rows = read(replay_dir / (split + "_predictions.json"))
            cache = {r["id"]: r for r in cache_rows}
            if len(cache_rows) != len(suite) or len(cache) != len(suite):
                raise ValueError("Replay suite count mismatch: " + split)
            counts = {"fp32": Counter(), "int8": Counter()}
            changes = Counter()
            raw = {"fp32": [], "int8": []}
            conditioned = {"fp32": [], "int8": []}
            joint_local, action_local = [], []
            for row in suite:
                old = cache[row["id"]]
                if (old["text"] != row["text"] or old["expected_action"] != row["action"]
                        or old["expected_entities"] != row["entities"]):
                    raise ValueError("Replay reference mismatch: " + row["id"])
                e = encode(row, tok, length)
                n = int(e["attention_mask"].sum())
                ids = e["input_ids"][:n].unsqueeze(0).numpy()
                mask = e["attention_mask"][:n].unsqueeze(0).numpy()
                fa, ft = run(fp_session, ids, mask)
                qa, qt = run(q_session, ids, mask)
                if not all(np.isfinite(x).all() for x in (fa, ft, qa, qt)):
                    raise ValueError("Non-finite ONNX logits: " + row["id"])
                max_action = max(max_action, float(np.max(np.abs(fa - qa))))
                max_token = max(max_token, float(np.max(np.abs(ft - qt))))
                p = prediction(row["text"], e["offsets"][:n], fa[0], ft[0])
                q = prediction(row["text"], e["offsets"][:n], qa[0], qt[0])
                cached = dict(raw=old["predicted"], conditioned=old["conditioned"],
                              guarded=old["v8e1_prediction"], reason=old["v8e1_reason"],
                              joint=old["joint_confidence"])
                cache_flags = dict(raw=signature(p["raw"]) != signature(cached["raw"]),
                                   conditioned=signature(p["conditioned"]) != signature(cached["conditioned"]),
                                   guarded=signature(p["guarded"]) != signature(cached["guarded"]),
                                   reason=p["reason"] != cached["reason"],
                                   acceptance=accepted(p) != accepted(cached))
                cache_diffs.update({k: int(v) for k, v in cache_flags.items()})
                if cache_flags["guarded"] or cache_flags["acceptance"]:
                    cache_diffs["operational"] += 1
                if any(cache_flags.values()):
                    cache_details.append(dict(id=row["id"], split=split, text=row["text"],
                                              flags=cache_flags, cached=cached, live_fp32=p))
                for label, pred in (("fp32", p), ("int8", q)):
                    counts[label].update(count_case(row, pred))
                    raw[label].append(pred["raw"])
                    conditioned[label].append(pred["conditioned"])
                flags = compare_case(row, p, q)
                changes.update({k: int(v) for k, v in flags.items()})
                joint_local.append(abs(p["joint"] - q["joint"]))
                action_local.append(abs(p["raw"]["confidence"] - q["raw"]["confidence"]))
                detail = dict(id=row["id"], split=split, text=row["text"],
                              expected_action=row["action"], expected_entities=row["entities"],
                              fp32=p, int8=q, changes=flags)
                file.write(json.dumps(detail, ensure_ascii=False, allow_nan=False) + "\n")
                if any(flags.values()):
                    differences.append(detail)
                if count_case(row, q)["wrong"]:
                    errors.append(detail)
            item = {label: summarize(counts[label]) for label in counts}
            for label in counts:
                totals[label].update(counts[label])
                item[label]["raw"] = neural_metrics(suite, raw[label], metrics, project, split)
                item[label]["conditioned"] = neural_metrics(suite, conditioned[label], metrics, project, split)
            item.update(changes=dict(changes), joint_delta=delta_stats(joint_local),
                        action_confidence_delta=delta_stats(action_local))
            splits[split] = item
            all_changes.update(changes)
            joint_deltas.extend(joint_local)
            action_deltas.extend(action_local)
            print(json.dumps(dict(split=split, fp32=summarize(counts["fp32"]),
                                  int8=summarize(counts["int8"]), changes=dict(changes)),
                             ensure_ascii=False), flush=True)
    write(stage / "differences.json", differences)
    write(stage / "int8_accepted_errors.json", errors)
    write(stage / "fp32_replay_mismatches.json", cache_details)
    return dict(totals={k: summarize(v) for k, v in totals.items()}, splits=splits,
                changes=dict(all_changes), fp32_replay_differences=dict(cache_diffs),
                confidence=dict(joint=delta_stats(joint_deltas), action=delta_stats(action_deltas)),
                max_action_logit_abs_diff=max_action, max_token_logit_abs_diff=max_token)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work", type=Path, required=True)
    parser.add_argument("--replay", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--bench-repeats", type=int, default=3)
    args = parser.parse_args()
    if args.threads < 1 or args.bench_repeats < 1:
        raise ValueError("Threads and repeats must be positive")
    work, replay_dir, out = args.work.resolve(), args.replay.resolve(), args.out.resolve()
    if out.exists():
        raise ValueError("Output exists; preserve the previous experiment or choose a fresh path")
    if out == work or out == replay_dir or out in work.parents or out in replay_dir.parents:
        raise ValueError("Output must be separate")
    try:
        import onnx
        import onnxruntime as ort
        import numpy as np
        from transformers import AutoTokenizer
    except ImportError as exc:
        raise SystemExit("Install compatible onnx/onnxruntime/transformers in the existing NLU venv") from exc
    from motonlu_v8e import rows_from, encode, metrics, digest, ACTIONS, BIO
    from evaluate_context_v8e1 import decode  # same live decoder used by prediction below
    from evaluate_context_v8c import project
    from export_context_v8e1_onnx import prediction
    from benchmark_context_v8e1_ort import session_for

    fp, bundle, meta, cal, manifest, replay = verify(work, replay_dir, digest, ACTIONS, BIO)
    if bundle in out.parents:
        raise ValueError("Do not write inside the FP32 bundle")
    rows = [r for r in rows_from(work) if r["split"] in SPLITS]
    if (len(rows) != 5094 or len({r["id"] for r in rows}) != 5094
            or sum(r["action"] != "REJECT" for r in rows) != 4114):
        raise ValueError("Expected all 5094 frozen evaluation rows")
    tok = AutoTokenizer.from_pretrained(bundle / "tokenizer", use_fast=True, local_files_only=True)
    if not tok.is_fast:
        raise ValueError("Fast tokenizer required")
    out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="v8e1-int8-", dir=out.parent) as tmp:
        stage = Path(tmp) / "bundle"
        stage.mkdir()
        target = stage / "contextual-int8.onnx"
        print("Quantizing encoder constant-weight MatMuls...", flush=True)
        graph = quantize(fp, target)
        fp_bytes, q_bytes = fp.stat().st_size, target.stat().st_size
        print(f"FP32 {fp_bytes / 2**20:.2f} MiB -> INT8 {q_bytes / 2**20:.2f} MiB", flush=True)
        fixture = Path(tmp) / "bench.npz"
        sample_ids = bench_fixture(rows, tok, meta["length"], encode, fixture)
        print("Matched batch-1 CPU benchmark (isolated workers)...", flush=True)
        perf = {label: benchmark(path, fixture, args.threads, args.bench_repeats)
                for label, path in (("fp32", fp), ("int8", target))}
        perf["sample_ids"] = sample_ids
        perf["p50_speedup"] = perf["fp32"]["p50_ms"] / perf["int8"]["p50_ms"]
        perf["p95_speedup"] = perf["fp32"]["p95_ms"] / perf["int8"]["p95_ms"]
        write(stage / "benchmark.json", perf)
        print("Evaluating all 5094 rows in batch 1, fixed threshold 0.80...", flush=True)
        fp_session, q_session = session_for(fp, args.threads), session_for(target, args.threads)
        result = evaluate(rows, tok, meta["length"], encode, metrics, project, prediction,
                          fp_session, q_session, replay_dir, stage)
        del fp_session, q_session
        gc.collect()
        fp_result, q_result = result["totals"]["fp32"], result["totals"]["int8"]
        baseline = {k: fp_result[k] for k in replay["new"]}
        replay_match = baseline == replay["new"]
        gate = gates(fp_result, q_result, result["splits"], result["changes"],
                     result["fp32_replay_differences"].get("operational", 0) + int(not replay_match),
                     fp_bytes, q_bytes)
        # Recheck source identity after the experiment; no FP32/model modifications.
        if digest(fp) != manifest["model_sha256"] or digest(work / "best.pt") != CHECKPOINT:
            raise ValueError("Frozen source changed during experiment")
        summary = dict(policy="v8e.1", checkpoint_sha256=CHECKPOINT, dataset_sha256=DATASET,
                       threshold=THRESHOLD, cases=len(rows), batch=1, threads=args.threads,
                       environment=dict(platform=platform.platform(), python=sys.version.split()[0],
                                        onnx=onnx.__version__, onnxruntime=ort.__version__, numpy=np.__version__),
                       model=dict(fp32_sha256=manifest["model_sha256"], int8_sha256=digest(target),
                                  fp32_bytes=fp_bytes, int8_bytes=q_bytes,
                                  fp32_mib=fp_bytes / 2**20, int8_mib=q_bytes / 2**20,
                                  reduction=1 - q_bytes / fp_bytes, quantization=graph),
                       replay_counts_match=replay_match, comparison=result,
                       benchmark=perf, gate=gate,
                       caveat="Retrospective desktop CPU comparison only. Threshold unchanged. No training, no Android latency/PSS, no production deployment.")
        write(stage / "summary.json", summary)
        shutil.copytree(bundle / "tokenizer", stage / "tokenizer")
        for name in ("metadata.json", "calibration.json"):
            shutil.copy2(bundle / name, stage / name)
        write(stage / "manifest.json", dict(
            experiment=meta["experiment"], policy="v8e.1", precision="dynamic-int8-mixed",
            model_file=target.name, model_sha256=digest(target),
            source_fp32_sha256=manifest["model_sha256"], checkpoint_sha256=CHECKPOINT,
            dataset_sha256=DATASET, actions=ACTIONS, bio=BIO, max_length=meta["length"],
            inputs=manifest["inputs"], outputs=manifest["outputs"], threshold=THRESHOLD,
            experimental=True, desktop_gate_passed=gate["passed"], android_ready=False,
            candidate_for_android_test=gate["passed"], report="summary.json"))
        stage.rename(out)
    print(json.dumps(dict(output=str(out), fp32=fp_result, int8=q_result,
                          size_reduction=summary["model"]["reduction"],
                          changes=result["changes"], gate=gate,
                          p50_speedup=perf["p50_speedup"], p95_speedup=perf["p95_speedup"]),
                     ensure_ascii=False, indent=2), flush=True)
    if not gate["passed"]:
        print("INT8 did not pass the comparison gate. Keep FP32; diagnostics preserved.", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

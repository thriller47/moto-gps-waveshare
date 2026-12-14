#!/usr/bin/env python3
"""V8e.1 INT8 V2: screen alternatives, then apply the unchanged full gate."""
import argparse
from collections import Counter
import gc
import json
from pathlib import Path
import platform
import shutil
import sys
import traceback

from context_quant_v8e1_v2_plan import BASE, select_nodes, screen_rows, screen_gate, fallback_configs
from context_quant_v8e1_metrics import (THRESHOLD, signature, accepted, count_case,
                                      compare_case, summarize, gates)
from replay_context_v8e1 import CHECKPOINT, DATASET, SPLITS
from quantize_context_v8e1_onnx import read, write, verify, evaluate, bench_fixture, benchmark
from benchmark_context_v8e1_ort import session_for, run


def graph_nodes(fp):
    import onnx
    model = onnx.load(str(fp), load_external_data=False)
    initializers = {i.name for i in model.graph.initializer}
    if any(i.external_data for i in model.graph.initializer):
        raise ValueError("Expected self-contained ONNX")
    names = [n.name for n in model.graph.node if n.op_type == "MatMul" and len(n.input) == 2
             and n.input[1] in initializers and "/encoder/" in n.name]
    del model
    gc.collect()
    return select_nodes(names, "all")


def quantize(fp, target, config, names):
    import onnx
    from onnxruntime.quantization import quantize_dynamic, QuantType
    selected = select_nodes(names, config["scope"])
    quantize_dynamic(str(fp), str(target), per_channel=config["per_channel"],
                     reduce_range=config["reduce_range"],
                     weight_type=QuantType.QInt8 if config["signed"] else QuantType.QUInt8,
                     op_types_to_quantize=["MatMul"], nodes_to_quantize=selected,
                     extra_options={"MatMulConstBOnly": True}, use_external_data_format=False)
    onnx.checker.check_model(str(target))
    model = onnx.load(str(target), load_external_data=False)
    ops = Counter(n.op_type for n in model.graph.node)
    if ops["MatMulInteger"] != len(selected) or any(i.external_data for i in model.graph.initializer):
        raise ValueError("Unexpected quantized graph")
    del model
    gc.collect()
    return dict(config=config, selected_nodes=selected, matmul_integer_count=ops["MatMulInteger"],
                graph_ops=dict(ops), bytes=target.stat().st_size)


def disabled_session(path, threads):
    import onnxruntime as ort
    options = ort.SessionOptions()
    options.intra_op_num_threads = threads
    options.inter_op_num_threads = 1
    options.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_DISABLE_ALL
    return ort.InferenceSession(str(path), sess_options=options,
                                providers=["CPUExecutionProvider"])


def predict_one(session, item, prediction):
    import numpy as np
    row, ids, mask, offsets = item
    a, t = run(session, ids, mask)
    if not np.isfinite(a).all() or not np.isfinite(t).all():
        raise ValueError("Non-finite logits: " + row["id"])
    return prediction(row["text"], offsets, a[0], t[0]), a, t


def screen(session, items, fp_results, prediction):
    import numpy as np
    counts, changes, raw_actions = Counter(), Counter(), Counter()
    details = []
    regressions = 0
    joint_delta = max_action = max_token = 0.
    raw_correct = 0
    for item, (p, fa, ft) in zip(items, fp_results):
        row = item[0]
        q, qa, qt = predict_one(session, item, prediction)
        if qa.shape != fa.shape or qt.shape != ft.shape:
            raise ValueError("ONNX output shape mismatch")
        c = count_case(row, q)
        counts.update(c)
        raw_actions[q["raw"]["action"]] += 1
        raw_correct += q["raw"]["action"] == row["action"]
        if row["split"] == "regression":
            regressions += c["correct"]
        flags = compare_case(row, p, q)
        changes.update({k: int(v) for k, v in flags.items()})
        joint_delta = max(joint_delta, abs(p["joint"] - q["joint"]))
        max_action = max(max_action, float(np.max(np.abs(fa - qa))))
        max_token = max(max_token, float(np.max(np.abs(ft - qt))))
        if any(flags.values()):
            details.append(dict(id=row["id"], text=row["text"], split=row["split"],
                                expected_action=row["action"], fp32=p, candidate=q, changes=flags))
    fp_counts = Counter()
    for item, (p, _, _) in zip(items, fp_results):
        fp_counts.update(count_case(item[0], p))
    return dict(fp32=summarize(fp_counts), candidate=summarize(counts),
                raw_action_accuracy=raw_correct/len(items), raw_actions=dict(raw_actions),
                changes=dict(changes), regression_correct=regressions,
                max_joint_abs_diff=joint_delta, max_action_logit_abs_diff=max_action,
                max_token_logit_abs_diff=max_token,
                gate=screen_gate(fp_counts, counts, changes, regressions), differences=details)


def cpu_flags():
    path = Path("/proc/cpuinfo")
    if not path.exists():
        return {}
    fields = {}
    for line in path.read_text().splitlines():
        key, sep, value = line.partition(":")
        if sep and key.strip() in ("model name", "flags") and key.strip() not in fields:
            fields[key.strip()] = value.strip()
    flags = set(fields.get("flags", "").split())
    return dict(model=fields.get("model name"), avx2="avx2" in flags,
                avx512f="avx512f" in flags, vnni=bool(flags & {"avx_vnni", "avx512_vnni", "avx512vnni"}))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work", type=Path, required=True)
    parser.add_argument("--replay", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--bench-repeats", type=int, default=3)
    parser.add_argument("--v1", type=Path, help="Optional original failed INT8 bundle")
    args = parser.parse_args()
    if args.threads < 1 or args.bench_repeats < 1:
        raise ValueError("Threads and repeats must be positive")
    work, replay_dir, out = args.work.resolve(), args.replay.resolve(), args.out.resolve()
    if out.exists() or out == work or out == replay_dir or out in work.parents or out in replay_dir.parents:
        raise ValueError("Choose a fresh separate output directory")
    import onnx
    import onnxruntime as ort
    import numpy as np
    from transformers import AutoTokenizer
    from motonlu_v8e import rows_from, encode, metrics, digest, ACTIONS, BIO
    from evaluate_context_v8c import project
    from export_context_v8e1_onnx import prediction

    fp, bundle, meta, cal, manifest, replay = verify(work, replay_dir, digest, ACTIONS, BIO)
    if bundle in out.parents or replay_dir in out.parents:
        raise ValueError("Output must not be inside FP32/replay bundles")
    rows = [r for r in rows_from(work) if r["split"] in SPLITS]
    if len(rows) != 5094 or len({r["id"] for r in rows}) != 5094 or sum(r["action"] != "REJECT" for r in rows) != 4114:
        raise ValueError("Unexpected frozen evaluation corpus")
    tok = AutoTokenizer.from_pretrained(bundle / "tokenizer", use_fast=True, local_files_only=True)
    if not tok.is_fast:
        raise ValueError("Fast tokenizer required")
    names = graph_nodes(fp)
    sample = screen_rows(rows)
    items = []
    for row in sample:
        e = encode(row, tok, meta["length"])
        n = int(e["attention_mask"].sum())
        items.append((row, e["input_ids"][:n].unsqueeze(0).numpy(),
                      e["attention_mask"][:n].unsqueeze(0).numpy(), e["offsets"][:n]))
    session = session_for(fp, args.threads)
    fp_results = [predict_one(session, item, prediction) for item in items]
    del session
    gc.collect()
    # Check live baseline on every screen row against the frozen replay before selection.
    cache = {r["id"]: r for s in ("validation", "regression")
             for r in read(replay_dir / (s + "_predictions.json"))}
    for item, (p, _, _) in zip(items, fp_results):
        old = cache[item[0]["id"]]
        cached = dict(guarded=old["v8e1_prediction"], joint=old["joint_confidence"])
        if (old["text"] != item[0]["text"] or old["expected_action"] != item[0]["action"]
                or old["expected_entities"] != item[0]["entities"]
                or signature(p["guarded"]) != signature(cached["guarded"])
                or accepted(p) != accepted(cached)):
            raise ValueError("FP32 screening baseline mismatch: " + item[0]["id"])
    out.mkdir(parents=True)
    fp_bytes = fp.stat().st_size
    summary = dict(policy="v8e.1", experiment="int8-v2", checkpoint_sha256=CHECKPOINT,
                   dataset_sha256=DATASET, source_fp32_sha256=manifest["model_sha256"],
                   threshold=THRESHOLD, fp32_bytes=fp_bytes, sample_ids=[r["id"] for r in sample],
                   sample_count=len(sample), full_cases=5094, threads=args.threads,
                   environment=dict(platform=platform.platform(), cpu=cpu_flags(), python=sys.version.split()[0],
                                    onnx=onnx.__version__, onnxruntime=ort.__version__, numpy=np.__version__),
                   diagnostic_v1={}, candidates=[], selected=None, status="running",
                   note="Screening uses only validation + regressions. Full gate unchanged. Repeated evaluation is retrospective, not independent validation.")
    def persist():
        tmp = out / "summary.tmp"
        write(tmp, summary)
        tmp.replace(out / "summary.json")
    persist()

    # Reuse V1 artifact if present; never modify it. Disable optimization only
    # for diagnosis, not for selecting a candidate with a different runtime.
    v1 = (args.v1 or work / "onnx-int8-v8e1").resolve()
    v1model = v1 / "contextual-int8.onnx"
    if v1model.exists():
        try:
            old = read(v1 / "manifest.json")
            if (old["source_fp32_sha256"] != manifest["model_sha256"] or old["model_sha256"] != digest(v1model)
                    or old["checkpoint_sha256"] != CHECKPOINT):
                raise ValueError("V1 artifact identity mismatch")
            for label, factory in (("optimized", session_for), ("optimization_disabled", disabled_session)):
                try:
                    s = factory(v1model, args.threads)
                    result = screen(s, items, fp_results, prediction)
                    write(out / ("v1_" + label + ".json"), result)
                    summary["diagnostic_v1"][label] = {k:v for k,v in result.items() if k != "differences"}
                except Exception as exc:
                    summary["diagnostic_v1"][label] = dict(error=str(exc))
                finally:
                    if "s" in locals():
                        del s
                    gc.collect()
        except Exception as exc:
            summary["diagnostic_v1"]["error"] = str(exc)
    else:
        summary["diagnostic_v1"]["skipped"] = "Original failed INT8 bundle not found"
    persist()

    def screen_config(config):
        name = config["name"]
        dest = out / name
        dest.mkdir()
        target = dest / "contextual-int8.onnx"
        entry = dict(config=config, status="screening")
        summary["candidates"].append(entry)
        persist()
        print("Screening " + name, flush=True)
        s = None
        try:
            entry["graph"] = quantize(fp, target, config, names)
            s = session_for(target, args.threads)
            result = screen(s, items, fp_results, prediction)
            write(dest / "screen.json", result)
            entry["screen"] = {k:v for k,v in result.items() if k != "differences"}
            entry["status"] = "screen_passed" if result["gate"]["passed"] else "screen_failed"
            print(json.dumps(dict(name=name, status=entry["status"], counts=result["candidate"],
                                  raw_actions=result["raw_actions"], gate=result["gate"]), ensure_ascii=False), flush=True)
        except Exception as exc:
            entry.update(status="screen_error", error=str(exc))
            (dest / "error.txt").write_text(traceback.format_exc(), encoding="utf-8")
        finally:
            del s
            gc.collect()
        if entry["status"] != "screen_passed":
            target.unlink(missing_ok=True)
        persist()
        return entry

    def full(entry):
        name = entry["config"]["name"]
        dest = out / name
        target = dest / "contextual-int8.onnx"
        entry["status"] = "full_evaluation"
        persist()
        print("Full evaluation " + name + " (5094 cases)", flush=True)
        p = q = None
        try:
            p, q = session_for(fp, args.threads), session_for(target, args.threads)
            result = evaluate(rows, tok, meta["length"], encode, metrics, project, prediction,
                              p, q, replay_dir, dest)
            del p, q
            p = q = None
            gc.collect()
            f, quant = result["totals"]["fp32"], result["totals"]["int8"]
            replay_match = {k:f[k] for k in replay["new"]} == replay["new"]
            gate = gates(f, quant, result["splits"], result["changes"],
                         result["fp32_replay_differences"].get("operational", 0) + int(not replay_match),
                         fp_bytes, target.stat().st_size)
            report = dict(comparison=result, gate=gate, replay_counts_match=replay_match)
            write(dest / "full_report.json", report)
            entry["full"] = dict(totals=result["totals"], changes=result["changes"], gate=gate,
                                 fp32_replay_differences=result["fp32_replay_differences"])
            if not gate["checks"]["fp32_matches_replay"]:
                entry["status"] = "baseline_mismatch"
                persist()
                raise RuntimeError("Full FP32 reference differs from verified replay; abort selection")
            if not gate["passed"]:
                entry["status"] = "full_failed"
                return False
            # Same benchmark harness as V1; no Android latency claim.
            fixture = dest / "bench.npz"
            sample_ids = bench_fixture(rows, tok, meta["length"], encode, fixture)
            try:
                perf = {label:benchmark(path, fixture, args.threads, args.bench_repeats)
                        for label,path in (("fp32",fp),("int8",target))}
            finally:
                fixture.unlink(missing_ok=True)
            perf.update(sample_ids=sample_ids, p50_speedup=perf["fp32"]["p50_ms"]/perf["int8"]["p50_ms"],
                        p95_speedup=perf["fp32"]["p95_ms"]/perf["int8"]["p95_ms"])
            write(dest / "benchmark.json", perf)
            entry["benchmark"] = perf
            entry["reduction"] = 1 - target.stat().st_size / fp_bytes
            shutil.copytree(bundle / "tokenizer", dest / "tokenizer")
            for name0 in ("metadata.json", "calibration.json"):
                shutil.copy2(bundle / name0, dest / name0)
            write(dest / "manifest.json", dict(
                experiment=meta["experiment"], policy="v8e.1", precision="dynamic-int8-mixed",
                quantization=entry["config"], model_file=target.name, model_sha256=digest(target),
                source_fp32_sha256=manifest["model_sha256"], checkpoint_sha256=CHECKPOINT,
                dataset_sha256=DATASET, actions=ACTIONS, bio=BIO, max_length=meta["length"],
                inputs=manifest["inputs"], outputs=manifest["outputs"], threshold=THRESHOLD,
                experimental=True, desktop_gate_passed=True, android_ready=False,
                candidate_for_android_test=True, report="full_report.json"))
            entry["status"] = "passed"
            summary["selected"] = entry["config"]["name"]
            return True
        except Exception as exc:
            if entry["status"] == "baseline_mismatch":
                raise
            entry.update(status="full_error", error=str(exc))
            (dest / "error.txt").write_text(traceback.format_exc(), encoding="utf-8")
            return False
        finally:
            del p, q
            gc.collect()
            if entry["status"] != "passed":
                target.unlink(missing_ok=True)
            persist()

    try:
        # A/B/C all screened before selection; smaller models first, then
        # validation coverage, then stable name. No blind threshold tuning.
        base_entries = [screen_config(c) for c in BASE]
        viable = sorted((e for e in base_entries if e["status"] == "screen_passed"),
                        key=lambda e:(e["graph"]["bytes"], -e["screen"]["candidate"]["correct"], e["config"]["name"]))
        for entry in viable:
            if full(entry):
                break
        if summary["selected"] is None:
            # Choose a dtype from validation only. If all collapse, prefer U8U8.
            scored = [e for e in base_entries if "screen" in e]
            scored.sort(key=lambda e:(-e["screen"]["candidate"]["correct"],
                                      e["screen"]["changes"].get("new_wrong", 0),
                                      -e["screen"]["raw_action_accuracy"],
                                      e["config"]["signed"], e["config"]["name"]))
            best = scored[0]["config"] if scored and scored[0]["screen"]["candidate"]["correct"] else BASE[1]
            summary["selective_dtype"] = best["name"]
            for config in fallback_configs(best):
                entry = screen_config(config)
                if entry["status"] == "screen_passed" and full(entry):
                    break
        # Preserve diagnostic files, not multiple unselected 100+ MiB models.
        for entry in summary["candidates"]:
            if entry["status"] == "screen_passed":
                (out / entry["config"]["name"] / "contextual-int8.onnx").unlink(missing_ok=True)
                entry["status"] = "screen_passed_not_full_tested"
        if digest(fp) != manifest["model_sha256"] or digest(work / "best.pt") != CHECKPOINT:
            raise ValueError("Frozen source changed during experiment")
        summary["status"] = "passed" if summary["selected"] else "no_candidate_passed"
    except Exception as exc:
        summary.update(status="aborted", error=str(exc))
        persist()
        raise
    persist()
    print(json.dumps(dict(output=str(out), status=summary["status"], selected=summary["selected"],
                          candidates=[dict(name=e["config"]["name"], status=e["status"],
                                           screen=e.get("screen", {}).get("candidate"),
                                           full=e.get("full", {}).get("totals")) for e in summary["candidates"]]),
                     ensure_ascii=False, indent=2), flush=True)
    return 0 if summary["selected"] else 2


if __name__ == "__main__":
    raise SystemExit(main())

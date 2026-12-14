#!/usr/bin/env python3
"""Isolated desktop ORT worker: matched batch-1 inference and process RSS."""
import argparse
import json
from pathlib import Path
import time

INPUTS = ["input_ids", "attention_mask"]
OUTPUTS = ["action_logits", "token_logits"]


def session_for(model, threads):
    import onnxruntime as ort
    options = ort.SessionOptions()
    options.intra_op_num_threads = threads
    options.inter_op_num_threads = 1
    options.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
    session = ort.InferenceSession(str(model), sess_options=options,
                                   providers=["CPUExecutionProvider"])
    if [x.name for x in session.get_inputs()] != INPUTS:
        raise ValueError("Unexpected ONNX inputs")
    if set(x.name for x in session.get_outputs()) != set(OUTPUTS):
        raise ValueError("Unexpected ONNX outputs")
    if any(x.type != "tensor(int64)" for x in session.get_inputs()):
        raise ValueError("Expected int64 inputs")
    return session


def run(session, ids, mask):
    return session.run(OUTPUTS, {"input_ids": ids, "attention_mask": mask})


def memory():
    """Linux/WSL process counters; not model-only allocation."""
    result = {"rss_kib": None, "peak_rss_kib": None}
    status = Path("/proc/self/status")
    if status.exists():
        for line in status.read_text().splitlines():
            if line.startswith("VmRSS:"):
                result["rss_kib"] = int(line.split()[1])
            elif line.startswith("VmHWM:"):
                result["peak_rss_kib"] = int(line.split()[1])
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path, required=True)
    parser.add_argument("--fixture", type=Path, required=True)
    parser.add_argument("--threads", type=int, required=True)
    parser.add_argument("--repeats", type=int, default=3)
    args = parser.parse_args()
    import numpy as np
    import onnxruntime as ort
    with np.load(args.fixture, allow_pickle=False) as data:
        ids = data["ids"]
        mask = data["mask"]
        lengths = data["lengths"]
    if len(ids) == 0 or args.threads < 1 or args.repeats < 1:
        raise ValueError("Invalid benchmark configuration")
    batches = [(ids[i:i+1, :int(n)].copy(), mask[i:i+1, :int(n)].copy())
               for i, n in enumerate(lengths)]
    before = memory()
    start = time.perf_counter_ns()
    session = session_for(args.model, args.threads)
    load_ms = (time.perf_counter_ns() - start) / 1e6
    after_load = memory()
    # Identical samples, sequence lengths, warmup and repeats for both models.
    for i in range(20):
        run(session, *batches[i % len(batches)])
    after_warmup = memory()
    times = []
    for _ in range(args.repeats):
        for inputs in batches:
            start = time.perf_counter_ns()
            run(session, *inputs)
            times.append((time.perf_counter_ns() - start) / 1e6)
    result = dict(provider=session.get_providers(), ort_version=ort.__version__,
                  threads=args.threads, inter_op_threads=1, batch=1,
                  samples=len(batches), repeats=args.repeats, warmup_calls=20,
                  measured_calls=len(times), load_ms=load_ms,
                  mean_ms=float(np.mean(times)), p50_ms=float(np.percentile(times, 50)),
                  p95_ms=float(np.percentile(times, 95)), p99_ms=float(np.percentile(times, 99)),
                  min_ms=float(min(times)), max_ms=float(max(times)),
                  sequence_length=dict(min=int(lengths.min()), max=int(lengths.max()),
                                       median=float(np.median(lengths))),
                  process_memory=dict(before_session=before, after_load=after_load,
                                      after_warmup=after_warmup, after_measurement=memory()),
                  note="Desktop session.run only, excludes tokenization/decoding; separate process RSS includes Python/ORT, not model-only memory or Android PSS.")
    print(json.dumps(result, allow_nan=False))


if __name__ == "__main__":
    main()

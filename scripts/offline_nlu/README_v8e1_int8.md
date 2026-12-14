# BERTino V8e.1 — desktop INT8 experiment

The trained V8e checkpoint, dataset, V8e.1 policy and threshold 0.80 are frozen.
Requires the successful FP32 bundle (1230 parity cases) and the successful
V8e.1 replay (5094 cases). No new training or Android/ESP32 changes.

```bash
bash scripts/offline_nlu/run_motonlu_v8e1.sh quantize-test
bash scripts/offline_nlu/run_motonlu_v8e1.sh quantize
```

The runner uses the existing NLU venv, MOTONLU_V8E_WORK and MOTONLU_V8E1_WORK.
Set MOTONLU_QUANT_THREADS (default 4) and MOTONLU_QUANT_BENCH_REPEATS (default 3)
if needed. Output defaults to the V8e work directory's onnx-int8-v8e1 subdirectory;
MOTONLU_V8E1_INT8_OUT may override it. No existing output is overwritten.

The experiment uses ONNX Runtime dynamic per-channel QInt8 quantization of
constant-weight encoder MatMul nodes only, selected by their exported encoder
names. Embeddings, prediction heads, non-linear ops and activation-only
attention products remain FP32; this is a mixed-precision model, not an
all-integer graph. No calibration corpus or threshold adjustment is used.

The script first verifies the actual model, checkpoint and dataset hashes,
FP32 parity report and the V8e.1 replay. It reruns both ONNX models at batch 1
on all 5094 evaluation rows using the same tokenizer and the actual live
V8e.1 policy. Historical V8a/V8b labels use the original operational projection.
Reports separate raw action/entity accuracy, conditioned metrics, accepted
accuracy and correct valid coverage. Per-case comparisons include changed
actions/spans, guard decisions, normalized indices, confidence differences,
new erroneous accepted outputs and lost/recovered correct commands. FP32
guarded decisions and acceptance must match the saved replay.

Fixed desktop gates: no new wrong accepted output, no changed accepted
numeric index, at least 99% accepted accuracy, at most 1 percentage point
overall coverage loss and 2 points per suite, 4/4 original regressions,
smaller ONNX file, and operational FP32/replay agreement. The known historical
sign-loss case stays counted. These gates do not use test sets to recalibrate.

For performance, two separate ORT processes use the same 120 sampled input
sequences, CPU provider, graph optimization, threads, batch=1, 20 warmups and
3 repeats by default. Report load time, mean/p50/p95/p99 session.run latency
and process RSS/HWM on Linux/WSL. Tokenization and policy processing are not
included in inference latency. Process memory is not model-only allocation or
Android PSS. Timing can vary with CPU temperature and OS scheduling.

Outputs include summary.json, benchmark.json, differences.json,
int8_accepted_errors.json, fp32_replay_mismatches.json, predictions.jsonl and
a separate experimental ONNX bundle. If completed evaluation fails a gate,
the command returns 2, preserves reports and marks the INT8 artifact ineligible
for Android testing; FP32 stays the reference. Even passing every gate is
not deployment approval: actual ARM/Android operators, latency, memory,
speech and routing confirmation remain untested.

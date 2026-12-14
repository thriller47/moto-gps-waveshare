# BERTino V8e.1 INT8 V2

Freeze checkpoint, corpus, policy, threshold .80, FP32 export and original V1.
No training. Requires successful V8e.1 replay and FP32 export.

```bash
bash scripts/offline_nlu/run_motonlu_v8e1.sh quantize-v2-test
bash scripts/offline_nlu/run_motonlu_v8e1.sh quantize-v2
```

Output: $WORK/onnx-int8-v8e1-v2 (override MOTONLU_V8E1_INT8_V2_OUT).
Uses the same thread/repeat variables as V1. Never overwrites existing output.
The original failed bundle is optionally read for a 122-case diagnostic probe
with graph optimizations enabled/disabled (MOTONLU_V8E1_INT8_OUT if set).
This does not prove the cause of the earlier collapse.

A: signed per-channel reduced range; B: unsigned per-channel; C: signed
per-tensor reduced range. All three are screened on a deterministic stratified
118-row validation sample plus 4 regressions. No blind cases for screening.
Require zero new accepted errors, no changed accepted index, 4/4 regressions,
and no more than 5 percentage points of sample correct coverage loss.
This preliminary heuristic may discard a variant that would meet the full gate.

Screen survivors are fully tested in size/coverage order until one passes.
If none passes, choose dtype from validation and try selective first three
layers, FFN only, first layer, last layer, in that order. Unselected nodes
and prediction heads remain FP32. Every shortlisted full evaluation uses all
5094 rows and exactly the original V1 acceptance gates. No threshold tuning.
An FP32 baseline mismatch aborts selection. Stop on first full pass;
other screen survivors are not claimed to have passed full evaluation.

Only a full passing candidate gets a desktop speed/RSS benchmark and a
manifest for experimental Android testing (android_ready=false).
Reports and summary are written as the experiment runs. Failed/unselected
model binaries are discarded to save disk; diagnostic files stay.
Exit 2 if none passes; keep FP32. All conclusions are retrospective desktop
CPU results, not independent validation or ARM operator/latency checks.

ORT documents saturation on certain x86 U8S8 kernels, suggesting reduced
range or U8U8 in case of accuracy loss. This is a hypothesis, not a diagnosis.

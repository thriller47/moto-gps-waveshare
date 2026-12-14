# BERTino V8d (experiment)

Separate V8d corpus/output, fresh V7.2 encoder and contextual heads; 5 epochs with unchanged V8c architecture and training defaults.

```bash
bash scripts/offline_nlu/run_motonlu_v8d.sh test
bash scripts/offline_nlu/run_motonlu_v8d.sh generate
bash scripts/offline_nlu/run_motonlu_v8d.sh train
bash scripts/offline_nlu/run_motonlu_v8d.sh evaluate
# Optional experimental desktop export only, after evaluation:
bash scripts/offline_nlu/run_motonlu_v8d.sh export
```

Output ~/motogps-build/MotoNLU/v8d-contextual (MOTONLU_V8D_WORK). V7.2 source as before. Train 9000 rows, new validation and blind 483 each, 60 hand-written challenge cases, plus all 2902 historical evaluation rows. Historical corpus pinned to the actual V8c diagnostic SHA-256. Replay sampled by action; all 1800 positive smart-stop examples retained. No evaluation text enters training. V8a/V8b reports project PREVIOUS_PLACE out because those references do not annotate it; V8c, V8d and manual reports keep strict semantic labels and include operational reports.

New corpus concentrates on preserve vs edit, directions, contextual vs ordinary navigation/information, and previous destinations. Additional checks abstain on ambiguous/mismatched cues and never relabel an action. They are conservative heuristics, not complete semantic or itinerary-state validation. V8c numeric envelope retained. New manual suite authored individually but not collected from independent users or speech; synthetic service vocabulary is shared. Only new validation selects checkpoint and joint threshold. Report blind/manual/historical at that unchanged threshold, including zero-false-accept gate; a null calibration is not deployment approval.

Experimental ONNX exporter needs onnx and onnxruntime in the NLU venv (no automatic installs). Exports FP32 logits with dynamic batch/sequence; checks ONNX validity, compares PyTorch/CPU ORT logits, decoded decisions and the validation threshold on new evaluation suites. Parity failure leaves no bundle, report remains in work directory. Successful bundle lives under onnx-experimental, not Android assets. No quantization or Android runtime parity, latency measurements, router integration, or automated itinerary execution yet.

The keep/negated-keep checks are intentionally limited to explicit phrases. A blocked candidate must not fall through automatically to ordinary routing; future Android integration must distinguish reject/defer/confirmation from a new navigation request.

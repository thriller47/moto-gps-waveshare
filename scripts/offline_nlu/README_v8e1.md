# BERTino V8e.1 — policy-only refinement

No training, no change to dataset or V8e checkpoint. Fixed threshold 0.80, pinned V8e corpus/checkpoint. Experimental policy, not production router.

```bash
bash scripts/offline_nlu/run_motonlu_v8e1.sh test
bash scripts/offline_nlu/run_motonlu_v8e1.sh replay
# After review only: experimental desktop ONNX export and parity.
bash scripts/offline_nlu/run_motonlu_v8e1.sh export
```

Replay reads the existing V8e output directory (or an explicitly supplied ZIP via `replay_context_v8e1.py --source ... --out ...`). It does not need PyTorch, a model file, or GPU. Output is a new v8e1-contextual directory; no overwrite. The baseline report counts, IDs, original threshold and checkpoint metadata are checked. Expected labels are used only for scoring. Recorded normalized predictions and original guard decisions are inputs to the retrospective policy, not fresh inference. The live adapter reuses V8e normalization and candidate before applying the same policy.

Replay of the supplied 5094 predictions: 3957 accepted / 3950 correct / 7 wrong before; 3964 accepted / 3963 correct / 1 wrong after. 13 correct requests recovered, 6 wrong requests blocked at threshold .80. The remaining historical V8a case is the suspected sign-loss label issue; it remains counted as a mistake. The source text alone does not encode the lost sign. No benchmark edits or threshold change. Results are retrospective because the policy was designed after observing errors.

Narrow recovery of explicit positive clauses (remaining stop, replacement idiom, preserved arrival + desired stop). Added guards for explicit preservation, canceled service requests and incomplete unit spans. No new action, inferred parameter or altered offsets. These heuristics are not complete Italian semantics or numeric validation; require fresh speech and Android itinerary-state/confirmation checks. Five local unit-test methods cover synthetic policy inputs, not fresh neural predictions.

Exporter preserves the V8e model, verifies desktop PyTorch/ORT parity with V8e.1 decisions, and writes a separate experimental bundle. It does not validate Android or grant deployment approval. Export has not been run without the trained weights.

# BERTino V9 Unified — V9a contract and corpus audit

Experimental branch from frozen V8e.1 tooling, not an Android deployment.
One encoder, six layers, hidden 768, 12 attention heads, FFN 3072,
original tokenizer/vocabulary and three output heads. No mandatory layer reduction.
Keep V7.2 and V8e.1 as independent regression references.

## Proposed semantic contract (not final label ABI)

- Intent: categorical new route, round trip, nearby service, ten V8 contextual
  actions, global no-action/reject. Route mode is not a multilabel preference.
- Entity: direct BIO with source offsets; preserve DESTINATION, WAYPOINT,
  STOP_LOCATION, DURATION, REJECTED_LOCATION and the contextual roles.
  Map PLACE according to action (ADD_PLACE -> WAYPOINT, REPLACE_DESTINATION ->
  DESTINATION) only after audit. PREVIOUS_PLACE and REJECTED_LOCATION are not
  interchangeable. Distinguish STOP_TIME from route DURATION; preserve units,
  signs, decimals and index semantics.
- Preference: multilabel all non-mode V7.2 tags, including service categories,
  tourist categories, routing preferences and constraints. Preserve mutually
  exclusive groups; do not infer missing preferences as negatives.
- Active itinerary and pending stops are runtime context, not guessed from
  text alone. No automatic execution of ambiguous or compound edit commands.
  A multi-preference route is distinct from multiple destructive actions.

V7.2 NO_ACTION and V8e REJECT are domain-specific, not global labels.
Review both positive/negative collisions and uncrossed negatives. In training,
mask genuinely unknown labels/loss terms; do not teach false negatives.
Preserve existing validation, blind, manual, regression, novel and STT suites.
Historical V8 labels with omitted PREVIOUS_PLACE need their original evaluation
projection, not invented gold spans. Keep original Unicode offsets.

## First step: read-only audit

Run from the repository root in WSL:

```bash
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
"$PY" scripts/offline_nlu/test_audit_unified_v9.py
"$PY" scripts/offline_nlu/audit_unified_v9.py \
  --v72 "${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}" \
  --v8e "${MOTONLU_V8E_WORK:-$HOME/motogps-build/MotoNLU/v8e-contextual}" \
  --out "$HOME/motogps-build/MotoNLU/v9-unified/audit"
```

Audit validates frozen dataset hashes and offsets, counts both domains and
quarantines candidate train collisions with held-out text or other train rows.
It writes only corpus_audit.json, does not overwrite differing reports, and
does not generate training labels. Exact conservative normalized matching
can over-quarantine punctuation variants; it does not detect all paraphrases.
Additional historical V5/V2 suites and family/template leakage must be checked
before final training, alongside semantic review of every negative family.
The five synthetic unit tests passed locally; full audit awaits original WSL
corpora (not present in the assistant runtime). No training, Android build,
model export or quantization yet.

## Subsequent controlled experiments

1. Harmonize schema and corpus after audit; add independent contrast sets and
   preserve legacy benchmarks. Decide explicit context handling and loss masks.
2. Train a six-layer shared encoder with three heads, compare initialization
   from V7.2 versus original pretrained weights if justified. Select on validation
   only; evaluate blind/legacy and semantic guard coverage separately.
3. Compare eager/SDPA and optimized ONNX graphs, QKV/LayerNorm/GELU fusion when
   supported; verify numerical and semantic parity. No speculative custom
   architecture or toolchain upgrade in the baseline.
4. Quantize MatMul + Gather, measure mixed precision, consider QDQ/QAT if needed.
   Target 60–70 MiB, not a hard gate. No forced layer reduction.
5. Mobile benchmark on Samsung under concurrent navigation/render load:
   cold/warm latency, P50/P95, PSS and semantic correctness. Preserve V7.2/V8e.1
   until approved integration. No build or CI until the relevant phase is ready.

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

## V9b — Candidate corpus (15/12/2026)

The user supplied the four frozen source corpora and the V9b review was generated
from them. This stage consumes the review ZIP (two pinned JSONL hashes); keep
it outside Git. It does not modify the source datasets. The new schema has
15 intents (3 route modes, 10 contextual actions, NO_ACTION, REJECT), 14
entity roles / 29 BIO labels, and 30 multilabel effective routing preferences.

Conversion rules:
- Preserve the 7,300 V7.2 positive examples and 7,350 contextual positives.
  PLACE -> WAYPOINT for ADD_PLACE; PLACE -> DESTINATION for
  REPLACE_DESTINATION; PREVIOUS_PLACE remains distinct from REJECTED_LOCATION.
- Recover 182 explicit new-route negatives with reviewed destination offsets.
  Unknown preferences are masked, not fabricated.
- Map reviewed preservation/no-operation categories to NO_ACTION and
  information/ambiguous/multi-action/conflicting categories to REJECT (no
  execution). These are provisional semantic decisions, not runtime guards.
- Defer 301 cases (157 previous range-invalid, 49 decimal, 48 cancellation,
  17 multi-position reorder, 16 zero timing, 14 ambiguous place) until
  runtime and annotation policy are agreed. A decimal is not intrinsically
  invalid. Names with homonyms are not intrinsically unlearnable.
- Intent supervised on all retained rows. Entity loss masked on NO_ACTION
  and REJECT. Preference loss only on V7.2 positive rows; defaults in those
  annotations mean effective legacy tags, not explicit user preference.
  Decoder must never execute arbitrary slots/preferences for non-executable
  or context-incompatible intents.
- Preserve all 6,349 original held-out rows with source/suite and original
  labels. Do not mix legacy REJECT gold with unified labels; legacy projection
  and independent unified validation still needed. The 630 older V5/V2
  holdouts are also screened by the CLI with pinned Git blob identity.
  Accent/punctuation-normalized exact collisions are conservative;
  semantic/paraphrase and template-family leakage are not established absent.

From the separate V9 worktree in WSL, put the previously supplied
bertino-v9b-revisione.zip at $HOME/bertino-v9b-revisione.zip (do not extract).

```bash
git pull --ff-only origin bertino-v9-unified
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
"$PY" scripts/offline_nlu/test_build_unified_v9.py
"$PY" scripts/offline_nlu/build_unified_v9.py \
  --v72 "${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}" \
  --v8e "${MOTONLU_V8E_WORK:-$HOME/motogps-build/MotoNLU/v8e-contextual}" \
  --review "$HOME/bertino-v9b-revisione.zip" \
  --out "$HOME/motogps-build/MotoNLU/v9-unified/candidate-v9b"
```

Files: train.jsonl, schema.json, deferred.jsonl, legacy_benchmarks.jsonl,
corpus_report.json. No overwrite of differing results. Share corpus_report.json.
Eight unit tests passed locally, plus actual four-corpus conversion:
17,699 candidate training rows, 301 deferred, 6,349 held-out, 7,300
preference-supervised and 14,832 entity-supervised. Injected historical
collision correctly quarantined. Local conversion did not read the 630
historical Git files; the WSL CLI includes them, so counts may decrease.
Local training SHA256 before that historical screen:
1cb9c09f231cc89629facbd59267ce6bde2bd5a1cf67b108e65b84f930f51b90.

Next: new unified contrast/validation gold, context arbitration and runtime
numeric policy; then implement masked multitask losses and the A/B experiment.
V9-A starts from pinned original pretrained indigo-ai/BERTino, V9-B from
the frozen V7.2 encoder. Both have all six layers, freshly initialized three
heads, same dataset/order/seeds/optimizer budget and validation selection;
allow all encoder layers to adapt (separate encoder/head learning rates).
Compare without ONNX/quantization changes first, and report variability,
not just a single best score. V8e.1 remains a frozen comparison. No training,
Android build, CI, or integration in this stage.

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

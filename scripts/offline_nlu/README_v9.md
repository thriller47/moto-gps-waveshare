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

## V9b.1 — Authored contrast pilot (15/12/2026)

User WSL confirms the V9b corpus report, including SHA256
1cb9c09f231cc89629facbd59267ce6bde2bd5a1cf67b108e65b84f930f51b90,
17,699 train, 6,349 legacy benchmark rows, 301 deferred, 630 historical
V5/V2 rows screened with no additional exclusions.

The pilot adds 120 manually authored synthetic cases, two training rows
and three validation / three challenge rows per each of the 15 intents.
The 30 training examples are targeted contrasts, not a balance correction.
The 45 validation and 45 challenge cases are disjoint authored diagnostic
suites, **not an independent blind benchmark** and too small to rank A/B
reliably on their own. Convert the 773 positive original validation rows
to a separate legacy diagnostic; do not treat legacy labels as independently
reviewed V9 gold or reuse legacy negative labels. The 301 deferred stay
deferred. No decimal policy change: current Android ContextualNlu parser
rejects decimal/signed quantities; parser/units/limits and cancellation
need explicit tests before those examples can be recovered.
Contextual intent requires an active editable itinerary, current pending
stop index/name resolution, and confirmation for edits. NEW_ROUTE must
not silently replace an active itinerary. NO_ACTION and REJECT never
execute slots/preferences. These are design requirements, not implemented
runtime behavior. The new cases use per-label preference masks, not
fabricated defaults. Legacy effective preference semantics remain as in V9b.
For A/B, use same loss/sampling settings; evaluate macro metrics and
per-class errors. Consider capped inverse-square-root intent weighting
as a separate controlled trial, not an automatic change or guaranteed gain.

From the V9 worktree:

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_prepare_unified_v9b1.py && \
"$PY" -B scripts/offline_nlu/prepare_unified_v9b1.py \
  --base "$HOME/motogps-build/MotoNLU/v9-unified/candidate-v9b" \
  --out "$HOME/motogps-build/MotoNLU/v9-unified/pilot-v9b1"
```

Local tests: 6/6 unit tests; parse 120 authored rows and compare against
the reconstructed real V9b train/legacy rows, no exact or authored
validation/challenge slot-skeleton collisions. Convert all 773 legacy
positive validation rows. Separate GitHub historical exact comparison of
120 new utterances with the 630 V5/V2 holdouts yields zero overlaps.
Full CLI against WSL files still pending. Expected training 17,729;
train SHA256 aa82cd4b324599f278593317f39aaf1f6514c5fcfd22f832993b950117bcb8d3.
Original V9b remains unchanged. Share report.json. No training.
Next: larger balanced validation/independent natural utterance suite,
semantic/family audit and V9c multitask model/loss tests before A/B.
Do not declare paraphrase leakage absent from exact/skeleton checks alone.

## V9c — Shared encoder and masked multitask loss (15/12/2026)

User WSL confirms the full V9b.1 CLI: 17,729 train, 45 validation, 45
challenge, 773 legacy positives; SHA256 train
aa82cd4b324599f278593317f39aaf1f6514c5fcfd22f832993b950117bcb8d3.
Original corpora, challenge and legacy diagnostics unchanged.

motonlu_v9.py implements one encoder with Intent 15, Entity 29 direct
role BIO labels, Preference 30 multilabel outputs. Heads use an isolated
seed (4901) so encoder loading cannot alter their initial weights. All
encoder parameters remain trainable, including embeddings. Dynamic padding
to the longest sequence in each batch, no truncation (128 maximum).
Validate Unicode offsets and fail on unrepresentable entity boundaries,
rather than expanding gold spans silently. Intent cross-entropy, entity
cross-entropy over supervised tokens only, preference BCE over known
labels only. Empty masks yield differentiable zero. Baseline sums the
three per-head means equally; loss weighting/accumulation and scheduler
must be explicitly specified for the later trainer, not tuned using the
challenge. Masked logit gradients are zero; this does not imply that
shared encoder updates or optimizer weight decay cannot affect the head.

Six PyTorch unit tests passed locally with fake encoder/tokenizer:
BIO/padding, partial preference mask, invalid labels/length/boundaries,
masked gradients, empty masks without NaN, identical head initialization
and finite shared-encoder gradients. Published two blobs match tested
local sources. No Transformers installation or model checkpoint in this
runtime, so the real-model preflight is written but not executed here.

Run from the V9 worktree in WSL:

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_motonlu_v9.py && \
"$PY" -B scripts/offline_nlu/preflight_motonlu_v9.py \
  --pilot "$HOME/motogps-build/MotoNLU/v9-unified/pilot-v9b1" \
  --v72 "$HOME/motogps-build/MotoNLU/v72" --threads 4
```

Preflight pins pilot train/validation hashes, V7.2 metadata/checkpoint,
original revision 90742427dedadb84c393de607c0d66785b59ef51. Compares fast
tokenizer vocab/special IDs and IDs/offsets/masks on all 17,774 train +
validation rows (not challenge). Reports up to 25 errors and fails
before model loading if tokenization differs or labels cannot be
represented. Sequentially load original pretrained encoder A and frozen
V7.2 encoder weights B (strict encoder state load); check 6/768/12/3072,
identical head fingerprints, forward/backward mixed batch and finite
gradients through embeddings and last layer. No optimizer step, no saved
checkpoint, no changes to legacy artifacts. Cached original model is
required by default; add --allow-download only if cache is missing and
network access is intended. Share preflight output. Actual WSL execution
still pending.

Next: resolve any preflight failures, enlarge validation and independently
authored natural utterance suite, then add trainer/evaluator and run
matched A/B. 45 validation cases remain insufficient for final selection;
legacy positives alone cannot measure false actions. No runtime policy,
Android/ESP32 change, model export, training, or CI in this stage.

## V9c.1 — Vocabulary preflight fix

User WSL passed the six V9c tests and all 17,774 tokenization comparisons,
then failed on the original encoder's vocabulary cardinality assertion.
The embedding table can legitimately contain unused rows. Validate actual
embedding dimensions against config, all vocabulary/special/padding IDs,
positional capacity and all IDs observed in train/validation. Retain the
A/B architecture, tokenizer and head identity checks; never resize or
change the tokenizer. Report embedding_rows, tokenizer_length,
unique_token_ids, max_token_id and unused_embedding_rows. Android V7.2
vocab asset has 31,102 IDs (0..31,101); actual original embedding size
must be confirmed by WSL, not inferred.

Run the additional regression tests before repeating the same preflight:

```bash
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_v9_vocab.py
```

Six new synthetic tests passed locally; full real-encoder preflight pending.
No training or model/asset modifications.

## V9c.2 — Preflight passed and evaluation contract

User WSL preflight passed on both real encoders (torch 2.7.1+cpu,
transformers 4.52.4). 17,774 tokenizations identical, zero errors, max 38
tokens; 32,102 embedding rows, 31,102 tokenizer IDs, 1,000 unused rows.
Both models have 67,633,226 parameters and identical initial head hash
c6c217b992419ef072ef6f2f3dd14e670fc26242a87529b189cbac53392a51a4.
Gradient checks passed, no optimizer updates. The six unused original
checkpoint keys are the MLM pretraining head. Preserve embedding size
and max input length 128 for the baseline. Initial loss on four examples
is not a model-selection result.

evaluate_v9.py adds a raw BIO decoder and known-label metrics:
intent accuracy/macro F1, per-intent known full exact, span F1 on
supervised spans, preference F1 only on known labels, confusion and
false executable intents on NO_ACTION/REJECT. Flag illegal BIO I
continuations; track raw spans on non-executable gold separately.
Undefined F1 is null. A false executable intent is a raw prediction
diagnostic, not a measured runtime execution. No decoder policy,
legacy projection or confidence calibration yet.

```bash
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_evaluate_v9.py
```

Eight pure-Python unit tests passed locally. Real model inference and
trainer integration are still pending. Before full A/B, enlarge independent
gold; the original V7.2 validation influenced the V7.2 checkpoint choice
and cannot serve as independent evidence for B. Keep challenge out of
selection. Proposed baseline: AdamW, encoder LR 2e-5, heads 1e-4,
microbatch 8, accumulation 2 (effective 16), cosine, warmup 10%,
gradient clip norm 1, three initial epochs, same seed/order and budget.
Normalize each loss over supervised counts across accumulation group
rather than averaging unequal masked microbatch means. Confirm on
optimizer smoke first. No class weighting or trimming in the baseline.
No training yet.

## V9d.0 — Matched A/B trainer and optimizer smoke

The user confirmed cosine decay with warmup, as in V7.2. CPU FP32
baseline: AdamW (uniform weight decay .01), encoder LR 2e-5, heads 1e-4,
microbatch 8, accumulation 2, gradient clip norm 1, three epochs.
17,729 examples => 1,109 optimizer calls/epoch, 3,327 total, 332 warmup
calls. LambdaLR uses linear warmup then half-cosine to zero, stepped
after optimizer; the first call uses LR zero as in the previous
warmup convention. Seed 47 + epoch for order and dropout, isolated
head seed 4901. Each head's summed loss is divided by its own total
supervised count across the entire accumulation group; not an average
of differently masked microbatch means. Empty masks contribute zero.
No balancing, encoder freezing, vocabulary trimming or quantization.

Five unit tests passed on local PyTorch 2.10.0+cpu (toy encoder):
deterministic order/tail, accumulated gradients equivalent to one batch
without dropout, empty masks, scheduler/optimizer update, rejection
of frozen parameters. Core/test blobs match tested sources.
CLI train_motonlu_v9.py syntax compiled; actual Transformers/real weights
unavailable in this runtime. Full real optimizer smoke remains pending.

Run from the V9 worktree:

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_evaluate_v9.py && \
"$PY" -B scripts/offline_nlu/test_v9_training.py && \
"$PY" -B scripts/offline_nlu/train_motonlu_v9.py smoke \
  --pilot "$HOME/motogps-build/MotoNLU/v9-unified/pilot-v9b1" \
  --v72 "$HOME/motogps-build/MotoNLU/v72" --threads 6
```

Smoke loads both encoders sequentially with verified source hashes and
identical tokenizer/heads. Four optimizer calls on the same 64 examples
per variant; compressed warmup 1 call and cosine horizon 4 calls (first
LR zero); confirms finite loss/grad norm, changed encoder AND heads,
identical supervision counts and zero final LR. Runs raw metrics on
45 validation rows after smoke. No checkpoint is written; never use
smoke scores to select A/B. Challenge/legacy diagnostics not accessed.

Full provisional pilot mode is implemented but explicitly gated by
`train --allow-pilot-selection --variant A|B --out <new-directory>`.
Do not run it as the final experiment before expanding independent
validation. It uses only pinned pilot train/validation, three epochs,
best.pt and last.pt (optimizer/scheduler state), epoch-end resume with
identical metadata; no automatic deletion/overwrite of a separate run.
Checkpoint selection on 45 authored rows is provisional only. Smoke
and full mode real execution/resume still unverified. Next: WSL smoke,
then larger independent gold and final matched runs. No training
or Android/ESP32 build in this stage.

## V9d.1 — Optimizer smoke passed; expanded validation

User WSL smoke passed A and B: four optimizer calls each, same
supervision and LR sequence, finite gradients, changed encoder/heads,
zero final LR, no checkpoint saved. This is not a model comparison.
Mean sum of three group losses: 6.877758 / 6.425528. Timing of the four
calls: 3.93 / 3.90 seconds; not a full-training estimate.

Add 150 authored validation cases (10 per intent) to the original 45,
for 195 total (13 per intent). Keep the 17,729 training rows and 45
challenge rows byte-for-byte unchanged. The new script pins hashes
and counts of all pilot splits, the legacy benchmark and V5/V2;
it rejects exact text and slot-skeleton overlaps with pilot train,
validation and challenge, duplicates in new validation, and exact
legacy/historical overlaps. This is a conservative screen, not semantic
deduplication. No validation labels enter training. Four local unit
tests passed using locally reconstructed annotation helpers; Python
syntax checked. Separate screens against uploaded original corpora,
120 pilot authored cases and 630 historical rows found no collisions
in the checks performed. Full WSL CLI using frozen files pending.

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_prepare_v9d1.py && \
"$PY" -B scripts/offline_nlu/prepare_v9d1.py \
  --pilot "$HOME/motogps-build/MotoNLU/v9-unified/pilot-v9b1" \
  --base "$HOME/motogps-build/MotoNLU/v9-unified/candidate-v9b" \
  --out "$HOME/motogps-build/MotoNLU/v9-unified/validation-v9d1"
```

Share report.json. The trainer still pins original 45-row validation;
integrate the new validated hash before complete A/B training. Do not
use the pilot override. The enlarged authored validation is not
independent natural utterance gold, and 13 cases per class remain a
small sample. Reserve challenge and future natural speech tests for
final evaluation. No training or model changes in this stage.

## V9d.2 — Matched training on frozen expanded validation

User WSL confirmed validation195 and unchanged training/challenge hashes.
Training now requires --validation-dir with validation.jsonl SHA256
a255c864459ac489d7ea2a2deee557a4c719840095d39a09e0a782344cb9eb93;
the old 45-row pilot override is removed. Smoke retains the original
45-row validation. All existing optimizer settings remain unchanged.
Run variants sequentially in separate new output directories:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
WORK="$HOME/motogps-build/MotoNLU/v9-unified"
"$PY" -B scripts/offline_nlu/test_v9_validation_source.py && \
"$PY" -B -u scripts/offline_nlu/train_motonlu_v9.py train \
  --pilot "$WORK/pilot-v9b1" --validation-dir "$WORK/validation-v9d1" \
  --v72 "$HOME/motogps-build/MotoNLU/v72" --threads 6 \
  --variant A --out "$WORK/train-v9d2-A" && \
"$PY" -B -u scripts/offline_nlu/train_motonlu_v9.py train \
  --pilot "$WORK/pilot-v9b1" --validation-dir "$WORK/validation-v9d1" \
  --v72 "$HOME/motogps-build/MotoNLU/v72" --threads 6 \
  --variant B --out "$WORK/train-v9d2-B"
```

Four new tests for validation path selection are provided, not executed
in this environment. Full real training and resume remain unverified.
Do not place logs in the new output directory before running (must be
empty). At epoch end last.pt holds optimizer/scheduler state; best.pt
is selected by macro-known-full-exact, then fewer false executable
intents, then macro intent F1. To resume an interrupted run after an
epoch checkpoint, repeat that variant's exact command with --resume.
If interrupted before the first epoch checkpoint, use a fresh output
directory. Do not mix A/B output. Each successful run writes
training-report.json with selected epoch, checkpoint SHA256, metrics
and metadata; share both reports. If best checkpoint score differs on
reload the run fails closed; inspect artifacts before continuing.

No access to challenge or legacy diagnostics during training.
Validation is authored, only 29 rows / 84 known preference labels and
26 non-executable cases; independent natural speech and legacy
regression checks remain required before deployment. No training
executed in this environment.

## V9d.3 — Frozen checkpoint evaluation

User reports confirm both full matched runs completed; best epoch 3
for both. A/B selection full exact 155/195 vs 164/195; paired outcomes
149 both correct, 25 both wrong, 6 A only, 15 B only. B is a provisional
lead, not an independently established winner. Both have four
identical false executable intents out of 26 non-executable gold.
Preference exact 22/29 vs 26/29; BIO issue rows 4 vs 9.

Run read-only evaluation against the exact two checkpoint hashes:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_evaluate_v9d3.py && \
"$PY" -B -u scripts/offline_nlu/evaluate_v9d3.py \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" --threads 6
```

The evaluator verifies source and data metadata, strict checkpoint
loading and exact replay of the selection report, then scores the
untouched 45 authored challenge cases and 5,279 historical positive
examples projected via the V9b converter, by original suite/split.
The 1,070 original NO_ACTION/REJECT rows are **not scored as unified
negatives**: some were rejected only by the old restricted task.
Their raw predicted intent distributions and uncalibrated confidence
are retained separately for later review. The legacy scores are
diagnostic, not directly comparable to previous policy-aware scores.
Original validation influenced old model selection; challenge is small
and authored, not independently collected natural speech.
No optimizer, checkpoint writes, or tuning. Output:
`$HOME/motogps-build/MotoNLU/v9-unified/evaluation-v9d3/report.json`.
Share this report. 4 local pure-Python helper tests passed, partition
of uploaded original corpus verified with a stub converter, syntax
checked. Real projection, tokenization and checkpoint inference remain
to be verified in WSL. Freeze both models and do not tune on challenge.

## V9e.1 — Frozen V9-B constrained BIO decoding

User confirmed the hybrid model/Kotlin approach and the importance of
realistic commands over deliberately implausible requests. Separate
natural utterance coverage, realistic STT/negations, and malformed-input
robustness. Do not remove difficult rows from frozen benchmarks or
treat their synthetic frequency as real-world prevalence.
V9d.3 user report: A/B challenge 40/45 each, positive legacy
4835/5279 vs 5033/5279. B is the experimental baseline; retain A.

v9_bio.py implements maximum summed-logit BIO Viterbi with legal
same-role continuation and special-token boundaries. No new weights,
intent conditioning, slot cardinality, confidence or preference change.
Six actual local Python tests passed, including exhaustive optimum
comparison on 50 small sequences. Tested core/test blob hashes match.
The experimental evaluator compares both decoders on the same
emissions from frozen B, replays validation195 and projects 5279
positive legacy rows. Challenge and historical negative rows are
excluded from evaluation here, never used for tuning. It checks the
original greedy selection report, unchanged intent/preference outputs
and no BIO issues in the constrained path. Semantic validity is not
guaranteed by legal BIO. No real model inference tested here.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_v9_bio.py && \
"$PY" -B -u scripts/offline_nlu/evaluate_v9e1.py \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" --threads 6
```

Share `evaluation-v9e1/report.json` from the V9 work directory.
Local Python decoder timing is diagnostic only, excluded from the
immutable report. No training or checkpoint writes.

Kotlin audit on V9 branch: MotoNluCore/Engine implement existing
normalization, old decoder/asset ABI and fixture checks; NluIntentMapper
has route/slot/cardinality, preference conflicts and duration/loop
guards. ContextualNlu has conservative quantity/ordinal parsing and
unique pending-stop resolution; SmartStopBudget validates actual
detour and stop positioning. Adapt individual invariants and helpers
to the new ABI; do not copy old confidence thresholds or the complete
regex parser as a replacement for neural semantics. Next: evaluate
decoder effect before V9e.2 policy adaptation and parity tests. No
Kotlin, Android/ESP32, CI or export change yet.

## V9e.2 — Isolated Kotlin BIO and operational preflight

User V9e.1 report: 5197/5474 -> 5214/5474 known full exact, 17
recoveries, zero regressions; 41 -> 0 BIO issue rows. Validation195
164 -> 167, span F1 88.83% -> 93.30%. Intent and preferences unchanged.
Retain Viterbi for experimental V9-B, no change to weights.

V9Bio.kt is the JVM equivalent of the Python constrained decoder.
V9Guard.kt is a pure Kotlin experimental preflight, not wired to
the app. NO_ACTION discards slots/preferences, REJECT clarifies,
PREVIEW is never an execution authorization. Validates UTF-16
span offsets, compatible roles/cardinality, editable route state,
unique remaining stops and absolute indices, move boundaries,
previous destination, integer timing/budgets (SmartStopRequest
ranges), route preference conflicts. Contextual predictions
discard all untrained preference logits rather than mutate route
settings. Numeric helper adapted from ContextualNlu for isolation;
legacy files unchanged, consolidate before deployment.
No automatic reinterpretation or slot invention. Remaining gaps:
route duration/distance and surface/highway rules from NluIntentMapper,
missing quantities, semantic negation and compound requests, full
SmartStopBudget validation on actual route and stale-state protection.
Do not consider PREVIEW evidence of correct interpretation.

Actual local standalone JVM verification with kotlinc 1.9.0/JRE21:
102 BIO paths (100 exhaustive optimum checks), 22 guard scenarios,
500/500 exact synthetic Python/Kotlin paths with all 29 labels.
No Android/Gradle build or real checkpoint logits parity yet.
Optional reproduction if kotlinc and java are already on PATH:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
"$HOME/motonlu-bertino-env/bin/python" -B scripts/offline_nlu/verify_v9e2.py
```

No need to install additional tooling solely to repeat the passed
local check. V9e.3 will need real emissions, independently annotated
route-state scenarios, coverage and clarification counts, and
existing mapper/planner checks before runtime integration.
No training, APK, firmware or CI in this stage.

## V9e.3 — Frozen real-emission pipeline benchmark

Keep V9-B, Python/Kotlin Viterbi and V9Guard unchanged. Export 195
selection replay rows and 48 authored scenarios (28 normal, 8
realistic negatives, 8 incompatible route states with the same
utterances as valid cases, 4 robustness); no challenge or legacy
access in this stage. State is not model input. Gold intent,
entities, known preferences and expected disposition fixed
before real inference. Exact overlaps with train/validation
reported, not claimed independent natural speech.

Run only the export on WSL:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B -u scripts/offline_nlu/evaluate_v9e3.py export \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" \
  --out /mnt/c/MotoGPS/bertino-v9e3.zip --threads 6
```

Upload `C:\MotoGPS\bertino-v9e3.zip`. The output must not already
exist; choose a fresh name on rerun. No kotlinc is needed for
export, no checkpoint is included in ZIP. Frozen checkpoint and
data hashes verified; selection replay requires 167/195 exact
(count check). Entity logits, Python path, offsets converted to
UTF-16 and predicted intent/preferences (already decoded in Python)
are exported; not parity of all neural heads or Android tokenizer.

Local JVM analysis (assistant environment or any machine with
kotlinc/java on PATH):

```bash
"$HOME/motonlu-bertino-env/bin/python" -B scripts/offline_nlu/evaluate_v9e3.py check \
  --bundle /mnt/c/MotoGPS/bertino-v9e3.zip \
  --out /mnt/c/MotoGPS/bertino-v9e3-report.json
```

The check compares actual Kotlin BIO paths and spans with Python,
then runs V9Guard on predicted and gold inputs for the 48 scenarios.
Report separates linguistic known exact, correct/incorrect/unwanted
preview, lost valid coverage, clarify and no-action by category.
Gold-input oracle isolates guard limitations, not a second neural
model. Preview is not authorization or full correctness: unknown
preferences, real routing and actual execution are not evaluated.
No new guard rules until the baseline has been measured.

Actual local checks: Python syntax, 48 annotated scenarios parsed,
JVM 48/48 expected dispositions with synthetic gold emissions;
complete ZIP->JVM->report check on 243 synthetic rows (195 dummy
including supplementary Unicode + 48 scenarios), exact BIO/span
parity. Source blob hashes verified. Real checkpoint inference
not run locally; WSL export pending. No new training, APK or merge.

## V9e.4 — Guard semantics on the frozen real replay

V9-B, corpus, BIO decoder and V9e.3 fixture format unchanged.
The real V9e.3 report was reproduced exactly before modifying the
policy. Explicit negative edits are NO_ACTION (or CLARIFY for
recognized compound/conditional edits); do not veto every "non".
Respect state checks and preserve positive destination replacement.
Only single, explicitly anchored ROUND_TRIP distance targets may
repair MAX_EXTRA_DISTANCE -> DURATION at policy time; actual stop
detour budgets retain their original semantics. Return typed
TARGET_DISTANCE_KM (30..300, from live CircularTourPlanner),
TARGET_DURATION_MIN or HIGHWAY_MAX_DURATION_MIN; reject ambiguous,
missing/incompatible explicit quantities, signed/decimal or mixed
loop targets. The stable mapper's surface/highway constraints are
adapted in the isolated guard, with safe asphalt default; explicit
strong non-contradictory curve requests resolve CURVY_HIGH. Names
are masked to avoid recovering preferences from addresses. These
are limited, conservative semantic checks, not a general parser.
The stable NluIntentMapper and Android runtime remain untouched.

Reuse the previously exported ZIP. No WSL re-inference or new
training is necessary. For optional reproduction with kotlinc
and java already on PATH:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
"$HOME/motonlu-bertino-env/bin/python" -B scripts/offline_nlu/verify_v9e4.py \
  --bundle /mnt/c/MotoGPS/bertino-v9e3.zip \
  --out /mnt/c/MotoGPS/bertino-v9e4-report.json
```

Choose a new output name if it exists. Actual local JVM tests
(kotlinc 1.9.0/JRE21): 102 BIO paths, 22 existing guard scenarios,
66 new policy contrasts with injected predictions, 500/500 synthetic
Python/Kotlin paths, then 243/243 real BIO paths and spans. Gate
passed: raw exact 167/195 validation, 41/48 authored scenarios
unchanged; expected decisions 46/48 -> 48/48; normal known
post-policy preview agreement 26/28 -> 28/28; unwanted previews
1 -> 0, lost valid coverage 1 -> 0. Scenario-005 (120 min/high
curves), -028 (75 km) and -030 (veto skip) corrected. The original
V9e.3 report counters still mark both recovered previews as raw
linguistic mismatches. Read the new `v9e4` section for post-policy
agreement; it compares intent, annotated spans (allowing the
explicit repair), known preferences, quantities and pending index,
not unlabelled preferences or actual routing. No independent new
neural benchmark: rules were chosen after seeing this replay and
new contrasts are unit tests, not training data. No Android
build/CI, model/ONNX update or navigation mutation. Next evaluate
fresh held-out language and reconcile with the mapper/planner
before connecting a preview-only runtime adapter.

## V9e.5 — New held-out authored scenarios and paired legacy mapper

Freeze V9-B, the V9e.4 guard and stable V7.2 mapper. New annotations
in `v9e5_cases.txt`: 72 scenarios / 64 distinct phrases (18 route
valid, 10 route negative, 18 contextual valid, 10 contextual
negative, 8 same-phrase state contrasts, 8 robustness). Gold
intent, spans, known preferences, quantities, pending index and
expected disposition are set **before real inference**. No exact
normalized overlap with V9e.3; export checks frozen train and
validation too and reports/excludes overlaps for clean metrics.
Not an independent natural speech sample or a guarantee against
paraphrase contamination. Keep cases out of training.

Run only this export on WSL with the previous frozen checkpoint:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
"$HOME/motonlu-bertino-env/bin/python" -B -u scripts/offline_nlu/evaluate_v9e5.py export \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" \
  --out /mnt/c/MotoGPS/bertino-v9e5.zip --threads 6
```

Share `C:\MotoGPS\bertino-v9e5.zip`. Choose a fresh name if
it exists. CPU inference only, 64 unique texts; the identical
emissions are reused for eight context/state contrasts. Gold
boundaries audited separately from inference, not fed to model.
No training, APK, challenge/legacy benchmark or weights in ZIP.

The local `check` uses real Kotlin V9Bio/V9Guard and actual
legacy NluIntentMapper/NluText/NluSimpleService/route schema (JVM,
requires kotlinc/java and org.json JAR). It compares route
predictions or gold projected without changing shared semantic
roles, confidence explicitly 1.0 to isolate mapper behavior.
Legacy `REJECT`, contextual commands, unsupported roles/lossy
normalized offsets are UNMAPPABLE, not clarify. Paired metrics
use the same mappable cases; all-route counts disclose exclusions.
No V7.2/V8e neural inference or confidence gate evaluation.

Optional local check for tool-equipped machine:

```bash
"$HOME/motonlu-bertino-env/bin/python" -B scripts/offline_nlu/evaluate_v9e5.py check \
  --bundle /mnt/c/MotoGPS/bertino-v9e5.zip \
  --out /mnt/c/MotoGPS/bertino-v9e5-report.json \
  --json-jar /path/to/json-20240303.jar
```

Report measures distinct clean raw exact, group/state dispositions,
known preview agreement including independently annotated quantities
and indices, wrong/unwanted preview, lost valid coverage, gold-input
oracle and paired route mapper results. No automatic runtime approval.
Actual local tests: 4 Python tests and full synthetic JVM smoke,
72/72 paths/spans; gold 72/72 expected dispositions, 35/36 known
preview agreement (e5-006 plural permission for unpaved roads keeps
asphalt in both mappers). Injected wrong route on an informational
query e5-027 counted as unwanted preview in both. Source
`synthetic_smoke` explicitly not accepted by normal real check.
These are not real model results. Real WSL export pending; keep
policy frozen until review. No changes to Android NLU runtime or
training, APK, CI or integration.

## V9e.6 — Replay both existing bundles

Reuse the V9e.4 verification command and V9e.5 check command above
with fresh output paths. No new export needed. V9Pipeline supports
optional --effective to include post-policy spans. The V9e.5 runner
uses those spans and reports boundary_only for a missing Italian
article in STOP_SOON “il prima possibile”. Raw exact stays 36/64.
Legacy mapped output lacks geographic exclusions, now counted as
unsupported instead of correct. The paired comparison uses the same
V9 inputs with confidence 1.0 for the legacy route mapper.

Real regression results on known inputs, after tuning the policy
on this suite: 70/72 expected dispositions, 34/36 known correct
previews (previously 27, or 28 with the article adjustment), zero
wrong or unwanted previews. Two clarifications for omitted geographic
exclusion and edit vs new route ambiguity. Previous 48 decisions
unchanged. No independent generalization or device validation yet.

## V9e.7 — Private personal replay

Use the V9e.5 export and check commands with an additional
`--personal /mnt/c/MotoGPS/bertino-v9e7.txt` on both commands
and fresh V9e.7 ZIP/report filenames. Keep all personal files
outside Git. UTF-8 BOM and CRLF are normalized before hashing.
The runner pins annotations before inference and reuses V9e.6
unchanged. Inspect personal.core_guard and core_raw_exact for
25 primary cases minus normalized train/validation/e3/e5 overlaps.
Separate capability and interpretation groups report 3 unsupported
constraints and 2 subjective readings. Four cases assume editable
route state. These are text inputs. No STT or geocoding is measured.
A synthetic gold replay produced three incomplete previews on
unsupported constraints. Real personal checkpoint inference pending.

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

## V9f — Read-only audit and proposed training comparison

Run test_audit_v9f.py and audit_v9f.py --work "$HOME/motogps-build/MotoNLU/v9-unified"
with Python 3. Both input hashes and counts are mandatory. The script emits
aggregate JSON. Cues are normalized whole words or phrases counted once per
row. They measure lexical coverage, not causality. Patterns replace annotated
entities by SLOT. Unannotated names remain, so pattern counts can overstate
linguistic diversity. Preference comparisons ignore unknown bits.

Frozen train has 17,729 distinct normalized texts and 9,683 patterns.
No text or pattern overlap with validation195. No mixed intent or conflicting
known preference within a pattern. 204 patterns have different role sequences,
including stop names versus numbers. This alone does not establish label errors.

* All 358 rows with andiamo are NEW_ROUTE despite 1,302 replacement rows.
  The encoder receives only text. State can change the desired operation.
* 48 anzi rows have four patterns, two accounting for 46 rows. The 34
  NEW_ROUTE rows with three waypoints use two explicit arrival patterns.
* No distance unit matched in 497 round trips. Of 214 autostrada rows,
  165 request avoidance. Permission and preference for highways differ.
* No local NEW_ROUTE fuel search with vicino a and known false along-route
  flag. All 19 spiaggia rows set the tourist flag. Review destination scope.

### Proposed comparison, pending approval

1. Freeze action semantics first. Test identical input with no route, a
   matching editable route and unrelated or completed stops. Resolve references
   against state. Clarify ambiguous edits and unsupported constraints before
   preview. Keep true exclusions distinct from corrections. Never map a
   positive highway preference to mere permission or avoidance.
2. Freeze independent evaluation families before drafting training changes.
   Hold out wording, names and combinations. Reserve the private 30 for
   regression only, exclude paraphrases derived from them. Keep challenge45
   out of selection. Check normalized text and patterns against all splits.
3. Compare frozen B with the revised guard first. Then compare a matched
   control and candidate initialized from the same V7.2 encoder and fresh
   V9 heads, using V9d.2 seeds, three epochs, effective batch 16 and the same
   update budget. Replace a small reviewed subset of redundant variants
   one for one, preserving intent counts and masks. Target edit cues, corrections,
   distance units, local vs en-route services and ordered stops. Keep decoder
   and guard identical across arms. Evaluate expanded labels separately.
4. Select on validation only. Report paired raw errors, wrong and correct previews,
   clarifications and false actions separately. Require no wrong previews or
   unsupported previews on safety cases, improved correct coverage on fresh
   supported cases and no loss against Viterbi B on validation (167/195)
   or legacy positives (5047/5279). Inspect individual regressions even at
   equal totals. A small clean suite cannot establish a production error rate.

## V9f.1 — Interpretation contract and training size review

Opt in with --v9f1 on verify_v9e4.py or evaluate_v9e5.py check.
Default replay uses the previous policy. V9Guard.checkF1 runs after
check and can only downgrade PREVIEW to CLARIFY. Prior validation, vetoes,
spans, normalized quantities and raw predictions remain intact. No execution.

| Model evidence | State and preflight responsibility |
| --- | --- |
| New route with correction | Retain the selected destination if idle and compatible. Ask when replacement or removal cues conflict with an editable trip or a rejected place matches its destination. |
| Replacement | Require editable state, a known current destination, a different target and agreement with any previous place. Clarify a previous name shared with a pending stop. |
| Removal or move | Keep existing unique pending name, next or absolute index checks. Completed stops cannot be selected by absolute number. Names of completed stops are unavailable. |
| Loop target | Use explicit units to separate time and distance from detour budgets. Clarify recognized unsupported compass directions. |
| Highway | Keep allowance, avoidance and validated time threshold distinct. Clarify recognized preferences for compulsory or preferred motorway use. |
| Service and place | Keep local, along-route and midpoint separate. Ask about ambiguous proximity or a recognized place qualifier omitted from the destination. |

Lexical cues are deliberately limited, masked spans can hide cues, and the
guard cannot enforce geographic exclusions or confirm geocoder results.
A route preview still requires independent capability and state validation
before any eventual runtime application. See V9f1Checks.kt for state pairs.
V9e.7 is now development evidence. No private utterance goes into training.

### Corpus size experiment proposed before V10

[Archived results](../../docs/archive/PROJECT_STATE_SNAPSHOT_2026-12-03.md#L189-L244)
support testing a smaller corpus. V6.1 to V7 changed size, wording,
STT mix and update count together. Normalized novel improved, original novel
fell from 78.89% to 76.89%, regressions fell from 5/5 to 4/5. V7.1 and
V7.2 improved the normalized suite at constant size by replacing rows.

The audit simulates caps by source, masked pattern, intent, ordered roles,
positive preferences and known mask. It never writes examples. A cap of three
would keep 12,895 rows, disproportionately cutting legacy routing. Avoid that
blind cap. Compare the full baseline against a smaller stratified subset
before changing formulations. Preserve source and intent shares, rare roles,
negatives, units, multiword places and label masks. Keep the 30 authored
pilot rows separate from the 30 private diagnostics. Freeze independent
family and state tests first. Fix optimizer updates for the data comparison,
then compare equal epochs separately to measure savings. Report both domain
scores, paired regressions, actual updates and CPU time. No size selected yet.

## V9f.2 — Locked evaluation before corpus revision

Use evaluate_v9e5.py export --v9f2 and check --v9f2 as documented in the
operational manual. The flag selects the pinned annotation file and V9f.1
guard. Frozen V9-B only. Do not mix with --personal. Run v9f2.py --work
"$HOME/motogps-build/MotoNLU/v9-unified" for a standalone audit, optionally
adding --personal with the private V9e.7 annotation path for a local check.
The personal set was checked before freezing. It is never bundled.

The 64 authored texts cover 15 intents. Of 72 scenarios, 18 route and 18
context previews are expected, plus 20 negative cases, 8 changed states
and 8 robustness scenarios. The same text must have identical emissions
across states. Only the guard gets a route snapshot. The audit rejects
normalized text and annotated SLOT pattern intersections. It cannot prove
paraphrase independence, unseen place names, or natural speech performance.
No examples, derivatives or labels from this suite belong in training.
Apply v9f2.disjoint to any future proposed corpus before training.

Report raw exact on 64 distinct texts. On 72 scenarios, semantic_correct
requires the expected decision and, for previews, the intent and all
annotated operands, slots and preferences. Report both_states_correct on
eight pairs separately. Inspect wrong and unwanted previews before valid
coverage. Require zero of both types of unsafe preview for consideration.
A policy that always asks for clarification cannot pass the coverage review.
Freeze candidates and pick checkpoints on validation only. Keep the results
separate from development suites. If used to tune, retire as a holdout.
The synthetic replay validates plumbing and gold feasibility only.

## V9f.3 — Nested reduced corpora

The 10,000 and 12,000 rows are exact unchanged subsets of pinned V9-B
training data; the first is contained in the second. No new utterances.
Both were generated locally and re-run with a different PYTHONHASHSEED.
See v9f3_summary.json for aggregate coverage and pinned output digests.

Selection uses proportional integer quotas by source, intent and legacy
V7.2 STT/natural format (read from original pinned V7.2 metadata),
then by ordered roles, positive preferences, known mask, entity supervision
and review category. Protected rows include V9b1 authored training rows,
V7.1/V7.2 contrast revisions, all V8 source_family contrast rows, rare
signatures (<=5 per source/intent), positive preferences with <=120
examples and known negatives with <=50, and rare review categories
(<=20). Keep one or more representatives of every source/intent/family
and supervision signature. Within remaining quotas interleave annotated
patterns and use rare entity values and deterministic SHA tie-breaking.
Protection may skew proportions, reported in full. V8e format metadata
is not available in the unified rows and is not inferred.

The holdout audit checks the frozen parent before selection. No test
predictions, annotations or errors inform the ranking. Since the selected
rows are unmodified subsets, they inherit that isolation. The optional
--personal audit also checks the private file without writing any text
to the report. The resulting data hashes are identical with or without
that option; use the same options to reproduce report.json itself.
No private text enters Git. Validation195 is unchanged.

Start with 12,000 as a conservative candidate; 10,000 measures a stronger
reduction. Neither corpus is approved for deployment. Prepare the next
trainer with identical V7.2 initialization and heads, fixed optimization
schedule and validation-only selection. Compare equal optimizer budget
separately from equal epochs. Never tune using V9f.2. A smaller corpus
can reduce linguistic and geographic coverage and must be measured.

## V9f.4 — Reduced training with matched or equal-epoch budget

Use the manual's WSL procedure. Existing V9d.2 invocations preserve their
original dataset pin, metadata and optimizer schedule. The reduced path
is opt-in through --reduced-size 12000 (or 10000), variant B only.

| Corpus | Budget | Validation updates | Warmup |
| --- | --- | --- | --- |
| 17729 baseline | epochs | 1109,2218,3327 | 332 |
| 12000 | matched | 1109,2218,3327 | 332 |
| 12000 | epochs | 750,1500,2250 | 225 |
| 10000 | matched | 1109,2218,3327 | 332 |
| 10000 | epochs | 625,1250,1875 | 187 |

Matched uses the same optimizer calls/schedule and three selection
opportunities as baseline, with additional shuffled passes and a partial
last pass. It does not match individual batches, examples or wall time.
Equal epochs changes update count and LR schedule. Train separately;
don't interpret outcome as an isolated effect of corpus size without
considering sampling and repetition. Keep validation-only checkpoint
selection. Candidate results cannot establish new holdout performance.

Reduced resume saves the CPU RNG state at each validation boundary, even
inside a data pass. Immutable best-stage-N snapshots remain available
until successful completion; last.pt is authoritative on resume.
The metadata field epochs is the number of validation stages for
matched; data_pass_equivalents and best_update describe actual work.
The pure schedule tests passed locally; run the CPU optimizer and
mid-pass dropout/resume tests on WSL before model training. No PyTorch,
Transformers or verified checkpoint available in the assistant runtime.

## V9f.5 — Evaluate the frozen 12k matched candidate

User report confirms the 12k matched run completed. Selected validation
stage 2 (2218 updates). Greedy 165/195 vs original B 164/195.
Reconstructed baseline greedy path from V9e.3 emission fixture; 161
both correct, 27 both wrong, 4 new-only and 3 old-only. This is a
selection metric. No independent improvement established.

--reduced12k on evaluate_v9e1.py and evaluate_v9e5.py selects the exact
new candidate; default is unchanged. Checkpoint and report hash are
pinned in v9f5_candidate.py. Existing V9e.1 evaluation compares greedy
and Viterbi against validation195 and all 5279 projected legacy
positives. V9f.2 export retains the same scenario and policy pins.
Run the command in the operational manual and compare with frozen B.
No tuning on the resulting holdout, no STT/device claims. Synthetic
test fixtures are explicitly excluded from real emission reports.


## V9g.1 — Essential motorcycle corpus, opt-in

User-approved 4000 rows: 1400 routes, 350 loops, 350 local/en-route
service/POI, 600 smart stops (150 per class), 200 add, 200 replace,
250 remove/skip, 150 reorder, 500 non-executable. Start from full frozen
parent, not 12k (loop capacity). Normalize all rows and spans with
stt_normalize.py matching NluText (apostrophes become spaces). Keep
original split bytes. 72 hand-authored replacement rows for audited gaps
(34 nearby, 19 loop, 19 direct route), not an additional synthetic corpus.
Only 40 route corrections and 25 previous-place replacements. Downrank
fillers and large absolute indices; reject unsupported positive selectors
according to V9Guard.ordinal. Labels and masks of retained rows unchanged.
Selection is deterministic via coverage features, short wording and
masked pattern diversity; no holdout errors or predictions used. See pins
and aggregate report. 64 independently authored text cases frozen before
selection; no exact or masked-pattern intersections with the selected
training, though common templates with older evaluations can overlap.
Never train on or tune using its results; not a natural speech benchmark.

Run prepare_v9g1.py as in the operational manual. `--v9g1` on the existing
trainer is opt-in. Smoke B runs 4 compressed optimizer calls, no saved
weights. Actual training uses V7.2 encoder, fresh existing V9 heads, seed
47/4901, effective batch16, AdamW encoder/head LR 2e-5/1e-4, 75 warmup,
3 epochs (250/500/750 update selection), existing reduced resume handling.
It is an equal-epoch practical candidate, not an update-matched ablation.
Selection validation is the pinned normalized copy of original 195. Do not
use moto64 or legacy scores for checkpoint selection. evaluate_v9g1.py
replays each checkpoint with both original and derived normalized inputs;
this is raw NLU, not guard or Android. Old invocation semantics preserved.
No deployment or performance claim until real held-out, policy, ONNX and
mobile checks pass. PyTorch smoke and training must run on WSL.

## V9g.2 — Equal-update 4k ablation (17/12/2026)

User diagnostic ZIP confirms g1 selected replay and g1 53.85% full exact
on original/normalized validation195; V9f.4 12k 84.62% in both views.
Preference TP 4/3/4 over three g1 stages despite growing entity F1.
Keep the normalized corpus and all annotations/masks exactly pinned.

Use `train --v9g2 --budget matched --variant B` with the existing
candidate-v9g1 and a fresh train-v9g2 directory (manual for WSL).
Identical B starting encoder, heads, batch, RNG, losses and LR peaks.
Only schedule/budget changed: 332 warmup, 3327 optimizer calls, three
selection stages at 1109/2218/3327. 13.308 data-pass equivalents
(14 touched); best_epoch is the historical stage index in this mode.
Reuse matched windows across data-pass boundaries and strict metadata
resume. Never resume from g1; no changes to older schedule identities.
evaluate_v9g1.py --checkpoint v9g2 checks normalized selection replay,
checkpoint hash and exact schedule/initialization identity. For current
diagnostic use --selection-only, do not tune on moto64 or legacy.
31 pure tests pass locally; actual CPU PyTorch tests/training and
device/policy checks remain pending. No changed runtime or promotion.

## V9g.2 — Frozen evaluation (17/12/2026)

Received report: 162/195 full exact on selection, preference F1 96.67%,
span F1 89.81%, 6/26 raw false executable intents. Best update 3327.
Pin the received report and checkpoint via v9g2_candidate.py, do not
train anew. Evaluate all three fixed checkpoints on original and
normalized views, greedy and Viterbi, plus moto64 (manual commands).
For policy, evaluate_v9e5.py export/check --v9f2
--normalized-checkpoint baseline|12k|v9g2 uses the same fixed normalized
72 scenarios (64 distinct, 8 state pairs); no runtime policy edits.
Strict checkpoint/train/validation/view/annotation identity, original
raw modes preserved, and normalized text/pattern disjointness checked.
Real neural exports must run on WSL; local 34 pure tests and synthetic
JVM gold 72/72 pass, not evidence of neural inference or mobile safety.
Do not tune on any holdout. See operational manual.

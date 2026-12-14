# BERTino V8b contextual experiment

Separate from V8a and the shipped V7.2. No Android/ESP32 changes.

```bash
bash scripts/offline_nlu/run_motonlu_v8b.sh test
bash scripts/offline_nlu/run_motonlu_v8b.sh generate
bash scripts/offline_nlu/run_motonlu_v8b.sh train
bash scripts/offline_nlu/run_motonlu_v8b.sh evaluate
```

Default output: ~/motogps-build/MotoNLU/v8b-contextual. Override with MOTONLU_V8B_WORK. The source remains MOTONLU_V72_WORK. V8a baseline corpus digest is pinned to the original diagnostic metadata. Training replays positive examples and most original rejects, adds contrastive pairs and diverse forms, and excludes the original decimal-corrupted reject template. Total training 4650. The new validation and synthetic blind suites contain 483 rows each and use separate place pools and phrasing. Historical V8a validation is retained as v8a_validation, and heldout remains unchanged; neither is used for model selection. Original four regressions are reserved. Historical benchmark labels are deliberately not repaired.

The same V8a architecture, optimizer and default hyperparameters are used, with fresh contextual heads and the V7.2 encoder. Model selection uses only new validation. Evaluation produces raw and structural-guard reports, error lists, complete prediction records, confusion matrices and threshold curves. Guard rejects incompatible entity cardinality; it is not semantic validation or an Android implementation. REJECT token spans are ignored only in guarded reports. Thresholds measure action confidence, not token confidence. Use validation for threshold selection; blind/heldout are comparative tests, not tuning sets.

The corpus remains synthetic; its timing/service vocabulary is shared across suites, and real speech and route-state confirmation still require testing. No automatic route modification is authorized by this experiment.

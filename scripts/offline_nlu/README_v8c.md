# BERTino V8c (experiment)
Separate directory, fresh V7.2 encoder and contextual heads, 5 epochs; all other training defaults match V8b. No Android/ESP32 changes.

```bash
bash scripts/offline_nlu/run_motonlu_v8c.sh test
bash scripts/offline_nlu/run_motonlu_v8c.sh generate
bash scripts/offline_nlu/run_motonlu_v8c.sh train
bash scripts/offline_nlu/run_motonlu_v8c.sh evaluate
```

Output ~/motogps-build/MotoNLU/v8c-contextual (MOTONLU_V8C_WORK). Input V7.2 as before. 7000 training rows, 483 validation and 483 blind, plus the 1936 frozen V8b evaluation rows. Historical corpus pinned by SHA-256. Only new validation selects the checkpoint. Replay excludes old replacement examples with unlabelled previous destinations. New templates mark PREVIOUS_PLACE separately from PLACE. Historical reports remove PREVIOUS_PLACE only for replacement predictions to match original labels; they cannot measure previous-place recall. New suites report strict and operational scores.

The decoder exposes raw BIO and action-conditioned BIO; it does not force slots. Entity score is minimum unmasked role probability over overlapping wordpieces (not calibrated, not boundary confidence). Guard abstains on raw/conditioned disagreement, incompatible cardinality, suspicious preserve/multiple/uncertain cues, and incomplete or invalid numeric literals. Experimental numeric bounds: positive integer minutes <=360, km <=300, stop number <=99; decimals unsupported for now. Word-number validation is partial; this is not Android's definitive numeric policy. No automated correction or execution. Joint score is min(action score, all span scores); threshold curves include valid coverage and risk. Historical benchmark labels, including STT defects, remain unchanged. New blind is synthetic and shares service/time lexicons. Real speech, semantic validation and user confirmation still needed before deployment.

Tests verify corpus integrity, deterministic generation, pairs, role semantics, numeric abstention, masked confidence, and frozen benchmark identity. Train refuses existing checkpoints except compatible --resume.

Validation-only joint threshold selection requires risk <= 1%, correct valid coverage >= 85%, and zero false accepts on rejects. If no grid threshold meets all three, calibration.json reports null (no deployment threshold). Blind and historical suites merely evaluate the selected threshold. Operational curves for new suites are reported separately.

# BERTino V8e — natural syntax and stop-index normalization

Fresh V7.2 encoder and contextual heads, same architecture (11 actions, 10 roles, 21 BIO tags), same 5-epoch defaults. Separate output ~/motogps-build/MotoNLU/v8e-contextual (MOTONLU_V8E_WORK).

```bash
bash scripts/offline_nlu/run_motonlu_v8e.sh test
bash scripts/offline_nlu/run_motonlu_v8e.sh generate
bash scripts/offline_nlu/run_motonlu_v8e.sh train
bash scripts/offline_nlu/run_motonlu_v8e.sh evaluate
# Optional experimental desktop ONNX export after review:
bash scripts/offline_nlu/run_motonlu_v8e.sh export
```

10,000 training rows (6,000 replay, including all 1,800 previous positive service examples; 4,000 new). 670 contrastive pairs, new service-specific phrasing, inverted syntax, ordinal/prefixed stop references, preservation vs change. 483 new validation + 483 new synthetic blind, 200 individually authored challenge utterances, all 3,928 V8d evaluation rows frozen by corpus SHA-256. Total 15,094. Manual V8d now v8d_manual; V8e manual only for evaluation. Authored manual is not independently collected speech. Exact normalized dedup, not a guarantee of no near-paraphrase overlap. Only fresh validation selects checkpoint and joint threshold. Historical V8a/V8b labels project PREVIOUS_PLACE; V8c/V8d and both manual suites retain strict labels.

Stop-index parser supports 1..99, cardinal/ordinal words, explicit numeric markers and ordinal glyphs. The neural model must supply a unique anchored number. Normalize only a recognized core and an adjacent explicit marker; never infer a missing index, pick from several indices, or silently convert a place name to an index. Raw and conditioned predictions remain unchanged in reports. Guarded output includes stop_index only for a valid candidate; joint score uses the minimum of original raw and conditioned scores, so removed markers cannot raise confidence. Single-step displacement is distinguished from index. Scope-aware preservation checks abstain unless a separate positive instruction clearly changes a different element. Heuristics remain limited; numeric/service validation and itinerary-state validation are not complete. REJECT/abstention must not blindly fall through into ordinary routing.

ONNX FP32 exporter is experimental, reuses desktop CPU parity checks, including old and new manual suites, normalized index and acceptance decisions. Needs onnx + onnxruntime in the existing NLU venv. No Android assets, quantization, runtime latency or automatic routing changes. Real voice testing and Android confirmation remain mandatory.

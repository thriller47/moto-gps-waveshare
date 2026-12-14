#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_V8E_WORK:-$HOME/motogps-build/MotoNLU/v8e-contextual}"
OUT="${MOTONLU_V8E1_WORK:-$HOME/motogps-build/MotoNLU/v8e1-contextual}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
case "${1:-help}" in
  test) "$PY" "$ROOT/test_context_v8e1.py";;
  replay) "$PY" "$ROOT/replay_context_v8e1.py" --source "$WORK" --out "$OUT";;
  export) "$PY" "$ROOT/export_context_v8e1_onnx.py" --out "$WORK";;
  quantize-test) "$PY" "$ROOT/test_context_quant_v8e1.py";;
  quantize)
    "$PY" "$ROOT/quantize_context_v8e1_onnx.py" --work "$WORK" --replay "$OUT" \
      --out "${MOTONLU_V8E1_INT8_OUT:-$WORK/onnx-int8-v8e1}" \
      --threads "${MOTONLU_QUANT_THREADS:-4}" --bench-repeats "${MOTONLU_QUANT_BENCH_REPEATS:-3}";;
  *) echo "Usage: run_motonlu_v8e1.sh {test|replay|export|quantize-test|quantize}"; exit 2;;
esac

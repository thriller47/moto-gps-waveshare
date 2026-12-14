#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_V8D_WORK:-$HOME/motogps-build/MotoNLU/v8d-contextual}"
SOURCE="${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
case "${1:-help}" in
  generate)
    "$PY" "$ROOT/generate_dataset_v8d.py" --out "$WORK";;
  test)
    "$PY" "$ROOT/test_context_v8d.py";;
  train)
    shift
    "$PY" "$ROOT/test_context_v8d.py"
    "$PY" "$ROOT/generate_dataset_v8d.py" --out "$WORK"
    "$PY" -u "$ROOT/motonlu_v8d.py" train --out "$WORK" --source "$SOURCE" --threads "$THREADS" "$@" 2>&1 | tee -a "$WORK/train.log";;
  evaluate)
    shift
    "$PY" -u "$ROOT/motonlu_v8d.py" evaluate --out "$WORK" --source "$SOURCE" --threads "$THREADS" "$@" 2>&1 | tee "$WORK/evaluate.log";;
  export)
    "$PY" "$ROOT/export_context_v8d_onnx.py" --out "$WORK";;
  *)
    echo "Usage: run_motonlu_v8d.sh {test|generate|train [--resume]|evaluate|export}"; exit 2;;
esac

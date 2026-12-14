#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_V8B_WORK:-$HOME/motogps-build/MotoNLU/v8b-contextual}"
SOURCE="${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
case "${1:-help}" in
  generate)
    "$PY" "$ROOT/generate_dataset_v8b.py" --out "$WORK";;
  test)
    "$PY" "$ROOT/test_context_v8b.py";;
  train)
    shift
    "$PY" "$ROOT/test_context_v8b.py"
    "$PY" "$ROOT/generate_dataset_v8b.py" --out "$WORK"
    "$PY" -u "$ROOT/motonlu_v8b.py" train --out "$WORK" --source "$SOURCE" --threads "$THREADS" "$@" 2>&1 | tee -a "$WORK/train.log";;
  evaluate)
    shift
    "$PY" -u "$ROOT/motonlu_v8b.py" evaluate --out "$WORK" --source "$SOURCE" --threads "$THREADS" "$@" 2>&1 | tee "$WORK/evaluate.log";;
  *)
    echo "Usage: run_motonlu_v8b.sh {test|generate|train [--resume]|evaluate}"; exit 2;;
esac

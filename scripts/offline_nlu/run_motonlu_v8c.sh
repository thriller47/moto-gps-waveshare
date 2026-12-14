#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_V8C_WORK:-$HOME/motogps-build/MotoNLU/v8c-contextual}"
SOURCE="${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
case "${1:-help}" in
  generate)
    "$PY" "$ROOT/generate_dataset_v8c.py" --out "$WORK";;
  test)
    "$PY" "$ROOT/test_context_v8c.py";;
  train)
    shift
    "$PY" "$ROOT/test_context_v8c.py"
    "$PY" "$ROOT/generate_dataset_v8c.py" --out "$WORK"
    "$PY" -u "$ROOT/motonlu_v8c.py" train --out "$WORK" --source "$SOURCE" --threads "$THREADS" "$@" 2>&1 | tee -a "$WORK/train.log";;
  evaluate)
    shift
    "$PY" -u "$ROOT/motonlu_v8c.py" evaluate --out "$WORK" --source "$SOURCE" --threads "$THREADS" "$@" 2>&1 | tee "$WORK/evaluate.log";;
  *)
    echo "Usage: run_motonlu_v8c.sh {test|generate|train [--resume]|evaluate}"; exit 2;;
esac

#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_WORK:-$HOME/motogps-build/MotoNLU/v8a-contextual}"
SOURCE="${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
case "${1:-help}" in
  generate)
    "$PY" "$ROOT/generate_dataset_v8.py" --out "$WORK";;
  train)
    shift
    "$PY" "$ROOT/generate_dataset_v8.py" --out "$WORK"
    "$PY" -u "$ROOT/motonlu_v8.py" train --out "$WORK" --source "$SOURCE" --threads "$THREADS" "$@" 2>&1 | tee -a "$WORK/train.log";;
  evaluate)
    shift
    "$PY" -u "$ROOT/motonlu_v8.py" evaluate --out "$WORK" --source "$SOURCE" --threads "$THREADS" "$@" 2>&1 | tee "$WORK/evaluate.log";;
  *)
    echo "Usage: run_motonlu_v8.sh {generate|train [--resume]|evaluate}";exit 2;;
esac

#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
export MOTONLU_WORK="${MOTONLU_WORK:-$HOME/motogps-build/MotoNLU/v2}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
mkdir -p "$MOTONLU_WORK"
case "${1:-help}" in
  generate)
    test -x "$PY" || { echo "Esegui prima setup"; exit 1; }
    "$PY" "$ROOT/validate_dataset.py" --dataset "$ROOT/dataset_v2.jsonl"
    if test -f "$MOTONLU_WORK/dataset.jsonl" && ! cmp -s "$ROOT/dataset_v2.jsonl" "$MOTONLU_WORK/dataset.jsonl"; then
      echo "Dataset esistente differente: usa un nuovo MOTONLU_WORK" >&2
      exit 1
    fi
    cp "$ROOT/dataset_v2.jsonl" "$MOTONLU_WORK/dataset.jsonl"
    "$PY" "$ROOT/test_v2.py"
    ;;
  train)
    shift
    exec bash "$ROOT/run_motonlu.sh" train --decoder word "$@"
    ;;
  compare-v1)
    shift
    test -f "$MOTONLU_WORK/dataset.jsonl" || { echo "Esegui prima generate"; exit 1; }
    V1="${MOTONLU_V1_WORK:-$HOME/motogps-build/MotoNLU/pilot}"
    "$PY" -u "$ROOT/motonlu.py" evaluate --dataset "$MOTONLU_WORK/dataset.jsonl" --out "$V1" --report-dir "$MOTONLU_WORK/comparison-v1" --threads "${MOTONLU_THREADS:-6}" "$@" 2>&1 | tee "$MOTONLU_WORK/compare-v1.log"
    ;;
  setup|evaluate|export)
    exec bash "$ROOT/run_motonlu.sh" "$@"
    ;;
  *)
    echo "Uso: bash scripts/offline_nlu/run_motonlu_v2.sh {setup|generate|train|evaluate|compare-v1|export}"
    ;;
esac

#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_WORK:-$HOME/motogps-build/MotoNLU/v5}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
mkdir -p "$WORK"
case "${1:-help}" in
 setup) MOTONLU_WORK="$WORK" bash "$ROOT/run_motonlu.sh" setup ;;
 generate)
   "$PY" "$ROOT/generate_dataset_v5.py" "$WORK/dataset.jsonl"
   "$PY" "$ROOT/test_v5.py" "$WORK/dataset.jsonl"
   ;;
 train|evaluate|export|benchmark-v2|blind|blind-v4)
   cmd="$1"; shift
   data="$WORK/dataset.jsonl"
   extra=()
   if [[ "$cmd" == benchmark-v2 ]]; then
     cmd=evaluate
     data="$ROOT/dataset_v2.jsonl"
     extra=(--report-dir "$WORK/benchmark-v2")
   fi
   model="$WORK"
   if [[ "$cmd" == blind || "$cmd" == blind-v4 ]]; then
     if [[ "$cmd" == blind-v4 ]]; then model="${MOTONLU_V4_WORK:-$HOME/motogps-build/MotoNLU/v4}"; fi
     extra=(--blind "$ROOT/blind_v5.jsonl" --report-dir "$WORK/$cmd")
     cmd=evaluate
   fi
   "$PY" -u "$ROOT/motonlu_v5.py" "$cmd" --dataset "$data" --out "$model" --init "${MOTONLU_V4_WORK:-$HOME/motogps-build/MotoNLU/v4}" --threads "$THREADS" "${extra[@]}" "$@" 2>&1 | tee "$WORK/$cmd.log"
   ;;
 *) echo "Usage: run_motonlu_v5.sh {setup|generate|train|evaluate|benchmark-v2|blind|blind-v4|export}" ;;
esac

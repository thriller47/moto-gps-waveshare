#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_WORK:-$HOME/motogps-build/MotoNLU/v5.1}"
V4="${MOTONLU_V4_WORK:-$HOME/motogps-build/MotoNLU/v4}"
V5="${MOTONLU_V5_WORK:-$HOME/motogps-build/MotoNLU/v5}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
mkdir -p "$WORK"
case "${1:-help}" in
 setup) MOTONLU_WORK="$WORK" bash "$ROOT/run_motonlu.sh" setup ;;
 generate) "$PY" "$ROOT/generate_dataset_v51.py" "$WORK/dataset.jsonl" ;;
 train|evaluate|export|benchmark-v2|blind|blind-v4|blind-v5-last|evaluate-v5-last)
   task="$1"; shift; cmd="$task"; model="$WORK"; data="$WORK/dataset.jsonl"; extra=()
   case "$task" in
     benchmark-v2) cmd=evaluate; data="$ROOT/dataset_v2.jsonl"; extra=(--report-dir "$WORK/$task");;
     blind|blind-v4|blind-v5-last|evaluate-v5-last)
       cmd=evaluate; extra=(--report-dir "$WORK/$task")
       if [[ "$task" == blind* ]]; then extra+=(--blind "$ROOT/blind_v5.jsonl"); fi
       if [[ "$task" == blind-v4 ]]; then model="$V4"; fi
       if [[ "$task" == *v5-last ]]; then model="$V5"; extra+=(--checkpoint last); fi
       ;;
   esac
   "$PY" -u "$ROOT/motonlu_v51.py" "$cmd" --dataset "$data" --out "$model" --init "$V4" --threads "$THREADS" "${extra[@]}" "$@" 2>&1 | tee "$WORK/$task.log"
   ;;
 *) echo "Usage: run_motonlu_v51.sh {setup|generate|train|evaluate|export|benchmark-v2|blind|blind-v4|blind-v5-last|evaluate-v5-last}" ;;
esac

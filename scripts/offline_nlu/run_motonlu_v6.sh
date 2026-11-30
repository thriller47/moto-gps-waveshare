#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_WORK:-$HOME/motogps-build/MotoNLU/v6}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
mkdir -p "$WORK"
case "${1:-help}" in
 setup) MOTONLU_WORK="$WORK" bash "$ROOT/run_motonlu.sh" setup ;;
 generate) "$PY" "$ROOT/generate_dataset_v6.py" "$WORK/dataset.jsonl" ;;
 train|evaluate|export|benchmark-v2|blind|novel|novel-v4|stt|stt-v4)
   task="$1"; shift; cmd="$task"; data="$WORK/dataset.jsonl"; model="$WORK"; extra=()
   case "$task" in
     benchmark-v2) cmd=evaluate; data="$ROOT/dataset_v2.jsonl"; extra=(--report-dir "$WORK/$task");;
     blind) cmd=evaluate; extra=(--blind "$ROOT/blind_v5.jsonl" --report-dir "$WORK/$task");;
     novel|novel-v4|stt|stt-v4) cmd=evaluate; suite="${task%-v4}"; extra=(--blind "$WORK/$suite.jsonl" --report-dir "$WORK/$task"); if [[ "$task" == *-v4 ]]; then model="${MOTONLU_V4_WORK:-$HOME/motogps-build/MotoNLU/v4}"; fi;;
   esac
   "$PY" -u "$ROOT/motonlu_v6.py" "$cmd" --dataset "$data" --out "$model" --threads "$THREADS" "${extra[@]}" "$@" 2>&1 | tee "$WORK/$task.log"
   ;;
 *) echo "Usage: run_motonlu_v6.sh {setup|generate|train|evaluate|benchmark-v2|blind|novel|novel-v4|stt|stt-v4|export}" ;;
esac

#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_WORK:-$HOME/motogps-build/MotoNLU/v61}"
SOURCE="${MOTONLU_V6_WORK:-$HOME/motogps-build/MotoNLU/v6}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
case "${1:-help}" in
  test) "$PY" "$ROOT/test_motonlu_v61.py";;
  prepare|train)
    task="$1"; shift
    "$PY" "$ROOT/test_motonlu_v61.py"
    mkdir -p "$WORK"
    "$PY" -u "$ROOT/motonlu_v61.py" "$task" --source "$SOURCE" --out "$WORK" --dataset "$WORK/dataset.jsonl" --threads "$THREADS" "$@" 2>&1 | tee -a "$WORK/$task.log"
    ;;
  evaluate|export|benchmark-v2|blind|novel|stt)
    MOTONLU_WORK="$WORK" bash "$ROOT/run_motonlu_v6.sh" "$@" ;;
  post) shift; MOTONLU_WORK="$WORK" bash "$ROOT/run_motonlu_v6_post.sh" "$@" ;;
  *) echo "Usage: run_motonlu_v61.sh {test|prepare|train|evaluate|export|benchmark-v2|blind|novel|stt|post}"; exit 2 ;;
esac

#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
VENV="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}"
WORK="${MOTONLU_WORK:-$HOME/motogps-build/MotoNLU/pilot}"
PY="$VENV/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
mkdir -p "$WORK"
case "${1:-help}" in
  setup)
    command -v python3.12 >/dev/null || {
      echo "Python 3.12 richiesto. Su Ubuntu 24.04: sudo apt install python3.12 python3.12-venv" >&2
      exit 1
    }
    python3.12 -m venv "$VENV"
    "$PY" -m pip install --upgrade pip
    "$PY" -m pip install torch==2.7.1 --index-url https://download.pytorch.org/whl/cpu
    "$PY" -m pip install -r "$ROOT/requirements.txt"
    "$PY" -m pip check
    "$PY" -m pip freeze > "$WORK/environment.txt"
    ;;
  generate)
    test -x "$PY" || { echo "Esegui prima setup"; exit 1; }
    "$PY" "$ROOT/generate_dataset.py" --out "$WORK/dataset.jsonl"
    ;;
  train|evaluate|export)
    command="$1"; shift
    test -x "$PY" || { echo "Esegui prima setup"; exit 1; }
    test -f "$WORK/dataset.jsonl" || { echo "Esegui prima generate"; exit 1; }
    "$PY" -u "$ROOT/motonlu.py" "$command" --dataset "$WORK/dataset.jsonl" --out "$WORK" --threads "$THREADS" "$@" 2>&1 | tee "$WORK/$command.log"
    ;;
  *)
    echo "Uso: bash scripts/offline_nlu/run_motonlu.sh {setup|generate|train|evaluate|export}"
    echo "Dati e checkpoint: $WORK"
    ;;
esac

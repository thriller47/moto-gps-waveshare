#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_V8E_WORK:-$HOME/motogps-build/MotoNLU/v8e-contextual}"
OUT="${MOTONLU_V8E1_WORK:-$HOME/motogps-build/MotoNLU/v8e1-contextual}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
case "${1:-help}" in
  test) "$PY" "$ROOT/test_context_v8e1.py";;
  replay) "$PY" "$ROOT/replay_context_v8e1.py" --source "$WORK" --out "$OUT";;
  export) "$PY" "$ROOT/export_context_v8e1_onnx.py" --out "$WORK";;
  *) echo "Usage: run_motonlu_v8e1.sh {test|replay|export}"; exit 2;;
esac

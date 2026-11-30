#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
WORK="${MOTONLU_WORK:-$HOME/motogps-build/MotoNLU/v6}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
"$PY" "$ROOT/test_postprocess_v6.py"
if [[ "${1:-}" == "test" ]]; then exit 0; fi
"$PY" -u "$ROOT/evaluate_v6_post.py" --work "$WORK" --threads "$THREADS" "$@"

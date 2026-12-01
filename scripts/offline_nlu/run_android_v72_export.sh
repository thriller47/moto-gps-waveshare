#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$ROOT/../.." && pwd)"
WORK="${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
# Always freshly export the exact tested checkpoint; no model training.
MOTONLU_WORK="$WORK" bash "$ROOT/run_motonlu_v6.sh" export
"$PY" -u "$ROOT/package_android_v72.py" --work "$WORK" \
    --assets "$REPO/platforms/android/app/src/debug/assets/motonlu" --threads "$THREADS"

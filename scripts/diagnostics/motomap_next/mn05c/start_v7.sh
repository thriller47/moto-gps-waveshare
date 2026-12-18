#!/usr/bin/env bash
set -euo pipefail
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
BASE="$HOME/motogps-build"
P=${1:-"$BASE/MN05-20261217-224204"}
G=${2:-"$BASE/MN05b-20261217-231505"}
OUT=${3:-"$BASE/MN05c-$(date +%Y%m%d-%H%M%S)"}
[[ ! -e "$OUT" ]] || { echo "Output already exists"; exit 2; }
LOG="$OUT.log"
/usr/bin/time -v python3 "$HERE/build_delta.py" "$P" "$G" "$OUT" 2>&1 | tee "$LOG"
echo "Report: $OUT/mn05c-report.json"
echo "Log: $LOG"

#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
BASE_WORK="${MOTONLU_V73_WORK:-$HOME/motogps-build/MotoNLU/v73}"
REFINE_WORK="${MOTONLU_V73_REFINE_WORK:-$HOME/motogps-build/MotoNLU/v73-refine}"
SOURCE="${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}"
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
THREADS="${MOTONLU_THREADS:-6}"
DEFAULT_WORK="$BASE_WORK"
if [[ "${1:-}" == "refine" ]]; then DEFAULT_WORK="$REFINE_WORK"; fi
WORK="${MOTONLU_WORK:-$DEFAULT_WORK}"
check_tests() {
  "$PY" "$ROOT/test_generate_dataset_v73.py"
  "$PY" "$ROOT/test_motonlu_v61.py"
  "$PY" "$ROOT/test_semantic_audit_v73.py"
}
run_task() {
  local task="$1" dest="$2"; shift 2
  mkdir -p "$dest"
  "$PY" -u "$ROOT/motonlu_v73.py" "$task" --source "$SOURCE" --out "$dest" --threads "$THREADS" "$@" 2>&1 | tee -a "$dest/$task.log"
}
bench() {
  local dest="$1" checkpoint="$2"
  MOTONLU_WORK="$dest" bash "$ROOT/run_motonlu_v6_post.sh" --checkpoint "$checkpoint" 2>&1 | tee "$dest/post-$checkpoint.log"
  MOTONLU_WORK="$dest" bash "$ROOT/run_motonlu_v6_post.sh" --checkpoint "$checkpoint" --suite novel --normalize-input 2>&1 | tee "$dest/post-$checkpoint-normalized.log"
  "$PY" "$ROOT/semantic_audit_v73.py" "$dest/postprocess-v2/$checkpoint" | tee "$dest/semantic-audit-$checkpoint.jsonl"
}
case "${1:-help}" in
  test) check_tests;;
  generate|train|refine)
    task="$1"; shift; check_tests; run_task "$task" "$WORK" "$@";;
  both)
    shift
    if [[ "$#" != 0 ]]; then echo "both takes no additional flags; use train/refine separately for custom settings"; exit 2; fi
    if [[ "$(realpath -m "$BASE_WORK")" == "$(realpath -m "$REFINE_WORK")" ]]; then echo "Separate work directories required"; exit 2; fi
    check_tests
    for dest in "$BASE_WORK" "$REFINE_WORK"; do
      if [[ -e "$dest/last.pt" || -e "$dest/best.pt" ]]; then echo "Existing run: $dest; use explicit --resume or post"; exit 2; fi
    done
    run_task generate "$BASE_WORK"
    run_task generate "$REFINE_WORK"
    for name in dataset.jsonl stt.jsonl novel.jsonl corpus_audit.json; do
      cmp "$BASE_WORK/$name" "$REFINE_WORK/$name"
    done
    echo "V7.3 corpus and suites byte-identical across both experiments."
    echo "=== V7.2 incremental refinement ==="
    run_task refine "$REFINE_WORK"
    bench "$REFINE_WORK" best
    # Always evaluate actual updated weights, even when baseline wins validation.
    if ! cmp -s "$REFINE_WORK/best.pt" "$REFINE_WORK/epoch-1.pt"; then
      bench "$REFINE_WORK" epoch-1
    fi
    echo "=== V7.3 from BERTino base ==="
    run_task train "$BASE_WORK"
    bench "$BASE_WORK" best
    echo "=== V7.2 baseline semantic audit ==="
    "$PY" "$ROOT/semantic_audit_v73.py" "$SOURCE/postprocess-v2/best"
    echo "Complete: $REFINE_WORK and $BASE_WORK"
    ;;
  evaluate|export|benchmark-v2|blind|novel|stt) MOTONLU_WORK="$WORK" bash "$ROOT/run_motonlu_v6.sh" "$@";;
  post) shift; MOTONLU_WORK="$WORK" bash "$ROOT/run_motonlu_v6_post.sh" "$@";;
  audit) shift; "$PY" "$ROOT/semantic_audit_v73.py" "$WORK/postprocess-v2/${1:-best}";;
  *) echo "Usage: run_motonlu_v73.sh {both|test|generate|train|refine|post|audit|evaluate|export|benchmark-v2|blind|novel|stt}"; exit 2;;
esac

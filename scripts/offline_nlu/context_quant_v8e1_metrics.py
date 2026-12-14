"""Pure comparison helpers for the frozen V8e.1 quantization experiment."""
from collections import Counter

THRESHOLD = .8
HISTORICAL = {"v8a_validation", "heldout", "v8b_validation", "v8b_blind", "regression"}


def entity_keys(pred, split=None):
    return {(e["role"], e["start"], e["end"]) for e in pred["entities"]
            if not (split in HISTORICAL and pred["action"] == "REPLACE_DESTINATION"
                    and e["role"] == "PREVIOUS_PLACE")}


def signature(pred):
    return pred["action"], frozenset(entity_keys(pred)), pred.get("stop_index")


def accepted(pred):
    return pred["guarded"]["action"] != "REJECT" and pred["joint"] >= THRESHOLD


def exact(row, pred):
    return row["action"] == pred["action"] and entity_keys(row) == entity_keys(pred, row["split"])


def correct_accepted(row, pred):
    return accepted(pred) and exact(row, pred["guarded"])


def count_case(row, pred):
    result = Counter(total=1, valid=int(row["action"] != "REJECT"), accepted=0, correct=0,
                     wrong=0, false_accept=0)
    if accepted(pred):
        ok = exact(row, pred["guarded"])
        result.update(accepted=1, correct=int(ok), wrong=int(not ok),
                      false_accept=int(row["action"] == "REJECT"))
    return result


def compare_case(row, fp, quant):
    fp_ok, q_ok = correct_accepted(row, fp), correct_accepted(row, quant)
    q_wrong = accepted(quant) and not q_ok
    fp_same_wrong = accepted(fp) and not fp_ok and signature(fp["guarded"]) == signature(quant["guarded"])
    return dict(raw_changed=signature(fp["raw"]) != signature(quant["raw"]),
                conditioned_changed=signature(fp["conditioned"]) != signature(quant["conditioned"]),
                guarded_changed=signature(fp["guarded"]) != signature(quant["guarded"]),
                reason_changed=fp["reason"] != quant["reason"],
                acceptance_changed=accepted(fp) != accepted(quant),
                lost_correct=fp_ok and not q_ok, gained_correct=q_ok and not fp_ok,
                new_wrong=q_wrong and not fp_same_wrong,
                accepted_index_changed=accepted(fp) and accepted(quant) and
                fp["guarded"].get("stop_index") != quant["guarded"].get("stop_index"))


def summarize(counts):
    n = dict(counts)
    n["accuracy"] = n["correct"] / n["accepted"] if n["accepted"] else None
    n["correct_coverage"] = n["correct"] / n["valid"] if n["valid"] else None
    return n


def gates(fp, quant, splits, changes, cache_mismatches, fp_bytes, q_bytes):
    """Fixed criteria; no threshold tuning, and no new erroneous accepted output."""
    coverage_loss = fp["correct_coverage"] - quant["correct_coverage"]
    split_losses = {name: v["fp32"]["correct_coverage"] - v["int8"]["correct_coverage"]
                    for name, v in splits.items() if v["fp32"]["valid"]}
    checks = dict(fp32_matches_replay=cache_mismatches == 0,
                  no_new_wrong=changes.get("new_wrong", 0) == 0,
                  no_accepted_index_change=changes.get("accepted_index_changed", 0) == 0,
                  accuracy_at_least_99pct=quant["accuracy"] is not None and quant["accuracy"] >= .99,
                  overall_coverage_loss_at_most_1pp=coverage_loss <= .01 + 1e-12,
                  each_split_coverage_loss_at_most_2pp=all(v <= .02 + 1e-12 for v in split_losses.values()),
                  regression_4_of_4=splits["regression"]["int8"]["correct"] == 4,
                  smaller_model=q_bytes < fp_bytes)
    return dict(passed=all(checks.values()), checks=checks, coverage_loss=coverage_loss,
                split_coverage_loss=split_losses,
                note="Desktop comparison only; even a pass is not Android deployment approval.")

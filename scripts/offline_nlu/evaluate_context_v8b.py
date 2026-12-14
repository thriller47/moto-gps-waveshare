"""Independent structural guard and selective metrics for V8b (no Android changes)."""
from collections import Counter
from generate_dataset_v8b import ACTIONS, SERVICES

def entity_keys(entities):
    return {(e["role"], e["start"], e["end"]) for e in entities}

def full_correct(row, pred):
    return row["action"] == pred["action"] and entity_keys(row["entities"]) == entity_keys(pred["entities"])

def structural_reason(text, pred):
    action = pred["action"]
    entities = sorted(pred["entities"], key=lambda e: e["start"])
    roles = [e["role"] for e in entities]
    last = 0
    for e in entities:
        if not (last <= e["start"] < e["end"] <= len(text)) or text[e["start"]:e["end"]] != e["text"]:
            return "invalid_span"
        last = e["end"]
    if action == "REJECT":
        return None
    if action in SERVICES:
        if (len(roles) != len(set(roles)) or sum(r.startswith("STOP_") for r in roles) > 1
            or not set(roles) <= {"STOP_TIME", "STOP_DISTANCE", "STOP_HALF", "STOP_SOON",
                                  "MAX_EXTRA_TIME", "MAX_EXTRA_DISTANCE"}):
            return "service_cardinality"
    elif action in ("ADD_PLACE", "REPLACE_DESTINATION"):
        if roles != ["PLACE"]:
            return "place_cardinality"
    elif action == "REMOVE_STOP":
        if roles not in (["STOP_NAME"], ["STOP_NUMBER"]):
            return "stop_reference"
    elif action in ("MOVE_UP", "MOVE_DOWN"):
        if roles != ["STOP_NUMBER"]:
            return "stop_number"
    elif action == "REMOVE_NEXT":
        if roles:
            return "unexpected_entities"
    else:
        return "unknown_action"
    return None

def guarded(row, pred):
    reason = structural_reason(row["text"], pred)
    if reason or pred["action"] == "REJECT":
        return dict(pred, action="REJECT", entities=[]), reason
    return dict(pred), None

def confusion(rows, preds):
    counts = Counter((r["action"], p["action"]) for r, p in zip(rows, preds))
    return {a: {b: counts[a,b] for b in ACTIONS} for a in ACTIONS}

def selective(rows, preds, guards=None):
    valid = sum(r["action"] != "REJECT" for r in rows)
    rejects = len(rows)-valid
    result = []
    for threshold in (0., .5, .6, .7, .75, .8, .85, .9, .92, .95, .97, .98, .99):
        accepted = wrong = valid_accepted = false_accept = correct_valid = 0
        for i, (r,p) in enumerate(zip(rows,preds)):
            if (p["action"] == "REJECT" or p["confidence"] < threshold
                or (guards is not None and guards[i] is not None)):
                continue
            accepted += 1
            correct = full_correct(r,p)
            wrong += not correct
            valid_accepted += r["action"] != "REJECT"
            false_accept += r["action"] == "REJECT"
            correct_valid += correct and r["action"] != "REJECT"
        result.append(dict(threshold=threshold, accepted=accepted, accepted_wrong=wrong,
            risk=wrong/accepted if accepted else None, coverage=accepted/len(rows),
            valid_total=valid, valid_accepted=valid_accepted,
            valid_coverage=valid_accepted/valid if valid else None,
            correct_valid=correct_valid, correct_valid_coverage=correct_valid/valid if valid else None,
            false_accept_reject=false_accept, reject_total=rejects,
            false_accept_rate=false_accept/rejects if rejects else None))
    return result

def diagnostics(rows, preds):
    pairs = [guarded(r,p) for r,p in zip(rows,preds)]
    filtered = [p for p,_ in pairs]
    reasons = [reason for _,reason in pairs]
    details = [dict(id=r["id"], text=r["text"], expected_action=r["action"],
        expected_entities=r["entities"], predicted=p, full_exact=full_correct(r,p),
        guarded_prediction=g, guard_reason=reason)
        for r,p,(g,reason) in zip(rows,preds,pairs)]
    return filtered, details, dict(raw_confusion=confusion(rows,preds),
        guarded_confusion=confusion(rows,filtered),
        guard_reasons=dict(Counter(r for r in reasons if r)),
        raw_thresholds=selective(rows,preds), guarded_thresholds=selective(rows,preds,reasons),
        note="Action softmax confidence only; structural rejection does not establish semantic correctness.")

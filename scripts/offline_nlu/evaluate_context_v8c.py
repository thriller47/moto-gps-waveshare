"""V8c experimental semantic decoding, abstention and diagnostic curves."""
import re
import numpy as np
from generate_dataset_v8c import ACTIONS, BIO, SERVICES
from word_decoder import decode_words
from evaluate_context_v8b import confusion, selective, full_correct

SERVICE_ROLES={"STOP_TIME","STOP_DISTANCE","STOP_HALF","STOP_SOON","MAX_EXTRA_TIME","MAX_EXTRA_DISTANCE"}
ROLE_MASK={**dict.fromkeys(SERVICES,SERVICE_ROLES),
    "ADD_PLACE":{"PLACE"},"REPLACE_DESTINATION":{"PLACE","PREVIOUS_PLACE"},
    "REMOVE_STOP":{"STOP_NAME","STOP_NUMBER"},"REMOVE_NEXT":set(),
    "MOVE_UP":{"STOP_NUMBER"},"MOVE_DOWN":{"STOP_NUMBER"},"REJECT":set()}
NUMERIC_ROLES={"STOP_TIME","STOP_DISTANCE","MAX_EXTRA_TIME","MAX_EXTRA_DISTANCE","STOP_NUMBER"}
NUM=re.compile(r"(?<!\w)[+\-−]?\d+(?:[,.]\d+)?(?!\w)")
WORD_NEG=re.compile(r"\b(?:meno|negativ[oa])\s+(?:\d+|uno|due|tre|quattro|cinque|sei|sette|otto|nove|dieci|undici|dodici|venti|trenta)\b",re.I)

def decode(text, offsets, logits, action=None):
    raw=np.asarray(logits,dtype=np.float64)
    shifted=raw-raw.max(axis=-1,keepdims=True)
    probs=np.exp(shifted); probs/=probs.sum(axis=-1,keepdims=True)
    scores=raw.copy()
    if action is not None:
        for i,tag in enumerate(BIO):
            if tag!="O" and tag[2:] not in ROLE_MASK[action]: scores[:,i]=-1e9
    spans=decode_words(text,offsets,scores,BIO)
    for e in spans:
        ids=[i for i,(a,b) in enumerate(offsets) if a<b and a<e["end"] and b>e["start"]]
        bi,ii=BIO.index("B-"+e["role"]),BIO.index("I-"+e["role"])
        # Unmasked softmax; minimum role mass over all overlapping pieces.
        # This is a conservative score, not a calibrated probability or boundary confidence.
        e["confidence"]=float(min((probs[i,bi]+probs[i,ii] for i in ids),default=0.))
    return spans

def project(pred):
    # Old benchmarks evaluate only the operational target, not the previous destination.
    if pred["action"]!="REPLACE_DESTINATION": return dict(pred)
    return dict(pred,entities=[e for e in pred["entities"] if e["role"]!="PREVIOUS_PLACE"])

def keys(pred):
    return {(e["role"],e["start"],e["end"]) for e in pred["entities"]}

def numeric_reason(text,pred):
    act=pred["action"]
    if act not in SERVICES and act not in ("MOVE_UP","MOVE_DOWN","REMOVE_STOP"): return None
    if act=="REMOVE_STOP" and any(e["role"]=="STOP_NAME" for e in pred["entities"]): return None
    if WORD_NEG.search(text): return "negative_word"
    for m in NUM.finditer(text):
        literal=m.group()
        if literal.startswith(("-","−")): return "negative_number"
        if "," in literal or "." in literal: return "unsupported_decimal"
        # Every numeric literal in these commands must be accounted for by a numeric span.
        es=[e for e in pred["entities"] if e["role"] in NUMERIC_ROLES and e["start"]<=m.start() and e["end"]>=m.end()]
        if len(es)!=1: return "unaccounted_number"
        value=int(literal)
        role=es[0]["role"]
        if value<=0: return "nonpositive_number"
        # Explicit experimental envelope; not an Android routing limit.
        max_value=360 if role in ("STOP_TIME","MAX_EXTRA_TIME") else 300 if role in ("STOP_DISTANCE","MAX_EXTRA_DISTANCE") else 99
        if value>max_value: return "number_outside_experimental_range"
    return None

def reason(text,pred):
    act=pred["action"]; roles=[]; last=0
    for e in sorted(pred["entities"],key=lambda e:e["start"]):
        if not (last<=e["start"]<e["end"]<=len(text)) or text[e["start"]:e["end"]]!=e["text"]:
            return "invalid_span"
        last=e["end"]; roles.append(e["role"])
    if act=="REJECT": return None
    if act not in ROLE_MASK or not set(roles)<=ROLE_MASK[act]: return "incompatible_role"
    if len(roles)!=len(set(roles)): return "duplicate_role"
    if act in SERVICES and sum(r.startswith("STOP_") for r in roles)>1: return "multiple_stop_timing"
    if act in ("ADD_PLACE","REPLACE_DESTINATION") and roles.count("PLACE")!=1: return "target_cardinality"
    if act=="REMOVE_STOP" and len(roles)!=1: return "stop_reference"
    if act in ("MOVE_UP","MOVE_DOWN") and roles!=["STOP_NUMBER"]: return "stop_number"
    return numeric_reason(text,pred)

def semantic_confirmation(text,action):
    # Narrow conservative signals, never map a phrase to another action.
    # These are abstention / confirmation reasons, not a semantic parser.
    if action=="REJECT": return None
    if re.search(r"\b(?:forse|magari)\b",text,re.I): return "uncertain_request"
    if action in ("REMOVE_STOP","REMOVE_NEXT") and re.search(
            r"\b(?:deve|devono|dovrebbe|dovrebbero)\s+(?:restare|rimanere|continuare)\b|\b(?:va|vanno)\s+(?:mantenuta|mantenuto|mantenute|lasciata|lasciato)\b",text,re.I):
        return "preserve_stop_confirmation"
    if action in SERVICES and re.search(
            r"\b(?:sia\b.+\bsia|pi[uù]\s+un(?:a|['’])\s*(?:altr[ao]\s+)?(?:fermata\s+)?per|e\s+un(?:a|['’])\s*(?:seconda|altra)\b|due\s+(?:soste|fermate|posti))",text,re.I):
        return "multiple_request_confirmation"
    return None

def candidate(row,raw,conditioned):
    why=reason(row["text"],conditioned)
    if not why and conditioned["action"]!="REJECT":
        # Do not silently accept a changed operational interpretation after masking.
        # The previous-place annotation is also compared, not discarded at the guard.
        if keys(raw)!=keys(conditioned): why="raw_conditioned_disagreement"
        else: why=semantic_confirmation(row["text"],conditioned["action"])
    if why or conditioned["action"]=="REJECT":
        return dict(conditioned,action="REJECT",entities=[]),why
    return dict(conditioned),None

def joint(pred):
    return min([pred["confidence"]]+[e["confidence"] for e in pred["entities"]])

def choose_threshold(curve):
    """Validation-only recommendation; no threshold if risk/coverage gate is unmet."""
    feasible=[r for r in curve if r["risk"] is not None and r["risk"]<=.01
              and r["false_accept_reject"]==0 and (r["correct_valid_coverage"] or 0)>=.85]
    if not feasible:
        return None
    return max(feasible,key=lambda r:(r["correct_valid_coverage"],-r["risk"],r["threshold"]))

def threshold_result(curve,threshold):
    return next((r for r in curve if r["threshold"]==threshold),None)

def evaluate_extra(rows,raw,conditioned,historical):
    pairs=[candidate(r,p,c) for r,p,c in zip(rows,raw,conditioned)]
    guarded=[p for p,_ in pairs]; reasons=[why for _,why in pairs]
    projection=project if historical else lambda p:p
    rpred=[projection(p) for p in raw]; cpred=[projection(p) for p in conditioned]
    gpred=[projection(p) for p in guarded]
    # Joint score includes all semantic spans, including the previous destination.
    # Guard rejections are not accepted at any threshold.
    joint_pred=[dict(p,confidence=joint(c)) for p,c in zip(gpred,conditioned)]
    details=[dict(id=r["id"],text=r["text"],expected_action=r["action"],
        expected_entities=r["entities"],predicted=p,conditioned=c,guarded_prediction=g,
        guard_reason=w,joint_confidence=joint(c),full_exact=full_correct(r,rp))
        for r,p,c,g,w,rp in zip(rows,raw,conditioned,guarded,reasons,rpred)]
    from collections import Counter
    extra=dict(raw_confusion=confusion(rows,rpred),conditioned_confusion=confusion(rows,cpred),
        guarded_confusion=confusion(rows,gpred),guard_reasons=dict(Counter(x for x in reasons if x)),
        raw_thresholds=selective(rows,rpred),conditioned_thresholds=selective(rows,cpred),
        guarded_thresholds=selective(rows,gpred),joint_thresholds=selective(rows,joint_pred),
        historical_projection=historical,
        note="Historical suites omit PREVIOUS_PLACE; projected scores are operational, not strict semantic scores. Joint score is min(action, unmasked token role mass), uncalibrated. No automatic execution.")
    # Operational comparison on new suites: previous-place metadata remains part of
    # confidence and the structural guard, but is not part of the route target.
    if not historical:
        ops=[project(r) for r in rows]
        extra["operational_guarded_thresholds"]=selective(ops,[project(p) for p in guarded])
        extra["operational_joint_thresholds"]=selective(ops,[dict(project(p),confidence=joint(c))
            for p,c in zip(guarded,conditioned)])
    return rpred,cpred,gpred,details,extra

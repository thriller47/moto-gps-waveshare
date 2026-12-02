#!/usr/bin/env python3
"""Retrospective structural-tag audit, never changes saved model predictions."""
from copy import deepcopy
from collections import Counter
import json
from pathlib import Path
import sys

def exact(row,p):
    def spans(es):
        return {(e["role"],e["start"],e["end"]) for e in es}
    return set(row["tags"])==set(p["tags"]) and spans(row["entities"])==spans(p["entities"]+p["rejected"])

def candidate(prediction):
    p=deepcopy(prediction)
    tags=set(p["tags"])
    roles=[e["role"] for e in p["entities"]]
    category=any(t.startswith("POI_") for t in tags)
    rules=[]
    def remove(tag,rule):
        if tag in tags:
            tags.remove(tag)
            rules.append(rule)
    if "NEARBY_SERVICE" in tags and category and not roles:
        remove("SERVICE_ALONG_ROUTE","nearby_without_route")
    if "POINT_TO_POINT" in tags and category and "SERVICE_ALONG_ROUTE" in tags and roles.count("STOP_LOCATION")==1:
        remove("MIDPOINT","explicit_stop_anchor")
    if "POINT_TO_POINT" in tags and "AVOID_BAD_WEATHER" in tags and not category and roles.count("DESTINATION")==1 and "STOP_LOCATION" not in roles:
        remove("SERVICE_ALONG_ROUTE","weather_without_service")
    if rules:
        p["tags"]=sorted(tags)
        p["requires_confirmation"]=True
        p["issues"]=list(dict.fromkeys(p["issues"]+["semantic_candidate_review"]))
    return p,rules

def report(path):
    d=json.loads(path.read_text(encoding="utf-8"))
    rules=Counter()
    before=after=changed=repaired=regressed=0
    for case in d["cases"]:
        expected=case["expected"]
        original=case["corrected"]
        proposal,actions=candidate(original)
        a,b=exact(expected,original),exact(expected,proposal)
        before+=a; after+=b
        changed+=bool(actions)
        repaired+=not a and b
        regressed+=a and not b
        rules.update(actions)
    n=len(d["cases"])
    return dict(suite=d["suite"],normalized_input=d["normalized_input"],
                checkpoint_sha256=d["checkpoint_sha256"],count=n,
                baseline_exact=before/n,simulated_exact=after/n,
                changed=changed,repaired=repaired,regressed=regressed,
                rule_counts=dict(rules),note="Retrospective only; review retained, no automatic execution.")

if __name__=="__main__":
    paths=sorted(Path(sys.argv[1]).rglob("*_report.json"))
    if not paths:
        print(json.dumps({"warning":"No existing reports","directory":sys.argv[1]}))
    for path in paths:
        print(json.dumps(report(path),ensure_ascii=False),flush=True)

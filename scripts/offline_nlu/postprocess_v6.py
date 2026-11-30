"""Conservative, opt-in post-processing; never uses gold annotations."""
from copy import deepcopy
import re

PREFIX = re.compile(r"\s*in\s+ordine\s*:?\s*", re.I)
SEPARATOR = re.compile(r"[\s,;]+")
FINAL = re.compile(r"[\s,;]+(?:ultima\s+fermata|destinazione\s+finale|arrivo\s+a)\s+", re.I)
SUFFIX = re.compile(r"[\s.!?;:,…]*")
EDGE = " \t\r\n.,;:!?…"

def postprocess(text, prediction):
    p = deepcopy(prediction)
    changes = []
    for group in ("entities", "rejected"):
        for ent in p[group]:
            a,b = ent["start"],ent["end"]
            if not (0 <= a < b <= len(text)) or text[a:b] != ent["text"]:
                raise ValueError("Invalid prediction offsets")
            left,right = a,b
            while left < right and text[left] in EDGE:
                left += 1
            while right > left and text[right-1] in EDGE:
                right -= 1
            if ent["role"] != "DURATION" and left < right and (left,right) != (a,b):
                changes.append(dict(rule="trim_edges",role=ent["role"],before=[a,b],after=[left,right]))
                ent.update(start=left,end=right,text=text[left:right])
    tags=set(p["tags"])
    spans=sorted(p["entities"],key=lambda e:e["start"])
    # No generic positional fallback. Explicit full-list syntax only.
    if ("POINT_TO_POINT" in tags
        and not tags.intersection({"NO_ACTION","NEARBY_SERVICE","SERVICE_ALONG_ROUTE","MIDPOINT"})
        and not any(t.startswith("POI_") for t in tags)
        and p["issues"]==["destination_count"] and not p["rejected"]
        and len(spans)>=2 and all(e["role"]=="WAYPOINT" for e in spans)
        and PREFIX.fullmatch(text[:spans[0]["start"]])
        and all(SEPARATOR.fullmatch(text[a["end"]:b["start"]]) for a,b in zip(spans[:-2],spans[1:-1]))
        and FINAL.fullmatch(text[spans[-2]["end"]:spans[-1]["start"]])
        and SUFFIX.fullmatch(text[spans[-1]["end"]:])):
        last=spans[-1]
        changes.append(dict(rule="explicit_ordered_final_destination",before="WAYPOINT",after="DESTINATION",span=[last["start"],last["end"]]))
        last["role"]="DESTINATION"
        # Structural repair is not proof of correct entity segmentation.
        p["issues"]=["postprocess_destination_review"]
        p["requires_confirmation"]=True
    return p,changes

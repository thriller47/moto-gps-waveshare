"""V8e: exact stop-index normalization and conservative scope-aware abstention."""
import re
from collections import Counter
import evaluate_context_v8d as d
from evaluate_context_v8c import decode, project, keys, choose_threshold, threshold_result
from evaluate_context_v8b import confusion, selective, full_correct
from context_numbers_v8e import core, parse, marker_only

MOVE={"MOVE_UP","MOVE_DOWN"}
INDEX_ACTIONS=MOVE|{"REMOVE_STOP"}
EDIT_ACTIONS=INDEX_ACTIONS|{"REMOVE_NEXT","ADD_PLACE","REPLACE_DESTINATION"}
NOUN=r"(?:tapp[ae]|fermat[ae]|sost[ae])"
PREFIX=r"(?:numero|num\.?|n(?:[.°º])?)"
BEFORE=re.compile(r"\b"+NOUN+r"(?:\s+"+PREFIX+r")?\s*$",re.I)
AFTER=re.compile(r"^\s+(?:(?:delle|dalla|dalle|tra le|fra le|della)\s+)?"+NOUN+r"\b",re.I)
NOUN_BEFORE=re.compile(r"\b"+NOUN+r"\s*$",re.I)
BARE_PLACE={"a","ad","da","di","in","su","per","con","al","alla","alle","dal","dalla","nel","nella",
            "verso","il","lo","la","le","un","una","come","e","o","ma"}
DISPLACEMENT=re.compile(r"\bdi\s+([0-9]+|[a-zàèéìòù]+)\s+(?:post[oi]|posizion[ei]|righ[ae])\b",re.I)

def normalize_reference(text,pred):
    """Only trim explicit numeric markers. Never invent, choose, or change an index."""
    action=pred["action"]
    if action not in INDEX_ACTIONS:
        return dict(pred),None,[]
    entities=pred["entities"]
    numeric=[e for e in entities if e["role"]=="STOP_NUMBER"]
    if not numeric: return dict(pred),None,[]
    for e in numeric:
        if not (0<=e["start"]<e["end"]<=len(text)) or text[e["start"]:e["end"]]!=e["text"]:
            return dict(pred),"invalid_number_span",[]
    values=[]; markers=[]
    for e in numeric:
        v=core(e["text"])
        if v is not None: values.append((e,v))
        elif marker_only(e["text"]): markers.append(e)
        else: return dict(pred),"unparseable_stop_number",[]
    if len(values)!=1 or len(markers)>1:
        return dict(pred),"ambiguous_or_missing_stop_number",[]
    e,(index,lo,hi)=values[0]
    start,end=e["start"]+lo,e["start"]+hi
    notes=[]
    if lo or hi!=len(e["text"]):
        if not NOUN_BEFORE.search(text[:e["start"]]):
            return dict(pred),"unanchored_number_marker",[]
        notes.append("trim_attached_number_marker")
    if markers:
        m=markers[0]
        if (m["end"]>e["start"] or not re.fullmatch(r"[\s.°º]*",text[m["end"]:e["start"]])
            or not NOUN_BEFORE.search(text[:m["start"]]) or lo):
            return dict(pred),"unattached_number_marker",[]
        notes.append("remove_adjacent_number_marker")
    before=text[:start]
    after=text[end:]
    if not (BEFORE.search(before) or AFTER.match(after)):
        return dict(pred),"unanchored_stop_number",[]
    corrected=dict(e,start=start,end=end,text=text[start:end],
        confidence=min([e["confidence"]]+[m["confidence"] for m in markers]))
    rest=[x for x in entities if x["role"]!="STOP_NUMBER"]
    result=dict(pred,entities=sorted(rest+[corrected],key=lambda x:x["start"]),stop_index=index)
    return result,None,notes

def reason(text,pred):
    act=pred["action"]
    checked_text=text
    if act in MOVE:
        displacements=list(DISPLACEMENT.finditer(text))
        if len(displacements)>1: return "ambiguous_displacement"
        for m in displacements:
            literal=m[1]
            n=1 if literal.casefold() in ("un","una") else parse(literal)
            if n!=1: return "unsupported_move_displacement"
            lo,hi=m.span(1)
            if any(e["start"]<hi and e["end"]>lo for e in pred["entities"]):
                return "displacement_misidentified_as_target"
            # One-position movement is part of the action, not the stop index.
            # Mask only the proven displacement digit for the inherited numeric check.
            if literal.isdigit():
                checked_text=checked_text[:lo]+" "*(hi-lo)+checked_text[hi:]
    why=d.reason(checked_text,pred)
    if why: return why
    for e in pred["entities"]:
        if e["role"] in ("PLACE","PREVIOUS_PLACE") and d.normalize(e["text"]) in BARE_PLACE:
            return "bare_function_word_place"
        if e["role"]=="STOP_NUMBER" and parse(e["text"]) is None:
            return "unparseable_stop_number"
        if act=="REMOVE_STOP" and e["role"]=="STOP_NAME" and parse(e["text"]) is not None:
            return "ambiguous_stop_name_or_number"
    return None

# These rules abstain on explicit preservation unless a separate positive edit
# demonstrably concerns a different itinerary element. They do not relabel an action.
PRESERVE=re.compile(
    r"\b(?:mantieni|manteniamo|mantenete|conserva|conserviamo|tieni|teniamo|tienilo|tienila)\b"
    r"|\b(?:lascia|lasciamo|lascialo|lasciala)\b(?!\s+(?:perdere|stare))"
    r"|\bnon\s+(?:(?:voglio|vogliamo|devi|deve|debbiamo)\s+)?(?:cambiare|modificare|toccare|sostituire)\b"
    r"|\bnon\s+cambiar(?:lo|la|li|le)\b|\bnon\s+toccar(?:lo|la|li|le)\b"
    r"|\bsenza\s+(?:cambiare|modificare|sostituire|scegliere)\b"
    r"|\b(?:resta|restano|rimane|rimangono)\s+(?:invariat[oaie]|quell[oaie]|nel|nella|tra|fra|al)\b"
    r"|\b(?:deve|devono|dovrebbe|dovrebbero)\s+(?:restare|rimanere|continuare)\b"
    r"|\b(?:va|vanno|deve|devono)\s+(?:essere\s+)?(?:mantenut[oaie]|conservat[oaie]|lasciat[oaie])\b",re.I)
DEST_OBJECT=re.compile(r"\b(?:meta|destinazione|arrivo|punto\s+finale|punto\s+d.arrivo)\b",re.I)
STOP_OBJECT=re.compile(r"\b(?:tapp[ae]|fermat[ae]|sost[ae]|resto\s+dell.itinerario)\b",re.I)
EDIT_CUES={
 "ADD_PLACE":r"aggiungi|aggiungiamo|inserisci|inseriamo|metti|mettiamo|fammi\s+fare\s+una\s+(?:tappa|fermata)|fai\s+una\s+(?:tappa|fermata)|facciamo\s+una\s+(?:tappa|fermata)|passiamo\s+anche|vorrei\s+(?:aggiungere|fare\s+una\s+tappa)",
 "REPLACE_DESTINATION":r"cambia|cambiamo|cambiala|cambialo|sostituisci|sostituiscilo|imposta|scegli|metti|fissa|sposta\s+l.arrivo|(?:il\s+punto\s+finale|la\s+meta|il\s+punto\s+d.arrivo)\s+(?:diventa|sarà|è)",
 "REMOVE_STOP":r"togli|rimuovi|elimina|cancella|escludi|leviamo|cancelliamo",
 "REMOVE_NEXT":r"salta|saltala|saltiamo|ometti|tralascia|evita|prosegui\s+senza|continua\s+senza",
 "MOVE_UP":r"anticipa|anticipiamo|sposta|alza|porta|fai\s+salire|fai\s+risalire",
 "MOVE_DOWN":r"posticipa|posticipiamo|sposta|abbassa|porta|fai\s+scendere"}
CUES={a:re.compile(r"\b(?:"+p+r")\b",re.I) for a,p in EDIT_CUES.items()}
DENIED_CUE=re.compile(r"\b(?:non|senza)\s+(?:(?:voglio|vogliamo|devi|deve|far|fare)\s+)?$",re.I)
CLAUSE_BOUNDARY=re.compile(
    r"[,;!?]+|\b(?:ma|però|mentre|e\s+poi|poi)\b|\be\s+(?=(?:aggiungi|aggiungiamo|inserisci|metti|cambia|sostituisci|imposta|scegli|salta|togli|rimuovi|anticipa|posticipa|sposta|mantieni|conserva|tieni|lascia|non)\b)",re.I)

def positive_edit_clause(text,pred):
    """Return a demonstrably separate positive clause, or None."""
    act=pred["action"]
    if act not in CUES: return None
    target_roles={"PLACE"} if act in ("ADD_PLACE","REPLACE_DESTINATION") else {"STOP_NUMBER","STOP_NAME"}
    targets=[e for e in pred["entities"] if e["role"] in target_roles]
    if act!="REMOVE_NEXT" and len(targets)!=1: return None
    required=STOP_OBJECT if act=="REPLACE_DESTINATION" else DEST_OBJECT
    boundaries=list(CLAUSE_BOUNDARY.finditer(text))
    for m in CUES[act].finditer(text):
        left=max([0]+[x.end() for x in boundaries if x.end()<=m.start()])
        right=min([len(text)]+[x.start() for x in boundaries if x.start()>=m.end()])
        if DENIED_CUE.search(text[left:m.start()]):
            continue
        # STT can remove punctuation between preservation and imperative.
        before=text[left:m.start()]
        if PRESERVE.search(before):
            left=m.start()
        if targets:
            e=targets[0]
            if not (left<=e["start"]<e["end"]<=right):
                continue
        clause=text[left:right]
        if PRESERVE.search(clause):
            continue
        rest=text[:left]+" "+text[right:]
        if not PRESERVE.search(rest) or not required.search(rest):
            continue
        # Avoid allowing a same-scope denial merely because some other noun
        # happens to occur in the preservation segment.
        if act=="REPLACE_DESTINATION" and DEST_OBJECT.search(rest):
            continue
        if act=="ADD_PLACE" and re.search(r"\bnon\s+(?:aggiungere|inserire|mettere)\b",rest,re.I):
            continue
        return clause.strip()
    return None

# Explicit compound edits are unsupported. This is intentionally narrower than
# a general language parser: require two positive edit verbs separated by a
# clause connector; preservation itself is not a second edit.
COMPOUND_VERB=re.compile(
    r"\b(?:aggiungi|aggiungiamo|inserisci|inseriamo|cambia|cambiamo|sostituisci|"
    r"rimuovi|rimuoviamo|togli|togliamo|cancella|cancelliamo|elimina|eliminiamo|"
    r"anticipa|anticipiamo|posticipa|posticipiamo|sposta|spostiamo|salta|saltiamo)\b",re.I)
COMPOUND_LINK=re.compile(r"\b(?:e|poi|quindi)\b|;",re.I)
ADD_DENIAL=re.compile(r"\bnon\s+(?:(?:voglio|vogliamo|devi|deve)\s+)?(?:aggiungere|inserire|mettere)\b",re.I)

def compound_edit(text):
    positive=[]
    for m in COMPOUND_VERB.finditer(text):
        if not DENIED_CUE.search(text[:m.start()]):
            positive.append(m)
    return any(COMPOUND_LINK.search(text[a.end():b.start()]) for a,b in zip(positive,positive[1:]))

def semantic_confirmation(text,pred):
    act=pred["action"]
    if act=="REJECT": return None
    if act in EDIT_ACTIONS and compound_edit(text):
        return "multiple_edit_confirmation"
    if act=="ADD_PLACE" and ADD_DENIAL.search(text):
        return "denied_add_confirmation"
    if act not in EDIT_ACTIONS and re.search(r"\bdue\s+(?:tapp[ae]|sost[ae]|fermat[ae])\b",text,re.I):
        return "multiple_request_confirmation"
    existing=d.semantic_confirmation(text,act)
    if existing and existing not in ("preserve_stop_confirmation","denied_move_confirmation"):
        return existing
    preserve=PRESERVE.search(text)
    if act in ("ADD_PLACE","REPLACE_DESTINATION") and preserve:
        if positive_edit_clause(text,pred) is None:
            return "preserve_or_change_scope_confirmation"
        return existing
    if existing in ("preserve_stop_confirmation","denied_move_confirmation"):
        clause=positive_edit_clause(text,pred)
        if clause is not None:
            return d.semantic_confirmation(clause,act)
    return existing

def normalize_pair(row,raw,conditioned):
    raw_n,why1,notes1=normalize_reference(row["text"],raw)
    cond_n,why2,notes2=normalize_reference(row["text"],conditioned)
    return raw_n,cond_n,why1 or why2,dict(raw=notes1,conditioned=notes2)

def candidate(row,raw,conditioned):
    raw_n,cond_n,why,notes=normalize_pair(row,raw,conditioned)
    if not why: why=reason(row["text"],cond_n)
    if not why and cond_n["action"]!="REJECT":
        if keys(raw_n)!=keys(cond_n): why="raw_conditioned_disagreement"
        elif raw_n.get("stop_index")!=cond_n.get("stop_index"): why="stop_index_disagreement"
        else: why=semantic_confirmation(row["text"],cond_n)
    if why or cond_n["action"]=="REJECT":
        # No executable index on an abstention.
        blocked=dict(cond_n,action="REJECT",entities=[])
        blocked.pop("stop_index",None)
        return blocked,why
    return cond_n,None

def joint_pair(raw,conditioned):
    # Discarded marker confidence must not increase acceptance confidence.
    return min(d.joint(raw),d.joint(conditioned))

def evaluate_extra(rows,raw,conditioned,historical):
    normalized=[normalize_pair(r,p,c) for r,p,c in zip(rows,raw,conditioned)]
    pairs=[candidate(r,p,c) for r,p,c in zip(rows,raw,conditioned)]
    guarded=[p for p,_ in pairs]; reasons=[why for _,why in pairs]
    projection=project if historical else lambda p:p
    rpred=[projection(p) for p in raw]; cpred=[projection(p) for p in conditioned]
    gpred=[projection(p) for p in guarded]
    joint_pred=[dict(g,confidence=joint_pair(p,c)) for g,p,c in zip(gpred,raw,conditioned)]
    details=[dict(id=r["id"],text=r["text"],expected_action=r["action"],expected_entities=r["entities"],
        predicted=p,conditioned=c,normalized_raw=n[0],normalized_conditioned=n[1],
        normalization_notes=n[3],normalization_error=n[2],guarded_prediction=g,guard_reason=w,
        joint_confidence=joint_pair(p,c),full_exact=full_correct(r,rp))
        for r,p,c,g,w,rp,n in zip(rows,raw,conditioned,guarded,reasons,rpred,normalized)]
    extra=dict(raw_confusion=confusion(rows,rpred),conditioned_confusion=confusion(rows,cpred),
        guarded_confusion=confusion(rows,gpred),guard_reasons=dict(Counter(x for x in reasons if x)),
        normalization_counts=dict(Counter(note for n in normalized for note in n[3]["conditioned"])),
        normalization_errors=dict(Counter(n[2] for n in normalized if n[2])),
        raw_thresholds=selective(rows,rpred),conditioned_thresholds=selective(rows,cpred),
        guarded_thresholds=selective(rows,gpred),joint_thresholds=selective(rows,joint_pred),
        historical_projection=historical,
        note="Exact marker normalization only; no inferred index or relabelled action. Joint score is min of raw and conditioned scores. No route execution.")
    if not historical:
        ops=[project(r) for r in rows]
        extra["operational_guarded_thresholds"]=selective(ops,[project(p) for p in guarded])
        extra["operational_joint_thresholds"]=selective(ops,[dict(project(g),confidence=joint_pair(p,c))
            for g,p,c in zip(guarded,raw,conditioned)])
    return rpred,cpred,gpred,details,extra

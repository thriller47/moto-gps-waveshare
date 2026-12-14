"""V8d conservative abstention checks, reusing V8c decoder and calibration."""
import re
import unicodedata
from generate_dataset_v8 import NUM
from evaluate_context_v8c import decode, project, reason as base_reason, semantic_confirmation as base_confirmation
from evaluate_context_v8c import keys, joint, choose_threshold, threshold_result
from evaluate_context_v8b import confusion, selective, full_correct
from collections import Counter

MOVE={"MOVE_UP","MOVE_DOWN"}
STOP_EDIT=MOVE|{"REMOVE_STOP","REMOVE_NEXT"}
def normalize(text):
    return " ".join(re.sub(r"[^\w\s]"," ",unicodedata.normalize("NFC",text.casefold())).split())
NUM_WORDS={normalize(x) for x in NUM}

KEEP=re.compile(r"\b(?:mantieni|manteniamo|conserva|conserviamo)\b|\b(?:rimane|rimangono|resta|restano)\s+(?:nella|nello|nelle|nel|tra|fra|in|una|un|dove|al|allo|esattamente|invariat[oaie])\b|\b(?:deve|devono|dovrebbe|dovrebbero)\s+(?:restare|rimanere|continuare)\b|\b(?:va|vanno)\s+(?:mantenut[oaie]|conservat[oaie]|lasciat[oaie])\b|\b(?:non\s+(?:deve\s+|va\s+)?(?:essere\s+)?(?:modificat[oaie]|spostat[oaie]|cancellat[oaie]|rimoss[oaie]))\b",re.I)
NEGATED_KEEP=re.compile(r"\bnon\s+(?:(?:voglio|vogliamo|deve|devono|dovrebbe|dovrebbero|va|vanno)\s+)?(?:restare|rimanere|continuare|conservare|conserviamo|mantenere|manteniamo|tenere|teniamo)\b",re.I)
INFO=re.compile(r"\b(?:informazion[ei]|notizie|descrizione turistica)\s+(?:su|sulla|sul|della|di)\b|\b(?:raccontami|parlami|quanto dista|che tempo fa|che cosa c e da vedere)\b",re.I)
DIRECT=re.compile(r"\b(?:portami\s+direttamente|guidami\s+direttamente|naviga\s+direttamente|conducimi\s+direttamente|avvia\s+(?:una\s+)?(?:nuova\s+)?navigazione|nuovo\s+(?:percorso|itinerario)|nuova\s+navigazione)\b",re.I)
UP=re.compile(r"\b(?:salire|risalire|salga|risalga|solleva|sollevare|alza|alzare|anticipa|anticipare|anticipiamo)\b|\b(?:pi[uù] in alto|verso l alto|subito sopra)\b",re.I)
DOWN=re.compile(r"\b(?:scendere|scenda|abbassa|abbassare|posticipa|posticipare|posticipiamo)\b|\b(?:pi[uù] in basso|verso il basso|subito sotto)\b",re.I)
DENY_MOVE=re.compile(r"\bnon\s+(?:far\s+|fare\s+|voglio\s+|deve\s+|devi\s+)?(?:spostare|anticipare|posticipare|alzare|abbassare|sollevare|salire|scendere|cambiare)\b",re.I)
# Deliberately narrow contrast constructions; if a second target appears but the
# model did not extract it, abstain instead of guessing. Do not blanket-ban "ora".
PREVIOUS_CUE=re.compile(r"\b(?:anzich[eé]|invece\s+che|piuttosto\s+che)\s+(?:a|ad|in)\s+\S|\b(?:e\s+)?non\s+(?:pi[uù]\s+)?quello\s+previsto\s+a\s+\S",re.I)

def reason(text,pred):
    why=base_reason(text,pred)
    if why: return why
    act=pred["action"]
    if act=="REMOVE_STOP":
        for e in pred["entities"]:
            if e["role"]=="STOP_NAME" and normalize(e["text"]) in NUM_WORDS:
                return "ambiguous_stop_name_or_number"
    if act=="REPLACE_DESTINATION" and PREVIOUS_CUE.search(text) and not any(
            e["role"]=="PREVIOUS_PLACE" for e in pred["entities"]):
        return "missing_previous_place_confirmation"
    return None

def semantic_confirmation(text,act):
    s=normalize(text)
    why=base_confirmation(text,act)
    if why and not (why=="preserve_stop_confirmation" and act in STOP_EDIT):
        return why
    if act in STOP_EDIT and not NEGATED_KEEP.search(s) and KEEP.search(s):
        return "preserve_stop_confirmation"
    if act in MOVE:
        if DENY_MOVE.search(s): return "denied_move_confirmation"
        up,down=bool(UP.search(s)),bool(DOWN.search(s))
        if up and down: return "ambiguous_move_direction"
        if (up and act=="MOVE_DOWN") or (down and act=="MOVE_UP"):
            return "move_direction_disagreement"
    if act=="ADD_PLACE" and (INFO.search(s) or DIRECT.search(s)):
        return "contextual_vs_informational_or_direct"
    return None

def candidate(row,raw,conditioned):
    why=reason(row["text"],conditioned)
    if not why and conditioned["action"]!="REJECT":
        if keys(raw)!=keys(conditioned): why="raw_conditioned_disagreement"
        else: why=semantic_confirmation(row["text"],conditioned["action"])
    if why or conditioned["action"]=="REJECT":
        return dict(conditioned,action="REJECT",entities=[]),why
    return dict(conditioned),None

def evaluate_extra(rows,raw,conditioned,historical):
    pairs=[candidate(r,p,c) for r,p,c in zip(rows,raw,conditioned)]
    guarded=[p for p,_ in pairs]; reasons=[why for _,why in pairs]
    projection=project if historical else lambda p:p
    rpred=[projection(p) for p in raw]; cpred=[projection(p) for p in conditioned]
    gpred=[projection(p) for p in guarded]
    joint_pred=[dict(p,confidence=joint(c)) for p,c in zip(gpred,conditioned)]
    details=[dict(id=r["id"],text=r["text"],expected_action=r["action"],
        expected_entities=r["entities"],predicted=p,conditioned=c,guarded_prediction=g,
        guard_reason=w,joint_confidence=joint(c),full_exact=full_correct(r,rp))
        for r,p,c,g,w,rp in zip(rows,raw,conditioned,guarded,reasons,rpred)]
    extra=dict(raw_confusion=confusion(rows,rpred),conditioned_confusion=confusion(rows,cpred),
        guarded_confusion=confusion(rows,gpred),guard_reasons=dict(Counter(x for x in reasons if x)),
        raw_thresholds=selective(rows,rpred),conditioned_thresholds=selective(rows,cpred),
        guarded_thresholds=selective(rows,gpred),joint_thresholds=selective(rows,joint_pred),
        historical_projection=historical,
        note="Abstention only; no heuristic relabel or auto-execution. Joint scores are uncalibrated. Only V8a/V8b references omit PREVIOUS_PLACE.")
    if not historical:
        ops=[project(r) for r in rows]
        extra["operational_guarded_thresholds"]=selective(ops,[project(p) for p in guarded])
        extra["operational_joint_thresholds"]=selective(ops,[dict(project(p),confidence=joint(c)) for p,c in zip(guarded,conditioned)])
    return rpred,cpred,gpred,details,extra

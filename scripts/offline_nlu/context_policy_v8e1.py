"""V8e.1 post-inference policy. Does not change weights, actions or entity offsets."""
import re

SERVICES={"STOP_COFFEE","STOP_FUEL","STOP_FOOD","STOP_VIEWPOINT"}
MOVE={"MOVE_UP","MOVE_DOWN"}
STOP_EDIT=MOVE|{"REMOVE_STOP","REMOVE_NEXT"}
FLAGS=re.I
TIME_UNIT=r"(?:minut[oi]|or[ae])"
DIST_UNIT=r"(?:km|chilometr[oi]|kilometr[oi])"
UNIT=re.compile(r"\b(?:"+TIME_UNIT+"|"+DIST_UNIT+r")\b",FLAGS)
HOUR_CONTEXT=re.compile(r"(?:\b(?:[0-9]+|un|una|due|tre|quattro|cinque|sei|sette|otto|nove|dieci)\s*['’]?\s*|\bmezz['’\s]+|\bquarto\s+d['’\s]+)$",FLAGS)
TIME_END=re.compile(r"(?:\bminut[oi]|\bor[ae]|mezz['’\s]?ora|un['’\s]?ora(?:\s+e\s+mezza)?)$",FLAGS)
DIST_END=re.compile(r"\b"+DIST_UNIT+r"$",FLAGS)
TIME_ROLES={"STOP_TIME","MAX_EXTRA_TIME"}
DIST_ROLES={"STOP_DISTANCE","MAX_EXTRA_DISTANCE"}
KEEP_POSITION=re.compile(r"\b(?:lascia|lasciamo|lasciala|lascialo|tieni|teniamo)\b[^,;.!?]*\b(?:nella\s+(?:sua|stessa|attuale)\s+posizione|al\s+suo\s+posto|dov['’ ]è|dove\s+si\s+trova)\b",FLAGS)
KEEP_NEXT=re.compile(r"\b(?:voglio|vogliamo|vorrei|desidero)\s+(?:ancora|comunque)\s+(?:passare|fermar(?:mi|ci)|sostare|arrivare)\b[^,;.!?]*\b(?:prossim[ao]|seguente|imminente)\s+(?:tappa|fermata|sosta|punto)\b",FLAGS)
KEEP_DEST=re.compile(r"\b(?:continuiamo|continua|continuare)\s+ad\s+avere\b[^,;.!?]*\bcome\s+(?:arrivo|meta|destinazione)\b",FLAGS)
DENY_DEST=re.compile(r"\bnon\s+(?:(?:voglio|vogliamo|devi|deve)\s+)?(?:impostare|scegliere|sostituire|cambiare|modificare)\b",FLAGS)
CANCEL_SERVICE=re.compile(r"\b(?:accantona|accantoniamo|annulla|annulliamo|abbandona|abbandoniamo|dimentica|dimentichiamo)\s+(?:l['’ ](?:idea|ipotesi)|il\s+progetto|la\s+proposta)\b",FLAGS)
# Recovery requires an explicit positive construction, not just absence of a deny word.
REMAINING_SKIP=re.compile(r"\b(?:rinunciamo|rinuncia)\s+alla\s+prima\s+(?:tappa|fermata|sosta)\s+che\s+resta\s+(?:in\s+programma|da\s+(?:fare|raggiungere|visitare))\b[.!?\s]*$",FLAGS)
REPLACE_LINK=re.compile(r"^\s+lascia\s+il\s+posto\s+a\s+$",FLAGS)
ADD_WISH=re.compile(r"\b(?:mi\s+piacerebbe|mi\s+farebbe\s+piacere|vorrei)\s+fare\s+una\s+(?:tappa|fermata|sosta)\s+(?:a|ad|in|da)\s*$",FLAGS)
KEEP_ARRIVAL=re.compile(r"\b(?:non\s+(?:toccare|cambiare|modificare)\s+(?:l['’ ]arrivo|la\s+meta|la\s+destinazione)|mantieni\s+(?:l['’ ]arrivo|la\s+meta|la\s+destinazione))\s*[,;]?\s*$",FLAGS)
UNCERTAIN=re.compile(r"\b(?:forse|magari|non|senza|oppure|anzi|ma|però)\b",FLAGS)

def same(a,b):
    return a['action']==b['action'] and {(e['role'],e['start'],e['end']) for e in a['entities']}=={(e['role'],e['start'],e['end']) for e in b['entities']}

def unit_reason(text,pred):
    if pred['action'] not in SERVICES: return None
    for e in pred['entities']:
        v=e['text'].strip()
        if e['role'] in TIME_ROLES and not TIME_END.search(v): return 'missing_time_unit'
        if e['role'] in DIST_ROLES and not DIST_END.search(v): return 'missing_distance_unit'
    # Also catch a unit in the utterance that no compatible span covers.
    for m in UNIT.finditer(text):
        # "ora" can be an adverb, not a time unit ("cerca ora un bar").
        if m.group().casefold()=="ora" and not HOUR_CONTEXT.search(text[:m.start()]):
            continue
        roles=DIST_ROLES if DIST_END.fullmatch(m.group()) else TIME_ROLES
        if not any(e['role'] in roles and e['start']<=m.start() and e['end']>=m.end() for e in pred['entities']):
            return 'unaccounted_parameter_unit'
    return None

def recovery(text,pred,why):
    act=pred['action']; es=pred['entities']
    if why=='preserve_stop_confirmation' and act=='REMOVE_NEXT' and not es:
        m=REMAINING_SKIP.search(text)
        if m and not UNCERTAIN.search(text[:m.start()]): return 'remaining_stop_not_preservation'
    if why=='preserve_or_change_scope_confirmation' and act=='REPLACE_DESTINATION':
        prev=[e for e in es if e['role']=='PREVIOUS_PLACE']; new=[e for e in es if e['role']=='PLACE']
        if len(prev)==len(new)==1 and len(es)==2:
            a,b=prev[0],new[0]
            if a['end']<=b['start'] and REPLACE_LINK.fullmatch(text[a['end']:b['start']]) and not UNCERTAIN.search(text[:a['start']]) and not text[b['end']:].strip(' .!?') and re.search(r'\b(?:destinazione|meta|arrivo)\b',text[:a['start']],FLAGS):
                return 'replace_idiom_not_preservation'
    if why=='preserve_or_change_scope_confirmation' and act=='ADD_PLACE' and len(es)==1 and es[0]['role']=='PLACE':
        e=es[0]; m=ADD_WISH.search(text[:e['start']])
        if m and KEEP_ARRIVAL.search(text[:m.start()]) and not text[e['end']:].strip(' .!?'):
            # No unrelated clauses before the preservation clause.
            k=KEEP_ARRIVAL.search(text[:m.start()])
            if not text[:k.start()].strip(): return 'separate_positive_add_wish'
    return None

def refine(text,raw,conditioned,base,why):
    """Use normalized V8e inputs and its actual decision. No expected labels."""
    act=conditioned['action']; note=None
    if base['action']=='REJECT':
        if not same(raw,conditioned): return base,why,note
        note=recovery(text,conditioned,why)
        if not note: return base,why,None
        result=dict(conditioned)
    else:
        result=dict(base)
    why_new=None
    if act in STOP_EDIT and KEEP_POSITION.search(text): why_new='explicit_keep_position'
    elif act=='REMOVE_NEXT' and KEEP_NEXT.search(text): why_new='explicit_keep_next'
    elif act=='REPLACE_DESTINATION' and (KEEP_DEST.search(text) or DENY_DEST.search(text)):
        # A denial of a different element (tappe) is not a denied destination.
        if KEEP_DEST.search(text) or re.search(r'\b(?:meta|arrivo|destinazione)\b',text,FLAGS) and not re.search(r'\bnon\s+(?:cambiare|modificare|toccare)\s+(?:le\s+tappe|le\s+fermate|le\s+soste)\b',text,FLAGS):
            why_new='explicit_keep_destination_or_deny_change'
    elif act in SERVICES and CANCEL_SERVICE.search(text): why_new='cancel_service_request'
    if not why_new: why_new=unit_reason(text,result)
    if why_new:
        blocked=dict(result,action='REJECT',entities=[]);blocked.pop('stop_index',None)
        return blocked,why_new,None
    return result,None,note

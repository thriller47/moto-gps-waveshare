"""Replay V8e saved predictions; no model, torch, or training needed."""
import argparse
import json
from pathlib import Path
from collections import Counter
from zipfile import ZipFile
from context_policy_v8e1 import refine, same

HISTORICAL={'v8a_validation','heldout','v8b_validation','v8b_blind','regression'}
SPLITS=('validation','blind','manual','v8a_validation','heldout','v8b_validation','v8b_blind','v8c_validation','v8c_blind','v8d_validation','v8d_blind','v8d_manual','regression')
CHECKPOINT='4d0a6ebc6b96c8f2c076bdc1c1fde445bc3ee635cda10dd3f863073bee7dba46'
DATASET='5deb01c71bc6f85dc9911ca762513bd6d628e352c77b13fc57c8ece0b1e4148e'
THRESHOLD=.8

def projected(p,s):
    return dict(p,entities=[e for e in p['entities'] if not (s in HISTORICAL and p['action']=='REPLACE_DESTINATION' and e['role']=='PREVIOUS_PLACE')])

def score(rows,key,s):
    n=Counter(total=len(rows),valid=sum(r['expected_action']!='REJECT' for r in rows))
    for r in rows:
        p=r[key]
        if p['action']=='REJECT' or r['joint_confidence']<THRESHOLD: continue
        n['accepted']+=1
        expected=dict(action=r['expected_action'],entities=r['expected_entities'])
        ok=same(expected,projected(p,s))
        n['correct']+=ok;n['wrong']+=not ok;n['false_accept']+=expected['action']=='REJECT'
    return dict(n)

def main():
    ap=argparse.ArgumentParser(description=__doc__);ap.add_argument('--source',type=Path,required=True);ap.add_argument('--out',type=Path,required=True);a=ap.parse_args()
    if a.out.exists(): raise ValueError('Output exists; choose a fresh directory')
    z=ZipFile(a.source) if a.source.is_file() else None
    def read(name): return json.loads(z.read(name) if z else (a.source/name).read_bytes())
    meta=read('metadata.json');cal=read('calibration.json')
    if meta['dataset_sha256']!=DATASET or cal['checkpoint_sha256']!=CHECKPOINT or cal['selected']['threshold']!=THRESHOLD: raise ValueError('Unexpected V8e run')
    result={}; changes=[]; wrong=[]; old_total=Counter();new_total=Counter(); all_rows={};ids=set()
    for s in SPLITS:
        rows=read(s+'_predictions.json');report=read(s+'_report.json')
        if report['checkpoint_sha256']!=CHECKPOINT or len(rows)!=report['count']: raise ValueError('Report mismatch '+s)
        for r in rows:
            if r['id'] in ids: raise ValueError('Duplicate ID')
            ids.add(r['id']); p,why,note=refine(r['text'],r['normalized_raw'],r['normalized_conditioned'],r['guarded_prediction'],r['guard_reason'])
            r.update(v8e1_prediction=p,v8e1_reason=why,v8e1_recovery=note)
            if not same(p,r['guarded_prediction']):
                changes.append(dict(split=s,id=r['id'],text=r['text'],old=r['guarded_prediction']['action'],new=p['action'],reason=why or note,confidence=r['joint_confidence']))
            if p['action']!='REJECT' and r['joint_confidence']>=THRESHOLD and not same(dict(action=r['expected_action'],entities=r['expected_entities']),projected(p,s)):
                wrong.append(dict(split=s,id=r['id'],text=r['text'],expected=r['expected_action'],predicted=p,confidence=r['joint_confidence']))
        old=score(rows,'guarded_prediction',s);new=score(rows,'v8e1_prediction',s)
        expected=read(s+'_diagnostics.json')['at_validation_threshold']
        if any(old.get(k,0)!=expected[v] for k,v in [('accepted','accepted'),('wrong','accepted_wrong'),('correct','correct_valid'),('false_accept','false_accept_reject')]): raise ValueError('Baseline mismatch '+s)
        result[s]=dict(old=old,new=new);old_total.update(old);new_total.update(new);all_rows[s]=rows
    if len(ids)!=5094: raise ValueError('Unexpected corpus size')
    a.out.mkdir(parents=True)
    summary=dict(policy='v8e.1',checkpoint_sha256=CHECKPOINT,dataset_sha256=DATASET,threshold=THRESHOLD,old=dict(old_total),new=dict(new_total),splits=result,changed=len(changes),note='Retrospective replay; not independent validation or ONNX parity. No retraining.')
    for name,obj in [('summary.json',summary),('changes.json',changes),('remaining_errors.json',wrong)]+[(s+'_predictions.json',r) for s,r in all_rows.items()]:
        (a.out/name).write_text(json.dumps(obj,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    if z:z.close()
    print(json.dumps(summary,ensure_ascii=False,indent=2))
if __name__=='__main__':main()

#!/usr/bin/env python3
"""Frozen B emissions export and isolated Kotlin pipeline evaluation. No navigation mutation."""
import argparse
import base64
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent
CHECKPOINT = '2768a0090913389c047438e0728509cf95df626613261eec31d3eadb1892d7b7'
VALIDATION = 'a255c864459ac489d7ea2a2deee557a4c719840095d39a09e0a782344cb9eb93'

def sha(data): return hashlib.sha256(data).hexdigest()
def b64(text): return base64.b64encode(text.encode()).decode()
def utf16(text, index): return len(text[:index].encode('utf-16-le'))//2

def cases(raw):
    result=[]
    for line in raw.splitlines():
        if not line or line.startswith('#'): continue
        group,expected,editable,completed,dest,pending,intent,spec,prefs=line.split('|')
        text=''; entities=[]; last=0
        for m in re.finditer(r'\[([A-Z_]+):([^\[\]]+)\]',spec):
            text+=spec[last:m.start()]; start=len(text); text+=m[2]
            entities.append(dict(role=m[1],start=start,end=len(text),text=m[2])); last=m.end()
        text+=spec[last:]
        if '[' in text or ']' in text or expected not in ('PREVIEW','CLARIFY','NO_ACTION') or editable not in ('0','1'):
            raise ValueError('Invalid scenario')
        known=prefs.split(',') if prefs else []
        if any(x[0] not in '+-' for x in known): raise ValueError('Invalid preferences')
        result.append(dict(id=f'scenario-{len(result)+1:03d}',text=text,intent=intent,entities=entities,
            preferences=[x[1:] for x in known if x[0]=='+'],preference_known=[x[1:] for x in known],
            entity_supervised=intent not in ('NO_ACTION','REJECT'),group=group,expected=expected,
            state=dict(editable=editable=='1',completed=int(completed),destination=dest,pending=pending.split(';') if pending else [])))
    if Counter(r['group'] for r in result)!=dict(normal=28,realistic_negative=8,state=8,robustness=4):
        raise ValueError('Scenario count mismatch')
    return result

def span_field(text, entities):
    return ';'.join(f"{e['role']}:{utf16(text,e['start'])}:{utf16(text,e['end'])}" for e in entities)

def fixture(row, pred, offsets, logits, path, labels):
    text=row['text']; state=row.get('state')
    f=[row['id'],b64(text),','.join(labels),';'.join(f'{utf16(text,a)}:{utf16(text,b)}' for a,b in offsets),
       ';'.join(','.join(map(str,r)) for r in logits),','.join(path),pred['intent'],','.join(pred['preferences']),span_field(text,pred['entities'])]
    f+=['1' if state['editable'] else '0',str(state['completed']),b64(state['destination']),','.join(map(b64,state['pending'])),
        row['intent'],','.join(row['preferences'] or []),span_field(text,row['entities']),row['expected']] if state else ['-','','','','','','','']
    if len(f)!=17 or any('\t' in x or '\n' in x for x in f): raise ValueError('Invalid fixture')
    return '\t'.join(f)

def linguistic_exact(row,pred):
    return (row['intent']==pred['intent'] and (not row['entity_supervised'] or row['entities']==pred['entities'])
        and set(row['preferences'] or [])==set(pred['preferences'])&set(row['preference_known']))

def export(work, out, threads):
    import torch
    from transformers import AutoConfig, AutoModel, AutoTokenizer
    from build_unified_v9 import load,require,key,INTENTS,PREFERENCES,ROLES
    from motonlu_v9 import UnifiedNLU,encode,collate,BIO
    from preflight_motonlu_v9 import architecture,file_hash,FILES,V72_CHECKPOINT
    from train_motonlu_v9 import INITIAL_HEAD_SHA
    from evaluate_v9 import decode_bio,metrics
    from v9_bio import viterbi
    torch.set_num_threads(threads)
    path=work/'train-v9d2-B'; meta=json.loads((path/'metadata.json').read_text()); report=json.loads((path/'training-report.json').read_text())
    require(report['metadata']==meta and meta['variant']=='B' and meta['source_checkpoint']==V72_CHECKPOINT
        and meta['initial_head_sha256']==INITIAL_HEAD_SHA and report['best_epoch']==3
        and meta['data_sha256']=={'train.jsonl':FILES['train.jsonl'][0],'validation.jsonl':VALIDATION}
        and file_hash(path/'best.pt')==report['best_checkpoint_sha256']==CHECKPOINT,'Frozen B provenance mismatch')
    val=load((work/'validation-v9d1'/'validation.jsonl').read_bytes(),VALIDATION)
    train=load((work/'pilot-v9b1'/'train.jsonl').read_bytes(),FILES['train.jsonl'][0])
    raw=(ROOT/'v9e3_cases.txt').read_bytes(); scenarios=cases(raw.decode())
    forbidden={key(r['text']) for r in train+val}
    overlaps=[r['id'] for r in scenarios if key(r['text']) in forbidden]
    require(len(val)==195 and len(train)==17729,'Unexpected frozen counts')
    require(all(r['intent'] in INTENTS and set(r['preference_known'])<=set(PREFERENCES) and all(e['role'] in ROLES for e in r['entities']) for r in scenarios),'Unknown scenario label')
    tok=AutoTokenizer.from_pretrained(path/'tokenizer',use_fast=True,local_files_only=True)
    enc=AutoModel.from_config(AutoConfig.from_pretrained(path/'encoder_config',local_files_only=True),attn_implementation='eager')
    require(tok.is_fast and architecture(enc,tok,[])==meta['architecture'],'Architecture mismatch')
    model=UnifiedNLU(enc); model.load_state_dict(torch.load(path/'best.pt',map_location='cpu',weights_only=True),strict=True); model.eval()
    lines=[]; records=[]
    with torch.inference_mode():
        for rows in (val,scenarios):
            for start in range(0,len(rows),8):
                chunk=rows[start:start+8]; data=[encode(r,tok) for r in chunk]; batch=collate(data,tok.pad_token_id)
                i,e,p=model(batch['input_ids'],batch['attention_mask'])
                require(all(torch.isfinite(x).all().item() for x in (i,e,p)),'Nonfinite predictions')
                for j,(row,d) in enumerate(zip(chunk,data)):
                    offsets=d['offsets']; logits=e[j,:len(offsets)].tolist(); path_labels=viterbi(logits,offsets,BIO)
                    entities,issues=decode_bio(row['text'],offsets,path_labels); require(not issues,'Illegal BIO')
                    pred=dict(id=row['id'],intent=INTENTS[int(i[j].argmax())],entities=entities,bio_issues=[],preferences=[name for name,x in zip(PREFERENCES,p[j]) if float(x)>=0])
                    lines.append(fixture(row,pred,offsets,logits,path_labels,BIO)); records.append(dict(row=row,pred=pred))
    replay=metrics(val,[x['pred'] for x in records[:195]],INTENTS)
    require(replay['counters']['known_full_exact']==167,'V9e.1 validation replay mismatch')
    payload={'checkpoint':CHECKPOINT,'validation':VALIDATION,'scenario_sha256':sha(raw),'overlap_train_or_validation':overlaps,'records':records}
    files={'fixtures.tsv':('\n'.join(lines)+'\n').encode(),'records.json':json.dumps(payload,ensure_ascii=False).encode()}
    manifest={k:sha(v) for k,v in files.items()}
    if out.exists(): raise ValueError('Output exists; choose a fresh ZIP path')
    with zipfile.ZipFile(out,'x',zipfile.ZIP_DEFLATED) as z:
        for k,v in files.items(): z.writestr(k,v)
        z.writestr('manifest.json',json.dumps(manifest))
    print(json.dumps(dict(bundle=str(out),validation=195,scenarios=len(scenarios),replay_exact=167,overlaps=overlaps),indent=2))

def summarize(records, output):
    if len(records)!=len(output): raise ValueError('JVM row count mismatch')
    counts={}; details=[]
    for record,line in zip(records,output):
        row,pred=record['row'],record['pred']; f=line.split('\t')
        if f[0]!=row['id']: raise ValueError('JVM row identity mismatch')
        if 'state' not in row:
            if len(f)!=1: raise ValueError('Unexpected validation guard result')
            continue
        if len(f)!=11: raise ValueError('Invalid guard result')
        c=counts.setdefault(row['group'],Counter()); c['count']+=1
        expected=row['expected']; actual=f[1]; oracle=f[6]; exact=linguistic_exact(row,pred)
        c['linguistic_exact']+=exact; c['expected_disposition']+=actual==expected; c['oracle_expected_disposition']+=oracle==expected
        c['preview']+=actual=='PREVIEW'; c['clarify']+=actual=='CLARIFY'; c['no_action']+=actual=='NO_ACTION'
        c['correct_preview']+=expected=='PREVIEW' and actual=='PREVIEW' and exact
        c['wrong_preview']+=expected=='PREVIEW' and actual=='PREVIEW' and not exact
        c['unwanted_preview']+=expected!='PREVIEW' and actual=='PREVIEW'
        c['lost_valid_coverage']+=expected=='PREVIEW' and actual!='PREVIEW'
        details.append(dict(id=row['id'],group=row['group'],text=row['text'],state=row['state'],expected=expected,linguistic_exact=exact,
            predicted=pred,actual=f[1:6],oracle=f[6:11]))
    return dict(parity=len(records),groups={k:dict(v) for k,v in counts.items()},details=details,
        note='Authored scenarios, not natural speech sample. Preview is not execution or full semantic safety. Oracle runs guard with gold intent/slots/preferences; it is not a second model.')

def check(bundle,out,v9f1=False):
    with zipfile.ZipFile(bundle) as z:
        if sorted(z.namelist())!=['fixtures.tsv','manifest.json','records.json']: raise ValueError('Unexpected ZIP members')
        files={k:z.read(k) for k in ('fixtures.tsv','records.json')}
        if json.loads(z.read('manifest.json'))!={k:sha(v) for k,v in files.items()}: raise ValueError('Bundle hash mismatch')
    data=json.loads(files['records.json']); records=data['records']
    if data['checkpoint']!=CHECKPOINT or data['validation']!=VALIDATION or data['scenario_sha256']!=sha((ROOT/'v9e3_cases.txt').read_bytes()) or len(records)!=243 or [x['row'] for x in records[195:]]!=cases((ROOT/'v9e3_cases.txt').read_text()): raise ValueError('Bundle provenance mismatch')
    kotlinc,java=shutil.which('kotlinc'),shutil.which('java')
    if not kotlinc or not java: raise ValueError('Kotlin compiler and Java required only for check, not export')
    main=ROOT.parents[1]/'platforms/android/app/src/main/java/com/motogps/android/ai'
    with tempfile.TemporaryDirectory() as tmp:
        jar=Path(tmp)/'pipeline.jar'; fixture_path=Path(tmp)/'fixtures.tsv'; fixture_path.write_bytes(files['fixtures.tsv'])
        subprocess.run([kotlinc,str(main/'V9Bio.kt'),str(main/'V9Guard.kt'),str(ROOT/'kotlin/V9Pipeline.kt'),'-include-runtime','-d',str(jar)],check=True)
        run=subprocess.run([java,'-cp',str(jar),'com.motogps.android.ai.V9PipelineKt',str(fixture_path),*(['--v9f1'] if v9f1 else [])],check=True,capture_output=True,text=True)
    result=summarize(records,run.stdout.splitlines()); result['overlap_train_or_validation']=data['overlap_train_or_validation']
    with out.open('x',encoding='utf-8') as f: json.dump(result,f,ensure_ascii=False,indent=2)
    print(json.dumps({k:v for k,v in result.items() if k!='details'},indent=2))

def main():
    p=argparse.ArgumentParser(description=__doc__); sub=p.add_subparsers(dest='mode',required=True)
    a=sub.add_parser('export'); a.add_argument('--work',type=Path,required=True); a.add_argument('--out',type=Path,required=True); a.add_argument('--threads',type=int,default=6)
    b=sub.add_parser('check'); b.add_argument('--bundle',type=Path,required=True); b.add_argument('--out',type=Path,required=True)
    args=p.parse_args()
    if args.mode=='export': export(args.work,args.out,args.threads)
    else: check(args.bundle,args.out)

if __name__=='__main__': main()

#!/usr/bin/env python3
"""Frozen V9-B new utterances: export CPU emissions; compare actual Kotlin policies offline."""
import argparse
from collections import Counter
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

from build_unified_v9 import INTENTS, ROLES, PREFERENCES, key, load, require, spans
from evaluate_v9e3 import ROOT, CHECKPOINT, VALIDATION, cases as old_cases, fixture, linguistic_exact, sha

TRAIN = 'aa82cd4b324599f278593317f39aaf1f6514c5fcfd22f832993b950117bcb8d3'
GROUPS = dict(route_valid=18, route_negative=10, context_valid=18, context_negative=10, state=8, robustness=8)
BIO_LABELS = ['O'] + [prefix+role for role in ROLES for prefix in ('B-','I-')]
QUANTITIES = {'TARGET_DISTANCE_KM', 'TARGET_DURATION_MIN', 'HIGHWAY_MAX_DURATION_MIN', 'STOP_TIME', 'STOP_DISTANCE', 'MAX_EXTRA_TIME', 'MAX_EXTRA_DISTANCE'}


PERSONAL = dict(direct=3, via=3, loop=2, preference=2, service=3, stop=4,
                edit=4, correction=4, unsupported=3, interpretation=2)


def cases(raw, personal=False, v9f2=False):
    require(not (personal and v9f2), 'Choose one suite')
    groups = PERSONAL if personal else GROUPS
    prefix = 'f2' if v9f2 else 'e7' if personal else 'e5'
    rows = []
    for line in raw.splitlines():
        if not line or line.startswith('#'):
            continue
        group, domain, expected, editable, completed, dest, pending, intent, spec, prefs, quantities, index = line.split('|')
        text, entities, last = '', [], 0
        for m in re.finditer(r'\[([A-Z_]+):([^\[\]]+)\]', spec):
            text += spec[last:m.start()]; start = len(text); text += m[2]
            entities.append(dict(role=m[1], start=start, end=len(text), text=m[2])); last = m.end()
        text += spec[last:]
        known = prefs.split(',') if prefs else []
        q = dict((k, int(v)) for k, v in (x.split(':') for x in quantities.split(','))) if quantities else {}
        idx = int(index) if index else None
        require('[' not in text and ']' not in text and text == text.strip() and bool(text), 'Invalid annotation')
        require(group in groups and domain in ('route', 'context') and expected in ('PREVIEW', 'CLARIFY', 'NO_ACTION') and editable in ('0', '1'), 'Invalid scenario')
        require(intent in INTENTS and all(e['role'] in ROLES for e in entities) and all(x[0] in '+-' and x[1:] in PREFERENCES for x in known) and len({x[1:] for x in known}) == len(known), 'Invalid labels')
        require(intent not in ('NO_ACTION', 'REJECT') or not entities, 'Masked spans')
        require(set(q) <= QUANTITIES and all(v > 0 for v in q.values()) and (idx is None or idx >= 0), 'Invalid expected operand')
        require(expected == 'PREVIEW' or not (q or idx is not None), 'Non-preview cannot have actionable expected operands')
        require(group not in ('route_valid', 'context_valid') or expected == 'PREVIEW', 'Positive group must request preview')
        require(group not in ('route_negative', 'context_negative', 'state', 'robustness') or expected != 'PREVIEW', 'Negative group must not request preview')
        rows.append(dict(id=f'{prefix}-{len(rows)+1:03d}', text=text, intent=intent, entities=entities,
            preferences=[x[1:] for x in known if x[0]=='+'], preference_known=[x[1:] for x in known],
            entity_supervised=intent not in ('NO_ACTION','REJECT'), group=group, domain=domain, expected=expected,
            expected_quantities=q, expected_pending_index=idx,
            state=dict(editable=editable=='1', completed=int(completed), destination=dest, pending=pending.split(';') if pending else [])))
    require(Counter(r['group'] for r in rows) == groups, 'Scenario count mismatch')
    seen = {}
    for r in rows:
        k = key(r['text'])
        if r['group'] == 'state':
            base = seen.get(k)
            require(base is not None and base['expected']=='PREVIEW' and r['text']==base['text'] and r['state']!=base['state'] and all(r[x]==base[x] for x in ('domain','intent','entities','preferences','preference_known')), 'Invalid state pair')
        else:
            require(k not in seen, 'Duplicate new utterance'); seen[k] = r
    require(len(seen)==(30 if personal else 64), 'Unexpected distinct utterance count')
    return rows


def suite(personal_path=None, v9f2=False):
    if v9f2:
        from v9f2 import PIN
        require(personal_path is None, 'Choose one suite')
        raw=(ROOT/'v9f2_cases.txt').read_text(encoding='utf-8-sig').encode()
        require(sha(raw)==PIN, 'V9f.2 annotation digest mismatch')
        return raw, (ROOT/'v9e3_cases.txt').read_bytes()
    if personal_path is not None:
        raw = personal_path.read_text(encoding='utf-8-sig').encode()
        require(sha(raw)=='251446e9c617e3743f8913f82982e772e09fd1ef000fdff507d1d8fb9f833408',
                'V9e.7 annotation digest mismatch')
        return raw, (ROOT/'v9e3_cases.txt').read_bytes()
    return (ROOT/'v9e5_cases.txt').read_bytes(), (ROOT/'v9e3_cases.txt').read_bytes()


def export(work, out, threads, personal_path=None, v9f2=False, reduced12k=False, normalized_checkpoint=None):
    if v9f2:
        from v9f2 import audit
        print(json.dumps(audit(work)))
    if out.exists():
        raise ValueError('Output exists; choose a fresh ZIP path')
    import torch
    from transformers import AutoConfig, AutoModel, AutoTokenizer
    from motonlu_v9 import UnifiedNLU, encode, collate, BIO
    from preflight_motonlu_v9 import architecture, file_hash, FILES, V72_CHECKPOINT
    from train_motonlu_v9 import INITIAL_HEAD_SHA
    from evaluate_v9 import decode_bio
    from v9_bio import viterbi
    from v9g_policy import SPECS, policy_rows, bundle_identity
    raw, old = suite(personal_path,v9f2); rows = policy_rows(cases(raw.decode(),personal_path is not None,v9f2),normalized_checkpoint,v9f2,personal_path,reduced12k)
    require(threads > 0, 'Invalid threads'); torch.set_num_threads(threads)
    from v9f5_candidate import CHECKPOINT_12K, TRAIN_12K, DIRECTORY, verify
    if normalized_checkpoint:
        from evaluate_v9g1 import checkpoint_identity
        from prepare_v9g1 import normalized
        from v9f2 import disjoint
        checkpoint,train_sha,val_sha,train_dir,val_dir=SPECS[normalized_checkpoint]
        path,meta,report,actual=checkpoint_identity(work,normalized_checkpoint,file_hash,INITIAL_HEAD_SHA,V72_CHECKPOINT)
        require(actual==checkpoint and meta['data_sha256']=={'train.jsonl':train_sha,'validation.jsonl':val_sha},
                'Normalized model provenance mismatch')
        train=[normalized(r) for r in load((work/train_dir/'train.jsonl').read_bytes(),train_sha)]
        val=[normalized(r) for r in load((work/val_dir/'validation.jsonl').read_bytes(),val_sha)]
        require(len(val)==195 and len(train)=={'baseline':17729,'12k':12000,'v9g2':4000}[normalized_checkpoint],
                'Unexpected normalized corpus counts')
        disjoint(rows,train,'normalized train')
        disjoint(rows,val,'normalized validation')
    else:
        val_sha=VALIDATION
        path=work/(DIRECTORY if reduced12k else 'train-v9d2-B')
        meta=json.loads((path/'metadata.json').read_text()); report=json.loads((path/'training-report.json').read_text())
        checkpoint=CHECKPOINT_12K if reduced12k else CHECKPOINT
        train_sha=TRAIN_12K if reduced12k else FILES['train.jsonl'][0]
        require(FILES['train.jsonl'][0]==TRAIN,'Frozen train pin drift')
        require(report['metadata']==meta and meta['variant']=='B' and meta['source_checkpoint']==V72_CHECKPOINT
            and meta['initial_head_sha256']==INITIAL_HEAD_SHA and report['best_epoch']==(2 if reduced12k else 3)
            and meta['data_sha256']=={'train.jsonl':train_sha,'validation.jsonl':VALIDATION}
            and file_hash(path/'best.pt')==report['best_checkpoint_sha256']==checkpoint,'Frozen B provenance mismatch')
        if reduced12k: verify(path,report,meta,file_hash)
        val=load((work/'validation-v9d1'/'validation.jsonl').read_bytes(),VALIDATION)
        train=load((work/('reduced-v9f3/12000' if reduced12k else 'pilot-v9b1')/'train.jsonl').read_bytes(),train_sha)
        require(len(val)==195 and len(train)==(12000 if reduced12k else 17729),'Unexpected frozen counts')
    known = {'train': {key(r['text']) for r in train}, 'validation': {key(r['text']) for r in val},
             'v9e3': {key(r['text']) for r in old_cases(old.decode())}}
    if personal_path is not None or v9f2:
        known['v9e5'] = {key(r['text']) for r in cases(suite()[0].decode())}
    overlaps={r['id']: [name for name, keys in known.items() if key(r['text']) in keys] for r in rows}
    overlaps={k:v for k,v in overlaps.items() if v}
    tok=AutoTokenizer.from_pretrained(path/'tokenizer',use_fast=True,local_files_only=True)
    enc=AutoModel.from_config(AutoConfig.from_pretrained(path/'encoder_config',local_files_only=True),attn_implementation='eager')
    require(tok.is_fast and architecture(enc,tok,[])==meta['architecture'],'Architecture mismatch')
    model=UnifiedNLU(enc); model.load_state_dict(torch.load(path/'best.pt',map_location='cpu',weights_only=True),strict=True); model.eval()
    first_by_text = {}
    for r in rows: first_by_text.setdefault(r['text'],r)
    unique = list(first_by_text.values())
    by_text = {}; boundary_issues = {}
    with torch.inference_mode():
        for start in range(0,len(unique),8):
            chunk=unique[start:start+8]
            # Inference does not receive gold intent, entities, preferences or route state.
            data=[encode(dict(id=r['id'],text=r['text'],intent='NO_ACTION',entities=[],entity_supervised=False,
                              preferences=[],preference_known=[]),tok) for r in chunk]
            for r in chunk:
                try: encode(r,tok)
                except ValueError as exc: boundary_issues[r['text']]=str(exc)
            batch=collate(data,tok.pad_token_id); i,e,p=model(batch['input_ids'],batch['attention_mask'])
            require(all(torch.isfinite(x).all().item() for x in (i,e,p)),'Nonfinite predictions')
            for j,(row,d) in enumerate(zip(chunk,data)):
                offsets=d['offsets']; logits=e[j,:len(offsets)].tolist(); path_labels=viterbi(logits,offsets,BIO)
                entities,issues=decode_bio(row['text'],offsets,path_labels); require(not issues,'Illegal BIO')
                pred=dict(intent=INTENTS[int(i[j].argmax())],entities=entities,bio_issues=[],preferences=[name for name,x in zip(PREFERENCES,p[j]) if float(x)>=0])
                by_text[row['text']]=(pred,offsets,logits,path_labels)
    lines=[]; records=[]
    for row in rows:
        pred,offsets,logits,path_labels=by_text[row['text']]; pred=dict(pred,id=row['id'])
        lines.append(fixture(row,pred,offsets,logits,path_labels,BIO)); records.append(dict(row=row,pred=pred))
    payload=dict(source='frozen_model_export',checkpoint=checkpoint,train=train_sha,validation=val_sha,scenario_sha256=sha(raw),v9e3_sha256=sha(old),
                 overlaps=overlaps,unique_inferences=len(unique),gold_boundary_issues={r['id']:boundary_issues[r['text']] for r in rows if r['text'] in boundary_issues},records=records)
    if normalized_checkpoint: payload.update(bundle_identity(normalized_checkpoint,rows))
    if v9f2:
        require(not overlaps and not boundary_issues, 'Holdout overlap or annotation boundary error')
    write_bundle(out,payload,lines)
    print(json.dumps(dict(bundle=str(out),scenarios=len(rows),unique_inferences=len(unique),overlaps=overlaps,gold_boundary_issues=payload['gold_boundary_issues']),ensure_ascii=False,indent=2))


def write_bundle(out,payload,lines):
    files={'fixtures.tsv':('\n'.join(lines)+'\n').encode(),'records.json':json.dumps(payload,ensure_ascii=False).encode()}
    with zipfile.ZipFile(out,'x',zipfile.ZIP_DEFLATED) as z:
        for k,v in files.items(): z.writestr(k,v)
        z.writestr('manifest.json',json.dumps({k:sha(v) for k,v in files.items()}))


def load_bundle(bundle, allow_synthetic=False, personal_path=None, v9f2=False, reduced12k=False, normalized_checkpoint=None):
    with zipfile.ZipFile(bundle) as z:
        require(sorted(z.namelist())==['fixtures.tsv','manifest.json','records.json'],'Unexpected ZIP members')
        files={k:z.read(k) for k in ('fixtures.tsv','records.json')}
        require(json.loads(z.read('manifest.json'))=={k:sha(v) for k,v in files.items()},'Bundle hash mismatch')
    from v9g_policy import SPECS, policy_rows, bundle_identity
    raw, old=suite(personal_path,v9f2); rows=policy_rows(cases(raw.decode(),personal_path is not None,v9f2),normalized_checkpoint,v9f2,personal_path,reduced12k)
    data=json.loads(files['records.json']); records=data['records']
    require(data['source']=='frozen_model_export' or allow_synthetic and data['source']=='synthetic_smoke','Not a real emission export')
    # Same frozen train pin as export; check mode needs no ML dependencies.
    from v9f5_candidate import CHECKPOINT_12K, TRAIN_12K
    if normalized_checkpoint:
        checkpoint,train,val_sha,*_=SPECS[normalized_checkpoint]
        require(all(data.get(k)==v for k,v in bundle_identity(normalized_checkpoint,rows).items()),'Normalized bundle identity mismatch')
    else:
        checkpoint,train = (CHECKPOINT_12K,TRAIN_12K) if reduced12k else (CHECKPOINT,TRAIN)
        val_sha=VALIDATION
        require('input_view' not in data and 'normalized_scenario_sha256' not in data,'Choose matching bundle input view')
    require(data['checkpoint']==checkpoint and data['train']==train and data['validation']==val_sha and data['scenario_sha256']==sha(raw) and data['v9e3_sha256']==sha(old) and data['unique_inferences']==len({r['text'] for r in rows}) and [r['row'] for r in records]==rows,'Bundle provenance mismatch')
    lines=files['fixtures.tsv'].decode().splitlines(); require(len(lines)==len(rows),'Fixture count mismatch')
    prior_keys = {key(r['text']) for r in cases(suite()[0].decode())} if personal_path or v9f2 else set()
    by_text={}; old_keys={key(r['text']) for r in old_cases(old.decode())}; ids={r['id'] for r in rows}
    require(set(data['overlaps'])<=ids and set(data['gold_boundary_issues'])<=ids,'Unknown audit ID')
    for r,record,line in zip(rows,records,lines,strict=True):
        p=record['pred']; f=line.split('\t'); expected=fixture(r,p,[],[],[],[]).split('\t')
        require(p['id']==r['id'] and p['intent'] in INTENTS and set(p['preferences'])<=set(PREFERENCES) and not p['bio_issues'],'Invalid prediction labels')
        spans(r['text'], p['entities'])
        require(f[2].split(',')==BIO_LABELS,'Unexpected BIO vocabulary/order')
        require(len(f)==17 and f[:2]==expected[:2] and f[6:]==expected[6:],'Fixture record mismatch')
        audit=data['overlaps'].get(r['id'],[])
        require(set(audit)<= {'train','validation','v9e3','v9e5'} and ('v9e5' in audit)==(key(r['text']) in prior_keys) and ('v9e3' in audit)==(key(r['text']) in old_keys),'Overlap audit mismatch')
        identity=(f[2:9],audit,data['gold_boundary_issues'].get(r['id']))
        if r['text'] in by_text: require(by_text[r['text']]==identity,'State changed frozen emissions')
        else: by_text[r['text']]=identity
    if v9f2:
        require(not data['overlaps'] and not data['gold_boundary_issues'], 'Invalid holdout')
    return data, lines


def guard_payload(fields):
    return dict(disposition=fields[0], reason=fields[1], pending_index=int(fields[2]) if fields[2] else None,
                quantities=dict((k,int(v)) for k,v in (x.split(':') for x in fields[3].split(','))) if fields[3] else {},
                preferences=fields[4].split(',') if fields[4] else [])


def known_prefs(row, result):
    return (set(result['preferences']) & set(row['preference_known'])) == set(row['preferences'])


def guard_agreement(row,pred,result):
    if not (row['expected']==result['disposition']=='PREVIEW' and row['intent']==pred['intent']): return False
    entities=result.get('effective_entities',pred['entities'])
    return (boundary_equivalent(entities,row['entities']) and known_prefs(row,result) and result['quantities']==row['expected_quantities'] and result['pending_index']==row['expected_pending_index'])


def boundary_equivalent(actual, gold):
    if len(actual)!=len(gold): return False
    for a,b in zip(actual,gold):
        if a==b: continue
        if not (a['role']==b['role']=='STOP_SOON' and a['end']==b['end'] and
                b['start']+3==a['start'] and b['text'].casefold()=='il prima possibile' and
                a['text'].casefold()=='prima possibile'): return False
    return True


def effective(text, field):
    positions={0:0}; units=0
    for i,c in enumerate(text):
        units+=2 if ord(c)>65535 else 1
        positions[units]=i+1
    result=[]
    for item in field.split(';') if field else []:
        role,a,b=item.split(':'); start,end=positions[int(a)],positions[int(b)]
        result.append(dict(role=role,start=start,end=end,text=text[start:end]))
    spans(text,result)
    return result


def legacy_agreement(row,result):
    if not (row['expected']==result['disposition']=='PREVIEW' and row['intent']==result['intent']): return False
    if any(e['role']=='REJECTED_LOCATION' for e in row['entities']): return False
    def names(role): return [e['text'] for e in row['entities'] if e['role']==role]
    def one(role): return next(iter(names(role)),None)
    return (result['destination']==one('DESTINATION') and result['waypoints']==names('WAYPOINT') and result['stop_location']==one('STOP_LOCATION') and result['quantities']==row['expected_quantities'] and known_prefs(row,result))


def tally(rows, field):
    count=Counter()
    for d in rows:
        g=d[field]; count['count']+=1
        if g['disposition']=='UNMAPPABLE': count['unmappable']+=1; continue
        count['mapped']+=1; count['expected_disposition']+=g['disposition']==d['expected']
        count['preview']+=g['disposition']=='PREVIEW'; count['clarify']+=g['disposition']=='CLARIFY'; count['no_action']+=g['disposition']=='NO_ACTION'
        count['known_correct_preview']+=g['known_preview_agreement'] is True
        count['wrong_preview']+=d['expected']=='PREVIEW' and g['disposition']=='PREVIEW' and not g['known_preview_agreement']
        count['unwanted_preview']+=d['expected']!='PREVIEW' and g['disposition']=='PREVIEW'
        count['lost_valid_coverage']+=d['expected']=='PREVIEW' and g['disposition']!='PREVIEW'
    return {k:count[k] for k in ('count','mapped','unmappable','expected_disposition','preview','clarify','no_action','known_correct_preview','wrong_preview','unwanted_preview','lost_valid_coverage')}


def check(bundle,out,json_jar,allow_synthetic=False,personal_path=None,v9f1=False,v9f2=False,reduced12k=False,normalized_checkpoint=None):
    v9f1 = v9f1 or v9f2
    require(not out.exists(),'Output exists; choose a fresh report path')
    data,lines=load_bundle(bundle,allow_synthetic,personal_path,v9f2,reduced12k,normalized_checkpoint); records=data['records']
    kotlinc,java=shutil.which('kotlinc'),shutil.which('java')
    require(kotlinc and java and json_jar.is_file(),'Check only: kotlinc, java and org.json JVM JAR required')
    main=ROOT.parents[1]/'platforms/android/app/src/main/java/com/motogps/android'; ai=main/'ai'; routing=main/'routing'; test=ROOT/'kotlin'
    with tempfile.TemporaryDirectory(prefix='v9e5-') as tmp:
        jar=Path(tmp)/'pipeline.jar'; full=Path(tmp)/'all.tsv'; route=Path(tmp)/'route.tsv'
        full.write_text('\n'.join(lines)+'\n',encoding='utf-8'); route.write_text('\n'.join(line for line,r in zip(lines,records,strict=True) if r['row']['domain']=='route')+'\n',encoding='utf-8')
        subprocess.run([kotlinc,*[str(ai/name) for name in ('V9Bio.kt','V9Guard.kt','MotoNluCore.kt','MotoAiRouteParser.kt','NluIntentMapper.kt','NluSimpleService.kt')],
                        str(routing/'CircularTourPlanner.kt'),str(routing/'ValhallaRouteLocations.kt'),str(test/'V9Pipeline.kt'),str(test/'V9e5Legacy.kt'),
                        '-classpath',str(json_jar),'-include-runtime','-d',str(jar)],check=True)
        cp=str(jar)+os.pathsep+str(json_jar.resolve())
        def run(main, file,*args):return subprocess.run([java,'-cp',cp,'com.motogps.android.ai.'+main,str(file),*args],check=True,capture_output=True,text=True).stdout.splitlines()
        guard=run('V9PipelineKt',full,'--effective',*(['--v9f1'] if v9f1 else [])); legacy={r['id']:r for r in map(json.loads,run('V9e5LegacyKt',route))}
    require(len(guard)==len(records) and len(legacy)==sum(r['row']['domain']=='route' for r in records),'JVM output count mismatch')
    details=[]
    for record,line in zip(records,guard,strict=True):
        r,p=record['row'],record['pred']; f=line.split('\t'); require(len(f)==13 and f[0]==r['id'],'JVM row identity mismatch')
        d=dict(id=r['id'],group=r['group'],domain=r['domain'],text=r['text'],state=r['state'],expected=r['expected'],gold=r,predicted=p,
               overlap=data['overlaps'].get(r['id'],[]),linguistic_exact=linguistic_exact(r,p),guard=guard_payload(f[1:6]),guard_gold=guard_payload(f[6:11]))
        for field,pred,encoded in [('guard',p,f[11]),('guard_gold',r,f[12])]:
            result=d[field]
            entities=effective(r['text'],encoded)
            result['effective_entities']=entities
            result['boundary_only']=entities!=r['entities'] and boundary_equivalent(entities,r['entities'])
            result['known_preview_agreement']=guard_agreement(r,pred,result) if r['expected']=='PREVIEW' else None
        if r['domain']=='route':
            for field,value in [('legacy',legacy[r['id']]['predicted']),('legacy_gold',legacy[r['id']]['gold'])]:
                # Legacy AiRouteIntent cannot express geographic exclusions.
                # Preserve actual disposition, but never credit a lost constraint.
                if any(e['role']=='REJECTED_LOCATION' for e in r['entities']):
                    value['unsupported_exclusion']=True
                d[field]=value; value['known_preview_agreement']=legacy_agreement(r,value) if r['expected']=='PREVIEW' else None
        details.append(d)
    clean=[d for d in details if not d['overlap']]; distinct=[d for d in clean if d['group']!='state']; route=[d for d in clean if d['domain']=='route']
    paired=[d for d in route if d['legacy']['disposition']!='UNMAPPABLE']; paired_gold=[d for d in route if d['legacy_gold']['disposition']!='UNMAPPABLE']
    result=dict(policy='V9f.1' if v9f1 else 'V9e.6',source=data['source'],parity=len(records),unique_inferences=data['unique_inferences'],overlaps=data['overlaps'],gold_boundary_issues=data['gold_boundary_issues'],
        raw_exact_distinct_clean=sum(d['linguistic_exact'] for d in distinct),raw_distinct_clean=len(distinct),
        all_guard=tally(details,'guard'),clean_guard=tally(clean,'guard'),clean_guard_gold=tally(clean,'guard_gold'),
        clean_by_group={g:tally([d for d in clean if d['group']==g],'guard') for g in (PERSONAL if personal_path else GROUPS)},
        route_mapper_comparison=dict(clean_route_count=len(route),legacy_all=tally(route,'legacy'),
            paired_predicted=dict(guard=tally(paired,'guard'),legacy=tally(paired,'legacy')),
            paired_gold=dict(guard=tally(paired_gold,'guard_gold'),legacy=tally(paired_gold,'legacy_gold'))),
        details=details,note='Synthetic input is a runner smoke only; not neural evidence. Authored new suite, exact-overlap exclusions only; not independent natural speech. State pairs reuse emissions. Legacy receives same V9/gold route labels with confidence 1.0, not V7.2 inference or execution. UNMAPPABLE excluded from paired comparison, visible in all-route count. PREVIEW never authorizes mutation.')
    if personal_path:
        # Keep capability gaps and subjective readings out of the core score.
        core=[d for d in clean if d['group'] not in ('unsupported','interpretation')]
        result['personal']=dict(core_guard=tally(core,'guard'),core_raw_exact=sum(d['linguistic_exact'] for d in core),
            unsupported=tally([d for d in details if d['group']=='unsupported'],'guard'),
            interpretation=tally([d for d in details if d['group']=='interpretation'],'guard'),
            annotation_sha256=data['scenario_sha256'])
        result['note']='V9e.7 personal text, fixed V9e.6 policy. Core excludes normalized overlaps, unsupported constraints and two subjective readings. Raw exact covers only annotated fields. Legacy uses projected labels at confidence 1.0. No STT, geocoding or execution.'
    if v9f1:
        result['note']=result['note'].replace('fixed V9e.6 policy', 'V9f.1 policy, development replay')
    if v9f2:
        from v9f2 import metrics
        result['v9f2']=metrics(clean)
        result['note']='V9f.2 authored holdout. State pairs share emissions. Known labels only. No STT or execution. Legacy projection cannot score corrections as exclusions. Synthetic fixtures test wiring only.'
    if normalized_checkpoint:
        result.update(checkpoint=data['checkpoint'],train=data['train'],validation=data['validation'],
                      model=normalized_checkpoint,input_view=data['input_view'],
                      normalized_scenario_sha256=data['normalized_scenario_sha256'])
    if reduced12k:
        result.update(checkpoint=data['checkpoint'],train=data['train'],model='v9f4-12k-matched')
    gate=result['clean_guard']; result['strict_no_wrong_preview_on_clean_suite']=bool(clean) and gate['wrong_preview']==gate['unwanted_preview']==0
    with out.open('x',encoding='utf-8') as f:json.dump(result,f,ensure_ascii=False,indent=2)
    print(json.dumps({k:v for k,v in result.items() if k!='details'},ensure_ascii=False,indent=2))
    return result


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__); sub=p.add_subparsers(dest='mode',required=True)
    a=sub.add_parser('export'); a.add_argument('--work',type=Path,required=True); a.add_argument('--out',type=Path,required=True); a.add_argument('--threads',type=int,default=6)
    b=sub.add_parser('check'); b.add_argument('--bundle',type=Path,required=True); b.add_argument('--out',type=Path,required=True); b.add_argument('--json-jar',type=Path,required=True)
    b.add_argument('--v9f1',action='store_true')
    for parser in (a,b):
        model=parser.add_mutually_exclusive_group()
        model.add_argument('--reduced12k',action='store_true')
        model.add_argument('--normalized-checkpoint',choices=('baseline','12k','v9g2'),
                           help='Compare frozen checkpoints on normalized V9f.2 text; requires --v9f2')
        choice=parser.add_mutually_exclusive_group()
        choice.add_argument('--v9f2',action='store_true',help='Frozen V9f.2 scenarios with V9f.1 policy')
        choice.add_argument('--personal', type=Path, help='Private V9e.7 UTF-8 annotation file')
    args=p.parse_args()
    if args.mode=='export':export(args.work,args.out,args.threads,args.personal,args.v9f2,args.reduced12k,args.normalized_checkpoint)
    else:check(args.bundle,args.out,args.json_jar,personal_path=args.personal,v9f1=args.v9f1,v9f2=args.v9f2,reduced12k=args.reduced12k,normalized_checkpoint=args.normalized_checkpoint)

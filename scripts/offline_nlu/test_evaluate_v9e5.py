#!/usr/bin/env python3
"""Parser/report tests plus optional actual Kotlin smoke (never real inference)."""
import argparse
import tempfile
import unittest
from pathlib import Path

from evaluate_v9e3 import fixture, sha
from evaluate_v9e5 import (BIO_LABELS, CHECKPOINT, TRAIN, VALIDATION, cases, suite, write_bundle,
                           check, load_bundle, guard_agreement, legacy_agreement, tally)


def synthetic_bundle(path, inject_wrong=False, personal_path=None, v9f2=False):
    raw,old=suite(personal_path,v9f2); rows=cases(raw.decode(),personal_path is not None,v9f2); lines=[]; records=[]
    for r in rows:
        p={k:r[k] for k in ('id','intent','entities','preferences')}; p['bio_issues']=[]
        if inject_wrong and r['id']=='e5-027':
            # Unsupported information request misread as a new route. This
            # must be counted as an unwanted preview, not as success.
            place='Dronero'; a=r['text'].index(place)
            p=dict(p,intent='NEW_ROUTE',entities=[dict(role='DESTINATION',start=a,end=a+len(place),text=place)])
        offsets=[(0,0)]+[(e['start'],e['end']) for e in p['entities']]+[(0,0)]
        labels=['O']+['B-'+e['role'] for e in p['entities']]+['O']
        logits=[[10.0 if label==actual else 0. for label in BIO_LABELS] for actual in labels]
        records.append(dict(row=r,pred=p)); lines.append(fixture(r,p,offsets,logits,labels,BIO_LABELS))
    write_bundle(path,dict(source='synthetic_smoke',checkpoint=CHECKPOINT,train=TRAIN,validation=VALIDATION,scenario_sha256=sha(raw),
                           v9e3_sha256=sha(old),overlaps={},unique_inferences=len({r['text'] for r in rows}),gold_boundary_issues={},records=records),lines)


class V9e5Test(unittest.TestCase):
    def test_suite_and_state_pairs(self):
        rows=cases(suite()[0].decode()); self.assertEqual(len(rows),72); self.assertEqual(len({r['text'] for r in rows}),64)
        self.assertEqual(sum(r['expected']=='PREVIEW' for r in rows),36)
        for r in rows:
            if r['group']=='state': self.assertEqual(sum(x['text']==r['text'] for x in rows),2)

    def test_synthetic_source_not_accepted_as_real(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/'synthetic.zip'; synthetic_bundle(path)
            with self.assertRaisesRegex(ValueError,'Not a real emission export'):load_bundle(path)
            data,lines=load_bundle(path,allow_synthetic=True); self.assertEqual(len(lines),72)
            self.assertEqual(data['source'],'synthetic_smoke')

    def test_agreement_checks_operands_not_just_preview(self):
        row=cases(suite()[0].decode())[8]
        result=dict(disposition='PREVIEW',pending_index=None,quantities={'TARGET_DISTANCE_KM':120},preferences=['ASPHALT_ONLY'])
        self.assertTrue(guard_agreement(row,row,result))
        self.assertFalse(guard_agreement(row,row,dict(result,quantities={'TARGET_DISTANCE_KM':100})))
        legacy=dict(result,intent='ROUND_TRIP',destination=None,waypoints=[],stop_location=None)
        self.assertTrue(legacy_agreement(row,legacy));self.assertFalse(legacy_agreement(row,dict(legacy,waypoints=['Alba'])))

    def test_boundary_and_exclusion(self):
        from evaluate_v9e5 import boundary_equivalent, effective
        text='🛵 il prima possibile'
        gold=effective(text,'STOP_SOON:3:21')
        self.assertTrue(boundary_equivalent(effective(text,'STOP_SOON:6:21'),gold))
        self.assertFalse(boundary_equivalent(effective(text,'STOP_SOON:6:11'),gold))
        row=cases(suite()[0].decode())[3]
        self.assertFalse(legacy_agreement(row,dict(disposition='PREVIEW',intent='NEW_ROUTE',
            destination='Chiavari',waypoints=[],stop_location=None,quantities={},preferences=row['preferences'])))

    def test_unmappable_not_counted_as_rejection(self):
        rows=[dict(expected='CLARIFY',legacy=dict(disposition='UNMAPPABLE',known_preview_agreement=None))]
        result=tally(rows,'legacy');self.assertEqual(result['unmappable'],1);self.assertEqual(result['expected_disposition'],0)


def smoke(json_jar):
    with tempfile.TemporaryDirectory(prefix='v9e5-smoke-') as tmp:
        path=Path(tmp)/'synthetic.zip'; synthetic_bundle(path,inject_wrong=True)
        r=check(path,Path(tmp)/'synthetic-report.json',json_jar,allow_synthetic=True)
        assert r['source']=='synthetic_smoke' and r['parity']==72
        assert r['raw_exact_distinct_clean']==63 and r['all_guard']['unwanted_preview']==1
        assert r['clean_guard_gold']['expected_disposition']==72
        # V9e.6 recognizes explicit plural surface permission.
        assert r['clean_guard_gold']['known_correct_preview']==36
        assert r['route_mapper_comparison']['paired_predicted']['legacy']['unwanted_preview']==1
        print('V9e.5 synthetic Kotlin smoke passed; 1 injected unwanted preview correctly detected; NOT neural results')


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--json-jar',type=Path);args=p.parse_args()
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(V9e5Test))
    if not result.wasSuccessful():raise SystemExit(1)
    if args.json_jar:smoke(args.json_jar)

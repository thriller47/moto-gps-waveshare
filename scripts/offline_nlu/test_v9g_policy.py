"""Frozen normalized scenario identities and optional actual JVM gold smoke."""
import argparse
import tempfile
import unittest
from pathlib import Path

from evaluate_v9e3 import fixture, sha
from evaluate_v9e5 import BIO_LABELS, cases, suite, write_bundle, load_bundle, check
from v9g_policy import SPECS, bundle_identity, policy_rows
from stt_normalize import normalize_row


def synthetic_bundle(path, kind):
    raw,old=suite(v9f2=True)
    rows=policy_rows(cases(raw.decode(),v9f2=True),kind,True)
    lines=[]; records=[]
    for r in rows:
        p={k:r[k] for k in ('id','intent','entities','preferences')}; p['bio_issues']=[]
        offsets=[(0,0)]+[(e['start'],e['end']) for e in p['entities']]+[(0,0)]
        labels=['O']+['B-'+e['role'] for e in p['entities']]+['O']
        logits=[[10.0 if label==actual else 0. for label in BIO_LABELS] for actual in labels]
        lines.append(fixture(r,p,offsets,logits,labels,BIO_LABELS)); records.append(dict(row=r,pred=p))
    checkpoint,train,val,*_=SPECS[kind]
    data=dict(source='synthetic_smoke',checkpoint=checkpoint,train=train,validation=val,
              scenario_sha256=sha(raw),v9e3_sha256=sha(old),overlaps={},unique_inferences=64,
              gold_boundary_issues={},records=records,**bundle_identity(kind,rows))
    write_bundle(path,data,lines)


class PolicyTest(unittest.TestCase):
    def test_normalization_and_state_pairs(self):
        rows=cases(suite(v9f2=True)[0].decode(),v9f2=True)
        for k in SPECS:
            normalized=policy_rows(rows,k,True)
            self.assertEqual(len(normalized),72)
            self.assertEqual(len({r['text'] for r in normalized}),64)
            self.assertTrue(all(normalize_row(r)==r for r in normalized))
            self.assertEqual([r['id'] for r in normalized],[r['id'] for r in rows])
            for r in normalized:
                if r['group']=='state':
                    other=next(x for x in normalized if x['text']==r['text'] and x['id']!=r['id'])
                    self.assertNotEqual(other['state'],r['state'])
                    self.assertEqual(other['entities'],r['entities'])
        self.assertEqual(policy_rows(rows,'baseline',True),policy_rows(rows,'v9g2',True))

    def test_only_frozen_f2_compatible(self):
        rows=cases(suite(v9f2=True)[0].decode(),v9f2=True)
        for kwargs in (dict(v9f2=False),dict(v9f2=True,reduced12k=True),dict(v9f2=True,personal_path=Path('private'))):
            with self.assertRaises(ValueError):policy_rows(rows,'v9g2',**kwargs)

    def test_distinct_bundle_identity_and_synthetic_gate(self):
        with tempfile.TemporaryDirectory() as tmp:
            for k in SPECS:
                path=Path(tmp)/f'{k}.zip';synthetic_bundle(path,k)
                with self.assertRaises(ValueError):load_bundle(path,v9f2=True,normalized_checkpoint=k)
                data,lines=load_bundle(path,allow_synthetic=True,v9f2=True,normalized_checkpoint=k)
                self.assertEqual(len(lines),72);self.assertEqual(data['model'],k)
                with self.assertRaises(ValueError):load_bundle(path,allow_synthetic=True,v9f2=True)
                for other in SPECS.keys()-{k}:
                    with self.assertRaises(ValueError):
                        load_bundle(path,allow_synthetic=True,v9f2=True,normalized_checkpoint=other)


def smoke(json_jar):
    with tempfile.TemporaryDirectory() as tmp:
        path=Path(tmp)/'synthetic.zip';synthetic_bundle(path,'v9g2')
        result=check(path,Path(tmp)/'result.json',json_jar,allow_synthetic=True,v9f2=True,normalized_checkpoint='v9g2')
        assert result['parity']==72 and result['source']=='synthetic_smoke'
        assert result['model']=='v9g2' and result['input_view']=='normalized'
        assert result['v9f2']['pair_count']==8
        print('Normalized JVM wiring/gold smoke (NOT neural results):',result['clean_guard_gold'])


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--json-jar',type=Path);a=p.parse_args()
    if not unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(PolicyTest)).wasSuccessful():
        raise SystemExit(1)
    if a.json_jar:smoke(a.json_jar)

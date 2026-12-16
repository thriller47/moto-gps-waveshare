import unittest
from collections import Counter
from build_unified_v9 import INTENTS, key, spans
from prepare_unified_v9b1 import annotated,skeleton
from prepare_v9g1 import (ROOT,HOLDOUT_SHA,DIRECT_SHA,QUOTAS,read_specs,normalized,stop_number,
    select_group,features,quality,TRAIN_SHA,NORMALIZED_VAL_SHA,MOTO_SHA)
from v9f4_schedule import validation_updates

class V9g1Tests(unittest.TestCase):
    def test_authored_frozen_and_normalized(self):
        hold=read_specs(ROOT/'v9g1_moto_holdout.txt',HOLDOUT_SHA,False)
        direct=read_specs(ROOT/'v9g1_direct_train.txt',DIRECT_SHA,True)
        self.assertEqual(len(hold),64);self.assertEqual(len(direct),72)
        self.assertFalse({key(r['text']) for r in hold}&{key(r['text']) for r in direct})
        self.assertFalse({skeleton(r) for r in hold}&{skeleton(r) for r in direct})
        self.assertEqual(Counter(r['intent'] for r in direct),{'NEARBY_SERVICE':34,'ROUND_TRIP':19,'NEW_ROUTE':19})
        self.assertEqual(set(r['intent'] for r in hold),set(INTENTS))

    def test_normalization_and_offsets(self):
        r=annotated('train','NEW_ROUTE',"Portami a [DESTINATION:L’Aquila, via Roma 8/A]!", 'case')
        nr=normalized(r)
        self.assertEqual(nr['text'],'portami a l aquila via roma 8 a')
        self.assertEqual(nr['entities'][0]['text'],'l aquila via roma 8 a')
        self.assertEqual(normalized(nr),nr);spans(nr['text'],nr['entities'])
        self.assertEqual(r['text'][0],'P')

    def test_stop_number_contract(self):
        for text,expected in [('1',1),('32',32),('ventitré',23),('trentadue',32),('quarta',4),('decima',10),('un',1),('una',1)]:self.assertEqual(stop_number(text),expected)
        for text in ['0','33','87','22ª','undicesima','novantaquattro','tappa 3']:self.assertIsNone(stop_number(text))

    def test_quotas_and_schedule(self):
        self.assertEqual(sum(QUOTAS.values()),4000)
        self.assertEqual(validation_updates(4000,'epochs'),[250,500,750])
        for pin in (TRAIN_SHA,NORMALIZED_VAL_SHA,MOTO_SHA):self.assertRegex(pin,r'^[0-9a-f]{64}$')

    def test_selection_retains_authored_and_coverage(self):
        rows=[]
        for n,s in enumerate(['andiamo a [DESTINATION:alba]','vai a [DESTINATION:bra]','vai a [DESTINATION:cuneo]','vai a [DESTINATION:fossano]','vai a [DESTINATION:mondovì]','a [DESTINATION:torino] senza autostrada#AVOID_HIGHWAYS']):
            r=annotated('train','NEW_ROUTE',s,str(n));r['source']='v9g1-direct' if n==0 else 'v72';rows.append(r)
        chosen=select_group(rows,4);ids={r['id'] for r in chosen}
        self.assertEqual(len(ids),4);self.assertIn('0',ids);self.assertIn('5',ids)
        self.assertEqual(set().union(*(features(r) for r in rows)),set().union(*(features(r) for r in chosen)))
        self.assertEqual(ids,{r['id'] for r in select_group(list(reversed(rows)),4)})

    def test_quality_prefers_direct_natural_wording(self):
        a=annotated('train','NEW_ROUTE','andiamo a [DESTINATION:alba]','a')
        b=annotated('train','NEW_ROUTE','per il viaggio se possibile vorrei proprio andare fino a [DESTINATION:alba]','b')
        self.assertLess(quality(a)[0],quality(b)[0])

if __name__=='__main__':unittest.main()

import unittest
from context_policy_v8e1 import refine,unit_reason

def pred(text,action,spans=()):
    return dict(action=action,confidence=.99,entities=[dict(role=r,start=text.index(v),end=text.index(v)+len(v),text=v,confidence=.98) for r,v in spans])

class PolicyTest(unittest.TestCase):
    def run_case(self,text,action,spans=(),blocked=None):
        p=pred(text,action,spans);base=dict(p,action='REJECT',entities=[]) if blocked else p
        return refine(text,p,p,base,blocked)
    def test_denials(self):
        for t,a,e in [
          ('Lasciamo la quarta fermata al suo posto','MOVE_DOWN',[('STOP_NUMBER','quarta')]),
          ('Vogliamo ancora passare dalla prossima tappa','REMOVE_NEXT',[]),
          ('Continuiamo ad avere Bra come meta','REPLACE_DESTINATION',[('PLACE','Bra')]),
          ('Accantona la proposta di un caffè','STOP_COFFEE',[])]:
            with self.subTest(t=t):self.assertEqual(self.run_case(t,a,e)[0]['action'],'REJECT')
    def test_units(self):
        for t,a,e in [('Benzina tra 8 chilometri','STOP_FUEL',[('STOP_DISTANCE','8')]),('Caffè fra 10 minuti','STOP_COFFEE',[('STOP_TIME','10')]),('Benzina tra 8 km','STOP_FUEL',[])]:
            with self.subTest(t=t):self.assertIsNotNone(unit_reason(t,pred(t,a,e)))
        for t,a,e in [('Cerca ora un bar','STOP_COFFEE',[]),('Caffè fra un quarto d’ora','STOP_COFFEE',[('STOP_TIME','un quarto d’ora')]),('Caffè tra mezz ora','STOP_COFFEE',[('STOP_TIME','mezz ora')]),('Benzina tra 8 km','STOP_FUEL',[('STOP_DISTANCE','8 km')]),('Pranzo fra due ore','STOP_FOOD',[('STOP_TIME','due ore')])]:
            with self.subTest(t=t):self.assertIsNone(unit_reason(t,pred(t,a,e)))
    def test_recover(self):
        for t,a,e,w in [('Rinuncia alla prima fermata che resta da visitare','REMOVE_NEXT',[],'preserve_stop_confirmation'),('La meta a Bra lascia il posto a Cuneo','REPLACE_DESTINATION',[('PREVIOUS_PLACE','Bra'),('PLACE','Cuneo')],'preserve_or_change_scope_confirmation'),('Mantieni la meta, vorrei fare una fermata a Bra','ADD_PLACE',[('PLACE','Bra')],'preserve_or_change_scope_confirmation')]:
            with self.subTest(t=t):
                p,r,n=self.run_case(t,a,e,w);self.assertEqual(p['action'],a);self.assertIsNone(r);self.assertIsNotNone(n)
    def test_no_recovery(self):
        for t,a,e,w in [('Non rinunciamo alla prima tappa che resta in programma','REMOVE_NEXT',[],'preserve_stop_confirmation'),('Forse la meta a Bra lascia il posto a Cuneo','REPLACE_DESTINATION',[('PREVIOUS_PLACE','Bra'),('PLACE','Cuneo')],'preserve_or_change_scope_confirmation'),('Mantieni la meta, vorrei fare una fermata a Bra','ADD_PLACE',[('PLACE','Bra')],'invalid_span'),('Non cambiare la meta, vorrei fare una tappa a Bra e poi a Alba','ADD_PLACE',[('PLACE','Bra')],'preserve_or_change_scope_confirmation')]:
            with self.subTest(t=t):self.assertEqual(self.run_case(t,a,e,w)[0]['action'],'REJECT')
    def test_scope_and_no_relabel(self):
        t='Scegli Bra come punto finale, non cambiare le tappe';p=pred(t,'REPLACE_DESTINATION',[('PLACE','Bra')]);self.assertEqual(refine(t,p,p,p,None)[0],p)
        t='Mantieni la meta, vorrei fare una tappa a Bra';p=pred(t,'ADD_PLACE',[('PLACE','Bra')]);q=pred(t,'ADD_PLACE',[]);base=dict(p,action='REJECT',entities=[]);self.assertEqual(refine(t,p,q,base,'preserve_or_change_scope_confirmation')[0],base)
if __name__=='__main__':unittest.main()

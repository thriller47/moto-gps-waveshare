import unittest
from build_unified_v9 import convert, key, load, spans


def row(text, action, entities=()):
    return dict(id='x',text=text,action=action,entities=list(entities))


def ent(text, role, value):
    a=text.index(value)
    return dict(role=role,start=a,end=a+len(value),text=value)


class ContractTests(unittest.TestCase):
    def test_route_preferences(self):
        text='Portami ad Alba'
        r=dict(id='x',text=text,tags=['POINT_TO_POINT','ASPHALT_ONLY','CURVY_LOW'],entities=[ent(text,'DESTINATION','Alba')])
        p,_=convert(r,'v72')
        self.assertEqual(p['intent'],'NEW_ROUTE')
        self.assertEqual(set(p['preferences']),{'ASPHALT_ONLY','CURVY_LOW'})
        self.assertEqual(len(p['preference_known']),30)

    def test_context_masks_and_role(self):
        text='Aggiungi Alba'
        p,_=convert(row(text,'ADD_PLACE',[ent(text,'PLACE','Alba')]),'v8e')
        self.assertEqual(p['entities'][0]['role'],'WAYPOINT')
        self.assertEqual(p['preference_known'],[])
        self.assertIsNone(p['preferences'])
        self.assertTrue(p['entity_supervised'])

    def test_replacement_previous_place(self):
        text='Cambia Alba con Cuneo'
        p,_=convert(row(text,'REPLACE_DESTINATION',[ent(text,'PREVIOUS_PLACE','Alba'),ent(text,'PLACE','Cuneo')]),'v8e')
        self.assertEqual([e['role'] for e in p['entities']],['PREVIOUS_PLACE','DESTINATION'])

    def test_recovered_route_unknown_preferences(self):
        text='Avvia una nuova navigazione per Alba'
        review=dict(text=text,category='new_route_candidate',status='route_relabel_candidate')
        proposal=dict(text=text,status=review['status'],proposal=dict(intent='NEW_ROUTE',entities=[ent(text,'DESTINATION','Alba')]))
        p,_=convert(row(text,'REJECT'),'v8e',review,proposal)
        self.assertEqual(p['intent'],'NEW_ROUTE')
        self.assertEqual(p['preference_known'],[])

    def test_no_action_masks(self):
        text='Non eliminare Alba'
        p,_=convert(row(text,'REJECT'),'v8e',dict(text=text,category='preserve_no_action'))
        self.assertEqual(p['intent'],'NO_ACTION')
        self.assertFalse(p['entity_supervised'])
        self.assertEqual(p['preference_known'],[])

    def test_deferred_decimal(self):
        text='Cerca un caffè tra 3,5 km'
        self.assertEqual(convert(row(text,'REJECT'),'v8e',dict(text=text,category='decimal_needs_policy')),(None,'decimal_needs_policy'))

    def test_missing_review_and_invalid_span(self):
        with self.assertRaises(ValueError): convert(row('Non andare','REJECT'),'v8e')
        with self.assertRaises(ValueError): spans('Alba',[dict(role='DESTINATION',start=0,end=3,text='Alba')])

    def test_collision_key_and_hash(self):
        self.assertEqual(key('Caffè a L’Aquila!'),key('caffe a l aquila'))
        with self.assertRaises(ValueError): load(b'{}\n','bad')


if __name__=='__main__': unittest.main()

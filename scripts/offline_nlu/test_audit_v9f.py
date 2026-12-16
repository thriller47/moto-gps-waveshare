import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from audit_v9f import audit, frozen, pref_conflict
from build_unified_v9 import digest


def row(text, known=True, positive=False):
    return dict(text=text, intent='NEW_ROUTE', entities=[], entity_supervised=True,
                preference_known=['P'] if known else [],
                preferences=(['P'] if positive else []) if known else None)


class AuditTest(unittest.TestCase):
    def test_mask(self):
        self.assertFalse(pref_conflict([row('a', False), row('b', positive=True)]))
        self.assertTrue(pref_conflict([row('a'), row('b', positive=True)]))

    def test_words(self):
        data = audit([row('ANZI, anzi'), row('avanzino'), row('non passiamo più')], [])
        self.assertEqual(data['cues']['anzi']['rows'], 1)
        self.assertEqual(data['cues']['removal']['rows'], 1)

    def test_overlap(self):
        a, b = row('via A'), row('via B')
        for r in [a, b]:
            r['entities'] = [dict(role='DESTINATION', start=4, end=5)]
        result = audit([a], [b])
        self.assertEqual(result['validation_pattern_overlap'], 1)
        self.assertEqual(result['validation_text_overlap'], 0)

    def test_cap_keeps_domains_labels_and_masks(self):
        a = dict(row('a'), source='first')
        rows = [a, a, dict(a, source='second'), dict(a, preferences=['P']),
                dict(a, preference_known=[])]
        caps = audit(rows, [])['cap_sensitivity']
        self.assertEqual(caps['1']['sources'], {'first': 3, 'second': 1})
        self.assertEqual(caps['2']['total'], 5)
        self.assertEqual(caps['uncapped']['total'], len(rows))

    def test_frozen(self):
        with TemporaryDirectory() as root:
            path = Path(root)/'sample'
            path.write_bytes(b'{}')
            self.assertEqual(frozen(path, (digest(b'{}'), 1)), [{}])
            with self.assertRaises(ValueError):
                frozen(path, (digest(b'{}'), 2))
            with self.assertRaises(ValueError):
                frozen(path, (digest(b'[]'), 1))


if __name__ == '__main__':
    unittest.main()

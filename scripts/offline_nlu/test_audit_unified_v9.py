import unittest
from audit_unified_v9 import audit, key, record


def row(text, source, positive=True, split="train"):
    return dict(text=text, source=source, positive=positive, split=split, id=text,
                labels=[], entities=[])


class AuditTests(unittest.TestCase):
    def test_normalization(self):
        self.assertEqual(key("Portami a L’Aquila!"), key("portami a l aquila"))

    def test_cross_negative_quarantine(self):
        r = audit([row("Portami ad Alba", "v72"), row("portami ad alba", "v8e", False)])
        self.assertEqual(r["conflict_types"], {"cross_positive_negative":1})
        self.assertEqual(r["quarantined_train_rows"], 2)
        self.assertEqual(r["candidates"], [])

    def test_heldout_precedence(self):
        r = audit([row("Vai a Cuneo", "v72"), row("vai a cuneo!", "v8e", False, "blind")])
        self.assertEqual(r["leakage_keys"], 1)
        self.assertEqual(r["quarantined_train_rows"], 1)

    def test_negative_not_global_reject(self):
        r = audit([row("Non cambiare nulla", "v8e", False)])
        self.assertEqual(r["candidates"][0]["label"], "negative_needs_review")

    def test_invalid_span(self):
        with self.assertRaises(ValueError):
            record(dict(id="x", text="Alba", split="train", action="ADD_PLACE",
                        entities=[dict(start=0,end=3,text="Alba",role="PLACE")]), "v8e")


if __name__ == "__main__":
    unittest.main()

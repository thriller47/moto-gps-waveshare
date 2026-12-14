import unittest
from context_quant_v8e1_metrics import accepted, compare_case, count_case, summarize, gates


def span(role, start=0, end=4):
    return dict(role=role, start=start, end=end)


def prediction(action, entities=(), joint=.9, index=None):
    p = dict(action=action, entities=list(entities))
    if index is not None:
        p["stop_index"] = index
    return dict(raw=p, conditioned=p, guarded=p, reason=None, joint=joint)


class ComparisonTests(unittest.TestCase):
    def test_threshold(self):
        self.assertTrue(accepted(prediction("REMOVE_NEXT", joint=.8)))
        self.assertFalse(accepted(prediction("REMOVE_NEXT", joint=.7999)))
        self.assertFalse(accepted(prediction("REJECT", joint=1.)))

    def test_historical_projection(self):
        row = dict(action="REPLACE_DESTINATION", entities=[span("PLACE")], split="heldout")
        p = prediction("REPLACE_DESTINATION", [span("PLACE"), span("PREVIOUS_PLACE", 8, 12)])
        self.assertEqual(count_case(row, p)["correct"], 1)
        row["split"] = "manual"
        self.assertEqual(count_case(row, p)["wrong"], 1)

    def test_reject_and_wrong_reference(self):
        row = dict(action="REJECT", entities=[], split="blind")
        fp = prediction("REJECT")
        q = prediction("REMOVE_NEXT")
        self.assertTrue(compare_case(row, fp, q)["new_wrong"])
        self.assertEqual(count_case(row, q)["false_accept"], 1)
        self.assertFalse(compare_case(row, q, q)["new_wrong"])
        self.assertTrue(compare_case(row, q, prediction("ADD_PLACE", [span("PLACE")]))["new_wrong"])
        row = dict(action="MOVE_UP", entities=[span("STOP_NUMBER")], split="manual")
        p = prediction("MOVE_UP", row["entities"], index=4)
        changed = prediction("MOVE_UP", row["entities"], index=5)
        self.assertTrue(compare_case(row, p, changed)["accepted_index_changed"])
        self.assertTrue(compare_case(row, p, prediction("REJECT"))["lost_correct"])

    def test_gates(self):
        def stats(valid, correct, wrong=0):
            return summarize(dict(total=valid, valid=valid, accepted=correct+wrong,
                                  correct=correct, wrong=wrong, false_accept=0))
        fp = stats(1000, 960)
        quant = stats(1000, 955)
        splits = dict(manual=dict(fp32=stats(100, 95), int8=stats(100, 94)),
                      regression=dict(fp32=stats(4, 4), int8=stats(4, 4)))
        self.assertTrue(gates(fp, quant, splits, {}, 0, 100, 50)["passed"])
        self.assertFalse(gates(fp, quant, splits, {"new_wrong": 1}, 0, 100, 50)["passed"])
        self.assertFalse(gates(fp, quant, splits, {}, 1, 100, 50)["passed"])
        splits["manual"]["int8"] = stats(100, 92)
        self.assertFalse(gates(fp, quant, splits, {}, 0, 100, 50)["passed"])


if __name__ == "__main__":
    unittest.main()

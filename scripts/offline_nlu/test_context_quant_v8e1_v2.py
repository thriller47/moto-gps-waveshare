import unittest
from context_quant_v8e1_v2_plan import BASE, select_nodes, screen_rows, screen_gate, fallback_configs


class PlanTests(unittest.TestCase):
    def setUp(self):
        self.names = [f"/encoder/transformer/layer.{i}/{part}/MatMul"
                      for i in range(6)
                      for part in ("attention/q_lin", "attention/k_lin", "attention/v_lin",
                                   "attention/out_lin", "ffn/lin1", "ffn/lin2")]

    def test_select(self):
        for scope, size in (("all", 36), ("first3", 18), ("ffn", 12), ("first1", 6), ("last1", 6)):
            self.assertEqual(len(select_nodes(self.names, scope)), size)
        self.assertTrue(all("/ffn/" in n for n in select_nodes(self.names, "ffn")))
        with self.assertRaises(ValueError):
            select_nodes(self.names[:-1], "all")

    def test_sample(self):
        rows = [dict(split="validation", action=action, id=f"{action}-{i}")
                for action, n in [(f"A{j}", 40) for j in range(9)]+[("REMOVE_NEXT", 8), ("REJECT", 90)]
                for i in range(n)]
        rows += [dict(split="regression", action="A0", id=f"r-{i}") for i in range(4)]
        rows += [dict(split="blind", action="A0", id="blind-1")]
        selected = screen_rows(rows)
        self.assertEqual(len(selected), 122)
        self.assertEqual(selected, screen_rows(list(reversed(rows))))
        self.assertFalse(any(r["split"] == "blind" for r in selected))

    def test_screen_gate(self):
        fp = dict(correct=100, valid=102)
        self.assertTrue(screen_gate(fp, dict(correct=95), {}, 4)["passed"])
        self.assertFalse(screen_gate(fp, dict(correct=94), {}, 4)["passed"])
        self.assertFalse(screen_gate(fp, dict(correct=100), {"new_wrong": 1}, 4)["passed"])
        self.assertFalse(screen_gate(fp, dict(correct=100), {}, 3)["passed"])

    def test_fallback(self):
        for base in BASE:
            configs = fallback_configs(base)
            self.assertEqual([c["scope"] for c in configs], ["first3", "ffn", "first1", "last1"])
            self.assertTrue(all(c["signed"] == base["signed"] and c["reduce_range"] == base["reduce_range"]
                                for c in configs))


if __name__ == "__main__":
    unittest.main()

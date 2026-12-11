import tempfile
import unittest
from pathlib import Path

from analyze_esp_e0 import summarize, measured_power, compare

HASH="a"*64
LOG=f"""I (1) board: DISPLAY_PROFILE requested_mhz=30 TE_wait=off auto_bench=on
I (2) board: BENCH_HEAP phase=-1 next=0 internal_min=42000 dma_min=33000 psram_min=1000000 internal_largest=47000 dma_largest=44000 psram_largest=2000000
I (3) nav: REPLAY_BEGIN mode=Standard hash={HASH} source_start_ms=367106 duration_ms=120000 events=656
I (4) CORE_PERF: BENCH_CORE phase=0 CPU0=24 CPU1=88 UI=10 LVGL=43 BLE=0
I (5) board: BENCH_DISPLAY phase=0 elapsed_ms=120000 frames=3750 render_avg_us=26000 render_max_us=52000 te_avg_us=0 dma_avg_us=1900 flush_avg_us=1500 over34=600 te_timeouts=0
I (6) board: BENCH_HEAP phase=0 next=-1 internal_min=41464 dma_min=33732 psram_min=999000 internal_largest=46000 dma_largest=43000 psram_largest=1990000
I (7) nav: REPLAY_DONE hash={HASH} planned_ms=120000 actual_ms=120019 events=656/656 max_late_ms=20 late_over_100ms=0 max_batch=4
I (8) nav: BENCH_NAV phase=0 elapsed_ms=120025 frames=4200 projection_avg_us=2485 projection_max_us=4500 lock_max_us=50000 apply_max_us=9000 lock_timeouts=0
I (9) nav: BENCH_DONE phases=1 replay=1; rebooting normal profile
ESP-ROM:esp32s3
"""

class E0Test(unittest.TestCase):
    def test_complete(self):
        r=summarize(LOG)
        self.assertTrue(r["technical_gate"])
        self.assertEqual(r["display"]["fps"],31.25)
        self.assertEqual(r["heap"]["internal_min"],41464)
        self.assertIsNone(r["power"])
        self.assertTrue(r["reboot_observed"])

    def test_incomplete(self):
        for log in (LOG.replace("656/656","655/656"),LOG.replace("BENCH_DONE","OTHER"),
                    LOG+LOG,LOG.replace("BENCH_NAV","OTHER")):
            with self.assertRaises(ValueError):
                summarize(log)

    def test_failed_gate(self):
        self.assertFalse(summarize(LOG.replace("lock_timeouts=0","lock_timeouts=1"))["technical_gate"])
        self.assertFalse(summarize(LOG.replace("CPU0=24","CPU0=-1"))["technical_gate"])

    def test_compare(self):
        a=summarize(LOG)
        b=summarize(LOG.replace("projection_avg_us=2485","projection_avg_us=1242"))
        self.assertAlmostEqual(compare(a,b)["navigation.projection_avg_us"]["delta_pct"],-50.020,places=3)
        with self.assertRaises(ValueError):
            compare(a,summarize(LOG.replace(HASH,"b"*64)))
        with self.assertRaises(ValueError):
            compare(a,summarize(LOG.replace("TE_wait=off","TE_wait=on")))

    def test_external_power(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"power.csv"
            p.write_text("t_s,voltage_v,current_ma\n0,5,100\n60,5,100\n121,5,100\n")
            r=measured_power(p,120)
            self.assertEqual(r["mean_current_ma"],100)
            self.assertEqual(r["mean_power_mw"],500)
            self.assertAlmostEqual(r["energy_mwh"],16.666667,places=6)
            with self.assertRaises(ValueError):
                measured_power(p,122)

if __name__=="__main__":
    unittest.main()

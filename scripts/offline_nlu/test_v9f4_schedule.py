import unittest
from v9f4_schedule import train_spec, validation_updates, slices
from prepare_v9f3 import PINS


class ScheduleTest(unittest.TestCase):
    def test_pins(self):
        for size in (10000,12000):
            self.assertEqual(train_spec(size,'epochs','base'),(PINS[size],size))
            self.assertEqual(train_spec(size,'matched','base'),(PINS[size],size))
        self.assertEqual(train_spec(None,'epochs','base'),('base',17729))
        for size,budget in [(5000,'epochs'),(None,'matched'),(12000,'invalid')]:
            with self.assertRaises(ValueError):
                train_spec(size,budget,'base')

    def test_horizons(self):
        self.assertEqual(validation_updates(17729,'epochs'),[1109,2218,3327])
        self.assertEqual(validation_updates(12000,'matched'),[1109,2218,3327])
        self.assertEqual(validation_updates(12000,'epochs'),[750,1500,2250])
        self.assertEqual(validation_updates(10000,'epochs'),[625,1250,1875])

    def test_midpass_resume(self):
        self.assertEqual(list(slices(12000,0,1109)),[(1,0,750),(2,0,359)])
        self.assertEqual(list(slices(12000,1109,2218)),[(2,359,750),(3,0,718)])
        self.assertEqual(list(slices(12000,2218,3327)),[(3,718,750),(4,0,750),(5,0,327)])
        for rows in (10000,12000,17729):
            end=validation_updates(rows,'matched')[-1]
            def flatten(seq):
                return [(p,i) for p,a,b in seq for i in range(a,b)]
            chunks=flatten(s for start,stop in [(0,1109),(1109,2218),(2218,end)] for s in slices(rows,start,stop))
            self.assertEqual(chunks,flatten(slices(rows,0,end)))
            self.assertEqual(len(chunks),end)

    def test_invalid(self):
        with self.assertRaises(ValueError):
            list(slices(16,3,3))


if __name__=='__main__':
    unittest.main()

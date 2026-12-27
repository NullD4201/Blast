import unittest
from pathlib import Path

from run import run, slow


class GuardTests(unittest.TestCase):
    def test_three_consecutive(self):
        self.assertTrue(slow({"tps_by_10s": [20, 20, 20, 14.9, 14, 10]}))
        self.assertFalse(slow({"tps_by_10s": [14, 14, 15, 14, 14, 20]}))

    def test_scope_independent_of_bot_tps(self):
        for scope in ("busy", "global"):
            with self.subTest(scope=scope):
                readings = [[v, 10, 100] for v in [20, 20, 14, 16, 13, 16, 15, 14, 13, 16, 20, 20]]
                data = {"tps_by_10s": [20]*6, scope: readings}
                self.assertTrue(slow(data))
                readings[6][0] = 16
                self.assertFalse(slow(data))

    def test_reject_paths_and_invalid_modes_before_launch(self):
        for name in ("../world", "newI200-1", "verifyS10-1", "denseR10-1", "newT60-1"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                run(Path("unused"), name)

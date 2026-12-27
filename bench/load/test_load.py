import unittest
from pathlib import Path

from run import reconnect_ms, run, slow


class GuardTests(unittest.TestCase):
    def test_reconnect_timing(self):
        cut = b"[STDOUT]: CUT Bot21 fin 2026-12-27T06:43:05.583168200Z\n"
        back = b"[STDOUT]: BACK Bot21 2026-12-27T06:43:07.020538200Z\n"
        self.assertEqual(reconnect_ms(cut + back, "fin"), [1437])
        with self.assertRaises(ValueError):
            reconnect_ms(cut + back, "reset")
        for invalid in (cut, back, cut + cut, cut + back.replace(b"21", b"22")):
            with self.assertRaises(ValueError):
                reconnect_ms(invalid)

    def test_study_rejects_invalid_parameters_before_launch(self):
        for settings in (("wide", 128, "base"), ("cache", 16, "unknown"), ("bad", 16, "profile")):
            with self.subTest(settings=settings), self.assertRaises(ValueError):
                run(Path("unused"), "replayL60-1", study=settings)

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

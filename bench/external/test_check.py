import contextlib
import csv
import io
import tempfile
import unittest
from pathlib import Path

import check


class EvidenceTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name) / "sample.csv"
        self.rows = {}
        for i, (key, (_, kind)) in enumerate(check.schedule()):
            start = ((i - 1) % 30) * 2000000
            elapsed = 10000 if kind == "reconnect" else 20000
            self.rows[key] = dict(session=key, result="ok", cache="cold" if kind == "first" else "warm",
                                  start_ms=start, ready_ms=start + elapsed,
                                  end_ms=start + elapsed + (1800000 if key.endswith("first-01") else 1000),
                                  rtt_ms=30, jitter_ms=3, sent=100, lost=1,
                                  **dict.fromkeys(check.CHECKS, 1))

    def evaluate(self):
        with self.path.open("w", newline="", encoding="utf8") as stream:
            writer = csv.DictWriter(stream, fieldnames=check.FIELDS)
            writer.writeheader()
            writer.writerows(self.rows.values())
        with contextlib.redirect_stdout(io.StringIO()):
            return check.evaluate(self.path)

    def test_blank_and_no_overwrite(self):
        check.template(self.path)
        with self.assertRaises(FileExistsError):
            check.template(self.path)
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(check.evaluate(self.path), "PENDING")

    def test_nearest_rank_per_line(self):
        self.assertEqual(self.evaluate(), "PASS")
        self.rows["A-reconnect-01"]["ready_ms"] += 1
        self.assertEqual(self.evaluate(), "PASS")
        self.rows["A-reconnect-02"]["ready_ms"] += 1
        self.assertEqual(self.evaluate(), "FAIL")

    def test_continuous_overlap(self):
        self.rows["B-first-01"]["end_ms"] -= 1
        self.assertEqual(self.evaluate(), "FAIL")

    def test_one_line(self):
        for key in self.rows:
            if key.startswith("B-"):
                self.rows[key] = dict(session=key)
        self.assertEqual(self.evaluate(), "PENDING")

    def test_cold_reconnect(self):
        self.rows["A-reconnect-01"]["cache"] = "cold"
        self.assertEqual(self.evaluate(), "PENDING")

    def test_failure_without_timing(self):
        self.rows["B-recover-05"] = dict(session="B-recover-05", result="fail")
        self.assertEqual(self.evaluate(), "FAIL")

    def test_integrity(self):
        for flag in check.CHECKS:
            with self.subTest(flag=flag):
                self.rows["A-first-01"][flag] = 0
                self.assertEqual(self.evaluate(), "FAIL")
                self.rows["A-first-01"][flag] = 1

    def test_invalid_measurements(self):
        for field, value in [("lost", 101), ("sent", 0), ("jitter_ms", -1), ("ready_ms", 0),
                             ("end_ms", 2100000), ("session", "A-first-02"), ("saved", "")]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                original = self.rows["A-first-01"].copy()
                self.rows["A-first-01"][field] = value
                try:
                    self.evaluate()
                finally:
                    self.rows["A-first-01"] = original

    def test_missing_row(self):
        del self.rows["LAN-01"]
        with self.assertRaises(ValueError):
            self.evaluate()

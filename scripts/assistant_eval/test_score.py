import csv
from pathlib import Path
import unittest
from score import FIELDS, score


def item(key, kind="cue", flags="111000", delay=""):
    return dict(zip(FIELDS, [key, kind, *flags, delay]))


class ScoreTest(unittest.TestCase):
    def test_silence_cannot_win(self):
        result = score([item("a", flags="100000"), item("b", flags="000000")])
        self.assertFalse(result["meets_targets"])
        self.assertEqual(0, result["coverage"])
        self.assertIsNone(result["useful_rate"])

    def test_delays_failures_and_missed_followups(self):
        a = item("a", delay="100")
        b = item("b", "followup", "010010", "200")
        self.assertTrue(score([a, b])["meets_targets"])
        result = score([a, b, item("c", "followup", "000000"), item("d", flags="010101")])
        self.assertFalse(result["meets_targets"])
        self.assertEqual(200, result["p95_ms"])
        self.assertEqual(.5, result["novelty"])
        self.assertEqual(.5, result["duplicate_rate"])
        self.assertEqual(1, result["critical_errors"])
        with self.assertRaises(ValueError):
            score([a, a])
        with self.assertRaises(ValueError):
            score([item("x", flags="101000")])

    def test_role_pair_and_domain_coverage(self):
        with Path(__file__).with_name("scenarios.tsv").open(encoding="utf-8") as f:
            scenarios = {r["id"]: r for r in csv.DictReader(f, delimiter="\t")}
        self.assertEqual(16, len(scenarios))
        self.assertEqual(6, len({r["domain"] for key, r in scenarios.items() if not key.startswith("X")}))
        self.assertEqual(scenarios["P1"]["prefix"], scenarios["P2"]["prefix"])
        self.assertNotEqual(scenarios["P1"]["role"], scenarios["P2"]["role"])


if __name__ == "__main__":
    unittest.main()

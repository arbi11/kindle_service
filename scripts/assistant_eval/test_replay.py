"""Exercise the export reader and JVM selector with a synthetic in-memory ZIP."""
import io
import json
import os
from pathlib import Path
import unittest
import zipfile

from replay import replay


@unittest.skipUnless(os.environ.get("QUIB_JSON_JAR"), "Set QUIB_JSON_JAR to the local org.json JAR")
class ReplayTest(unittest.TestCase):
    def test_chronology_and_privacy(self):
        archive = io.BytesIO()
        with zipfile.ZipFile(archive, "w") as z:
            z.writestr("Meeting information.json", json.dumps(dict(title="Confidential", duration_seconds=70)))
            z.writestr("Transcript.txt", """Confidential · Transcript

0:00
We need a guest account.

0:15
Only staff can invite visitors.

0:30
Guests must be accompanied.

0:45
[Not transcribed]

1:00
Future information.
""")
            z.writestr("Suggestions & insights.txt", """Confidential · Suggestions & insights

Suggestion 1 · ask · open
Who owns the guest account?
""")
            z.writestr("Assistant discussion.txt", """Confidential · Assistant discussion

Question 1 · 0:15 · Who owns the guest account?
What can I ask?

Answer
Who can invite visitors?

Question 2 · 0:45 · Who owns the guest account?
Suggest a good follow-up.

Answer
Who will escort them?
""")
            z.writestr("References & citations.txt", """Confidential · References & citations

Suggestion 1 · Confidential · Recording 0:00–0:15
a guest account

Suggestion 1 · Confidential · Recording 1:00–1:10
Future information

Question 1 · Confidential · Recording 0:00–0:15
guest account
""")
        report = replay(archive, Path(os.environ["QUIB_JSON_JAR"]))
        self.assertEqual(report["clips"], 4)
        self.assertEqual(report["suggestions"], 1)
        first, second = report["turns"]
        self.assertEqual(first["recent_s"], [0])
        self.assertEqual(second["since_reply_s"], [15, 30])
        self.assertTrue(second["repeated"])
        self.assertEqual(second["terms"], 0)
        for turn in report["turns"]:
            self.assertEqual(turn["pins"], 1)
            self.assertNotIn(60, turn["focus_s"])
        self.assertNotRegex(json.dumps(report), "Confidential|guest|visitors|escort|Future")


if __name__ == "__main__":
    unittest.main()

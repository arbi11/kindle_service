"""Exercise the Android meeting assistant migration and triggers on SQLite."""
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess
import tempfile
import unittest


JAVA = Path(__file__).resolve().parents[1] / "android/app/src/main/java/com/arbi11/quib27"
PROBE = """
import java.util.function.Consumer;
class Probe {
    public static void main(String[] args) {
        MeetingAssistant.create(System.out::println);
    }
}
"""


@unittest.skipUnless(shutil.which("java"), "Requires a Java 17+ source launcher")
class MeetingAssistantTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        source = (JAVA / "MeetingAssistant.java").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as directory:
            probe = Path(directory) / "Probe.java"
            probe.write_text(PROBE + source[source.index("final class MeetingAssistant"):], encoding="utf-8")
            sql = subprocess.check_output(["java", str(probe)], text=True, timeout=45)
        cls.migration = sql.splitlines()

    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.execute("PRAGMA foreign_keys=ON")
        store = (JAVA / "Store.java").read_text(encoding="utf-8")
        for ddl in re.findall(r'"(CREATE TABLE (?:projects|sources|sessions|evidence|cards|questions|events)\(.*?'
                              r'|ALTER TABLE questions ADD COLUMN .*?'
                              r'|ALTER TABLE sessions ADD COLUMN focus_card.*?)"', store):
            self.db.execute(ddl)
        drive = (JAVA / "DriveQueue.java").read_text(encoding="utf-8")
        self.db.execute(re.search(r'"(ALTER TABLE sessions ADD COLUMN drive_sync.*?)"', drive).group(1))
        # Older sessions exist before the migration. A title or project cannot identify one.
        self.db.executescript("""
            INSERT INTO projects(id,title,brief,created_at) VALUES ('p','Client','',1);
            INSERT INTO sessions(id,project_id,title,drive_sync) VALUES ('a','p','Call',1),('b','p','Call',0);
            INSERT INTO evidence(id,project_id,meeting_id,ordinal,text,transcribed) VALUES
                ('first','p','a',1,'Hello',1),('tail','p','a',2,'',0),('other','p','b',1,'Other',1);
            INSERT INTO questions(id,meeting_id,status,answer) VALUES ('done','a','done','Saved answer');
            INSERT INTO cards(id,meeting_id,title,status) VALUES ('card','a','Who will test?','open');
        """)
        for ddl in self.migration:
            self.db.execute(ddl)

    def choices(self):
        return self.db.execute("SELECT id,assistant_enabled,assistant_epoch,drive_sync FROM sessions ORDER BY id").fetchall()

    def test_existing_and_new_meetings_default_on_independently_of_drive(self):
        self.db.execute("INSERT INTO sessions(id,project_id) VALUES ('c','p')")
        self.assertEqual([('a', 1, 0, 1), ('b', 1, 0, 0), ('c', 1, 0, 1)], self.choices())
        self.assertEqual(0, self.db.execute("SELECT sum(reviewed) FROM evidence").fetchone()[0])
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute("UPDATE sessions SET assistant_enabled=2")

    def test_disabling_skips_reviews_without_stopping_transcription_or_replaying_on_resume(self):
        self.db.execute("UPDATE sessions SET assistant_enabled=0 WHERE id='a'")
        self.assertEqual([('a', 0, 1, 1), ('b', 1, 0, 0)], self.choices())
        self.db.execute("INSERT INTO evidence(id,project_id,meeting_id,ordinal) VALUES ('off','p','a',3)")
        self.assertEqual([('first', 'Hello', 1, 1), ('tail', '', 0, 1), ('off', '', 0, 1)],
                         self.db.execute("SELECT id,text,transcribed,reviewed FROM evidence "
                                         "WHERE meeting_id='a' ORDER BY ordinal").fetchall())
        self.db.executescript("""
            UPDATE evidence SET text='Transcribed',transcribed=1 WHERE id='off';
            UPDATE sessions SET assistant_enabled=1 WHERE id='a';
            UPDATE sessions SET assistant_enabled=1 WHERE id='a';
            UPDATE evidence SET text='Recovered',transcribed=1 WHERE id='tail';
            INSERT INTO evidence(id,project_id,meeting_id,ordinal) VALUES ('new','p','a',4);
        """)
        self.assertEqual([('a', 1, 2, 1), ('b', 1, 0, 0)], self.choices())
        self.assertEqual({'new', 'other'}, {r[0] for r in self.db.execute("SELECT id FROM evidence WHERE reviewed=0")})

    def test_new_meeting_can_start_off_before_first_audio(self):
        self.db.execute("INSERT INTO sessions(id,project_id,assistant_enabled) VALUES ('c','p',0)")
        self.db.execute("INSERT INTO evidence(id,project_id,meeting_id,ordinal) VALUES ('import','p','c',1)")
        self.assertEqual((0, 1), self.db.execute("SELECT transcribed,reviewed FROM evidence WHERE id='import'").fetchone())
        self.assertEqual(('c', 0, 0, 1), self.choices()[-1])

    def test_disable_retires_only_active_work_and_revokes_pending_search_approval(self):
        self.db.executescript("""
            INSERT INTO questions(id,meeting_id,status,web_allowed,web_approved) VALUES
                ('q','a','queued',0,0),('t','a','thinking',0,0),('s','a','queued',1,1),
                ('w','a','thinking',1,1),('other','b','queued',1,1);
            UPDATE sessions SET assistant_enabled=0 WHERE id='a';
            UPDATE sessions SET assistant_enabled=1 WHERE id='a';
        """)
        self.assertEqual({'q': ('error', 0), 't': ('error', 0), 's': ('awaiting_web', 0),
                          'w': ('awaiting_web', 0), 'other': ('queued', 1), 'done': ('done', 0)},
                         {qid: (state, approved) for qid, state, approved in
                          self.db.execute("SELECT id,status,web_approved FROM questions")})
        self.assertEqual(('Saved answer',), self.db.execute("SELECT answer FROM questions WHERE id='done'").fetchone())
        self.assertEqual(('Who will test?', 'open'), self.db.execute("SELECT title,status FROM cards").fetchone())

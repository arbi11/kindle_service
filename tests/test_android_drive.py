"""Run the Android Drive queue's actual triggers on SQLite without a phone or a network."""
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
        System.out.println(DriveQueue.NEXT);
        System.out.println(DriveQueue.ACK);
        System.out.println(DriveQueue.SEED);
        System.out.println(DriveQueue.BEGIN_WRITE);
        System.out.println(DriveQueue.TURN);
        DriveQueue.create(System.out::println);
        System.out.println("V12_UPGRADE");
        DriveQueue.addAssistant(System.out::println);
        System.out.println("V13_UPGRADE");
        DriveQueue.addMeetingChoice(System.out::println);
        System.out.println("V14_UPGRADE");
        MeetingAssistant.create(System.out::println);
    }
}
"""


@unittest.skipUnless(shutil.which("java"), "Requires a Java 17+ source launcher")
class AndroidDriveTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        source = (JAVA / "DriveQueue.java").read_text(encoding="utf-8")
        assistant = (JAVA / "MeetingAssistant.java").read_text(encoding="utf-8")
        source += assistant[assistant.index("final class MeetingAssistant"):]
        with tempfile.TemporaryDirectory() as directory:
            probe = Path(directory) / "Probe.java"
            probe.write_text(PROBE + source[source.index("final class DriveQueue"):], encoding="utf-8")
            sql = subprocess.check_output(["java", str(probe)], text=True, timeout=45)
        create, upgrades = sql.split("V12_UPGRADE\n")
        upgrade, choice = upgrades.split("V13_UPGRADE\n")
        choice, switches = choice.split("V14_UPGRADE\n")
        cls.switch_sql = switches.splitlines()
        cls.next_sql, cls.ack_sql, cls.seed_sql, cls.begin_write, cls.turn_sql, *cls.queue_schema = create.splitlines()
        cls.upgrade_sql = upgrade.splitlines()
        cls.choice_sql = choice.splitlines()

    def connect(self):
        self.db = sqlite3.connect(self.path)
        self.addCleanup(self.db.close)
        self.db.execute("PRAGMA foreign_keys=ON")

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "fixture.sqlite"
        self.connect()
        self.create_library(self.queue_schema)

    def create_library(self, queue_schema):
        # Pull the affected tables (and their FK targets) from the Android migrations.
        store = (JAVA / "Store.java").read_text(encoding="utf-8")
        for ddl in re.findall(r'"(CREATE TABLE (?:projects|sources|sessions|evidence|cards|questions|events)\(.*?'
                              r'|ALTER TABLE questions ADD COLUMN .*?'
                              r'|ALTER TABLE sessions ADD COLUMN auto_title.*?)"', store):
            self.db.execute(ddl)
        guidance = re.search(r'db\.execSQL\(("CREATE TABLE meeting_guidance\(.*?)\);', store, re.S)
        self.db.execute("".join(re.findall(r'"([^"]*)"', guidance.group(1))))
        for name in ("TranscriptStore", "ClipQueue"):
            source = (JAVA / (name + ".java")).read_text(encoding="utf-8")
            for ddl in re.findall(r'db\.execSQL\(("(?:CREATE TABLE (?:clip_|transcript_)).*?)\);', source, re.S):
                self.db.execute("".join(re.findall(r'"([^"]*)"', ddl)))
        for ddl in queue_schema:
            self.db.execute(ddl)
        self.db.executescript("""
            INSERT INTO projects(id,title,brief,created_at) VALUES ('a','Client','',1),('b','Client','',2);
            INSERT INTO sessions(id,project_id,title) VALUES ('a','a','Review'),('b','a','Review');
            INSERT INTO evidence(id,project_id,meeting_id,ordinal) VALUES ('clip','a','a',1);
        """)

    def enable(self):
        self.db.execute("INSERT INTO drive_enabled VALUES(1)")

    def pending(self):
        return dict(self.db.execute("SELECT k,generation FROM drive_pending"))

    def test_transcription_only_meeting_respects_its_own_drive_choice(self):
        for ddl in self.switch_sql:
            self.db.execute(ddl)
        self.enable()
        self.db.executescript("""
            UPDATE sessions SET drive_sync=0 WHERE id='b';
            INSERT INTO questions(id,meeting_id,status) VALUES ('one','b','queued'),('two','b','thinking');
            UPDATE sessions SET assistant_enabled=0;
            INSERT INTO evidence(id,project_id,meeting_id,ordinal) VALUES ('private','a','b',1);
            UPDATE evidence SET text='Recorded only',transcribed=1;
        """)
        self.assertEqual([('a', 1), ('b', 1)], list(self.db.execute(
            "SELECT meeting_id,reviewed FROM evidence ORDER BY meeting_id")))
        self.assertEqual(2, self.db.execute("SELECT count(*) FROM questions WHERE status='error'").fetchone()[0])
        self.assertEqual({'ma'}, self.pending().keys())
        self.db.execute("UPDATE sessions SET assistant_enabled=1")
        self.assertEqual({'ma'}, self.pending().keys())

    def test_v13_upgrade_enables_existing_meetings_without_losing_pending_work(self):
        self.path = ":memory:"
        self.connect()
        self.create_library(ddl for ddl in self.queue_schema if ddl not in self.choice_sql)
        self.enable()
        self.db.execute("UPDATE evidence SET text='Existing speech'")
        self.db.execute("INSERT INTO questions(id,meeting_id,question) VALUES ('q','b','Why?')")
        before = self.pending()
        self.assertEqual({"ma", "ab"}, before.keys())
        for ddl in self.choice_sql:
            self.db.execute(ddl)
        self.assertEqual({"a": 1, "b": 1}, dict(self.db.execute("SELECT id,drive_sync FROM sessions")))
        self.assertEqual(before, self.pending())
        self.db.execute("UPDATE sessions SET drive_sync=0 WHERE id='a'")
        self.assertEqual({"ab": before["ab"]}, self.pending())

    def test_opt_out_blocks_edits_and_stale_scans_then_resumes_both_files_in_place(self):
        self.enable()
        self.db.executescript("""
            INSERT INTO drive_links VALUES ('scope','ma','folder','v1',1),
                ('scope','ta','transcript','v1',1),('scope','json:a','assistant','v1',1);
            UPDATE sessions SET title='Renamed';
            INSERT INTO questions(id,meeting_id,status) VALUES ('qa','a','queued'),('qb','b','queued');
            UPDATE drive_pending SET blocked='Conflict' WHERE k='aa';
        """)
        before = self.pending()
        self.assertEqual({"ma", "aa", "mb", "ab"}, before.keys())
        self.db.execute("UPDATE sessions SET drive_sync=0 WHERE id='a'")
        other = {k: before[k] for k in ("mb", "ab")}
        self.assertEqual(other, self.pending())
        self.db.executescript("""
            UPDATE sessions SET title='Private',capture_active=1,duration=15 WHERE id='a';
            UPDATE evidence SET text='Private speech',transcribed=1;
            INSERT INTO clip_fixes VALUES ('clip','Correction','gpt-transcribe',1);
            UPDATE questions SET status='done',answer='Private answer' WHERE id='qa';
            INSERT INTO cards(id,meeting_id,title) VALUES ('c','a','Private suggestion');
            INSERT INTO events(id,card_id,origin) VALUES ('e','c','ai_suggestion');
        """)
        self.assertEqual(("Private speech",), self.db.execute("SELECT text FROM evidence WHERE id='clip'").fetchone())
        self.assertEqual(("Private answer",), self.db.execute("SELECT answer FROM questions WHERE id='qa'").fetchone())
        # A library scan can select this meeting just before the user opts out.
        for key in ("ma", "aa"):
            self.db.execute(self.seed_sql, (key,))
        self.assertEqual(other, self.pending())
        self.assertIn(self.db.execute(self.next_sql).fetchone()[0], other)
        self.db.execute("UPDATE projects SET title='New project title' WHERE id='a'")
        self.assertEqual({"pa", "mb", "ab"}, self.pending().keys())
        self.db.execute("UPDATE sessions SET drive_sync=1 WHERE id='a'")
        for key in ("ma", "aa"):
            self.assertEqual(0, self.db.execute(self.ack_sql, (key, before[key])).rowcount)
        self.assertEqual({"pa", "ma", "aa", "mb", "ab"}, self.pending().keys())
        self.assertFalse(self.db.execute("SELECT 1 FROM drive_pending WHERE blocked<>''").fetchone())
        self.assertEqual({"ma": "folder", "ta": "transcript", "json:a": "assistant"},
                         dict(self.db.execute("SELECT k,remote FROM drive_links")))

    def test_disconnected_choice_survives_reopen_restore_and_first_sync(self):
        self.db.execute("UPDATE sessions SET drive_sync=0")
        self.db.execute("UPDATE sessions SET drive_sync=1 WHERE id='b'")
        self.assertEqual({}, self.pending())
        self.db.commit()
        self.db.close()
        self.connect()
        self.assertEqual({"a": 0, "b": 1}, dict(self.db.execute("SELECT id,drive_sync FROM sessions")))
        self.enable()
        for key in ("ma", "aa", "mb", "ab"):
            self.db.execute(self.seed_sql, (key,))
        self.assertEqual({"mb", "ab"}, self.pending().keys())
        self.db.execute("INSERT INTO sessions(id,project_id,drive_sync) VALUES ('private','a',0)")
        self.db.execute("INSERT INTO questions(id,meeting_id) VALUES ('restored','private')")
        self.db.execute("INSERT INTO sessions(id,project_id) VALUES ('new','a')")
        self.assertEqual({"mb", "ab", "mnew", "anew"}, self.pending().keys())

    def test_assistant_json_queries_hide_provisional_answers_and_legacy_searches(self):
        source = (JAVA / "DriveAssistant.java").read_text(encoding="utf-8")

        def rows(name):
            statement = re.search(r"static final String " + name + r"=(.*?);", source, re.S)
            sql = "".join(re.findall(r'"([^"]*)"', statement.group(1)))
            cursor = self.db.execute(sql, ("a",))
            return [dict(zip((c[0] for c in cursor.description), row)) for row in cursor]

        self.db.executescript("""
            INSERT INTO cards(id,meeting_id,status) VALUES ('ca','a','open'),('cb','b','open');
            INSERT INTO events(id,card_id,origin) VALUES
                ('upd','ca','ai_suggestion'),('q','ca','discussion'),('other','cb','ai_suggestion');
            INSERT INTO questions(id,meeting_id,status,question,answer,web_search,web_allowed,web_query) VALUES
                ('q','a','done','Why?','Published',0,0,''),
                ('draft','a','awaiting_web','When?','Private draft',0,1,'Private query'),
                ('old','a','done','Private query','Legacy',1,0,'Private query'),
                ('web','a','done','Who?','Researched',1,1,'Private query'),
                ('other','b','done','Another meeting','Other',0,0,'');
        """)
        self.assertEqual([('ca', 'upd')], [(c["id"], c["update_id"]) for c in rows("CARDS")])
        turns = rows("QUESTIONS")
        self.assertEqual([('q', 'Published'), ('draft', None), ('web', 'Researched')],
                         [(q["id"], q["answer"]) for q in turns])
        self.assertEqual("ca", turns[0]["discussion_id"])
        self.assertNotIn("Private", repr(turns))
        self.db.execute("UPDATE cards SET status='dismissed' WHERE id='ca'")
        self.assertEqual([], rows("CARDS"))
        self.assertEqual(turns, rows("QUESTIONS"))

    def test_disabled_ignores_changes_and_enrollment_survives_reopen(self):
        self.assertEqual({}, self.pending())
        self.enable()
        for key in ("pa", "pb", "ma", "mb", "aa", "ab"):
            self.db.execute(self.seed_sql, (key,))
        self.assertEqual({"pa", "pb", "ma", "mb", "aa", "ab"}, self.pending().keys())
        before = self.pending()
        self.db.commit()
        self.db.close()
        self.connect()
        self.assertEqual(before, self.pending())
        self.db.execute("UPDATE projects SET title='New' WHERE id='a'")
        self.db.execute("UPDATE sessions SET title='New' WHERE id='b'")
        self.assertEqual({"pa", "mb"}, {key for key, gen in self.pending().items() if gen != before[key]})
        self.db.execute("DELETE FROM drive_enabled")
        self.db.execute("DELETE FROM drive_pending")
        self.db.execute("UPDATE sessions SET title='Offline'")
        self.db.execute("UPDATE evidence SET text='Offline', transcribed=1")
        self.db.execute("INSERT INTO questions(id,meeting_id,question) VALUES ('q','a','Offline')")
        self.db.execute("INSERT INTO cards(id,meeting_id,title) VALUES ('c','b','Offline')")
        self.db.execute("INSERT INTO events(id,card_id,origin) VALUES ('e','c','ai_suggestion')")
        self.db.execute("INSERT INTO meeting_guidance(meeting_id,reset_at) VALUES ('a',10)")
        self.assertEqual({}, self.pending())

    def test_lost_update_invalidates_only_the_destination_digest_until_verified(self):
        self.enable()
        for scope in ("first", "second"):
            self.db.execute("INSERT INTO drive_links VALUES (?, 'ta', 'saved-id', 'verA', 10)", (scope,))
        self.db.execute("UPDATE evidence SET text='changed' WHERE id='clip'")
        self.db.execute(self.begin_write, ("first", "ta"))
        self.db.commit()
        self.db.close()
        self.connect()
        self.db.execute("UPDATE evidence SET text='original' WHERE id='clip'")
        self.assertEqual([("first", "saved-id", ""), ("second", "saved-id", "verA")],
                         list(self.db.execute("SELECT scope,remote,digest FROM drive_links ORDER BY scope")))
        self.assertEqual({"ma"}, self.pending().keys())

    def test_delete_clears_blocked_work_without_removing_remote_links(self):
        self.enable()
        self.db.execute("INSERT INTO drive_links VALUES ('drive','ta','file-id','a',1)")
        self.db.execute("INSERT INTO drive_links VALUES ('drive','aa','assistant-id','a',1)")
        self.db.execute("UPDATE sessions SET title='Client call' WHERE id='a'")
        self.db.execute("INSERT INTO cards(id,meeting_id,title) VALUES ('c','a','Ask')")
        self.db.execute("INSERT INTO questions(id,meeting_id,status) VALUES ('q','a','done'),('r','b','done')")
        self.db.execute("INSERT INTO events(id,card_id,origin) VALUES ('q','c','discussion')")
        self.db.execute("INSERT INTO meeting_guidance(meeting_id,reset_at) VALUES ('a',10)")
        self.db.execute("UPDATE drive_pending SET blocked='Retry later'")
        self.assertEqual({"ma", "aa", "ab"}, self.pending().keys())
        self.db.execute("DELETE FROM sessions WHERE id='a'")
        self.assertEqual({"ab"}, self.pending().keys())
        self.db.execute("DELETE FROM projects WHERE id='a'")
        self.assertEqual({}, self.pending())
        self.assertEqual({"file-id", "assistant-id"}, {r for r, in self.db.execute("SELECT remote FROM drive_links")})

    def test_new_folders_keep_distinct_ids_and_an_old_ack_cannot_drop_a_rename(self):
        self.enable()
        self.db.execute("INSERT INTO projects(id,title,brief,created_at) VALUES ('c','Client','',3)")
        self.db.execute("INSERT INTO sessions(id,project_id,title) VALUES ('c','c','Review'),('d','c','Review')")
        first = self.pending()
        self.assertEqual({"pc", "mc", "md", "ac", "ad"}, first.keys())
        self.db.execute("UPDATE sessions SET title='Renamed', auto_title=0 WHERE id='c'")
        self.assertEqual(0, self.db.execute(self.ack_sql, ("mc", first["mc"])).rowcount)
        self.assertEqual(1, self.db.execute(self.ack_sql, ("mc", self.pending()["mc"])).rowcount)
        self.assertEqual({k: v for k, v in first.items() if k != "mc"}, self.pending())

    def test_project_context_is_not_a_transcript(self):
        self.enable()
        self.db.execute("INSERT INTO sources(id,project_id,kind) VALUES ('file','a','pdf')")
        self.db.execute("INSERT INTO evidence(id,project_id,context_id,ordinal,text,transcribed) "
                        "VALUES ('page','a','file',1,'Attachment',1)")
        self.db.execute("UPDATE evidence SET text='Updated attachment' WHERE id='page'")
        self.db.execute("UPDATE projects SET brief='Project background'")
        self.assertEqual({}, self.pending())

    def test_v12_upgrade_requires_new_consent_and_preserves_saved_ids(self):
        # Reproduce v12 by removing just the additive triggers, then run the actual upgrade.
        for ddl in self.upgrade_sql:
            self.assertIn(ddl, self.queue_schema)
            self.db.execute("DROP TRIGGER " + ddl.split()[2])
        self.enable()
        self.db.execute("INSERT INTO drive_links VALUES ('scope','ta','existing','digest',20)")
        self.db.execute("UPDATE evidence SET text='Before upgrade'")
        self.db.execute("INSERT INTO questions(id,meeting_id,status) VALUES ('old','a','thinking')")
        self.assertEqual({"ma"}, self.pending().keys())
        store = (JAVA / "Store.java").read_text(encoding="utf-8")
        upgrade = re.search(r'else if\(oldVersion<13\)\{(.*?)DriveQueue\.addAssistant\(', store, re.S)
        for ddl in re.findall(r'db\.execSQL\("([^"]*)"\);', upgrade.group(1)):
            self.db.execute(ddl)
        for ddl in self.upgrade_sql:
            self.db.execute(ddl)
        self.db.execute("UPDATE evidence SET text='After upgrade'")
        self.db.execute("UPDATE questions SET answer='Before consent',status='done' WHERE id='old'")
        self.assertEqual({}, self.pending())
        self.assertEqual(("existing", "digest", 20), self.db.execute(
            "SELECT remote,digest,updated FROM drive_links WHERE scope='scope' AND k='ta'").fetchone())
        self.enable()
        self.db.execute("UPDATE evidence SET text='After consent'")
        before = self.pending()
        self.db.execute("UPDATE questions SET answer='After consent' WHERE id='old'")
        self.assertEqual({"ma", "aa"}, self.pending().keys())
        self.assertEqual(before["ma"], self.pending()["ma"])

    def test_assistant_content_status_and_reset_only_queue_their_own_meeting(self):
        self.enable()
        self.db.commit()
        last = None
        for edit in (
            "INSERT INTO cards(id,meeting_id,title,status) VALUES ('c','b','Suggestion','open')",
            "INSERT INTO events(id,card_id,origin) VALUES ('idea','c','ai_suggestion')",
            "UPDATE events SET elapsed=30,after_data='{}' WHERE id='idea'",
            "UPDATE cards SET title='Revised',text='Action',stage='agreement',human_confirmed=1",
            "INSERT INTO events(id,card_id,origin) VALUES ('q','c','discussion')",
            "INSERT INTO questions(id,meeting_id,status,question) VALUES ('q','b','queued','Explain')",
            "UPDATE questions SET status='thinking'",
            "UPDATE questions SET status='done',answer='A different angle'",
            "UPDATE cards SET status='dismissed'",
            "INSERT INTO meeting_guidance(meeting_id,reset_at) VALUES ('b',100)",
            "UPDATE meeting_guidance SET reset_at=200",
            "DELETE FROM meeting_guidance",
            "UPDATE events SET origin='user' WHERE id='idea'",
            "DELETE FROM events WHERE id='q'",
            "DELETE FROM questions",
            "DELETE FROM cards",
        ):
            with self.subTest(edit=edit):
                self.db.execute(edit)
                pending = self.pending()
                self.assertEqual({"ab"}, pending.keys())
                self.assertNotEqual(last, pending["ab"])
                last = pending["ab"]
        self.db.rollback()
        self.assertEqual({}, self.pending())

    def test_unrelated_activity_and_personal_guidance_do_not_dirty_assistant(self):
        self.db.execute("INSERT INTO cards(id,meeting_id) VALUES ('c','a')")
        self.db.execute("INSERT INTO questions(id,meeting_id) VALUES ('q','a')")
        self.enable()
        self.db.execute("INSERT INTO events(id,card_id,origin) VALUES ('user-action','c','user')")
        self.db.execute("UPDATE events SET after_data='{}'")
        self.db.execute("DELETE FROM events")
        self.db.execute("UPDATE questions SET web_query='Private',web_allowed=1,citations='[]',error='Retry'")
        self.db.execute("UPDATE cards SET citations='[]',updated_at=2")
        self.db.execute("INSERT INTO meeting_guidance(meeting_id,user_role) VALUES ('a','Presenter')")
        self.db.execute("UPDATE meeting_guidance SET user_goal='Review'")
        self.db.execute("DELETE FROM meeting_guidance")
        self.assertEqual({}, self.pending())

    def test_blocked_and_in_flight_documents_are_independent(self):
        self.enable()
        self.db.execute("UPDATE evidence SET text='Live'")
        self.db.execute("INSERT INTO questions(id,meeting_id,status) VALUES ('q','a','queued')")
        before = self.pending()
        self.db.execute("UPDATE drive_pending SET blocked='Conflict' WHERE k='aa'")
        self.db.execute("UPDATE evidence SET text='Later'")
        self.assertEqual("ma", self.db.execute(self.next_sql).fetchone()[0])
        self.assertEqual(before["aa"], self.pending()["aa"])
        self.assertEqual(0, self.db.execute(self.ack_sql, ("ma", before["ma"])).rowcount)
        self.db.execute(self.ack_sql, ("ma", self.pending()["ma"]))
        self.assertIsNone(self.db.execute(self.next_sql).fetchone())
        self.db.execute("UPDATE questions SET status='done',answer='Reply'")
        self.assertEqual(0, self.db.execute(self.ack_sql, ("aa", before["aa"])).rowcount)
        self.assertEqual("aa", self.db.execute(self.next_sql).fetchone()[0])
        self.db.execute("UPDATE evidence SET text='Next'")
        self.db.execute("UPDATE drive_pending SET blocked='Conflict' WHERE k='ma'")
        self.db.execute("UPDATE questions SET answer='Updated'")
        self.db.execute(self.ack_sql, self.db.execute(self.next_sql).fetchone())
        self.assertIsNone(self.db.execute(self.next_sql).fetchone())
        self.assertEqual({"ma"}, self.pending().keys())

    def test_live_documents_alternate_despite_constant_edits_and_pending_history(self):
        self.enable()
        self.db.execute("UPDATE sessions SET title='Historical edit' WHERE id='b'")
        self.db.execute("UPDATE sessions SET capture_active=1 WHERE id='a'")
        self.db.execute(self.seed_sql, ("aa",))
        for expected in ["ma", "aa"] * 3:
            turn = self.db.execute(self.next_sql).fetchone()
            self.assertEqual(expected, turn[0])
            self.db.execute(self.turn_sql, turn)
            self.assertEqual(turn[1], self.pending()[expected])
            # The selected upload is superseded before it can ACK.
            if expected == "ma":
                self.db.execute("UPDATE evidence SET text=text||'more'")
            else:
                self.db.execute("INSERT INTO questions(id,meeting_id) VALUES (hex(randomblob(16)),'a')")
            self.assertEqual(0, self.db.execute(self.ack_sql, turn).rowcount)
        for _ in range(2):
            self.db.execute(self.ack_sql, self.db.execute(self.next_sql).fetchone())
        self.assertEqual("mb", self.db.execute(self.next_sql).fetchone()[0])

    def test_live_capture_then_edited_meetings_outrank_history_and_blocked_items(self):
        self.enable()
        self.db.execute(self.seed_sql, ("pa",))
        self.db.execute("UPDATE sessions SET title='Renamed' WHERE id='a'")
        self.db.execute("UPDATE sessions SET capture_active=1 WHERE id='b'")
        self.assertEqual("mb", self.db.execute(self.next_sql).fetchone()[0])
        self.db.execute("UPDATE drive_pending SET blocked='conflict' WHERE k='mb'")
        self.assertEqual("ma", self.db.execute(self.next_sql).fetchone()[0])
        self.db.execute(self.ack_sql, self.db.execute(self.next_sql).fetchone())
        self.assertEqual("pa", self.db.execute(self.next_sql).fetchone()[0])
        self.db.execute("UPDATE sessions SET duration=15 WHERE id='b'")
        self.assertEqual("mb", self.db.execute(self.next_sql).fetchone()[0])

    def test_clip_and_transcript_changes_replace_the_pending_generation_atomically(self):
        self.enable()
        self.db.execute("INSERT INTO transcript_versions VALUES ('full','a','scribe_v3','{}',1)")
        self.db.commit()
        last = None
        for edit in (
            "INSERT INTO evidence(id,project_id,meeting_id,ordinal) VALUES ('tail','a','a',2)",
            "UPDATE evidence SET text='Speech', transcribed=1 WHERE id='clip'",
            "INSERT INTO clip_retries VALUES ('clip',1,1000)",
            "DELETE FROM clip_retries WHERE evidence_id='clip'",
            "INSERT INTO clip_outcomes VALUES ('clip','speech')",
            "INSERT INTO clip_fixes VALUES ('clip','Correction','gpt-transcribe',1)",
            "INSERT INTO transcript_state VALUES ('a','corrected',1)",
            "INSERT INTO clip_flags(evidence_id,mark) VALUES ('clip','unreliable')",
            "DELETE FROM clip_flags WHERE evidence_id='clip'",
            "DELETE FROM clip_fixes WHERE evidence_id='clip'",
            "INSERT INTO transcript_lines VALUES ('turn','full','a',1,'Recording',0,15,'Full pass')",
            "UPDATE transcript_state SET active='full',revision=2",
            "UPDATE transcript_lines SET text='Edited speaker'",
        ):
            with self.subTest(edit=edit):
                self.db.execute(edit)
                pending = self.pending()
                self.assertEqual({"ma"}, pending.keys())
                self.assertNotEqual(last, pending["ma"])
                last = pending["ma"]
        self.db.rollback()
        self.assertEqual({}, self.pending())

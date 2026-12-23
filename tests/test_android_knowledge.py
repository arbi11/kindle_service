"""Exercise the Android index SQL against SQLite FTS4 without a device or a network."""
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess
import tempfile
import unittest


JAVA = Path(__file__).resolve().parents[1] / "android/app/src/main/java/com/arbi11/quib27"

# Compile the actual query builder with stand-ins for the Android database and a
# deterministic search scope. Record each statement *and its bindings* for replay
# on SQLite. The fixed fixtures contain no tabs or line breaks.
PROBE = r"""
import java.util.*;
import java.util.function.Consumer;
class Probe {
    static String phase;
    public static void main(String[] args) {
        Store store = new Store();
        phase = "upgrade";
        KnowledgeIndex.create(store.db());
        phase = "markdown";
        KnowledgeIndex.upgradeMarkdown(store.db());
        phase = "index";
        for(String id : List.of("book","hidden","other"))KnowledgeIndex.reindex(store.db(),id);
        for(String action : List.of("book","missing","failure")){
            phase = action;
            KnowledgeIndex.reindex(store.db(),"book");
        }
        phase = "search";
        KnowledgeIndex.search(store,new FileAccess(),new AttachmentRanking(),
            new LinkedHashSet<>(List.of("ctx_book_1","ctx_hidden_1")),p->{});
        phase = "pending";
        KnowledgeIndex.search(store,new FileAccess(),new AttachmentRanking(),Set.of(),p->{});
        phase = "location";
        KnowledgeIndex.search(store,new FileAccess(),new AttachmentRanking(),Set.of(),p->{});
    }
}
record JSONObject(String id) { String optString(String key){return id;} }
class FileAccess {
    Set<String> sources(){return Set.of("book");}
    String projectId(){return "p";}
    String title(String id){return "Book";}
    JSONObject passage(String... row){return new JSONObject(row[1]);}
}
class AttachmentRanking {
    List<String> indexTerms(){return List.of("cafe","budget");}
    boolean hasLocation(){return Probe.phase.equals("location");}
    boolean matchesLocation(String locator){return locator.equals("Rows 101-120");}
    boolean requested(){return true;}
    boolean needsSecondPass(){return Probe.phase.equals("search");}
    List<String> retryTerms(){return List.of("budg","cafe");}
    String requestedKind(){return "pptx";}
    boolean matchesTitle(String title){return false;}
}
class Store {
    SQLiteDatabase db(){return new SQLiteDatabase();}
    List<JSONObject> rows(String sql){
        if(Probe.phase.equals("search")||Probe.phase.equals("location")) return List.of();
        return List.of(new JSONObject("book"),new JSONObject("hidden"),new JSONObject("other"));
    }
}
class SQLiteException extends RuntimeException {}
class SQLiteFullException extends SQLiteException {}
class Cursor implements AutoCloseable {
    private int ordinal;
    private final int count;
    Cursor(String sql){count=sql.startsWith("SELECT e.ordinal,e.locator")?120:0;}
    public boolean moveToFirst(){return !Probe.phase.equals("missing");}
    public int getCount(){return count;}
    public boolean moveToNext(){return ++ordinal<=count;}
    public int getInt(int index){return ordinal;}
    public String getString(int index){return ordinal==57?"Rows 101-120":"Overview";}
    public void close(){}
}
class SQLiteDatabase {
    void execSQL(String sql,Object... args){
        if(Probe.phase.equals("failure")&&sql.startsWith("INSERT INTO knowledge_fts"))throw new SQLiteException();
        StringJoiner out = new StringJoiner("\t").add(Probe.phase).add(sql);
        for(Object arg:args)out.add(arg.toString());
        System.out.println(out);
    }
    Cursor rawQuery(String sql,String[] args){execSQL(sql,(Object[])args);return new Cursor(sql);}
    void delete(String table,String where,String[] args){
        execSQL("DELETE FROM "+table+" WHERE "+where,(Object[])args);
    }
}
"""


@unittest.skipUnless(shutil.which("java"), "Requires a Java 17+ runtime with source launcher")
class AndroidKnowledgeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        source = (JAVA / "KnowledgeIndex.java").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as directory:
            probe = Path(directory) / "Probe.java"
            probe.write_text(PROBE + source[source.index("final class KnowledgeIndex"):], encoding="utf-8")
            output = subprocess.check_output(["java", str(probe)], text=True, timeout=45)
        cls.statements = {}
        for line in output.splitlines():
            phase, sql, *args = line.split("\t")
            cls.statements.setdefault(phase, []).append((sql, args))

    def replay(self, phase):
        return [self.db.execute(sql, args).fetchall() for sql, args in self.statements[phase]]

    def setUp(self):
        self.populate()
        self.replay("markdown")

    def populate(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.execute("PRAGMA foreign_keys=ON")
        schema = (JAVA / "Store.java").read_text(encoding="utf-8")
        for statement in re.findall(r'"(CREATE TABLE (?:projects|sources|sessions|evidence)\(.*?)"', schema):
            self.db.execute(statement)
        for statement in re.findall(r'"(CREATE INDEX (?:evidence_project|document_passages) ON evidence\(.*?)"', schema):
            self.db.execute(statement)
        self.db.execute("INSERT INTO projects(id,title,brief,created_at) VALUES('p','One','',1),('q','Two','',2)")
        self.db.execute("INSERT INTO sources(id,project_id,kind) VALUES"
                        "('book','p','xlsx'),('brief','p','brief'),('hidden','p','chat'),('other','q','pdf')")
        self.db.executemany(
            "INSERT INTO evidence(id,project_id,context_id,ordinal,locator,text) VALUES(?,?,?,?,?,?)",
            [("ctx_book_1", "p", "book", 1, "Cover", "Overview"),
             ("ctx_book_2", "p", "book", 2, "Sheet A", "Café budget"),
             ("ctx_book_3", "p", "book", 3, "Budget", "Approved"),
             ("ctx_hidden_1", "p", "hidden", 1, "Message 1", "Café budget"),
             ("ctx_other_1", "q", "other", 1, "Page 1", "Café budget")])
        self.replay("upgrade")

    def ids(self, table, column="id"):
        return [row[0] for row in self.db.execute(f"SELECT {column} FROM {table} ORDER BY {column}")]

    def test_upgrade_replay_and_insert_trigger(self):
        self.assertEqual(self.ids("knowledge_pending"), ["book", "hidden", "other"])
        self.assertEqual(len(self.replay("pending")[0]), 3)
        self.replay("index")
        self.replay("index")  # Another worker saw the same pending IDs.
        self.assertEqual(len(self.ids("knowledge_fts", "ref")), 5)
        self.assertEqual(self.ids("knowledge_pending"), [])
        self.db.execute("INSERT INTO sources(id,project_id,kind) VALUES('new','p','chat'),('brief2','q','brief')")
        self.assertEqual(self.ids("knowledge_pending"), ["new"])
        self.db.execute("DELETE FROM sources WHERE id='new'")
        self.assertEqual(self.ids("knowledge_pending"), [])

    def test_existing_index_remains_online_until_conversion(self):
        self.populate()
        self.db.execute("INSERT INTO knowledge_fts(ref,body,locator) SELECT id,text,locator FROM evidence")
        self.db.execute("DELETE FROM knowledge_pending")
        self.replay("markdown")
        self.assertEqual(self.db.execute(
            "SELECT active_from,markdown,markdown_attempts FROM sources WHERE id='book'"
        ).fetchone(), (1,"pending",0))
        self.assertEqual(self.ids("knowledge_pending"), [])
        self.assertEqual([r[1] for r in self.replay("search")[1]], ["ctx_book_2", "ctx_book_3"])

    def convert(self):
        self.db.execute("UPDATE sources SET active_from=4 WHERE id='book'")
        self.db.executemany(
            "INSERT INTO evidence(id,project_id,context_id,ordinal,locator,text) VALUES(?, 'p','book',?,?,?)",
            [("ctx_book_4", 4, "New cover", "Corrected opening"),
             ("ctx_book_5", 5, "Grid", "Early forecast"),
             ("ctx_book_6", 6, "Final", "Final forecast")])
        self.db.executemany("INSERT INTO file_markdown VALUES ('book',?,?)",
                            [(0,"# Budget"), (1,"## New cover"), (2,"## Café budget\nEarly forecast")])

    def test_replacement_keeps_historical_ids_and_indexes_only_active_content(self):
        self.replay("index")
        self.convert()
        self.replay("book")
        self.replay("book")
        expected=["ctx_book_4","ctx_book_5","ctx_book_6"]
        self.assertEqual(self.ids("knowledge_fts","ref"),expected+["ctx_hidden_1","ctx_other_1"])
        self.assertEqual(self.db.execute(
            "SELECT body FROM knowledge_fts WHERE ref='ctx_book_6'").fetchone(), ("Final forecast",))
        self.assertEqual(self.db.execute(
            "SELECT ordinal FROM knowledge_current WHERE context_id='book' ORDER BY ordinal").fetchall(),
            [(1,), (2,), (3,)])
        exact, matches, _, samples = self.replay("search")
        self.assertEqual([(r[1],r[2],r[4]) for r in exact],[("ctx_book_1","Overview","Cover")])
        # FTS can match the Markdown heading, while the evidence remains quotable verbatim.
        self.assertEqual([(r[1],r[2]) for r in matches],[("ctx_book_5","Early forecast")])
        self.assertEqual([r[1] for r in samples],expected)
        self.assertEqual([r[1] for r in self.replay("pending")[0]],expected)
        self.assertEqual(self.ids("knowledge_pending"), [])

    def test_restore_rebuilds_only_selected_edition_after_cache_loss(self):
        self.convert()
        self.replay("index")
        # Restore only persisted source identity, active offset and evidence. The
        # ordinary v10 source trigger enqueues restored files without restoring FTS.
        tables=("projects","sources","evidence")
        rows={name:self.db.execute("SELECT * FROM "+name).fetchall() for name in tables}
        self.db.execute("DELETE FROM projects")
        self.assertEqual(self.ids("file_markdown","source_id"),[])
        self.assertEqual(self.ids("knowledge_fts","ref"),[])
        for table in tables:
            placeholders=",".join("?" for _ in rows[table][0])
            self.db.executemany("INSERT INTO "+table+" VALUES("+placeholders+")",rows[table])
        self.assertEqual(self.ids("knowledge_pending"),["book","hidden","other"])
        self.assertEqual([r[1] for r in self.replay("pending")[0]],["ctx_book_4","ctx_book_5","ctx_book_6"])
        self.db.execute("INSERT INTO file_markdown VALUES ('book',2,'## Café budget')")
        self.replay("index")
        exact,matches,_,_=self.replay("search")
        self.assertEqual([r[1] for r in exact],["ctx_book_1"])
        self.assertEqual([r[1] for r in matches],["ctx_book_5"])
        self.assertFalse(self.db.execute("PRAGMA foreign_key_check").fetchall())

    def test_unavailable_fts_retains_scoped_fallback_after_replacement(self):
        self.replay("index")
        self.convert()
        self.replay("failure")
        self.assertEqual(self.ids("knowledge_pending"),["book"])
        self.assertEqual(self.ids("knowledge_fts","ref"),["ctx_hidden_1","ctx_other_1"])
        self.replay("book")
        self.assertEqual(self.ids("knowledge_pending"),[])
        self.db.execute("DROP TABLE knowledge_fts")
        self.replay("missing")
        self.assertEqual(self.ids("knowledge_pending"),["book"])
        self.assertEqual([r[1] for r in self.replay("pending")[0]],["ctx_book_4","ctx_book_5","ctx_book_6"])

    def test_interrupted_conversion_rolls_back_every_change(self):
        self.replay("index")
        self.db.execute("SAVEPOINT migration")
        self.convert()
        self.replay("book")
        self.db.execute("ROLLBACK TO migration")
        self.assertEqual(self.ids("file_markdown","source_id"),[])
        self.assertEqual([r[1] for r in self.replay("search")[1]],["ctx_book_2","ctx_book_3"])
        self.assertEqual(self.ids("knowledge_pending"),[])
        self.assertEqual(self.db.execute("SELECT active_from FROM sources WHERE id='book'").fetchone(),(1,))

    def test_pinned_quotes_fts_and_sampling_respect_scope(self):
        self.replay("index")
        exact, matches, retry, samples = self.replay("search")
        self.assertTrue(all(r[0]=="book" for r in retry))
        self.db.execute("UPDATE sources SET kind='pptx' WHERE id='book'")
        self.assertEqual({r[1] for r in self.replay("search")[2]}, {"ctx_book_2","ctx_book_3"})
        self.assertEqual([r[1] for r in exact], ["ctx_book_1"])
        # Both a diacritic-insensitive body match and a locator-only hit.
        self.assertEqual([r[1] for r in matches], ["ctx_book_2", "ctx_book_3"])
        self.assertEqual([r[1] for r in samples], ["ctx_book_1", "ctx_book_2", "ctx_book_3"])

    def test_full_text_match_precedes_evidence_lookup(self):
        self.replay("index")
        indexes = {row[1] for row in self.db.execute("PRAGMA index_list(evidence)")}
        self.assertTrue({"evidence_project", "document_passages"} <= indexes)
        sql, args = next(pair for pair in self.statements["search"] if " MATCH " in pair[0])
        plan = [row[3] for row in self.db.execute("EXPLAIN QUERY PLAN " + sql, args)]
        # Searching evidence_project first would repeat MATCH for each project passage.
        outer = next(i for i, detail in enumerate(plan) if "knowledge_fts" in detail)
        inner = next(i for i, detail in enumerate(plan) if "SEARCH e " in detail)
        self.assertLess(outer, inner, plan)
        self.assertIn("id=?", plan[inner])

    def test_range_locator_loads_matched_body_outside_summary_sample(self):
        self.db.execute("UPDATE sources SET active_from=4 WHERE id='book'")
        self.db.executemany(
            "INSERT INTO evidence(id,project_id,context_id,ordinal,locator,text) VALUES(?,?,?,?,?,?)",
            [(f"ctx_book_{n}", "p", "book", n, "Rows 101-120" if n == 60 else "Overview", "Data")
             for n in range(4, 124)])
        self.replay("index")
        _, locators, candidates = self.replay("location")
        self.assertEqual(len(locators), 120)
        self.assertEqual(locators[56], (57, "Rows 101-120"))
        self.assertEqual(len(candidates), 14)
        # Ordinal 57 in this edition is permanent citation 60.
        self.assertIn("ctx_book_60", [r[1] for r in candidates])
        self.assertNotIn("ctx_book_57", [r[1] for r in candidates])
        self.assertEqual(candidates[0][1], "ctx_book_4")
        self.assertEqual(candidates[-1][1], "ctx_book_123")

    def test_deletion_removes_indexed_text_even_on_project_cascade(self):
        self.replay("index")
        self.db.execute("DELETE FROM sources WHERE id='hidden'")
        self.assertNotIn("ctx_hidden_1", self.ids("knowledge_fts", "ref"))
        self.db.execute("DELETE FROM projects WHERE id='p'")
        self.assertEqual(self.ids("knowledge_fts", "ref"), ["ctx_other_1"])
        self.assertFalse(self.db.execute("PRAGMA foreign_key_check").fetchall())

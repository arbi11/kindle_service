package com.arbi11.quib27;

import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.util.*;

/** One source per project/thread. Past evidence keeps its original IDs for saved meeting citations. */
final class CodexMemory {
    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE codex_memory(source_id TEXT PRIMARY KEY REFERENCES sources(id) ON DELETE CASCADE," +
                "active_from INTEGER NOT NULL DEFAULT 1, enabled INTEGER NOT NULL DEFAULT 0)");
    }
    static final String ALLOWED = "(c.kind!='codex' OR EXISTS(SELECT 1 FROM codex_memory m " +
            "WHERE m.source_id=c.id AND m.enabled=1 AND e.ordinal>=m.active_from))";
    private final Store store;
    CodexMemory(Store store) { this.store = store; }
    private static String method(String method) {
        return switch (method) {
            case "selection" -> "Selected text";
            case "scroll" -> "Screen text";
            case "ocr" -> "Screenshot OCR";
            case "paste" -> "Pasted text";
            default -> throw new IllegalArgumentException("Unknown capture method.");
        };
    }
    private List<JSONObject> find(String project,String key) {
        return store.rows("SELECT s.id,s.title,s.detail,m.enabled,m.active_from FROM sources s " +
                "JOIN codex_memory m ON m.source_id=s.id WHERE s.project_id=? AND s.kind='codex' AND s.digest=?",project,key);
    }
    private List<JSONObject> active(String source) {
        return store.rows("SELECT e.ordinal,e.text,e.locator,e.captured_at FROM evidence e " +
                "JOIN codex_memory m ON m.source_id=e.context_id WHERE m.source_id=? AND e.ordinal>=m.active_from ORDER BY e.ordinal", source);
    }
    List<String> checkpoint(String project,String key) {
        List<String> tail = new ArrayList<>();
        for (JSONObject e : store.rows("SELECT e.text FROM evidence e JOIN codex_memory m ON m.source_id=e.context_id " +
                "JOIN sources s ON s.id=m.source_id WHERE s.project_id=? AND s.kind='codex' AND s.digest=? " +
                "AND e.ordinal>=m.active_from ORDER BY e.ordinal DESC LIMIT 3",project,key)) tail.add(0,e.optString("text"));
        return tail;
    }
    JSONObject view(String project,String key) {
        List<JSONObject> list = find(project, CodexPassages.key(key));
        if (list.isEmpty()) throw new IllegalArgumentException("Select a saved thread.");
        JSONObject item = list.get(0);
        J.put(item,"passages",J.array(active(item.optString("id"))));
        return item;
    }
    JSONObject retitle(JSONObject values) {
        String project = J.text(values,"project_id",32,true);
        String key = CodexPassages.key(J.text(values,"thread_id",50,true));
        String title = J.text(values,"new_title",160,true);
        if (title.contains("\n") || title.contains("\r"))
            throw new IllegalArgumentException("Enter the title on one line.");
        List<JSONObject> list = find(project,key);
        if (list.isEmpty()) throw new IllegalArgumentException("Select a saved thread.");
        store.update("sources",J.obj("title",title),"id=?",list.get(0).optString("id"));
        return J.obj("title",title);
    }
    JSONObject access(String project,String key,boolean enabled) {
        List<JSONObject> list = find(project, CodexPassages.key(key));
        if (list.isEmpty()) throw new IllegalArgumentException("Select a saved thread.");
        store.update("codex_memory",J.obj("enabled",enabled?1:0),"source_id=?",list.get(0).optString("id"));
        return J.obj("enabled",enabled);
    }
    JSONObject save(JSONObject values, String captureMethod) throws JSONException {
        String project = J.text(values,"project_id",32,true);
        String key = CodexPassages.key(J.text(values,"thread_id",50,true));
        String title = J.text(values,"title",160,true);
        String text = J.text(values,"text",CodexDraft.LIMIT,true);
        String origin = method(captureMethod);
        boolean enable = Boolean.TRUE.equals(values.opt("enabled"));
        boolean replace = Boolean.TRUE.equals(values.opt("replace"));
        SQLiteDatabase db = store.db();
        db.beginTransaction();
        try {
            store.project(project);
            List<JSONObject> matches = find(project,key);
            boolean exists = !matches.isEmpty();
            String source = exists ? matches.get(0).optString("id") : J.id();
            if (!exists && store.one("SELECT count(*) AS n FROM sources WHERE project_id=? AND kind!='brief'", project).optInt("n")>=20)
                throw new IllegalArgumentException("Use up to 20 context sources in a project.");
            JSONObject detail = exists ? new JSONObject(matches.get(0).optString("detail")) : new JSONObject();
            if (values.optInt("revision",0) != detail.optInt("revision") ||
                    (exists && !title.equals(matches.get(0).optString("title"))))
                throw new IllegalArgumentException("This ID is already saved. Select its thread again before adding text.");
            List<String> prior = new ArrayList<>();
            if (exists) for (JSONObject e : active(source)) prior.add(e.optString("text"));
            CodexPassages.Plan plan = CodexPassages.plan(prior,text,replace);
            if (plan.active() > 3000) throw new IllegalArgumentException("Over 3,000 active passages. Review and replace the active text.");
            int ordinal = detail.optInt("last_ordinal"), revision = detail.optInt("revision");
            long now = System.currentTimeMillis();
            int start = plan.replaces() ? ordinal+1 : (exists ? matches.get(0).optInt("active_from") : 1);
            if (!exists) {
                store.insert("sources",J.obj("id",source,"project_id",project,"kind","codex","title",title,
                        "digest",key,"detail","{}","created_at",now));
                store.insert("codex_memory",J.obj("source_id",source));
            }
            if (!plan.additions().isEmpty()) {
                revision++;
                for (String passage : plan.additions()) {
                    ++ordinal;
                    String locator = "Codex · "+origin+" · import "+revision+" · passage "+ordinal;
                    store.insert("evidence",J.obj("id","ctx_"+source+"_"+ordinal,"project_id",project,
                            "context_id",source,"ordinal",ordinal,"locator",locator,"role","unknown","text",passage,
                            "captured_at",now,"transcribed",1,"reviewed",1));
                }
                detail = J.obj("thread_id",key,"revision",revision,"last_ordinal",ordinal,"passages",plan.active(),
                        "updated_at",now,"import_method",captureMethod);
                store.update("sources",J.obj("detail",detail.toString()),"id=?",source);
            }
            store.update("codex_memory",J.obj("active_from",start,"enabled",enable?1:0),"source_id=?",source);
            db.setTransactionSuccessful();
            return J.obj("added",plan.additions().size(),"matched",plan.matched(),"active",plan.active(),
                    "replaced",plan.replaces(),"enabled",enable);
        } finally { db.endTransaction(); }
    }
}

package com.arbi11.quib27;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import org.json.JSONObject;
import java.util.*;
import java.util.function.Consumer;

/** Disposable local index. Source text, permissions and permanent citation IDs live outside FTS.
 * Import and restore run on the files executor. Existing libraries are indexed a source at a time. */
final class KnowledgeIndex {
    private KnowledgeIndex(){}
    static void create(SQLiteDatabase db){
        db.execSQL("CREATE TABLE knowledge_pending(id TEXT PRIMARY KEY REFERENCES sources(id) ON DELETE CASCADE)");
        db.execSQL("INSERT INTO knowledge_pending SELECT id FROM sources WHERE kind!='brief'");
        db.execSQL("CREATE TRIGGER knowledge_new AFTER INSERT ON sources WHEN new.kind!='brief' BEGIN "+
            "INSERT OR IGNORE INTO knowledge_pending VALUES(new.id); END");
        // Android provides FTS4 with unicode61. Ordinary reads must still work on vendor builds without it.
        try{
            db.execSQL("CREATE VIRTUAL TABLE knowledge_fts USING fts4(ref,body,locator,notindexed=ref,tokenize=unicode61)");
            db.execSQL("CREATE TRIGGER knowledge_remove BEFORE DELETE ON sources BEGIN "+
                "DELETE FROM knowledge_fts WHERE ref IN (SELECT id FROM evidence WHERE context_id=old.id); END");
            // A project cascade can delete evidence before running the source trigger.
            db.execSQL("CREATE TRIGGER knowledge_remove_project BEFORE DELETE ON projects BEGIN "+
                "DELETE FROM knowledge_fts WHERE ref IN (SELECT id FROM evidence WHERE project_id=old.id AND context_id IS NOT NULL); END");
        }catch(SQLiteException unavailable){ /* Pending sources remain searchable through the fallback. */ }
    }
    static void rebuild(Store store){
        SQLiteDatabase db=store.db();
        if(store.rows("SELECT 1 FROM sqlite_master WHERE name='knowledge_fts'").isEmpty())return;
        List<JSONObject> queue;
        synchronized(store){queue=store.rows("SELECT id FROM knowledge_pending");}
        for(JSONObject source:queue){
            String id=source.optString("id");
            db.beginTransactionNonExclusive();
            try {
                db.execSQL("INSERT INTO knowledge_fts(ref,body,locator) SELECT id,text,locator FROM evidence "+
                    "WHERE context_id=? AND EXISTS(SELECT 1 FROM knowledge_pending WHERE id=?) ORDER BY ordinal",new Object[]{id,id});
                db.delete("knowledge_pending","id=?",new String[]{id});
                db.setTransactionSuccessful();
            }catch(SQLiteException unavailable){return;}
            finally{db.endTransaction();}
        }
    }
    private static final String FIELDS="e.context_id,e.id,e.text,e.role,e.locator";
    private static void read(Store store,FileAccess scope,Consumer<JSONObject> sink,Set<String> read,String sql,List<String> args){
        try(Cursor c=store.db().rawQuery(sql,args.toArray(new String[0]))){
            while(c.moveToNext()){
                if(read.add(c.getString(1)))sink.accept(scope.passage(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4)));
            }
        }
    }
    // "Row 108" can be inside a locator like "Rows 101–120" without the
    // token 108 anywhere in the passage. Check the small locators separately
    // and fetch only matching bodies plus the usual representative sample.
    private static void located(Store store,FileAccess scope,AttachmentRanking rank,Consumer<JSONObject> sink,
            Set<String> seen,String id,String where){
        List<String> ordinals=new ArrayList<>();
        try(Cursor c=store.db().rawQuery("SELECT e.ordinal,e.locator"+where+" ORDER BY e.ordinal",
                new String[]{id,scope.projectId()})){
            int total=c.getCount(),stride=Math.max(1,total/12);
            while(c.moveToNext()){
                int n=c.getInt(0);
                if(n==1||n==total||n%stride==0||rank.matchesLocation(Objects.requireNonNullElse(c.getString(1),"")))
                    ordinals.add(Integer.toString(n));
            }
        }
        // Keep range requests under the SQLite host parameter limit.
        for(int i=0;i<ordinals.size();i+=256){
            List<String> batch=ordinals.subList(i,Math.min(i+256,ordinals.size()));
            List<String> args=new ArrayList<>(List.of(id,scope.projectId()));args.addAll(batch);
            read(store,scope,sink,seen,"SELECT "+FIELDS+where+" AND e.ordinal IN ("+
                String.join(",",Collections.nCopies(batch.size(),"?"))+") ORDER BY e.ordinal",args);
        }
    }
    static void search(Store store,FileAccess scope,AttachmentRanking rank,Set<String> references,Consumer<JSONObject> sink){
        if(scope.sources().isEmpty())return;
        Set<String> seen=new HashSet<>();
        List<String> ids=new ArrayList<>(scope.sources());
        String allowed="e.project_id=? AND e.context_id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+") ";
        List<String> args=new ArrayList<>();args.add(scope.projectId());args.addAll(ids);
        // A pinned quotation is an exact lookup, even when this question has no shared words.
        List<String> refs=references.stream().filter(id->id.startsWith("ctx_")).limit(80).toList();
        if(!refs.isEmpty()){
            List<String> exact=new ArrayList<>(args);exact.addAll(refs);
            read(store,scope,sink,seen,"SELECT "+FIELDS+" FROM evidence e WHERE "+allowed+" AND e.id IN ("+
                String.join(",",Collections.nCopies(refs.size(),"?"))+")",exact);
        }
        Set<String> pending=new HashSet<>();
        for(JSONObject row:store.rows("SELECT id FROM knowledge_pending"))pending.add(row.optString("id"));
        List<String> terms=rank.indexTerms();
        if(!terms.isEmpty()&&!pending.containsAll(ids)){
            // Terms are single Unicode words, never user-supplied MATCH syntax. Bound the returned
            // candidate set before Java tokenization. Prefer multi-term matches over frequent words.
            List<String> match=new ArrayList<>(),order=new ArrayList<>(),params=new ArrayList<>(args);
            for(String t:terms)match.add("\""+t+"\"");
            params.add(String.join(" OR ",match));
            for(int i=0;i<Math.min(8,terms.size());i++){
                order.add("(instr(lower(e.text),?)>0)*"+(i<4?3:1));params.add(terms.get(i));
            }
            try{
                // Keep MATCH as the outer loop. SQLite otherwise may scan the whole
                // matching set once for every evidence row in the project.
                read(store,scope,sink,seen,"SELECT "+FIELDS+" FROM knowledge_fts CROSS JOIN evidence e ON e.id=knowledge_fts.ref "+
                    "WHERE "+allowed+"AND knowledge_fts MATCH ? ORDER BY "+String.join("+",order)+" DESC,e.id LIMIT 384",params);
            }catch(SQLiteException unsupported){pending.addAll(ids);}
        }
        // A popular word can fill the global shortlist with the wrong type of source.
        // Retry inside the requested kind, including word prefixes, before asking the model.
        if(rank.needsSecondPass()&&!pending.containsAll(ids)){
            List<String> parts=new ArrayList<>();
            for(String term:rank.retryTerms())parts.add("\""+term+(term.length()>=4?"*":"")+"\"");
            if(!parts.isEmpty()){
                String kind=rank.requestedKind();
                String filter=kind.isEmpty()?"":"AND e.context_id IN (SELECT id FROM sources WHERE kind=?) ";
                List<String> params=new ArrayList<>(args);
                if(!kind.isEmpty())params.add(kind);
                params.add(String.join(" OR ",parts));
                try{
                    read(store,scope,sink,seen,"SELECT "+FIELDS+" FROM knowledge_fts CROSS JOIN evidence e ON e.id=knowledge_fts.ref "+
                        "WHERE "+allowed+filter+"AND knowledge_fts MATCH ? ORDER BY length(offsets(knowledge_fts)) DESC LIMIT 192",params);
                }catch(SQLiteException unsupported){pending.addAll(ids);}
            }
        }
        // Generic summaries need representative passages even if no query word occurs in the file.
        // Include filenames and locators in ranking, and always search pending sources on first launch.
        for(String id:ids){
            boolean all=pending.contains(id);
            if(!all&&!rank.requested()&&!rank.matchesTitle(scope.title(id)))continue;
            String where=" FROM evidence e WHERE e.context_id=? AND e.project_id=?";
            if(!all&&rank.hasLocation()){
                located(store,scope,rank,sink,seen,id,where);
                continue;
            }
            if(!all)where+=" AND (e.ordinal=1 OR e.ordinal=(SELECT max(ordinal) FROM evidence WHERE context_id=e.context_id) "+
                "OR e.ordinal % max(1,(SELECT max(ordinal) FROM evidence WHERE context_id=e.context_id)/12)=0)";
            read(store,scope,sink,seen,"SELECT "+FIELDS+where+" ORDER BY e.ordinal",List.of(id,scope.projectId()));
        }
    }
}

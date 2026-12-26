package com.arbi11.quib27;

import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteFullException;
import android.database.sqlite.SQLiteStatement;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.json.*;

/** A source is the unit of work, even when linked into many meetings. No provider or network calls. */
final class MarkdownMigration {
    private MarkdownMigration(){}
    private static final String PENDING="kind!='brief' AND markdown IN ('pending','prepared')";
    static boolean hasPending(Store store){
        // addSource can schedule from inside a larger attachment transaction.
        // Wait for its meeting link and source to commit before checking the queue.
        synchronized(store){
            return !store.rows("SELECT 1 FROM sources WHERE "+PENDING+" LIMIT 1").isEmpty();
        }
    }
    static JSONObject retry(Store store,JSONObject values){
        JSONObject item=KnowledgeFiles.find(store,values);
        store.db().execSQL("UPDATE sources SET markdown='pending',markdown_attempts=0 "+
            "WHERE id=? AND project_id=? AND markdown IN ('failed','saved_text')",
            new Object[]{item.optString("id"),item.optString("project_id")});
        MarkdownJob.schedule(store.app);
        return J.obj("queued",true);
    }
    static void afterRestore(Store store){
        // Restoring v1–v3 imports all cited evidence. Select the correct revision before any reader can open it.
        for(JSONObject source:store.rows("SELECT id,detail,(SELECT max(ordinal) FROM evidence WHERE context_id=s.id) AS last "+
                "FROM sources s WHERE kind!='brief'")){
            JSONArray starts=MarkdownDocument.revisions(source,source.optInt("last"));
            if(starts.length()>1)store.update("sources",J.obj("active_from",starts.optInt(starts.length()-1)),
                    "id=?",source.optString("id"));
            if(MarkdownDocument.detail(source).has("markdown_revisions"))
                store.update("sources",J.obj("markdown","prepared"),"id=?",source.optString("id"));
        }
    }

    private static void checkRunning(){
        if(Thread.currentThread().isInterrupted())throw new CancellationException();
    }
    static boolean runNext(Store store)throws Exception{
        List<JSONObject> candidates=store.rows("SELECT * FROM sources WHERE "+PENDING+
            " ORDER BY markdown_attempts,markdown='prepared' DESC,rowid LIMIT 1");
        if(candidates.isEmpty())return false;
        JSONObject item=candidates.get(0);
        try{
            convert(store,item);
        }catch(InterruptedException|CancellationException stopped){
            throw stopped;
        }catch(SQLiteFullException full){
            // Leave pending, including the last usable index, until Android has storage again.
            throw full;
        }catch(Exception error){
            checkRunning();
            boolean retry=item.optInt("markdown_attempts")<2;
            store.db().execSQL("UPDATE sources SET markdown_attempts=markdown_attempts+1,markdown=? "+
                    "WHERE id=? AND markdown=? AND active_from=?",new Object[]{retry?item.optString("markdown"):"failed",
                        item.optString("id"),item.optString("markdown"),item.optInt("active_from")});
            if(retry)throw error;
        }
        return true;
    }

    private static void convert(Store store,JSONObject item)throws Exception{
        String id=item.optString("id"),project=item.optString("project_id");
        List<JSONObject> saved=store.rows("SELECT locator,role,text FROM knowledge_current "+
                "WHERE context_id=? AND project_id=? ORDER BY ordinal",id,project);
        int last=store.one("SELECT coalesce(max(ordinal),0) AS n FROM evidence WHERE context_id=?",id).optInt("n");
        JSONArray units=J.array(saved);
        JSONObject detail=MarkdownDocument.detail(item);
        boolean fallback=detail.optBoolean("markdown_saved_text")&&"prepared".equals(item.optString("markdown"));
        boolean changed=false;
        checkRunning();
        // A shared conversation is a snapshot. Reopening a URL or an archive could import unrelated private turns.
        // Fresh imports have already passed through Documents.readDocument and should not run OCR twice.
        if("pending".equals(item.optString("markdown"))&&!"chat".equals(item.optString("kind"))){
            try{
                Documents.LocalFile original=new Documents.LocalFile(KnowledgeFiles.original(store,item),
                        MeetingFile.savedName(item),"");
                Documents.Parsed parsed=Documents.readDocument(original,ignored->checkRunning());
                if(!usable(parsed.units()))throw new IOException("No usable text.");
                changed=!same(saved,parsed.units());
                units=parsed.units();
                detail=parsed.detail();
            }catch(InterruptedException|CancellationException stopped){throw stopped;}
            catch(Exception unreadable){
                // Unsupported, missing, encrypted or damaged originals must never erase the saved passages.
                fallback=true;
            }
        }
        if(!usable(units))throw new IOException("There are no saved passages to convert.");
        if(changed&&last+units.length()>1_000_000)throw new IOException("Too many passage revisions.");
        if(fallback)J.put(detail,"markdown_saved_text",true);else detail.remove("markdown_saved_text");
        MarkdownDocument.metadata(item,detail,last,changed);
        List<String> bodies=render(item,units);
        // Do all expensive reading, OCR and rendering before taking a writer lock. Publish atomically.
        synchronized(store){
            SQLiteDatabase db=store.db();
            db.beginTransactionNonExclusive();
            try{
                checkRunning();
                if(store.rows("SELECT 1 FROM sources WHERE id=? AND project_id=? AND markdown=? AND active_from=?",
                        id,project,item.optString("markdown"),item.optString("active_from")).isEmpty())return;
                int first=changed?last+1:item.optInt("active_from",1);
                if(changed)append(db,project,id,last,units);
                replaceCache(db,id,bodies);
                store.update("sources",J.obj("markdown",fallback?"saved_text":"ready","active_from",first,
                    "markdown_attempts",0,"detail",detail.toString()),"id=? AND project_id=?",id,project);
                KnowledgeIndex.reindex(db,id);
                checkRunning();
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }
    }

    static List<String> render(JSONObject item,JSONArray units){
        List<String> bodies=new ArrayList<>(units.length()+1);
        bodies.add(MarkdownDocument.header(item));
        for(JSONObject unit:J.list(units)){
            checkRunning();
            bodies.add(MarkdownDocument.section(unit.optString("locator"),unit.optString("role"),unit.optString("text")));
        }
        return bodies;
    }
    static void replaceCache(SQLiteDatabase db,String id,List<String> bodies){
        db.delete("file_markdown","source_id=?",new String[]{id});
        try(SQLiteStatement add=db.compileStatement("INSERT INTO file_markdown(source_id,ordinal,body) VALUES(?,?,?)")){
            add.bindString(1,id);
            for(int i=0;i<bodies.size();i++){
                checkRunning();
                add.bindLong(2,i);add.bindString(3,bodies.get(i));add.execute();
            }
        }
    }
    static boolean same(List<JSONObject> saved,JSONArray units){
        if(saved.size()!=units.length())return false;
        for(int i=0;i<saved.size();i++){
            JSONObject u=units.optJSONObject(i);
            for(String field:List.of("locator","role","text"))
                if(!saved.get(i).optString(field).equals(u.optString(field)))return false;
        }
        return true;
    }
    static boolean usable(JSONArray units){
        if(units==null||units.length()==0||units.length()>10_000)return false;
        for(int i=0;i<units.length();i++){
            JSONObject unit=units.optJSONObject(i);
            if(unit==null||unit.isNull("text")||unit.optString("text").isBlank()||unit.optString("text").length()>12_000)return false;
        }
        return true;
    }
    static void append(SQLiteDatabase db,String project,String id,int last,JSONArray units){
        try(SQLiteStatement add=db.compileStatement("INSERT INTO evidence(id,project_id,context_id,ordinal,locator,role,text,"+
                "transcribed,reviewed) VALUES(?,?,?,?,?,?,?,1,1)")){
            add.bindString(2,project);add.bindString(3,id);
            for(JSONObject u:J.list(units)){
                checkRunning();
                add.bindString(1,"ctx_"+id+"_"+(++last));add.bindLong(4,last);
                add.bindString(5,u.optString("locator"));add.bindString(6,u.optString("role"));add.bindString(7,u.optString("text"));
                add.execute();
            }
        }
    }
}

package com.arbi11.quib27;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Imports a validated desktop session into the existing project-context library.
 * The caller verifies the Drive account, project and exact parent folder before download.
 * Session identity and revision boundaries travel with the source in backups.
 */
final class CodexContext {
    enum Result { CREATED, UPDATED, UNCHANGED, STALE }
    private CodexContext(){}

    static Result upsert(Store store,String projectId,String exactTitle,CodexSession data){
        JSONArray units=data.chat().units();
        if(projectId==null||projectId.isBlank()||exactTitle==null||exactTitle.isBlank())
            throw new IllegalArgumentException("Codex requires a named project.");
        if(!MarkdownMigration.usable(units)||!data.key().matches("[a-f0-9]{16}"))
            throw new IllegalArgumentException("Invalid Codex session.");
        String digest=Store.passageDigest(units);
        Manual manual=manualMatch(store,projectId,exactTitle,data,digest);
        synchronized(store){
            SQLiteDatabase db=store.db();
            db.beginTransactionNonExclusive();
            try{
                // A project can be renamed or deleted while a download is in progress.
                List<JSONObject> matches=store.rows("SELECT id FROM projects WHERE title=? COLLATE BINARY",exactTitle);
                if(matches.size()!=1||!matches.get(0).optString("id").equals(projectId))
                    throw new IllegalArgumentException("Codex requires one exact project match.");
                Result result=save(store,projectId,data,digest,manual);
                db.setTransactionSuccessful();
                return result;
            }finally{db.endTransaction();}
        }
    }

    // Older versions imported individual Codex exports as ordinary chat files. Only
    // inspect an identical local chat from the exact project, never scan attachments.
    private record Manual(String id,String file,long updatedAt){}
    private static Manual manualMatch(Store store,String project,String exactTitle,CodexSession data,String digest){
        List<JSONObject> candidates=store.rows("SELECT id,file,detail FROM sources WHERE project_id=? AND kind='chat' "+
            "AND digest=? AND url='' AND file<>'' AND instr(detail,'codex_session')=0 "+
            "AND project_id=(SELECT min(id) FROM projects WHERE title=? COLLATE BINARY GROUP BY title HAVING count(*)=1)",
            project,digest,exactTitle);
        if(candidates.size()!=1)return null;
        JSONObject row=candidates.get(0);
        if(!"json".equals(MarkdownDocument.detail(row).optString("format")))return null;
        try{
            // Android retained the original under a random filename. The strict parser
            // verifies the embedded session against the key of the incoming export.
            File original=KnowledgeFiles.original(store,row);
            if(original.length()<=0||original.length()>CodexSession.MAX_BYTES)return null;
            CodexSession local=CodexSession.parse("Session-"+data.key()+".json",Files.readAllBytes(original.toPath()));
            if(!Store.passageDigest(local.chat().units()).equals(digest))return null;
            return new Manual(row.optString("id"),row.optString("file"),local.updatedAt());
        }catch(IOException|IllegalArgumentException|SecurityException ignored){
            return null;
        }
    }

    private static Result save(Store store,String project,CodexSession data,String digest,Manual manual){
        SQLiteDatabase db=store.db();
        JSONObject previous=null;
        JSONObject collision=null;
        // instr is a cheap prefilter. Only an exact structured session key can bind a revision.
        for(JSONObject row:store.rows("SELECT id,project_id,title,detail,digest,active_from,created_at,file,url FROM sources "+
                "WHERE kind='chat' AND (instr(detail,?)>0 OR (project_id=? AND digest=?))",data.key(),project,digest)){
            JSONObject detail=MarkdownDocument.detail(row);
            if(data.key().equals(detail.optString("codex_session"))){
                if(previous!=null||!project.equals(row.optString("project_id"))||
                        !"codex_drive".equals(detail.optString("import_method")))
                    throw new IllegalArgumentException("Conflicting Codex session identity.");
                previous=row;
            }else if(project.equals(row.optString("project_id"))&&digest.equals(row.optString("digest"))){
                // Never take over an unrelated manual attachment based on its text.
                collision=row;
            }
        }

        JSONArray units=data.chat().units();
        if(previous==null&&collision!=null){
            // Recheck both the row and its active passages under the write lock.
            if(manual==null||!manual.id().equals(collision.optString("id"))||
                    !manual.file().equals(collision.optString("file"))||!collision.optString("url").isEmpty()||
                    MarkdownDocument.detail(collision).has("codex_session")||
                    !hasPrefix(db,manual.id(),units,units.length()))return Result.UNCHANGED;
            if(manual.updatedAt()>data.updatedAt())return Result.STALE;
            previous=collision;
            collision=null;
        }
        boolean create=previous==null;
        String title=data.chat().title();
        if(!create){
            long before=MarkdownDocument.detail(previous).optLong("codex_updated_at");
            if(data.updatedAt()<before)return Result.STALE;
            if(data.updatedAt()==before&&title.equals(previous.optString("title"))&&digest.equals(previous.optString("digest")))
                return Result.UNCHANGED;
        }
        if(collision!=null)throw new IllegalArgumentException("Another context source already has this conversation.");
        if(create&&store.one("SELECT count(*) AS n FROM sources WHERE project_id=? AND kind!='brief'",project).optInt("n")>=150)
            throw new IllegalArgumentException("Use up to 150 context sources in a project.");

        String id=create?J.id():previous.optString("id");
        long created=create?System.currentTimeMillis():previous.optLong("created_at");
        int first=create?1:previous.optInt("active_from",1);
        int last=create?0:store.one("SELECT max(ordinal) AS n FROM evidence WHERE context_id=?",id).optInt("n");
        int existing=last-first+1;
        int skip=0;
        if(!create){
            if(digest.equals(previous.optString("digest")))skip=units.length();
            else if(existing>0&&existing<units.length()&&hasPrefix(db,id,units,existing))skip=existing;
        }
        // Append-only sessions keep every prior citation ID. A corrected or shortened
        // conversation needs an immutable old edition so past answers still open the cited text.
        boolean replace=!create&&skip==0;
        if(replace)first=last+1;
        if(last+units.length()-skip>1_000_000)throw new IllegalArgumentException("Too many passage revisions.");
        JSONObject detail=MarkdownDocument.metadata(create?J.obj():previous,data.details(),last,replace);
        JSONObject source=J.obj("title",title,"digest",digest,"detail",detail.toString(),"created_at",created,
            "markdown","ready","active_from",first,"markdown_attempts",0);
        if(create){
            J.put(source,"id",id);J.put(source,"project_id",project);J.put(source,"kind","chat");
            store.insert("sources",source);
        }else{
            store.update("sources",source,"id=? AND project_id=?",id,project);
        }
        if(skip<units.length()){
            JSONArray added=new JSONArray();
            for(int i=skip;i<units.length();i++)added.put(units.optJSONObject(i));
            MarkdownMigration.append(db,project,id,last,added);
        }
        MarkdownMigration.replaceCache(db,id,MarkdownMigration.render(source,units));
        KnowledgeIndex.reindex(db,id);
        return create?Result.CREATED:Result.UPDATED;
    }

    private static boolean hasPrefix(SQLiteDatabase db,String id,JSONArray units,int expected){
        try(Cursor c=db.rawQuery("SELECT ordinal,locator,role,text FROM knowledge_current WHERE context_id=? ORDER BY ordinal",
                new String[]{id})){
            if(c.getCount()!=expected)return false;
            JSONArray prefix=new JSONArray();
            for(int i=0;i<expected;i++)prefix.put(units.optJSONObject(i));
            return KnowledgeFiles.samePassages(c,prefix);
        }
    }
}

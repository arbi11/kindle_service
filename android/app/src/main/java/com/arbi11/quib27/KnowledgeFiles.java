package com.arbi11.quib27;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.json.*;

/** Reads only library IDs. Never accept a filesystem path, raw HTML or a share destination from the UI. */
final class KnowledgeFiles {
    private KnowledgeFiles(){}
    static JSONObject find(Store store,JSONObject args){
        return store.one("SELECT * FROM sources WHERE id=? AND project_id=? AND kind!='brief'",
            J.text(args,"source_id",32,true),J.text(args,"project_id",32,true));
    }
    static File original(Store store,JSONObject item)throws IOException{
        File file=new File(item.optString("file")).getCanonicalFile();
        File dir=new File(store.app.getFilesDir(),"attachments").getCanonicalFile();
        if(!dir.equals(file.getParentFile())||!file.isFile())throw new IOException("No original file is stored for this item.");
        return file;
    }
    static File write(Store store,JSONObject args,File stage)throws IOException{
        JSONObject item=find(store,args);
        String title=MeetingFile.title(item.optString("title")).replaceAll("[\\\\/:*?\"<>|]","_");
        if(title.length()>48)title="Source "+item.optString("id").substring(0,8)+(title.matches(".*[.][a-zA-Z0-9]{1,8}")?title.substring(title.lastIndexOf('.')):"");
        if(args.optBoolean("original")){
            File target=new File(stage,"Original - "+title);
            Files.copy(original(store,item).toPath(),target.toPath());return target;
        }
        File md=new File(stage,title+(title.toLowerCase(Locale.ROOT).endsWith(".md")?"":".md"));
        String[] scope={item.optString("id"),item.optString("project_id")};
        try(BufferedWriter out=Files.newBufferedWriter(md.toPath(),StandardCharsets.UTF_8)){
            try(Cursor cache=store.db().rawQuery("SELECT m.body FROM file_markdown m JOIN sources s ON s.id=m.source_id "+
                    "WHERE s.id=? AND s.project_id=? ORDER BY m.ordinal",scope)){
                if(cache.moveToFirst()){
                    do{out.write(cache.getString(0));}while(cache.moveToNext());
                    return md;
                }
            }
            // Do not make the user wait for background work to export the last usable text.
            out.write(MarkdownDocument.header(item));
            try(Cursor c=store.db().rawQuery("SELECT locator,role,text FROM knowledge_current "+
                    "WHERE context_id=? AND project_id=? ORDER BY ordinal",scope)){
                while(c.moveToNext())out.write(MarkdownDocument.section(c.getString(0),c.getString(1),c.getString(2)));
            }
        }
        return md;
    }
    // Document IDs may be keyed by original bytes or by a specific extraction.
    // Compare the actual ordered citation targets before reserving another copy.
    static boolean samePassages(Cursor saved,JSONArray units){
        int n=0;
        while(saved.moveToNext()){
            JSONObject unit=units.optJSONObject(n++);
            if(unit==null||saved.getInt(0)!=n||
                !unit.optString("locator").equals(saved.getString(1))||
                !unit.optString("role").equals(saved.getString(2))||
                !unit.optString("text").equals(saved.getString(3)))return false;
        }
        return n==units.length();
    }
    static JSONObject refresh(Store store,JSONObject args,Documents.Progress progress)throws Exception{
        JSONObject item=find(store,args);
        String id=item.getString("id"),project=item.getString("project_id");
        // A revision is immutable and inherits exactly the old meeting associations.
        Documents.Parsed parsed=null;
        ChatShares.Result result=null;
        if("chat".equals(item.optString("kind"))){
            result=ChatShares.fetch(item.optString("url"),progress::message);
        }else{
            File f=original(store,item);
            parsed=Documents.readDocument(new Documents.LocalFile(f,MeetingFile.savedName(item),""),progress);
        }
        synchronized(store){
            SQLiteDatabase db=store.db();
            db.beginTransaction();
            File copy=null;
            try{
                boolean unchanged;
                try(Cursor saved=db.rawQuery("SELECT ordinal,locator,role,text FROM knowledge_current "+
                        "WHERE context_id=? AND project_id=? ORDER BY ordinal",new String[]{id,project})){
                    unchanged=samePassages(saved,result!=null?result.chat().units():parsed.units());
                }
                if(unchanged){
                    JSONObject info=result!=null?ChatInput.details(result.chat(),"share_link"):parsed.detail();
                    // A manual refresh can clear an earlier fallback without losing revision offsets.
                    if(MarkdownDocument.detail(item).has("markdown_revisions")){
                        int last=item.optInt("active_from",1)-1+(result!=null?result.chat().units():parsed.units()).length();
                        MarkdownDocument.metadata(item,info,last,false);
                    }
                    db.execSQL("UPDATE sources SET detail=?,markdown=CASE WHEN markdown='saved_text' THEN 'ready' ELSE markdown END "+
                        "WHERE id=? AND project_id=?",new Object[]{info.toString(),id,project});
                    db.setTransactionSuccessful();
                    return J.obj("changed",false);
                }
                String next;
                if(result!=null){
                    ChatInput.Parsed chat=result.chat();
                    next=store.addSource(project,"chat",chat.title(),result.url(),"",chat.units(),ChatInput.details(chat,"share_link"));
                }else{
                    File src=original(store,item);
                    copy=new File(src.getParentFile(),J.id()+".bin");
                    Files.copy(src.toPath(),copy.toPath());
                    J.put(parsed.detail(),"reprocessed",true);
                    next=store.addSource(project,parsed.kind(),item.optString("title"),"",copy.getAbsolutePath(),parsed.units(),parsed.detail());
                }
                if(!next.equals(id)){
                    db.execSQL("INSERT OR IGNORE INTO meeting_files(meeting_id,source_id,added_at) "+
                        "SELECT meeting_id,?,? FROM meeting_files WHERE source_id=?",new Object[]{next,System.currentTimeMillis(),id});
                }
                db.setTransactionSuccessful();
                copy=null;
                return J.obj("changed",!next.equals(id));
            }finally{
                db.endTransaction();
                if(copy!=null)copy.delete();
            }
        }
    }

    static List<JSONObject> exceptions(Store store,String project){
        List<JSONObject> result=store.rows("SELECT id,title,auto_title,created_at,mode,duration,capture_active,meeting_context,project_context "+
            "FROM sessions WHERE project_id=? AND (project_context=0 OR meeting_context=0) ORDER BY created_at DESC",project);
        store.displayMeetings(result);
        return result;
    }
    static JSONObject enable(Store store,JSONObject args){
        String project=J.text(args,"project_id",32,true);
        JSONArray selected=args.optJSONArray("meetings");
        if(selected==null||selected.length()==0)throw new IllegalArgumentException("Select meetings first.");
        synchronized(store){
            SQLiteDatabase db=store.db();db.beginTransaction();
            try{
                for(JSONObject m:J.list(selected)){
                    android.content.ContentValues enabled=new android.content.ContentValues();
                    enabled.put("meeting_context",1);
                    enabled.put("project_context",1);
                    if(db.update("sessions",enabled,"id=? AND project_id=? AND meeting_context=? AND project_context=?",
                            new String[]{m.optString("id"),project,String.valueOf(m.optInt("meeting_context",-1)),
                                String.valueOf(m.optInt("project_context",-1))})!=1)
                        throw new IllegalStateException("A meeting changed. Review the list again.");
                }
                db.setTransactionSuccessful();
                return J.obj("updated",selected.length());
            }finally{db.endTransaction();}
        }
    }
}

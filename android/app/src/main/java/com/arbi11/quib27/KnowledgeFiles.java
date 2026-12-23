package com.arbi11.quib27;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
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
        File md=new File(stage,title+".md");
        try(BufferedWriter out=Files.newBufferedWriter(md.toPath(),StandardCharsets.UTF_8);
                Cursor c=store.db().rawQuery("SELECT locator,role,text FROM evidence WHERE context_id=? AND project_id=? ORDER BY ordinal",
                    new String[]{item.optString("id"),item.optString("project_id")})){
            out.write("# "+literal(item.optString("title"))+"\n\nImported "+Instant.ofEpochMilli(item.optLong("created_at"))+"\n");
            while(c.moveToNext()){
                out.write("\n## "+literal(c.getString(0))+"\n\n");
                if("assistant".equals(c.getString(1)))out.write("*Earlier assistant answer · unverified*\n\n");
                out.write(literal(c.getString(2))+"\n");
            }
        }
        return md;
    }
    // Keep headings, lists and tables. Neutralize embedded HTML and Markdown links in untrusted text.
    static String literal(String value){
        return value==null?"":value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .replace("[","&#91;").replace("]","&#93;");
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
                try(Cursor saved=db.rawQuery("SELECT ordinal,locator,role,text FROM evidence "+
                        "WHERE context_id=? AND project_id=? ORDER BY ordinal",new String[]{id,project})){
                    unchanged=samePassages(saved,result!=null?result.chat().units():parsed.units());
                }
                if(unchanged){
                    JSONObject info=result!=null?ChatInput.details(result.chat(),"share_link"):parsed.detail();
                    db.execSQL("UPDATE sources SET detail=? WHERE id=? AND project_id=?",new Object[]{info.toString(),id,project});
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

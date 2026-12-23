package com.arbi11.quib27;

import java.io.IOException;
import java.util.*;
import org.json.JSONObject;

/** A link belongs to one Drive account and root. A displayed title is never a key. */
final class DriveMirror {
    private final Store store;
    private final String scope;
    private final String root;

    DriveMirror(Store store,String account,String root){
        this.store=store;
        this.root=root;
        scope=account+"/"+root;
    }

    // Enable triggers first. Edits racing a scan will still have a durable pending row.
    void enroll(boolean force){
        var db=store.db();
        db.execSQL("INSERT OR IGNORE INTO drive_enabled(id) VALUES(1)");
        List<DriveLibrary.Entry> entries=DriveLibrary.entries(store);
        Map<String,String> known=new HashMap<>();
        if(!force)for(JSONObject link:store.rows("SELECT k,digest FROM drive_links WHERE scope=? AND digest<>''",scope))
            known.put(link.optString("k"),link.optString("digest"));
        db.beginTransactionNonExclusive();
        try{
            if(force){
                db.execSQL("UPDATE drive_links SET digest='' WHERE scope=?",new Object[]{scope});
                db.execSQL("UPDATE drive_pending SET blocked=''");
            }
            for(DriveLibrary.Entry e:entries){
                boolean project=e.meetingId().isEmpty();
                String k=project?"p"+e.projectId():"m"+e.meetingId();
                String title=project?e.projectName():e.meetingName();
                if(!DriveApi.digest(title).equals(known.get(k))||(!project&&!known.containsKey("t"+e.meetingId())))
                    seed(k,force);
                // Each file has its own generation and failure state. An inaccessible
                // assistant file must never stop a new transcript clip from syncing.
                if(!project&&!known.containsKey(DriveAssistant.linkKey(e.meetingId())))seed("a"+e.meetingId(),force);
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }

    private void seed(String key,boolean force){
        // Only an explicit refresh clears a persistent item error.
        store.db().execSQL(force?DriveQueue.SEED:"INSERT OR IGNORE INTO drive_pending(k,generation) VALUES(?,hex(randomblob(16)))",
            new Object[]{key});
    }

    JSONObject link(String k){
        var rows=store.rows("SELECT remote,digest,updated FROM drive_links WHERE scope=? AND k=?",scope,k);
        return rows.isEmpty()?J.obj():rows.get(0);
    }

    long lastSync(){
        return store.one("SELECT coalesce(max(updated),0) AS stamp FROM drive_links WHERE scope=?",scope).optLong("stamp");
    }

    private String item(DriveApi api,String parent,String k,String title,String text)throws IOException{
        JSONObject previous=link(k);
        String saved=previous.optString("remote");
        String digest=DriveApi.digest(text==null?title:text);
        if(!saved.isEmpty()&&digest.equals(previous.optString("digest")))return saved;
        // If Drive applied a change but its response was lost, even a later edit
        // back to the previous local value must check the remote content again.
        if(!saved.isEmpty())store.db().execSQL(DriveQueue.BEGIN_WRITE,new Object[]{scope,k});
        String remote;
        if(text==null)remote=api.folder(parent,k,saved,title);
        else if(k.startsWith("json:"))remote=api.jsonFile(parent,k,saved,title,text);
        else remote=api.document(parent,k,saved,title,text);
        // Checkpoint each ID before the next request. If the process died before this
        // write, DriveApi discovers its app-private identity before creating anything.
        store.db().execSQL("INSERT OR REPLACE INTO drive_links(scope,k,remote,digest,updated) VALUES(?,?,?,?,?)",
            new Object[]{scope,k,remote,digest,System.currentTimeMillis()});
        return remote;
    }

    void push(DriveApi api,String key)throws IOException{
        String id=key.substring(1);
        if(key.startsWith("p")){
            var rows=store.rows("SELECT title FROM projects WHERE id=?",id);
            if(!rows.isEmpty())item(api,root,key,rows.get(0).optString("title"),null);
            return;
        }
        DriveLibrary.Entry e=DriveLibrary.entry(store,id);
        if(e==null)return; // Never delete a remote folder when a local row disappears.
        api=api.forMeeting(()->DriveLibrary.enabled(store,id));
        String project=item(api,root,"p"+e.projectId(),e.projectName(),null);
        String meeting=item(api,project,"m"+id,e.meetingName(),null);
        if(key.startsWith("a"))item(api,meeting,DriveAssistant.linkKey(id),DriveAssistant.NAME,DriveAssistant.render(store,id));
        else item(api,meeting,"t"+id,"Transcript",DriveLibrary.transcript(store,id));
    }
}

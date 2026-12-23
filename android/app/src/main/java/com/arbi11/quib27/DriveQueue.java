package com.arbi11.quib27;

import java.util.function.Consumer;

/** The three Drive tables are local bookkeeping. Only sessions.drive_sync is portable.
 * A new generation invalidates an in-flight acknowledgement in the same transaction
 * as the underlying edit. No transcript, URL, account name or token is queued. */
final class DriveQueue {
    private DriveQueue(){}
    static final String NEXT="SELECT q.k,q.generation FROM drive_pending q LEFT JOIN sessions s "+
        "ON s.id=substr(q.k,2) AND substr(q.k,1,1) IN ('m','a') WHERE q.blocked='' "+
        "ORDER BY coalesce(s.capture_active,0) DESC,CASE WHEN s.capture_active=1 THEN 0 ELSE q.urgent END DESC,q.rowid LIMIT 1";
    // Give the other live document a turn even if incoming edits invalidate every ACK.
    // Keep the generation and the work itself intact until the write succeeds.
    static final String TURN="UPDATE drive_pending SET rowid=(SELECT max(rowid)+1 FROM drive_pending) "+
        "WHERE k=? AND generation=? AND rowid<(SELECT max(rowid) FROM drive_pending)";
    static final String BEGIN_WRITE="UPDATE drive_links SET digest='' WHERE scope=? AND k=?";
    static final String ACK="DELETE FROM drive_pending WHERE k=? AND generation=?";
    static final String SEED="INSERT INTO drive_pending(k,generation) VALUES(?,hex(randomblob(16))) "+
        "ON CONFLICT(k) DO UPDATE SET generation=excluded.generation,blocked=''";
    static void create(Consumer<String> sql){
        sql.accept("CREATE TABLE drive_links(scope TEXT,k TEXT,remote TEXT NOT NULL,digest TEXT NOT NULL,"+
            "updated INTEGER NOT NULL,PRIMARY KEY(scope,k)) WITHOUT ROWID");
        sql.accept("CREATE TABLE drive_pending(k TEXT PRIMARY KEY,generation TEXT NOT NULL,"+
            "urgent INTEGER DEFAULT 0,blocked TEXT NOT NULL DEFAULT '')");
        // A disconnected phone doesn't have to track edits. Connect seeds all sources.
        sql.accept("CREATE TABLE drive_enabled(id INTEGER PRIMARY KEY CHECK(id=1))");
        sql.accept("CREATE TRIGGER drive_projects_D AFTER DELETE ON projects BEGIN DELETE FROM drive_pending WHERE k='p'||old.id; END");
        sql.accept("CREATE TRIGGER drive_sessions_D AFTER DELETE ON sessions BEGIN DELETE FROM drive_pending WHERE k='m'||old.id; END");
        trigger(sql,"projects","INSERT","'p'||new.id");
        trigger(sql,"projects","UPDATE OF title","'p'||new.id");
        trigger(sql,"sessions","INSERT","'m'||new.id");
        trigger(sql,"sessions","UPDATE OF title,auto_title,created_at,capture_active,project_id,duration,status","'m'||new.id");
        trigger(sql,"evidence","UPDATE OF text,transcribed,start,end","'m'||new.meeting_id");
        trigger(sql,"evidence","INSERT","'m'||new.meeting_id");
        for(String table:new String[]{"clip_fixes","clip_flags","clip_outcomes","clip_retries","transcript_state","transcript_lines"}){
            for(String kind:new String[]{"INSERT","UPDATE","DELETE"}){
                String alias=kind.equals("DELETE")?"old":"new";
                String id=table.startsWith("clip_")?"(SELECT meeting_id FROM evidence WHERE id="+alias+".evidence_id)":alias+".meeting_id";
                trigger(sql,table,kind,"'m'||"+id);
            }
        }
        addAssistant(sql);
        addMeetingChoice(sql);
    }
    static void addMeetingChoice(Consumer<String> sql){
        sql.accept("ALTER TABLE sessions ADD COLUMN drive_sync INTEGER NOT NULL DEFAULT 1 CHECK(drive_sync IN (0,1))");
        // One gate for every producer, including forced scans that read the library
        // before an opt-out. Project folders have their own independent queue key.
        sql.accept("CREATE TRIGGER drive_meeting_guard BEFORE INSERT ON drive_pending "+
            "WHEN substr(new.k,1,1) IN ('m','a') AND NOT EXISTS "+
            "(SELECT 1 FROM sessions WHERE id=substr(new.k,2) AND drive_sync=1) "+
            "BEGIN SELECT RAISE(IGNORE); END");
        sql.accept("CREATE TRIGGER drive_meeting_off AFTER UPDATE OF drive_sync ON sessions WHEN new.drive_sync=0 "+
            "BEGIN DELETE FROM drive_pending WHERE k IN ('m'||new.id,'a'||new.id); END");
        // Re-enabling a meeting queues both current snapshots, including edits made
        // while excluded. Keep the remote IDs to update the original files in place.
        for(String key:new String[]{"m","a"})
            trigger(sql,"sessions","UPDATE OF drive_sync","'"+key+"'||new.id","opt_in_"+key+"_",
                    "old.drive_sync=0 AND new.drive_sync=1");
    }
    // An additive v12 migration. Enrollment seeds existing meetings after consent.
    static void addAssistant(Consumer<String> sql){
        trigger(sql,"sessions","INSERT","'a'||new.id","assistant_","");
        sql.accept("CREATE TRIGGER drive_assistant_sessions_D AFTER DELETE ON sessions BEGIN "+
            "DELETE FROM drive_pending WHERE k='a'||old.id; END");
        // Only fields used by the Assistant document. A transcript edit, project file,
        // web permission or private role change must not queue an Assistant upload.
        for(String table:new String[]{"cards","questions"}){
            String fields=table.equals("cards")?"title,text,status,kind,stage,owner,due,human_confirmed":"question,status,answer,elapsed";
            trigger(sql,table,"INSERT","'a'||new.meeting_id","assistant_","");
            trigger(sql,table,"UPDATE OF meeting_id,created_at,"+fields,"'a'||new.meeting_id","assistant_","");
            trigger(sql,table,"UPDATE OF meeting_id","'a'||old.meeting_id","assistant_old_","old.meeting_id IS NOT new.meeting_id");
            trigger(sql,table,"DELETE","'a'||old.meeting_id","assistant_","");
        }
        trigger(sql,"meeting_guidance","INSERT","'a'||new.meeting_id","assistant_","new.reset_at<>0");
        trigger(sql,"meeting_guidance","UPDATE OF reset_at","'a'||new.meeting_id","assistant_","new.reset_at<>old.reset_at");
        trigger(sql,"meeting_guidance","DELETE","'a'||old.meeting_id","assistant_","old.reset_at<>0");
        String current="'a'||(SELECT meeting_id FROM cards WHERE id=new.card_id)";
        String previous="'a'||(SELECT meeting_id FROM cards WHERE id=old.card_id)";
        String visible="origin IN ('ai_suggestion','discussion')";
        trigger(sql,"events","INSERT",current,"assistant_","new."+visible);
        trigger(sql,"events","UPDATE OF id,card_id,origin,after_data,elapsed",current,"assistant_",
            "new.origin='ai_suggestion' OR (new.origin='discussion' AND "+
            "(new.origin IS NOT old.origin OR new.id IS NOT old.id OR new.card_id IS NOT old.card_id))");
        trigger(sql,"events","UPDATE OF card_id,origin",previous,"assistant_old_",
            "old."+visible+" AND (new.origin IS NOT old.origin OR new.card_id IS NOT old.card_id)");
        trigger(sql,"events","DELETE",previous,"assistant_","old."+visible);
    }
    private static void trigger(Consumer<String> sql,String table,String kind,String key){
        trigger(sql,table,kind,key,"","");
    }
    private static void trigger(Consumer<String> sql,String table,String kind,String key,String prefix,String guard){
        sql.accept("CREATE TRIGGER drive_"+prefix+table+"_"+kind.charAt(0)+" AFTER "+kind+" ON "+table+
            " WHEN EXISTS(SELECT 1 FROM drive_enabled) AND ("+key+") IS NOT NULL"+
            (guard.isEmpty()?"":" AND ("+guard+")")+" BEGIN "+
            "INSERT INTO drive_pending(k,generation,urgent) VALUES("+key+",hex(randomblob(16)),1) "+
            "ON CONFLICT(k) DO UPDATE SET generation=excluded.generation,urgent=1,blocked=''; END");
    }
}

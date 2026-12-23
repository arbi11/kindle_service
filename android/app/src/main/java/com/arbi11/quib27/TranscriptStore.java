package com.arbi11.quib27;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/**
 * Recording evidence stays immutable after recognition. Corrections are an
 * overlay on the recording; a whole pass has its own independently timed lines.
 * Only the selected layer feeds new questions, never a mixture of alternatives.
 */
final class TranscriptStore {
    private TranscriptStore() {}
    static final String ORIGINAL="original", CORRECTED="corrected";
    static final String OPENAI="gpt-transcribe", SCRIBE="scribe_v3";

    static void createAttempts(SQLiteDatabase db){ClipQueue.create(db);}

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE transcript_versions(id TEXT PRIMARY KEY,meeting_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,"+
            "model TEXT NOT NULL,payload TEXT NOT NULL,created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX versions_by_meeting ON transcript_versions(meeting_id,created_at)");
        db.execSQL("CREATE TABLE clip_fixes(evidence_id TEXT PRIMARY KEY REFERENCES evidence(id) ON DELETE CASCADE,"+
            "text TEXT NOT NULL,model TEXT NOT NULL,created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE clip_outcomes(evidence_id TEXT PRIMARY KEY REFERENCES evidence(id) ON DELETE CASCADE,reason TEXT NOT NULL)");
        db.execSQL("CREATE TABLE transcript_state(meeting_id TEXT PRIMARY KEY REFERENCES sessions(id) ON DELETE CASCADE,"+
            "active TEXT NOT NULL,revision INTEGER NOT NULL)");
        // A derived index, rebuilt on import. Line IDs remain valid when another
        // version is made primary and when speakers are renamed.
        db.execSQL("CREATE TABLE transcript_lines(id TEXT PRIMARY KEY,version_id TEXT NOT NULL REFERENCES transcript_versions(id) ON DELETE CASCADE,"+
            "meeting_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,ordinal INTEGER NOT NULL,locator TEXT NOT NULL,"+
            "start REAL,end REAL NOT NULL,text TEXT NOT NULL,UNIQUE(version_id,ordinal))");
        db.execSQL("CREATE INDEX lines_by_meeting ON transcript_lines(meeting_id,version_id,ordinal)");
        createReliability(db);
        migrate(db);
    }

    static void createReliability(SQLiteDatabase db){
        // A machine flag applies to the original. A reversible user mark
        // hides both original and correction without overwriting either.
        db.execSQL("CREATE TABLE clip_flags(evidence_id TEXT PRIMARY KEY REFERENCES evidence(id) ON DELETE CASCADE,"+
            "reason TEXT NOT NULL DEFAULT '',raw_text TEXT NOT NULL DEFAULT '',mark TEXT NOT NULL DEFAULT '')");
        db.execSQL("DROP VIEW IF EXISTS current_evidence");
        db.execSQL("CREATE VIEW current_evidence AS "+
            "SELECT e.id,e.project_id,e.context_id,e.meeting_id,e.ordinal,e.locator,e.role,"+
            "CASE WHEN g.mark<>'' THEN '' ELSE coalesce(f.text,e.text) END AS text,"+
            "e.start,e.end,e.file,e.captured_at,CASE WHEN f.text IS NULL THEN e.transcribed ELSE 1 END AS transcribed,e.reviewed,"+
            "CASE WHEN g.mark<>'' THEN g.mark WHEN f.text IS NOT NULL THEN 'speech' ELSE coalesce(nullif(g.reason,''),o.reason,'') END AS reason "+
            "FROM evidence e LEFT JOIN transcript_state s ON e.meeting_id=s.meeting_id "+
            "LEFT JOIN clip_fixes f ON f.evidence_id=e.id AND s.active='corrected' "+
            "LEFT JOIN clip_flags g ON g.evidence_id=e.id "+
            "LEFT JOIN clip_outcomes o ON o.evidence_id=e.id WHERE s.active IS NULL OR s.active IN ('original','corrected') "+
            "UNION ALL SELECT l.id,m.project_id,NULL,l.meeting_id,l.ordinal,l.locator,'',l.text,l.start,l.end,'',"+
            "m.created_at+CAST(l.end*1000 AS INTEGER),1,1,'speech' FROM transcript_lines l "+
            "JOIN transcript_state s ON s.meeting_id=l.meeting_id AND s.active=l.version_id "+
            "JOIN sessions m ON m.id=l.meeting_id");
    }

    static void afterRestore(Store store) { migrate(store.db()); }

    private static void migrate(SQLiteDatabase db) {
        // Consume the old single-copy table once, including on v1 restore.
        db.execSQL("INSERT INTO transcript_versions(id,meeting_id,model,payload,created_at) "+
            "SELECT lower(hex(randomblob(16))),meeting_id,'scribe_v3',payload,created_at FROM enhanced");
        try(Cursor c=db.rawQuery("SELECT v.id,v.meeting_id,v.payload,m.duration FROM transcript_versions v "+
                "JOIN sessions m ON m.id=v.meeting_id",new String[0])){
            while(c.moveToNext()){
                try { index(db,c.getString(0),c.getString(1),new JSONObject(c.getString(2)),c.getDouble(3)); }
                catch(JSONException e){throw new IllegalArgumentException("An enhanced transcript could not be read.",e);}
            }
        }
        db.execSQL("DELETE FROM enhanced");
    }

    // Never extrapolate a word or speaker timestamp from the number of
    // characters. Untimed material is available only at the full audio cutoff.
    private static void index(SQLiteDatabase db,String version,String meeting,JSONObject data,double duration)throws JSONException {
        int ordinal=0;
        JSONArray turns=data.getJSONArray("turns");
        if(turns.length()==0)turns=new JSONArray().put(J.obj("text",data.getString("text")));
        for(JSONObject turn:J.list(turns)){
            String speaker=turn.isNull("speaker")?"":turn.optString("speaker",""),text=turn.getString("text").strip();
            if(text.isEmpty())continue;
            double from=turn.optDouble("start",Double.NaN),to=turn.optDouble("end",Double.NaN);
            Double start=from>=0&&from<duration?from:null;
            double end=start!=null&&to>from&&Double.isFinite(to)?Math.min(to,duration):duration;
            String locator=start==null?"Full recording":"Recording "+J.clock(start)+(to>from?"–"+J.clock(end):"");
            // Bound individual evidence rows even for a long unaligned Scribe response.
            for(int i=0;i<text.length();){
                int until=Math.min(i+6000,text.length());
                if(until<text.length()&&Character.isHighSurrogate(text.charAt(until-1)))until--;
                String line=(speaker.isBlank()?"":speaker+" · ")+text.substring(i,until);
                ordinal++;
                db.execSQL("INSERT INTO transcript_lines(id,version_id,meeting_id,ordinal,locator,start,end,text) VALUES(?,?,?,?,?,?,?,?)",
                    new Object[]{"segv_"+version+"_"+ordinal,version,meeting,ordinal,locator,start,end,line});
                i=until;
            }
        }
        if(ordinal==0)throw new IllegalArgumentException("No words were returned. The previous transcript is unchanged.");
    }

    static void record(Store store,String evidenceId,String text,String reason,int leadMs){
        SQLiteDatabase db=store.db();
        db.beginTransaction();
        try{
            boolean flagged=reason.equals("echo")||reason.equals("low_input");
            if(flagged){
                db.execSQL("INSERT OR IGNORE INTO clip_flags(evidence_id) VALUES(?)",new Object[]{evidenceId});
                db.execSQL("UPDATE clip_flags SET reason=?,raw_text=? WHERE evidence_id=?",new Object[]{reason,text,evidenceId});
            }
            store.update("evidence",J.obj("text",flagged?"":text,"transcribed",1),"id=?",evidenceId);
            outcome(db,evidenceId,flagged||reason.equals("possible_speech")||reason.equals("quiet")?"empty":reason);
            db.execSQL("DELETE FROM clip_retries WHERE evidence_id=?",new Object[]{evidenceId});
            ClipQueue.attempt(db,evidenceId,reason,"",leadMs,-1);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    static void failed(Store store,String evidenceId){outcome(store.db(),evidenceId,"failed");}
    private static void outcome(SQLiteDatabase db,String evidenceId,String reason){
        db.execSQL("INSERT OR REPLACE INTO clip_outcomes(evidence_id,reason) VALUES(?,?)",new Object[]{evidenceId,reason});
    }

    static JSONObject state(Store store,String mid){
        return store.one("SELECT coalesce(s.revision,0) AS revision,coalesce(s.active,'original') AS 'primary' "+
            "FROM sessions m LEFT JOIN transcript_state s ON m.id=s.meeting_id WHERE m.id=?",mid);
    }

    static void status(Store store,JSONObject meeting){
        String mid=meeting.optString("id");
        JSONObject state=state(store,mid);
        J.put(meeting,"transcript_revision",state.optLong("revision"));
        J.put(meeting,"primary",state.optString("primary"));
        ClipQueue.addStatus(store,meeting);
        if(!editable(meeting))return;
        JSONObject info=store.one("SELECT count(DISTINCT ordinal-seq) AS n,coalesce(sum(end-start),0) AS seconds FROM "+
            "(SELECT ordinal,start,end,row_number() OVER (ORDER BY ordinal) AS seq FROM evidence e "+
            "LEFT JOIN clip_fixes f ON f.evidence_id=e.id LEFT JOIN clip_flags g ON g.evidence_id=e.id "+
            "WHERE e.meeting_id=? AND e.end-e.start>=0.09999999 AND (g.mark='unreliable' OR "+
            "(coalesce(g.mark,'')='' AND f.evidence_id IS NULL AND length(trim(e.text))=0)))",mid);
        J.put(meeting,"gap_count",info.optInt("n"));
        J.put(meeting,"gap_seconds",info.optDouble("seconds"));
        J.put(meeting,"has_fixes",hasFixes(store,mid));
    }

    static boolean hasFixes(Store store,String mid){
        return !store.rows("SELECT 1 FROM evidence e JOIN clip_fixes f ON f.evidence_id=e.id WHERE e.meeting_id=? LIMIT 1",mid).isEmpty();
    }
    static boolean editable(JSONObject m){
        return m.optInt("capture_active")==0&&m.optDouble("duration",0)>=.09999999&&
            Set.of("done","error","paused","interrupted").contains(m.optString("status"))&&
            (!"import".equals(m.optString("mode"))||m.optInt("prepared")==1);
    }
    static JSONObject check(Store store,String mid,long revision){
        JSONObject meeting=store.session(mid);
        if(!editable(meeting))throw new IllegalStateException("Finish recording or preparing the audio first.");
        if(revision!=state(store,mid).optLong("revision"))throw new IllegalStateException("The transcript changed. Reopen it to continue.");
        return meeting;
    }

    static List<JSONObject> clips(Store store,String mid,boolean files){
        return store.rows("SELECT e.id,e.ordinal,e.start,e.end,e.text,e.transcribed,coalesce(nullif(g.reason,''),"+
            "CASE WHEN r.next_retry_at>0 THEN 'retrying' WHEN o.reason='empty' THEN "+
            "(SELECT outcome FROM clip_attempts a WHERE a.evidence_id=e.id ORDER BY a.id DESC LIMIT 1) END,o.reason,'') AS reason,"+
            "(SELECT count(*) FROM clip_attempts a WHERE a.evidence_id=e.id) AS attempts,"+
            "coalesce(g.mark,'') AS mark,f.text AS fix,f.model AS fix_model"+(files?",e.file,e.meeting_id":",g.raw_text")+
            " FROM evidence e LEFT JOIN clip_outcomes o ON o.evidence_id=e.id LEFT JOIN clip_fixes f ON f.evidence_id=e.id"+
            " LEFT JOIN clip_flags g ON g.evidence_id=e.id LEFT JOIN clip_retries r ON r.evidence_id=e.id"+
            " WHERE e.meeting_id=? ORDER BY e.ordinal",mid);
    }
    static JSONObject catalog(Store store,String mid){
        synchronized(store){
            JSONObject data=state(store,mid);
            J.put(data,"clips",J.array(clips(store,mid,false)));
            List<JSONObject> versions=store.rows("SELECT id,model,created_at FROM transcript_versions WHERE meeting_id=? ORDER BY created_at DESC,rowid DESC",mid);
            // Decode the potentially large turns and speaker data only on preview.
            J.put(data,"versions",J.array(versions));
            return data;
        }
    }
    static JSONObject read(Store store,String mid,String version){
        synchronized(store){
            JSONObject row=store.one("SELECT payload FROM transcript_versions WHERE meeting_id=? AND id=?",mid,version);
            try{
                JSONObject data=new JSONObject(row.getString("payload"));
                J.put(data,"revision",state(store,mid).optLong("revision"));
                return data;
            }catch(JSONException e){throw new IllegalArgumentException("The transcript could not be read.",e);}
        }
    }
    private static String encode(JSONObject data){
        data.remove("revision");
        String json=data.toString();
        if(json.getBytes(StandardCharsets.UTF_8).length>1_500_000)
            throw new IllegalArgumentException("The result is too large. The previous transcript is unchanged.");
        return json;
    }
    private static JSONObject advance(Store store,String mid,long revision,String active){
        store.db().execSQL("INSERT OR REPLACE INTO transcript_state(meeting_id,active,revision) VALUES(?,?,?)",
            new Object[]{mid,active,revision+1});
        return J.obj("revision",revision+1,"primary",active);
    }
    static JSONObject save(Store store,String mid,long revision,JSONObject result)throws JSONException {
        synchronized(store){
            SQLiteDatabase db=store.db();
            db.beginTransaction();
            try{
                JSONObject meeting=check(store,mid,revision);
                String version=J.id();
                store.insert("transcript_versions",J.obj("id",version,"meeting_id",mid,"model",result.getString("model"),
                    "payload",encode(result),"created_at",System.currentTimeMillis()));
                index(db,version,mid,result,meeting.getDouble("duration"));
                JSONObject reply=advance(store,mid,revision,state(store,mid).getString("primary"));
                J.put(reply,"version",version);
                db.setTransactionSuccessful();
                return reply;
            }finally{db.endTransaction();}
        }
    }

    static JSONObject change(Store store,JSONObject args)throws JSONException {
        synchronized(store){
            String mid=args.getString("id");
            long revision=args.getLong("revision");
            SQLiteDatabase db=store.db();
            db.beginTransaction();
            try{
                JSONObject m=check(store,mid,revision);
                String active=state(store,mid).getString("primary"),prior=active;
                String version=args.optString("version","");
                String action=args.getString("action");
                switch(action){
                    case "primary" -> {
                        if(CORRECTED.equals(version)){
                            if(!hasFixes(store,mid))throw new IllegalArgumentException("No corrections are available.");
                        }else if(!ORIGINAL.equals(version))store.one("SELECT id FROM transcript_versions WHERE meeting_id=? AND id=?",mid,version);
                        active=version;
                    }
                    case "apply" -> {
                        String model=model(args);
                        JSONArray fixes=args.getJSONArray("changes");
                        if(fixes.length()==0)throw new IllegalArgumentException("Select a correction to apply.");
                        Set<String> unique=new HashSet<>();
                        for(int n=0;n<fixes.length();n++){
                            JSONObject row=fixes.getJSONObject(n);
                            String clip=row.getString("id"),text=J.text(row,"text",12000,true);
                            if(!unique.add(clip))throw new IllegalArgumentException("Duplicate correction.");
                            store.one("SELECT id FROM evidence WHERE meeting_id=? AND id=? AND end-start>=0.09999999",mid,clip);
                            db.execSQL("INSERT OR REPLACE INTO clip_fixes(evidence_id,text,model,created_at) VALUES(?,?,?,?)",
                                new Object[]{clip,text,model,System.currentTimeMillis()});
                            clearMark(db,clip);
                        }
                        active=CORRECTED;
                    }
                    case "accept" -> {
                        String clip=args.getString("clip");
                        // Only accept the locally stored candidate. The caller
                        // cannot supply arbitrary words or replace a correction.
                        JSONObject row=store.one("SELECT g.raw_text FROM evidence e JOIN clip_flags g ON g.evidence_id=e.id "+
                            "LEFT JOIN clip_fixes f ON f.evidence_id=e.id WHERE e.meeting_id=? AND e.id=? "+
                            "AND g.reason<>'' AND g.mark='' AND f.evidence_id IS NULL",mid,clip);
                        db.execSQL("INSERT INTO clip_fixes(evidence_id,text,model,created_at) VALUES(?,?,?,?)",
                            new Object[]{clip,J.text(row,"raw_text",12000,true),OPENAI,System.currentTimeMillis()});
                        active=CORRECTED;
                    }
                    case "mark" -> {
                        String clip=args.getString("clip"),mark=args.getString("mark");
                        if(!Set.of("","no_speech","unreliable").contains(mark))throw new IllegalArgumentException("Unknown clip mark.");
                        store.one("SELECT id FROM evidence WHERE meeting_id=? AND id=? AND transcribed=1",mid,clip);
                        if(mark.isEmpty())clearMark(db,clip);
                        else{
                            db.execSQL("INSERT OR IGNORE INTO clip_flags(evidence_id) VALUES(?)",new Object[]{clip});
                            db.execSQL("UPDATE clip_flags SET mark=? WHERE evidence_id=?",new Object[]{mark,clip});
                        }
                    }
                    case "undo" -> {
                        JSONArray selected=args.getJSONArray("clips");
                        if(selected.length()==0)throw new IllegalArgumentException("Select clips to undo.");
                        for(int n=0;n<selected.length();n++){
                            String clip=selected.getString(n);
                            store.one("SELECT id FROM evidence e JOIN clip_fixes f ON e.id=f.evidence_id WHERE e.meeting_id=? AND e.id=?",mid,clip);
                            db.execSQL("DELETE FROM clip_fixes WHERE evidence_id=?",new Object[]{clip});
                        }
                        if(CORRECTED.equals(active)&&!hasFixes(store,mid))active=ORIGINAL;
                    }
                    case "rename" -> {
                        JSONObject data=read(store,mid,version);
                        if(!SCRIBE.equals(data.getString("model"))||!data.optBoolean("diarize"))throw new IllegalArgumentException("No speaker labels are available.");
                        Enhancement.relabel(data.getJSONArray("turns"),args.getJSONObject("names"));
                        store.update("transcript_versions",J.obj("payload",encode(data)),"id=? AND meeting_id=?",version,mid);
                        db.execSQL("DELETE FROM transcript_lines WHERE version_id=?",new Object[]{version});
                        index(db,version,mid,data,m.getDouble("duration"));
                    }
                    default -> throw new IllegalArgumentException("Unknown transcript action.");
                }
                JSONObject reply=advance(store,mid,revision,active);
                boolean changed=!active.equals(prior)||switch(action){
                    case "primary" -> false;
                    case "rename" -> active.equals(version);
                    case "mark" -> ORIGINAL.equals(active)||CORRECTED.equals(active);
                    default -> CORRECTED.equals(active);
                };
                if(changed)store.resetGuidance(mid);
                db.setTransactionSuccessful();
                return reply;
            }finally{db.endTransaction();}
        }
    }

    private static void clearMark(SQLiteDatabase db,String clip){
        db.execSQL("DELETE FROM clip_flags WHERE evidence_id=? AND reason=''",new Object[]{clip});
        db.execSQL("UPDATE clip_flags SET mark='' WHERE evidence_id=?",new Object[]{clip});
    }

    static String model(JSONObject args){
        String model=args.optString("model","");
        if(!Set.of(SCRIBE,OPENAI).contains(model))throw new IllegalArgumentException("Choose a transcription model.");
        return model;
    }
}

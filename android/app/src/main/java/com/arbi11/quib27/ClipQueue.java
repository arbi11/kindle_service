package com.arbi11.quib27;

import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.util.*;

/**
 * Each clip has exactly one owner: initial recognition or deferred backfill.
 * A single worker drains each lane. The job moves and its result commit together.
 * The waveform and evidence ordinal remain unchanged throughout.
 */
final class ClipQueue {
    private ClipQueue(){}
    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE clip_retries(evidence_id TEXT PRIMARY KEY REFERENCES evidence(id) ON DELETE CASCADE,"+
            "failures INTEGER NOT NULL,next_retry_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE clip_attempts(id INTEGER PRIMARY KEY,evidence_id TEXT NOT NULL REFERENCES evidence(id) ON DELETE CASCADE,"+
            "at_ms INTEGER NOT NULL,outcome TEXT NOT NULL,category TEXT NOT NULL,lead_ms INTEGER NOT NULL,retry_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX attempt_by_clip ON clip_attempts(evidence_id,id)");
        db.execSQL("CREATE TABLE question_coverage(question_id TEXT PRIMARY KEY REFERENCES questions(id) ON DELETE CASCADE,"+
            "snapshot TEXT NOT NULL,summary TEXT NOT NULL)");
    }

    static void resume(Store store,String mid){
        // Explicit Analyse can retry a configuration or permission failure.
        // A pause/restart must not reset a pending clip's retry budget.
        store.db().execSQL("DELETE FROM clip_retries WHERE next_retry_at<0 AND evidence_id IN "+
            "(SELECT id FROM evidence WHERE meeting_id=?)",new Object[]{mid});
        // A wall clock change must not strand the foreground service on resume.
        store.db().execSQL("UPDATE clip_retries SET next_retry_at=min(next_retry_at,?) WHERE evidence_id IN "+
            "(SELECT id FROM evidence WHERE meeting_id=?)",new Object[]{System.currentTimeMillis()+30000,mid});
    }

    static JSONObject next(Store store,String mid,boolean backfill){
        List<JSONObject> rows;
        if(backfill){
            rows=store.rows("SELECT e.*,r.failures FROM clip_retries r JOIN evidence e ON r.evidence_id=e.id "+
                "WHERE e.meeting_id=? AND e.transcribed=0 AND r.next_retry_at>0 AND r.next_retry_at<=? "+
                "ORDER BY r.next_retry_at,e.ordinal LIMIT 1",mid,String.valueOf(System.currentTimeMillis()));
        }else{
            // Avoid queuing every clip in an imported six-hour recording during an outage.
            if(pending(store,mid).optInt("n")>=3)return null;
            rows=store.rows("SELECT e.* FROM evidence e LEFT JOIN clip_retries r ON r.evidence_id=e.id "+
                "WHERE e.meeting_id=? AND e.transcribed=0 AND r.evidence_id IS NULL ORDER BY e.ordinal LIMIT 1",mid);
        }
        return rows.isEmpty()?null:rows.get(0);
    }

    static JSONObject pending(Store store,String mid){
        return store.one("SELECT count(*) AS n,min(r.next_retry_at) AS next FROM clip_retries r "+
            "JOIN evidence e ON e.id=r.evidence_id WHERE e.meeting_id=? AND r.next_retry_at>0 AND e.transcribed=0",mid);
    }

    static void attempt(SQLiteDatabase db,String id,String outcome,String category,int leadMs,long retryAt){
        db.execSQL("INSERT INTO clip_attempts(evidence_id,at_ms,outcome,category,lead_ms,retry_at) VALUES(?,?,?,?,?,?)",
            new Object[]{id,System.currentTimeMillis(),outcome,category,leadMs,retryAt});
    }

    static void failure(Store store,JSONObject segment,int delay,String category,int leadMs){
        String id=segment.optString("id");
        SQLiteDatabase db=store.db();
        long retryAt=delay>0?System.currentTimeMillis()+delay*1000L:-1;
        db.beginTransaction();
        try{
            attempt(db,id,delay>0?"retrying":delay==0?"exhausted":"stopped",category,leadMs,retryAt);
            if(delay==0){
                // A bounded, exhausted gap no longer stalls ordered review. Its
                // saved audio stays available to the manual transcript workflow.
                db.execSQL("DELETE FROM clip_retries WHERE evidence_id=?",new Object[]{id});
                db.execSQL("UPDATE evidence SET transcribed=1 WHERE id=?",new Object[]{id});
            }else{
                db.execSQL("INSERT OR REPLACE INTO clip_retries(evidence_id,failures,next_retry_at) VALUES(?,?,?)",
                    new Object[]{id,segment.optInt("failures")+1,retryAt});
            }
            if(delay<=0)TranscriptStore.failed(store,id);
            else db.execSQL("DELETE FROM clip_outcomes WHERE evidence_id=?",new Object[]{id});
            db.setTransactionSuccessful();
        }finally{ db.endTransaction(); }
    }

    // Keep the old backup vocabulary stable. More precise status is diagnostic
    // metadata, local to this device, available in an optional JSON export.
    static final String REASON="CASE WHEN r.next_retry_at>0 AND e.transcribed=0 THEN 'retrying' "+
        "WHEN e.reason='failed' AND e.transcribed=1 THEN 'exhausted' "+
        "WHEN e.reason='empty' THEN coalesce((SELECT a.outcome FROM clip_attempts a WHERE a.evidence_id=e.id ORDER BY a.id DESC LIMIT 1),'empty') "+
        "ELSE e.reason END";

    static void addStatus(Store store,JSONObject session){
        String mid=session.optString("id");
        JSONObject queue=pending(store,mid);
        J.put(session,"retry_count",queue.optInt("n"));
        J.put(session,"next_retry_at",queue.optLong("next",0));
        boolean halted=queue.optInt("n")>0&&(!Set.of("processing","listening","importing").contains(session.optString("status"))||
            !store.rows("SELECT 1 FROM evidence e JOIN clip_retries r ON r.evidence_id=e.id "+
                "WHERE e.meeting_id=? AND r.next_retry_at<0 LIMIT 1",mid).isEmpty());
        J.put(session,"retry_paused",halted);
        J.put(session,"failed_count",store.one("SELECT count(*) AS n FROM evidence e JOIN clip_outcomes o ON e.id=o.evidence_id "+
            "WHERE e.meeting_id=? AND o.reason='failed' AND e.transcribed=1",mid).optInt("n"));
    }

    // Return only timing and outcome labels. The final clip may have arrived
    // after Ask; callers select the recording prefix, never the latest cursor.
    static JSONObject coverage(Store store,String mid,double end){
        List<JSONObject> missing=store.rows("SELECT e.start,e.end,"+REASON+" AS reason FROM current_evidence e "+
            "LEFT JOIN clip_retries r ON r.evidence_id=e.id WHERE e.meeting_id=? AND e.end<=? AND "+
            "(e.transcribed=0 OR length(trim(e.text))=0) AND coalesce(e.reason,'')!='no_speech' ORDER BY e.ordinal",
            mid,String.valueOf(end+.001));
        return AudioCoverage.summary(missing,end);
    }

    static void attach(Store store,String mid,JSONObject context,String question){
        JSONObject snapshot=coverage(store,mid,context.optDouble("elapsed_seconds",0));
        JSONObject summary=AudioCoverage.recent(snapshot);
        if(!question.isEmpty()){
            J.put(snapshot,"included_segments",AudioCoverage.supplied(mid,context));
            store.db().execSQL("INSERT OR REPLACE INTO question_coverage(question_id,snapshot,summary) VALUES(?,?,?)",
                new Object[]{question,snapshot.toString(),summary.toString()});
        }
        J.put(context,"audio_coverage",summary);
    }
}

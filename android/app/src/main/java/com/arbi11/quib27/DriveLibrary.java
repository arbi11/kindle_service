package com.arbi11.quib27;

import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import java.util.*;
import org.json.JSONObject;

/** Minimal, one-way projection. Neither folder identity nor membership depends on the title. */
final class DriveLibrary {
    private DriveLibrary() {}

    record Entry(String projectId,String projectName,String meetingId,String meetingName) {}
    private static final String FOLDERS="SELECT p.id AS project_id,p.title AS project_title,"+
        "s.id,s.title,s.mode,s.auto_title,s.created_at,s.capture_active,s.duration "+
        "FROM projects p LEFT JOIN sessions s ON s.project_id=p.id AND s.drive_sync=1 ";

    static boolean enabled(Store store,String meetingId){
        return !store.rows("SELECT 1 FROM sessions WHERE id=? AND drive_sync=1",meetingId).isEmpty();
    }

    static Entry entry(Store store,String meetingId){
        List<JSONObject> rows=store.rows(FOLDERS+"WHERE s.id=?",meetingId);
        if(rows.isEmpty())return null; // Deleted or excluded while queued.
        store.displayMeetings(rows);
        return meeting(rows.get(0));
    }

    private static Entry meeting(JSONObject row){
        String title=row.optBoolean("timed_title")?row.optString("timed_label"):row.optString("title");
        return new Entry(row.optString("project_id"),row.optString("project_title"),row.optString("id"),title);
    }

    static List<Entry> entries(Store store){
        // Include empty projects, drafts, old sessions and imports. Never use the UI's first page.
        List<JSONObject> rows=store.rows(FOLDERS+"ORDER BY p.rowid,s.created_at DESC,s.id DESC");
        store.displayMeetings(rows);
        return entries(rows);
    }

    static List<Entry> entries(List<JSONObject> rows){
        Map<String,Entry> projects=new LinkedHashMap<>();
        List<Entry> meetings=new ArrayList<>();
        for(JSONObject row:rows){
            String pid=row.optString("project_id"),name=row.optString("project_title");
            projects.putIfAbsent(pid,new Entry(pid,name,"",""));
            if(!row.isNull("id"))meetings.add(meeting(row));
        }
        List<Entry> result=new ArrayList<>(projects.values());
        result.addAll(meetings);
        return result;
    }

    static String transcript(Store store,String meetingId){
        // Keep duration and every cursor window on one SQLite snapshot, even during a
        // primary transcript switch. Release it before formatting or doing network I/O.
        SQLiteDatabase db=store.db();
        if(Build.VERSION.SDK_INT>=35)db.beginTransactionReadOnly();
        else db.beginTransactionNonExclusive();
        double duration;
        List<JSONObject> rows;
        try{
            duration=store.one("SELECT duration FROM sessions WHERE id=?",meetingId).optDouble("duration",0);
            rows=store.rows(ExportText.transcriptRows("transcript")+" AND e.context_id IS NULL ORDER BY e.ordinal",meetingId);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        return DriveText.render(duration,rows);
    }
}

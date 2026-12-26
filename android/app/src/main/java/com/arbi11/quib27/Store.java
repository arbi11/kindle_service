package com.arbi11.quib27;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

final class Store extends SQLiteOpenHelper {
    final Context app;
    Store(Context context){super(context,"quib27.sqlite3",null,15);app=context.getApplicationContext();setWriteAheadLoggingEnabled(true);}
    @Override public void onConfigure(SQLiteDatabase db){db.setForeignKeyConstraintsEnabled(true);}
    @Override public void onCreate(SQLiteDatabase db){
        String[] schema={
            "CREATE TABLE projects(id TEXT PRIMARY KEY,title TEXT NOT NULL,brief TEXT NOT NULL,brief_source_id TEXT DEFAULT '',created_at INTEGER NOT NULL)",
            "CREATE TABLE sources(id TEXT PRIMARY KEY,project_id TEXT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,kind TEXT,title TEXT,url TEXT DEFAULT '',file TEXT DEFAULT '',digest TEXT,detail TEXT,created_at INTEGER,UNIQUE(project_id,kind,digest))",
            "CREATE TABLE sessions(id TEXT PRIMARY KEY,project_id TEXT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,title TEXT,mode TEXT,status TEXT,capture_active INTEGER DEFAULT 0,prepared INTEGER DEFAULT 0,duration REAL DEFAULT 0,processed REAL DEFAULT 0,error TEXT DEFAULT '',capture_error TEXT DEFAULT '',capture_note TEXT DEFAULT '',original_file TEXT DEFAULT '',created_at INTEGER)",
            "CREATE UNIQUE INDEX one_listener ON sessions(mode) WHERE capture_active=1",
            "CREATE TABLE evidence(id TEXT PRIMARY KEY,project_id TEXT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,context_id TEXT REFERENCES sources(id) ON DELETE CASCADE,meeting_id TEXT REFERENCES sessions(id) ON DELETE CASCADE,ordinal INTEGER,locator TEXT,role TEXT,text TEXT DEFAULT '',start REAL,end REAL,file TEXT DEFAULT '',captured_at INTEGER DEFAULT 0,transcribed INTEGER DEFAULT 0,reviewed INTEGER DEFAULT 0,UNIQUE(meeting_id,ordinal))",
            "CREATE INDEX evidence_project ON evidence(project_id)",
            "CREATE TABLE cards(id TEXT PRIMARY KEY,meeting_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,subject_key TEXT,kind TEXT,title TEXT,text TEXT,status TEXT,stage TEXT,owner TEXT,due TEXT,citations TEXT,human_confirmed INTEGER DEFAULT 0,created_at INTEGER,updated_at INTEGER,UNIQUE(meeting_id,subject_key))",
            "CREATE TABLE events(id TEXT PRIMARY KEY,card_id TEXT REFERENCES cards(id) ON DELETE CASCADE,origin TEXT,before_data TEXT,after_data TEXT,elapsed REAL,created_at INTEGER)",
            "CREATE TABLE runs(id TEXT PRIMARY KEY,meeting_id TEXT REFERENCES sessions(id) ON DELETE CASCADE,evidence_id TEXT,model TEXT,receipt TEXT,created_at INTEGER)",
            "CREATE TABLE questions(id TEXT PRIMARY KEY,meeting_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,question TEXT,status TEXT,answer TEXT DEFAULT '',citations TEXT DEFAULT '[]',error TEXT DEFAULT '',elapsed REAL DEFAULT 0,audio_until INTEGER DEFAULT 0,created_at INTEGER)",
            "CREATE TABLE settings(name TEXT PRIMARY KEY,value TEXT)",
            "INSERT INTO settings VALUES('model','gpt-6.2-sol')"
        };
        for(String sql:schema)db.execSQL(sql);
        createUsage(db);
        addResearch(db);
        addDiscussion(db);
        addMeetingFiles(db);
        addEnhancement(db);
        TranscriptStore.create(db);
        addGuidance(db);
        addMeetingUsage(db);
        ensureMeetingTitles(db);
        upgradeKnowledge(db);
        KnowledgeIndex.upgradeMarkdown(db);
        DriveQueue.create(db::execSQL);
        MeetingAssistant.create(db::execSQL);
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){
        if(oldVersion<2)createUsage(db);
        if(oldVersion<3)addResearch(db);
        if(oldVersion<4)addDiscussion(db);
        if(oldVersion<5)addMeetingFiles(db);
        if(oldVersion<6)addEnhancement(db);
        if(oldVersion<7)TranscriptStore.create(db);
        else if(oldVersion==7)TranscriptStore.createReliability(db);
        if(oldVersion<8){
            addGuidance(db);
            seedPriorRevisions(db);
        }
        if(oldVersion<9){
            addMeetingUsage(db);
            ensureMeetingTitles(db);
        }
        if(oldVersion<10)upgradeKnowledge(db);
        if(oldVersion<11)KnowledgeIndex.upgradeMarkdown(db);
        if(oldVersion<12)DriveQueue.create(db::execSQL);
        else if(oldVersion<13){
            // A transcript-only development build never obtained permission for private Q&A.
            // Retain link IDs to reconnect in place, and wait for the new disclosure.
            db.execSQL("DELETE FROM drive_enabled");
            db.execSQL("DELETE FROM drive_pending");
            DriveQueue.addAssistant(db::execSQL);
        }
        if(oldVersion>=12&&oldVersion<14)DriveQueue.addMeetingChoice(db::execSQL);
        if(oldVersion<15)MeetingAssistant.create(db::execSQL);
    }
    private static void upgradeKnowledge(SQLiteDatabase db){
        TranscriptStore.createAttempts(db);
        KnowledgeIndex.create(db);
        db.execSQL("ALTER TABLE advice_memory ADD COLUMN priority INTEGER NOT NULL DEFAULT 0");
        db.execSQL("CREATE INDEX advice_recent ON advice_memory(meeting_id,elapsed DESC)");
    }
    private static void ensureMeetingTitles(SQLiteDatabase db){
        // NULL identifies pre-upgrade rows and older backup formats. A deliberate
        // rename always wins, even when its text looks like a default date.
        db.execSQL("ALTER TABLE sessions ADD COLUMN auto_title INTEGER CHECK(auto_title IN (0,1))");
        db.execSQL("CREATE INDEX sessions_newest ON sessions(created_at DESC,id DESC)");
        db.execSQL("CREATE INDEX project_newest ON sessions(project_id,created_at DESC,id DESC)");
    }
    synchronized JSONObject renameMeeting(JSONObject values){
        String id=J.text(values,"meeting_id",32,true);
        String title=J.normal(J.text(values,"title",200,true));
        if(title.isEmpty())throw new IllegalArgumentException("Enter a meeting name.");
        session(id);
        update("sessions",J.obj("title",title,"auto_title",0),"id=?",id);
        return J.obj("meeting_id",id,"title",title);
    }

    // Derive display names only from the current transcript. Marking an erroneous
    // clip or switching transcript versions must also remove its suggested title.
    void displayMeetings(List<JSONObject> meetings){
        Set<String> ids=new LinkedHashSet<>();
        for(JSONObject m:meetings)if(MeetingNames.automatic(m)&&m.optInt("capture_active")==0&&m.optDouble("duration",0)>0)
            ids.add(m.optString("id"));
        Map<String,String> topics=new HashMap<>();
        List<String> unique=new ArrayList<>(ids);
        // One bounded query per page, including for large collections of linked files.
        for(int i=0;i<unique.size();i+=50){
            List<String> batch=unique.subList(i,Math.min(i+50,unique.size()));
            String args=String.join(",",Collections.nCopies(batch.size(),"?"));
            for(JSONObject row:rows("SELECT meeting_id,substr(text,1,400) AS speech FROM current_evidence "+
                "WHERE context_id IS NULL AND meeting_id IN ("+args+") AND ordinal<=12 AND transcribed=1 AND length(text)>0 "+
                "AND reason IN ('','speech') ORDER BY meeting_id,ordinal",batch.toArray(new String[0]))){
                String id=row.optString("meeting_id");
                if(!topics.containsKey(id)){
                    String topic=MeetingNames.topic(row.optString("speech"));
                    if(!topic.isEmpty())topics.put(id,topic);
                }
            }
        }
        for(JSONObject m:meetings)if(MeetingNames.automatic(m)){
            String topic=topics.get(m.optString("id"));
            J.put(m,"title",topic==null?MeetingNames.stamp(m.optLong("created_at")):topic);
            J.put(m,"timed_title",topic==null);
            if(topic==null)J.put(m,"timed_label",MeetingNames.timedLabel(m.optLong("created_at")));
            J.put(m,"auto_title",1);
        }
    }

    JSONObject meetingHistory(String project,String beforeId,long beforeStart){
        final int size=50;
        String filter=project.isEmpty()?"":" WHERE s.project_id=?";
        String[] scope=project.isEmpty()?new String[0]:new String[]{project};
        List<String> params=new ArrayList<>(Arrays.asList(scope));
        String cursor="";
        if(!beforeId.isEmpty()){
            cursor=(filter.isEmpty()?" WHERE ":" AND ")+"(s.created_at,s.id)<(CAST(? AS INTEGER),?)";
            params.add(Long.toString(beforeStart));params.add(beforeId);
        }
        List<JSONObject> page=rows("SELECT s.id,s.project_id,p.title AS project_title,s.title,s.auto_title,s.mode,s.status,"+
            "s.capture_active,s.duration,s.processed,s.created_at,s.capture_error!='' AS capture_issue "+
            "FROM sessions s JOIN projects p ON s.project_id=p.id"+filter+cursor+
            " ORDER BY s.created_at DESC,s.id DESC LIMIT "+(size+1),params.toArray(new String[0]));
        boolean more=page.size()>size;
        if(more)page.remove(size);
        displayMeetings(page);
        return J.obj("sessions",J.array(page),"has_more",more,
            "session_count",one("SELECT count(*) AS n FROM sessions s"+filter,scope).optInt("n"));
    }

    private static void addGuidance(SQLiteDatabase db){
        db.execSQL("CREATE TABLE meeting_guidance(meeting_id TEXT PRIMARY KEY REFERENCES sessions(id) ON DELETE CASCADE,"+
            "user_role TEXT NOT NULL DEFAULT '',user_goal TEXT NOT NULL DEFAULT '',reset_at INTEGER NOT NULL DEFAULT 0)");
        // Derived notes are disposable. Restores start from the validated primary transcript.
        db.execSQL("CREATE TABLE advice_memory(meeting_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,"+
            "subject_key TEXT NOT NULL,note TEXT NOT NULL,file_scope TEXT NOT NULL,elapsed REAL NOT NULL,created_at INTEGER NOT NULL,"+
            "PRIMARY KEY(meeting_id,subject_key))");
    }
    static void seedPriorRevisions(SQLiteDatabase db){
        // Earlier builds never recorded when a layer was activated.
        db.execSQL("INSERT OR IGNORE INTO meeting_guidance(meeting_id,reset_at) "+
            "SELECT meeting_id,? FROM transcript_state WHERE active!='original'",new Object[]{System.currentTimeMillis()});
        db.execSQL("UPDATE sessions SET focus_card='' WHERE focus_card IN "+
            "(SELECT c.id FROM cards c JOIN meeting_guidance g ON c.meeting_id=g.meeting_id WHERE c.created_at<=g.reset_at)");
    }
    synchronized void meetingIntent(JSONObject values){
        String mid=J.text(values,"meeting_id",32,true);
        String role=J.text(values,"user_role",80,false),goal=J.text(values,"user_goal",240,false);
        JSONObject meeting=session(mid);
        if(role.equals(meeting.optString("user_role"))&&goal.equals(meeting.optString("user_goal")))return;
        db().beginTransaction();
        try{
            db().execSQL("INSERT OR IGNORE INTO meeting_guidance(meeting_id) VALUES(?)",new Object[]{mid});
            update("meeting_guidance",J.obj("user_role",role,"user_goal",goal),"meeting_id=?",mid);
            db().execSQL("DELETE FROM advice_memory WHERE meeting_id=? AND priority<3",new Object[]{mid});
            db().setTransactionSuccessful();
        }finally{db().endTransaction();}
    }
    // Called within the transcript transaction. Keep the historical discussion
    // readable, but don't reuse its assumptions after the selected text changes.
    void resetGuidance(String mid){
        // A later meeting may have used this one as background. Retire
        // downstream notes when they cite the changed recording.
        for(JSONObject row:rows("WITH refs AS (SELECT meeting_id,citations FROM cards UNION ALL "+
            "SELECT meeting_id,citations FROM questions UNION ALL SELECT meeting_id,note AS citations FROM advice_memory) "+
            "SELECT DISTINCT r.meeting_id FROM refs r JOIN sessions s ON r.meeting_id=s.id "+
            "WHERE s.project_id=(SELECT project_id FROM sessions WHERE id=?) AND r.meeting_id!=? AND "+
            "(instr(r.citations,'seg_'||?||'_')>0 OR EXISTS (SELECT 1 FROM transcript_versions v WHERE v.meeting_id=? "+
            "AND instr(r.citations,'segv_'||v.id||'_')>0))",mid,mid,mid,mid))
            retireGuidance(row.optString("meeting_id"));
        retireGuidance(mid);
    }
    private void retireGuidance(String mid){
        db().execSQL("INSERT OR IGNORE INTO meeting_guidance(meeting_id) VALUES(?)",new Object[]{mid});
        update("meeting_guidance",J.obj("reset_at",System.currentTimeMillis()),"meeting_id=?",mid);
        db().execSQL("DELETE FROM advice_memory WHERE meeting_id=? AND priority<3",new Object[]{mid});
        // Keep corrections readable but never use them against a changed transcript until reviewed again.
        db().execSQL("UPDATE advice_memory SET priority=4 WHERE meeting_id=? AND priority=3",new Object[]{mid});
        update("sessions",J.obj("focus_card",""),"id=?",mid);
        db().execSQL("UPDATE questions SET status='done',web_query='',web_approved=0 WHERE meeting_id=? AND "+
            "(status='awaiting_web' OR (web_approved=1 AND status='queued'))",new Object[]{mid});
    }
    private static void addEnhancement(SQLiteDatabase db){
        db.execSQL("CREATE INDEX question_meeting ON questions(meeting_id,created_at)");
        db.execSQL("CREATE TABLE enhanced(meeting_id TEXT PRIMARY KEY REFERENCES sessions(id) ON DELETE CASCADE,"+
            "payload TEXT NOT NULL,created_at INTEGER NOT NULL)");
    }
    private static void addMeetingFiles(SQLiteDatabase db){
        db.execSQL("ALTER TABLE sessions ADD COLUMN meeting_context INTEGER NOT NULL DEFAULT 1 CHECK(meeting_context IN (0,1))");
        db.execSQL("ALTER TABLE sessions ADD COLUMN project_context INTEGER NOT NULL DEFAULT 0 CHECK(project_context IN (0,1))");
        db.execSQL("CREATE TABLE meeting_files(meeting_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,"+
            "source_id TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE,added_at INTEGER NOT NULL,PRIMARY KEY(meeting_id,source_id))");
        db.execSQL("CREATE INDEX file_meetings ON meeting_files(source_id,meeting_id)");
        db.execSQL("CREATE INDEX document_passages ON evidence(context_id,ordinal)");
        // Bound queued questions to the files available at submit time. Also
        // track which saved outputs may contain material from those sources.
        for(String table:List.of("questions","cards")){
            db.execSQL("ALTER TABLE "+table+" ADD COLUMN file_scope TEXT NOT NULL DEFAULT ''");
            // Before v5 all non-brief project sources were eligible. An answer may
            // paraphrase a file without citing it. Never recycle it across scopes.
            db.execSQL("UPDATE "+table+" SET file_scope=coalesce((SELECT group_concat(c.id) FROM sources c "+
                "JOIN sessions s ON s.project_id=c.project_id WHERE s.id="+table+".meeting_id AND c.kind!='brief'),'')");
        }
        db.execSQL("UPDATE sessions SET focus_card='' WHERE focus_card IN (SELECT id FROM cards WHERE file_scope!='')");
        db.execSQL("UPDATE questions SET status='done',web_query='',web_approved=0 WHERE file_scope!='' "+
            "AND (status='awaiting_web' OR web_approved=1)");
    }
    private static void addDiscussion(SQLiteDatabase db){
        db.execSQL("ALTER TABLE sessions ADD COLUMN focus_card TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE questions ADD COLUMN web_allowed INTEGER NOT NULL DEFAULT 0 CHECK(web_allowed IN (0,1))");
        db.execSQL("ALTER TABLE questions ADD COLUMN web_query TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE questions ADD COLUMN web_approved INTEGER NOT NULL DEFAULT 0 CHECK(web_approved IN (0,1))");
        db.execSQL("ALTER TABLE questions ADD COLUMN web_links TEXT NOT NULL DEFAULT '[]'");
        db.execSQL("CREATE INDEX discussion_events ON events(card_id,origin)");
    }
    private static void addResearch(SQLiteDatabase db){
        db.execSQL("ALTER TABLE projects ADD COLUMN web_mode TEXT NOT NULL DEFAULT 'ask' CHECK(web_mode IN ('ask','off'))");
        db.execSQL("ALTER TABLE questions ADD COLUMN web_search INTEGER NOT NULL DEFAULT 0 CHECK(web_search IN (0,1))");
    }
    private static void addMeetingUsage(SQLiteDatabase db){
        // A deleted meeting must not erase charges from this device's Settings totals.
        // Pre-upgrade requests cannot be safely matched by time when meetings overlap.
        db.execSQL("ALTER TABLE api_usage ADD COLUMN meeting_id TEXT REFERENCES sessions(id) ON DELETE SET NULL");
        db.execSQL("CREATE INDEX api_usage_meeting ON api_usage(meeting_id,kind)");
        db.execSQL("INSERT INTO settings(name,value) VALUES('meeting_usage_since',?)",new Object[]{String.valueOf(System.currentTimeMillis())});
    }
    private static void createUsage(SQLiteDatabase db){
        db.execSQL("CREATE TABLE api_usage(id TEXT PRIMARY KEY,created_at INTEGER NOT NULL,kind TEXT NOT NULL,model TEXT NOT NULL,status TEXT NOT NULL,input_tokens INTEGER,output_tokens INTEGER,cached_tokens INTEGER,cache_write_tokens INTEGER,audio_seconds REAL,usd REAL,note TEXT DEFAULT '',pricing_date TEXT)");
        db.execSQL("CREATE INDEX api_usage_date ON api_usage(created_at)");
        db.execSQL("INSERT INTO settings(name,value) VALUES('usage_since',?)",new Object[]{String.valueOf(System.currentTimeMillis())});
    }
    static final String UNSAVED_TAIL="The last audio clip could not be saved completely. Keep this meeting and tap Analyse to retry.";
    void recover(){
        db().execSQL("UPDATE api_usage SET status='unreported',note='The app closed before billing counters were saved.' WHERE status='started'");
        // A crash can occur between publishing a clip and committing its row.
        // A failed close can also leave a tail after capture_active was cleared.
        for(JSONObject s:rows("SELECT id FROM sessions WHERE capture_active=1 OR status IN "+
                "('starting','listening','processing','importing','interrupted') OR capture_error!='' OR error=?",UNSAVED_TAIL)){
            String id=s.optString("id");
            try{
                if(Wav.recover(this,id)){
                    update("sessions",J.obj("status","interrupted","capture_active",0,
                        "error","Recovered the last audio clip. Tap Analyse to continue."),"id=?",id);
                }
            }catch(Exception failure){
                update("sessions",J.obj("status","interrupted","capture_active",0,"error",UNSAVED_TAIL),"id=?",id);
            }
        }
        db().execSQL("UPDATE sessions SET status='draft',capture_active=0 WHERE status='starting' AND mode='microphone' AND duration=0");
        db().execSQL("UPDATE sessions SET status='interrupted',capture_active=0,error='Listening or processing stopped when the app closed. Tap Analyse to continue.' WHERE capture_active=1 OR status IN ('processing','starting','listening','importing')");
        db().execSQL("UPDATE questions SET status='awaiting_web',web_approved=0,error='Search interrupted. Review before retrying.' WHERE web_approved=1 AND status IN ('queued','thinking','error')");
        db().execSQL("UPDATE questions SET status='error',error='The question was interrupted. Tap retry.' WHERE status IN ('queued','thinking')");
    }
    SQLiteDatabase db(){return getWritableDatabase();}
    List<JSONObject> rows(String sql,String... args) {
        List<JSONObject> out=new ArrayList<>();
        try(Cursor cursor=db().rawQuery(sql,args)){
            while(cursor.moveToNext()){
                JSONObject row=new JSONObject();
                for(int i=0;i<cursor.getColumnCount();i++) {
                    Object value=switch(cursor.getType(i)){case Cursor.FIELD_TYPE_NULL->JSONObject.NULL;case Cursor.FIELD_TYPE_INTEGER->cursor.getLong(i);case Cursor.FIELD_TYPE_FLOAT->cursor.getDouble(i);default->cursor.getString(i);};
                    J.put(row,cursor.getColumnName(i),value);
                }
                out.add(row);
            }
        }
        return out;
    }
    JSONObject one(String sql,String... args){List<JSONObject> list=rows(sql,args);if(list.isEmpty())throw new IllegalArgumentException("That item is no longer available.");return list.get(0);}
    void update(String table,JSONObject values,String where,String... args){ContentValues cv=new ContentValues();for(String key:J.keys(values)){
        Object v=values.opt(key);if(v==null||v==JSONObject.NULL)cv.putNull(key);else if(v instanceof Integer||v instanceof Long)cv.put(key,((Number)v).longValue());else if(v instanceof Number)cv.put(key,((Number)v).doubleValue());else cv.put(key,String.valueOf(v));
    }db().update(table,cv,where,args);
        signalDrive(table);
    }
    void insert(String table,JSONObject values){ContentValues cv=new ContentValues();for(String key:J.keys(values)){
        Object v=values.opt(key);if(v==null||v==JSONObject.NULL)cv.putNull(key);else if(v instanceof Integer||v instanceof Long)cv.put(key,((Number)v).longValue());else if(v instanceof Number)cv.put(key,((Number)v).doubleValue());else cv.put(key,String.valueOf(v));
    }db().insertOrThrow(table,null,cv);
        signalDrive(table);
    }
    private void signalDrive(String table){
        if(app instanceof QuibApp q && q.drive!=null && (table.equals("sessions")||table.equals("projects")||
            table.equals("cards")||table.equals("questions")||table.equals("events")||table.equals("meeting_guidance")||
            table.equals("evidence")||table.startsWith("transcript_")||table.startsWith("clip_")))
            q.drive.changed();
    }
    AssistantSettings assistant(){
        Map<String,String> settings=new HashMap<>();
        for(JSONObject row:rows("SELECT name,value FROM settings WHERE name IN ('model','discussion_effort','suggestions_model','suggestions_effort')"))
            settings.put(row.optString("name"),row.optString("value"));
        return AssistantSettings.from(settings);
    }
    void saveAssistant(AssistantSettings settings){
        SQLiteDatabase database=db();
        database.beginTransaction();
        try{
            for(Map.Entry<String,String> pair:settings.stored().entrySet())
                database.execSQL("INSERT OR REPLACE INTO settings(name,value) VALUES(?,?)",new Object[]{pair.getKey(),pair.getValue()});
            database.setTransactionSuccessful();
        }finally{database.endTransaction();}
    }
    JSONObject project(String id){return one("SELECT * FROM projects WHERE id=?",id);}
    JSONObject session(String id){
        return one("SELECT s.*,coalesce(g.user_role,'') AS user_role,coalesce(g.user_goal,'') AS user_goal,"+
            "coalesce(g.reset_at,0) AS reset_at FROM sessions s LEFT JOIN meeting_guidance g ON s.id=g.meeting_id WHERE s.id=?",id);
    }
    File folder(String id){if(!id.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Invalid recording.");File file=new File(app.getFilesDir(),"recordings/"+id);if(!file.isDirectory()&&!file.mkdirs())throw new IllegalStateException("Recording storage is unavailable.");return file;}
    JSONObject home(){return J.obj("version",BuildConfig.VERSION_NAME,"assistant",assistant().view(),"key_present",((QuibApp)app).keys.present(),
        "eleven_present",((QuibApp)app).keys.elevenPresent(),
        "projects",J.array(rows("SELECT p.id,p.title,count(s.id) AS meetings,max(s.created_at) AS last_call FROM projects p LEFT JOIN sessions s ON s.project_id=p.id AND s.status!='draft' GROUP BY p.id ORDER BY p.created_at DESC")),
        "active",J.array(rows("SELECT id,project_id,title,status,duration,processed,error,capture_active,created_at FROM sessions WHERE capture_active=1 OR status IN ('processing','importing','starting')")));}
    String startUsage(String meetingId,String kind,String model){
        if((meetingId==null)!="connection_test".equals(kind))
            throw new IllegalArgumentException("Only connection tests are independent of meetings.");
        String id=J.id();
        insert("api_usage",J.obj("id",id,"meeting_id",meetingId,"kind",kind,"model",model,
            "status","started","created_at",System.currentTimeMillis()));
        return id;
    }
    void finishUsage(String id,JSONObject report){update("api_usage",report,"id=?",id);}
    void unreportedUsage(String id){if(!id.isEmpty())db().execSQL("UPDATE api_usage SET status='unreported',note='No billing counters received; check OpenAI for the final charge.' WHERE id=? AND status='started'",new Object[]{id});}
    private static final String USAGE_SUMS="count(*) AS requests,coalesce(sum(usd),0) AS estimated_usd,"+
        "coalesce(sum(usd IS NOT NULL),0) AS priced_requests,coalesce(sum(status='reported' AND usd IS NULL),0) AS unpriced,"+
        "coalesce(sum(status='unreported'),0) AS unreported,coalesce(sum(status='started'),0) AS pending,"+
        "coalesce(sum(input_tokens),0) AS input_tokens,coalesce(sum(output_tokens),0) AS output_tokens,coalesce(sum(cached_tokens),0) AS cached_tokens,coalesce(sum(audio_seconds),0) AS audio_seconds ";
    private JSONObject usageTotals(long start,long end){
        return one("SELECT "+USAGE_SUMS+"FROM api_usage WHERE created_at>=? AND created_at<?",String.valueOf(start),String.valueOf(end));
    }
    JSONObject meetingUsage(String meetingId){
        JSONObject info=one("SELECT created_at,(SELECT value FROM settings WHERE name='meeting_usage_since') AS since FROM sessions WHERE id=?",meetingId);
        // One snapshot of all categories, including requests still in flight.
        List<JSONObject> groups=rows("SELECT kind,"+USAGE_SUMS+"FROM api_usage WHERE meeting_id=? GROUP BY kind",meetingId);
        return Usage.meeting(meetingId,info.optLong("created_at"),Long.parseLong(info.optString("since")),groups);
    }
    JSONObject usage(){
        Calendar calendar=Calendar.getInstance();calendar.set(Calendar.DAY_OF_MONTH,1);calendar.set(Calendar.HOUR_OF_DAY,0);calendar.set(Calendar.MINUTE,0);calendar.set(Calendar.SECOND,0);calendar.set(Calendar.MILLISECOND,0);
        long start=calendar.getTimeInMillis();calendar.add(Calendar.MONTH,1);long end=calendar.getTimeInMillis();
        List<JSONObject> groups=rows("SELECT kind,"+USAGE_SUMS+"FROM api_usage WHERE created_at>=? AND created_at<? GROUP BY kind",String.valueOf(start),String.valueOf(end));
        return J.obj("tracking_since",Long.parseLong(one("SELECT value FROM settings WHERE name='usage_since'").optString("value")),"month_start",start,"month_end",end,
            "month",usageTotals(start,end),"total",usageTotals(0,Long.MAX_VALUE),"by_kind",J.array(groups),"pricing_date",Usage.PRICING_DATE,"updated_at",System.currentTimeMillis());
    }
    private static final String SOURCE_FIELDS="CASE c.markdown WHEN 'prepared' THEN 'pending' ELSE c.markdown END AS markdown,"+
        "EXISTS(SELECT 1 FROM knowledge_pending WHERE id=c.id) AS indexing,c.id,c.kind,c.title,c.url,c.detail,c.created_at,"+
        "(SELECT id FROM evidence WHERE context_id=c.id AND ordinal>=c.active_from ORDER BY ordinal LIMIT 1) AS first_id,"+
        "(SELECT locator FROM evidence WHERE context_id=c.id AND ordinal>=c.active_from ORDER BY ordinal LIMIT 1) AS first_locator ";
    JSONObject projectView(String id){
        List<JSONObject> sources=rows("SELECT "+SOURCE_FIELDS+"FROM sources c WHERE c.project_id=? AND c.kind!='brief' "+
            "ORDER BY c.created_at,c.rowid",id);
        Map<String,JSONArray> origins=new HashMap<>();
        List<JSONObject> links=rows("SELECT f.source_id,s.id,s.title,s.auto_title,s.created_at,s.mode,s.duration,s.capture_active "+
                "FROM meeting_files f JOIN sessions s ON s.id=f.meeting_id WHERE s.project_id=? ORDER BY f.added_at DESC,f.rowid DESC",id);
        displayMeetings(links);
        for(JSONObject link:links){
            String source=link.optString("source_id");
            link.remove("source_id");
            origins.computeIfAbsent(source,k->new JSONArray()).put(J.obj("id",link.optString("id"),"title",link.optString("title")));
        }
        for(JSONObject c:sources)J.put(c,"meetings",origins.getOrDefault(c.optString("id"),new JSONArray()));
        JSONObject page=meetingHistory(id,"",0);
        J.put(page,"project",project(id));J.put(page,"contexts",J.array(sources));
        return page;
    }
    synchronized void setContext(String id,boolean meeting,boolean project){
        SQLiteDatabase database=db();
        database.beginTransaction();
        try{
            JSONObject session=session(id);
            update("sessions",J.obj("meeting_context",meeting?1:0,"project_context",project?1:0),"id=?",id);
            FileAccess scope=fileAccess(session(id),null);
            String focus=session.optString("focus_card");
            if(!focus.isEmpty()&&!scope.includes(one("SELECT file_scope FROM cards WHERE id=? AND meeting_id=?",focus,id)))
                update("sessions",J.obj("focus_card",""),"id=?",id);
            for(JSONObject q:rows("SELECT id,file_scope FROM questions WHERE meeting_id=? "+
                    "AND (status='awaiting_web' OR (web_approved=1 AND status='queued'))",id))
                if(!scope.includes(q))update("questions",J.obj("status","done","web_query","","web_approved",0),
                    "id=? AND status IN ('awaiting_web','queued')",q.optString("id"));
            database.setTransactionSuccessful();
        }finally{database.endTransaction();}
    }
    synchronized String addAttachment(String projectId,String meetingId,String kind,String title,String file,JSONArray units,JSONObject detail){
        return addAttachment(projectId,meetingId,kind,title,"",file,units,detail);
    }
    synchronized String addAttachment(String projectId,String meetingId,String kind,String title,String url,String file,JSONArray units,JSONObject detail){
        if("brief".equals(kind))throw new IllegalArgumentException("Choose a document.");
        SQLiteDatabase database=db();
        database.beginTransaction();
        try{
            JSONObject meeting=meetingId.isEmpty()?null:one("SELECT meeting_context,project_context FROM sessions WHERE id=? AND project_id=?",meetingId,projectId);
            String source=addSource(projectId,kind,title,url,file,units,detail);
            if(meeting!=null){
                database.execSQL("INSERT OR IGNORE INTO meeting_files(meeting_id,source_id,added_at) VALUES(?,?,?)",
                    new Object[]{meetingId,source,System.currentTimeMillis()});
                // Linking an existing project source can revoke access to it.
                // Recheck focused suggestions and pending web requests in the same transaction.
                if(meeting.optInt("meeting_context")==0&&meeting.optInt("project_context")==1)
                    setContext(meetingId,false,true);
            }
            database.setTransactionSuccessful();
            return source;
        }finally{database.endTransaction();}
    }
    synchronized String saveProject(JSONObject values) {
        String id=values.optString("id","");String title=J.text(values,"title",160,true),brief=J.text(values,"brief",10000,false);
        String mode=values.has("web_mode")?J.text(values,"web_mode",3,true):id.isEmpty()?"ask":project(id).optString("web_mode");
        if(!Set.of("ask","off").contains(mode))throw new IllegalArgumentException("Choose a web search setting.");
        SQLiteDatabase database=db();
        database.beginTransaction();
        try{
            if(id.isEmpty()){id=J.id();insert("projects",J.obj("id",id,"title",title,"brief",brief,"web_mode",mode,"created_at",System.currentTimeMillis()));}
            else{project(id);update("projects",J.obj("title",title,"brief",brief,"web_mode",mode),"id=?",id);}
            String source=addSource(id,"brief","Your project brief","","",new JSONArray().put(J.obj("role","user","locator","Project brief","text","Project: "+title+"\n"+brief)),J.obj());
            update("projects",J.obj("brief_source_id",source),"id=?",id);
            if("off".equals(mode)){
                // Revocation cancels any outstanding proposal or queued lookup.
                database.execSQL("UPDATE questions SET web_allowed=0,web_approved=0,web_query='',"+
                    "status=CASE WHEN status='awaiting_web' OR web_approved=1 THEN 'done' ELSE status END "+
                    "WHERE meeting_id IN (SELECT id FROM sessions WHERE project_id=?) AND web_allowed=1 AND status!='done'",new Object[]{id});
            }
            database.setTransactionSuccessful();
            return id;
        }finally{database.endTransaction();}
    }
    static String passageDigest(JSONArray units){
        String digest;
        try{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(units.toString().getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte v:bytes)b.append(String.format(Locale.ROOT,"%02x",v&255));digest=b.toString();}
        catch(Exception e){throw new IllegalStateException(e);}
        return digest;
    }
    synchronized String addSource(String projectId,String kind,String title,String url,String file,JSONArray units,JSONObject detail) {
        project(projectId);
        if(units==null||units.length()<1||units.length()>10000)throw new IllegalArgumentException("Use a source with 1–10,000 readable passages.");
        String digest=passageDigest(units);
        String passages=digest;
        boolean document=!file.isEmpty()&&!"chat".equals(kind);
        if(document){
            digest=MeetingFile.fileKey(new File(file));
            if(detail.optBoolean("reprocessed"))digest+=":"+passages;
        }
        String lookup="SELECT id,file FROM sources WHERE project_id=? AND kind=? AND digest=?";
        List<JSONObject> old=rows(lookup,projectId,kind,digest);
        // Older PDFs were keyed on extracted text. Reuse them only if the original matches.
        if(old.isEmpty()&&document&&!detail.optBoolean("reprocessed")&&"pdf".equals(kind)){
            for(JSONObject legacy:rows(lookup,projectId,kind,passages)){
                File original=new File(legacy.optString("file"));
                if(original.isFile()&&digest.equals(MeetingFile.fileKey(original))){
                    update("sources",J.obj("digest",digest),"id=?",legacy.optString("id"));
                    old.add(legacy);
                }
            }
        }
        if(!old.isEmpty()){
            if(!file.isEmpty()&&!file.equals(old.get(0).optString("file")))new File(file).delete();
            return old.get(0).optString("id");
        }
        if(!"brief".equals(kind)&&one("SELECT count(*) AS n FROM sources WHERE project_id=? AND kind!='brief'",projectId).optInt("n")>=150)throw new IllegalArgumentException("Use up to 150 context sources in a project.");
        String id=J.id();SQLiteDatabase database=db();database.beginTransaction();
        try {
            insert("sources",J.obj("id",id,"project_id",projectId,"kind",kind,"title",title,"url",url,"file",file,"digest",digest,"markdown","prepared","detail",detail.toString(),"created_at",System.currentTimeMillis()));
            for(int i=0;i<units.length();i++) {
                JSONObject u=units.optJSONObject(i);if(u==null||u.optString("text").isBlank()||u.optString("text").length()>12000)throw new IllegalArgumentException("Invalid source passage.");
                insert("evidence",J.obj("id","ctx_"+id+"_"+(i+1),"project_id",projectId,"context_id",id,"ordinal",i+1,"locator",u.optString("locator"),"role",u.optString("role"),"text",u.optString("text"),"transcribed",1,"reviewed",1));
            }
            database.setTransactionSuccessful();
        }finally{database.endTransaction();}
        if(!"brief".equals(kind))MarkdownJob.schedule(app);
        return id;
    }
    record MeetingOptions(boolean drive,boolean assistant){
        static MeetingOptions read(JSONObject values){
            return new MeetingOptions(choice(values,"drive_sync"),choice(values,"assistant_enabled"));
        }
        private static boolean choice(JSONObject values,String key){
            if(!values.has(key))return true;
            if(values.opt(key) instanceof Boolean value)return value;
            throw new IllegalArgumentException("Check the meeting settings.");
        }
    }

    synchronized String prepareMeeting(String projectId,String title,MeetingOptions options){
        project(projectId);
        String id=J.id();
        long now=System.currentTimeMillis();
        insert("sessions",J.obj("id",id,"project_id",projectId,"title",title.isBlank()?MeetingNames.stamp(now):title,
            "auto_title",title.isBlank()?1:0,"drive_sync",options.drive()?1:0,"assistant_enabled",options.assistant()?1:0,"meeting_context",1,"project_context",1,"mode","microphone","status","draft","created_at",now));
        return id;
    }
    synchronized String activatePrepared(String projectId,String meetingId){
        if(!rows("SELECT id FROM sessions WHERE capture_active=1").isEmpty())
            throw new IllegalStateException("Another meeting is listening.");
        ContentValues start=new ContentValues();
        start.put("status","starting");start.put("capture_active",1);start.put("error","");
        long now=System.currentTimeMillis();
        start.put("created_at",now);
        if(MeetingNames.automatic(session(meetingId))){start.put("title",MeetingNames.stamp(now));start.put("auto_title",1);}
        if(db().update("sessions",start,"id=? AND project_id=? AND mode='microphone' AND status='draft' AND duration=0 AND capture_active=0",
                new String[]{meetingId,projectId})!=1)
            throw new IllegalStateException("Only a prepared meeting can be started.");
        return meetingId;
    }
    synchronized void restoreDraft(String id){
        update("sessions",J.obj("status","draft","capture_active",0),"id=? AND status='starting' AND duration=0",id);
    }
    synchronized String newSession(String projectId,String title,String mode,MeetingOptions options) {
        project(projectId);if(!List.of("microphone","import").contains(mode))throw new IllegalArgumentException("Invalid recording mode.");
        if("microphone".equals(mode)&&!rows("SELECT id FROM sessions WHERE capture_active=1").isEmpty())throw new IllegalArgumentException("A meeting is already listening. Stop it first.");
        long now=System.currentTimeMillis();
        String id=J.id();insert("sessions",J.obj("id",id,"project_id",projectId,"title",title.isBlank()?MeetingNames.stamp(now):title.substring(0,Math.min(200,title.length())),
            "auto_title",title.isBlank()?1:0,"drive_sync",options.drive()?1:0,"assistant_enabled",options.assistant()?1:0,"meeting_context",1,"project_context",1,"mode",mode,
            "status","microphone".equals(mode)?"starting":"ready","capture_active","microphone".equals(mode)?1:0,"created_at",now));return id;
    }
    JSONObject addSegment(String meetingId,File file,int rate,int channels,long bytes) {
        return addSegment(meetingId,file,rate,channels,bytes,System.currentTimeMillis());
    }
    synchronized JSONObject addSegment(String meetingId,File file,int rate,int channels,long bytes,long capturedAt) {
        if(bytes<=0)return null;JSONObject meeting=session(meetingId);
        int ordinal=one("SELECT coalesce(max(ordinal),0)+1 AS n FROM evidence WHERE meeting_id=?",meetingId).optInt("n");
        double start=meeting.optDouble("duration"),end=start+bytes/(double)(rate*channels*2);
        JSONObject row=J.obj("id","seg_"+meetingId+"_"+ordinal,"project_id",meeting.optString("project_id"),"meeting_id",meetingId,"ordinal",ordinal,
            "locator","Recording "+J.clock(start)+"–"+J.clock(end),"role","meeting","start",start,"end",end,"file",file.getAbsolutePath(),"captured_at",capturedAt);
        db().beginTransaction();try{insert("evidence",row);update("sessions",J.obj("duration",end),"id=?",meetingId);db().setTransactionSuccessful();}finally{db().endTransaction();}return row;
    }
    synchronized JSONObject sessionView(String id){JSONObject s=session(id);s.remove("original_file");
        displayMeetings(List.of(s));
        J.put(s,"web_mode",webMode(id));
        // Poll just the revision. Fetch the transcript only when the reader opens it.
        TranscriptStore.status(this,s);
        J.put(s,"enhancing",id.equals(((QuibApp)app).enhancing.get()));
        List<JSONObject> displayed=visibleCards(id,0);
        String selected=s.optString("focus_card","");
        JSONObject focus=null;
        if(!selected.isEmpty()){
            for(JSONObject card:displayed)if(selected.equals(card.optString("id")))focus=card;
            // A pinned thread may be older than the first page after a restart.
            // Fetch its evidence separately, without changing the paging offset.
            if(focus==null)for(JSONObject card:visibleCards(id,0,selected)){
                focus=card;
                J.put(s,"focused_card",card);
            }
        }
        J.put(s,"focus",focus==null||focus.optBoolean("prior_transcript")?JSONObject.NULL:
            J.obj("id",selected,"title",focus.optString("title")));
        String projectId=s.optString("project_id");
        J.put(s,"project_title",project(projectId).optString("title"));
        List<JSONObject> files=rows("SELECT "+SOURCE_FIELDS+",f.added_at FROM meeting_files f JOIN sources c ON c.id=f.source_id "+
            "WHERE f.meeting_id=? AND c.project_id=? ORDER BY f.added_at DESC,f.rowid DESC",id,projectId);
        List<JSONObject> other=rows("SELECT "+SOURCE_FIELDS+"FROM sources c WHERE c.project_id=? AND c.kind!='brief' "+
            "AND NOT EXISTS(SELECT 1 FROM meeting_files f WHERE f.source_id=c.id AND f.meeting_id=?) ORDER BY c.created_at DESC",projectId,id);
        int total=other.size()+files.size();
        return J.obj("meeting",s,"files",J.array(files),"project_files",J.array(other),"project_file_count",total-files.size(),"cards",J.array(displayed),"card_total",one("SELECT count(*) AS n FROM cards WHERE meeting_id=? AND status!='dismissed'",id).optInt("n"),
            "segments",J.array(transcriptPage(id,Integer.MAX_VALUE)),
            "question_total",one("SELECT count(*) AS n FROM questions WHERE meeting_id=?",id).optInt("n"),
            "questions",J.array(questionRows(id)),"transcribed_through",one("SELECT coalesce(max(end),0) AS n FROM current_evidence WHERE meeting_id=? AND transcribed=1",id).optDouble("n"),
            "transcription_pending",one("SELECT count(*) AS n FROM evidence WHERE meeting_id=? AND transcribed=0",id).optInt("n"),"pending",one("SELECT count(*) AS n FROM evidence WHERE meeting_id=? AND (transcribed=0 OR reviewed=0)",id).optInt("n"));}
    List<JSONObject> transcriptPage(String id,int before){
        // Imports are decoded faster than real time. Their segment end offsets
        // are recording positions, not wall-clock times later than the import.
        return rows("SELECT e.id,e.ordinal,e.locator,e.text,e.start,e.end,e.transcribed,e.reviewed,"+ClipQueue.REASON+" AS reason,"+
            "CASE WHEN e.captured_at>0 THEN e.captured_at WHEN s.mode='import' THEN s.created_at "+
            "ELSE s.created_at+CAST(e.end*1000 AS INTEGER) END AS captured_at "+
            "FROM current_evidence e JOIN sessions s ON s.id=e.meeting_id LEFT JOIN clip_retries r ON r.evidence_id=e.id WHERE e.meeting_id=? AND e.ordinal<? "+
            "ORDER BY e.ordinal DESC LIMIT 50",id,String.valueOf(before));
    }
    private List<JSONObject> withCitations(List<JSONObject> list){
        for(JSONObject row:list)try{J.put(row,"citations",new JSONArray(row.optString("citations","[]")));}
        catch(JSONException e){throw new IllegalStateException(e);}
        return list;
    }
    // The model and evidence validator still need all cards, including dismissed ones.
    List<JSONObject> cards(String id){return withCitations(rows("SELECT * FROM cards WHERE meeting_id=? ORDER BY created_at",id));}
    private static final String FIRST_PROPOSAL="(SELECT e.after_data FROM events e WHERE e.card_id=c.id "+
        "AND e.origin='ai_suggestion' ORDER BY e.rowid LIMIT 1) AS first_proposal";
    List<JSONObject> visibleCards(String id,int offset){
        return visibleCards(id,offset,"");
    }
    private List<JSONObject> visibleCards(String id,int offset,String selected){
        String position=String.valueOf(Math.max(0,offset));
        String[] args=selected.isEmpty()?new String[]{id,position}:new String[]{id,selected,position};
        List<JSONObject> visible=withCitations(rows("SELECT c.*,"+FIRST_PROPOSAL+
            ",(SELECT count(*) FROM events e WHERE e.card_id=c.id AND e.origin='ai_suggestion') AS proposal_count "+
            "FROM cards c WHERE c.meeting_id=? AND c.status!='dismissed' "+
            (selected.isEmpty()?"":"AND c.id=? ")+
            "ORDER BY c.updated_at DESC,c.rowid DESC LIMIT 100 OFFSET ?",args));
        if(!visible.isEmpty()){
            for(JSONObject card:visible)MeetingNotes.original(card);
            Map<String,Double> elapsed=new HashMap<>();
            for(JSONObject event:rows("SELECT e.card_id,e.elapsed FROM events e JOIN cards c ON e.card_id=c.id "+
                "WHERE c.meeting_id=? AND e.origin='ai_suggestion' ORDER BY e.rowid",id))
                elapsed.putIfAbsent(event.optString("card_id"),event.optDouble("elapsed"));
            List<JSONObject> clips=rows("SELECT id,ordinal,start,end,transcribed,captured_at,"+
                "CASE WHEN ordinal IN (SELECT ordinal FROM current_evidence WHERE meeting_id=? AND transcribed=1 "+
                "AND length(trim(text))>0 ORDER BY ordinal DESC LIMIT 4) THEN text ELSE '' END AS text "+
                "FROM current_evidence WHERE meeting_id=? AND transcribed=1 ORDER BY ordinal",id,id);
            SuggestionTiming.enrich(visible,clips,elapsed);
            long reset=session(id).optLong("reset_at");
            for(JSONObject c:visible)if(c.optLong("created_at")<=reset){
                J.put(c,"prior_transcript",true);
                J.put(c,"earlier",true);
            }
        }
        return visible;
    }
    synchronized List<JSONObject> suggestionChanges(String meetingId,String id){
        List<JSONObject> result=new ArrayList<>();
        for(JSONObject event:rows("SELECT e.id,e.after_data,e.elapsed FROM events e JOIN cards c ON e.card_id=c.id "+
                "WHERE c.meeting_id=? AND c.id=? AND e.origin='ai_suggestion' ORDER BY e.rowid DESC",meetingId,id)){
            JSONObject view=MeetingNotes.proposal(event.optString("after_data"));
            if(view!=null){
                J.put(view,"id",event.optString("id"));
                J.put(view,"source_end",event.optDouble("elapsed",0));
                result.add(view);
            }
        }
        return result;
    }
    private static final String QUESTIONS="SELECT q.*,(SELECT summary FROM question_coverage WHERE question_id=q.id) AS audio_coverage,d.after_data AS discussion,d.card_id AS discussion_id FROM questions q "+
        "LEFT JOIN events d ON d.id=q.id AND d.origin='discussion' ";
    List<JSONObject> queuedQuestions(){
        return rows(QUESTIONS+"JOIN sessions m ON m.id=q.meeting_id AND m.assistant_enabled=1 "+
            "WHERE q.status='queued' ORDER BY q.created_at,q.rowid LIMIT 1");
    }
    List<JSONObject> questionRows(String id){
        return questionRows(id,"","");
    }
    synchronized List<JSONObject> questionRows(String id,String before,String discussionId){
        String query=QUESTIONS+"WHERE q.meeting_id=? ";
        List<String> args=new ArrayList<>(List.of(id));
        if(!discussionId.isEmpty()){query+="AND d.card_id=? ";args.add(discussionId);}
        // The cursor is meeting-scoped. New answers arriving between pages,
        // including questions sent in the same millisecond, cannot shift it.
        if(!before.isEmpty()){
            query+="AND (q.created_at,q.rowid)<(SELECT created_at,rowid FROM questions WHERE id=? AND meeting_id=?) ";
            args.add(before);args.add(id);
        }
        List<JSONObject> list=rows(query+"ORDER BY q.created_at DESC,q.rowid DESC LIMIT 40",args.toArray(new String[0]));
        Collections.reverse(list);
        JSONObject meeting=session(id);
        FileAccess access=fileAccess(meeting,null);
        for(JSONObject q:list){
            J.put(q,"prior_transcript",q.optLong("created_at")<=meeting.optLong("reset_at"));
            J.put(q,"can_follow_up",access.includes(q)&&q.optLong("created_at")>meeting.optLong("reset_at"));
            MeetingNotes.prepareForDisplay(q);
            try{J.put(q,"web_links",new JSONArray(q.optString("web_links","[]")));}
            catch(JSONException e){throw new IllegalStateException(e);}
        }
        return withCitations(list);
    }
    private String webMode(String meetingId){
        return one("SELECT p.web_mode FROM projects p JOIN sessions s ON s.project_id=p.id WHERE s.id=?",meetingId).optString("web_mode");
    }
    long assistantEpoch(String mid){
        return one("SELECT CASE WHEN assistant_enabled=1 THEN assistant_epoch ELSE -1 END AS epoch "+
            "FROM sessions WHERE id=?",mid).optLong("epoch",-1);
    }
    boolean assistantActive(String mid,long epoch){
        return epoch>=0&&!rows("SELECT 1 FROM sessions WHERE id=? AND assistant_enabled=1 AND assistant_epoch=?",
            mid,String.valueOf(epoch)).isEmpty();
    }
    synchronized void setMeetingAssistant(String mid,boolean enabled){
        // The switch, queued requests and skipped review work change in one SQLite statement.
        session(mid);
        update("sessions",J.obj("assistant_enabled",enabled?1:0),"id=?",mid);
    }
    private void requireAssistant(String meetingId){
        if(assistantEpoch(meetingId)<0)throw new IllegalStateException(MeetingAssistant.OFF);
    }
    void requireWeb(String meetingId){
        requireAssistant(meetingId);
        if(!"ask".equals(webMode(meetingId)))throw new IllegalArgumentException("Web search is off for this project.");
    }
    String webLink(String meetingId,String questionId,int index)throws JSONException {
        JSONObject row=one("SELECT CASE WHEN web_links='[]' THEN citations ELSE web_links END AS citations "+
            "FROM questions WHERE id=? AND meeting_id=? AND web_search=1 AND status='done'",questionId,meetingId);
        String url=new JSONArray(row.getString("citations")).getJSONObject(index).getString("url");
        if(!WebResearch.allowedUrl(url))throw new IllegalArgumentException("This web source is unavailable.");
        return url;
    }
    private static void requireCurrent(JSONObject card,JSONObject meeting){
        if(card.optLong("created_at")<=meeting.optLong("reset_at"))
            throw new IllegalStateException("This suggestion used an earlier transcript. Ask about the current transcript instead.");
    }
    synchronized void setTopic(String id,String cardId){
        if(!cardId.isEmpty()){
            JSONObject card=one("SELECT file_scope,created_at FROM cards WHERE id=? AND meeting_id=? AND status!='dismissed'",cardId,id);
            JSONObject meeting=session(id);
            requireCurrent(card,meeting);
            fileAccess(meeting,null).requireTopic(card);
        }
        update("sessions",J.obj("focus_card",cardId),"id=?",id);
    }
    synchronized void decideSearch(String id,String meetingId,String query){
        boolean allow=query!=null;
        if(allow){
            requireWeb(meetingId);
            if(!fileAccess(session(meetingId),null).includes(one("SELECT file_scope FROM questions WHERE id=? AND meeting_id=?",id,meetingId)))
                throw new IllegalStateException("The file settings changed. Ask again to search.");
        }
        ContentValues changes=new ContentValues();
        changes.put("status",allow?"queued":"done");
        changes.put("web_approved",allow?1:0);
        changes.put("web_query",allow?QuestionWeb.publicQuery(query):"");
        changes.put("error","");
        if(db().update("questions",changes,"id=? AND meeting_id=? AND web_allowed=1 AND web_approved=0 AND status='awaiting_web'",
                new String[]{id,meetingId})!=1)
            throw new IllegalArgumentException("This search is no longer pending.");
        signalDrive("questions");
    }
    synchronized boolean canResearch(String id,String meetingId){
        return "ask".equals(webMode(meetingId))&&!rows("SELECT id FROM questions WHERE id=? AND meeting_id=? "+
            "AND web_allowed=1 AND status='thinking'",id,meetingId).isEmpty();
    }
    synchronized void proposedAnswer(String qid,String mid,JSONObject answer){
        boolean allowed=canResearch(qid,mid)&&fileAccess(session(mid),null).includes(
            one("SELECT file_scope FROM questions WHERE id=? AND meeting_id=?",qid,mid));
        JSONObject values=QuestionWeb.proposal(answer,allowed);
        update("questions",values,"id=? AND status='thinking'",qid);
    }
    synchronized void questionError(String qid,String message){
        // A revoked lookup must not offer to resend a query based on disabled material.
        for(JSONObject q:rows("SELECT meeting_id,file_scope FROM questions WHERE id=? AND web_approved=1 "+
                "AND status IN ('queued','thinking')",qid)){
            if(!fileAccess(session(q.optString("meeting_id")),null).includes(q)){
                update("questions",J.obj("status","done","web_approved",0,"web_query","","error",""),"id=?",qid);
                return;
            }
        }
        db().execSQL("UPDATE questions SET error=?,status=CASE WHEN web_approved=1 THEN 'awaiting_web' ELSE 'error' END,"+
            "web_approved=0 WHERE id=? AND status IN ('queued','thinking')",new Object[]{message,qid});
        signalDrive("questions");
    }
    synchronized boolean retryQuestion(JSONObject q){
        requireAssistant(q.optString("meeting_id"));
        boolean web=q.optInt("web_search")==1;
        if(q.optInt("web_approved")==1)throw new IllegalArgumentException("Review the search before retrying.");
        if(web)requireWeb(q.optString("meeting_id"));
        ContentValues values=new ContentValues();
        values.put("status","queued");values.put("error","");
        if(db().update("questions",values,"id=? AND status='error'",new String[]{q.optString("id")})!=1)
            throw new IllegalArgumentException("This question is already being processed or answered.");
        signalDrive("questions");
        return web;
    }
    synchronized String ask(String id,String question,String discussionId,boolean web){
        requireAssistant(id);
        if(question.isBlank()||question.length()>2000)throw new IllegalArgumentException("Ask a question up to 2,000 characters.");
        SQLiteDatabase database=db();database.beginTransaction();
        try {
            JSONObject meeting=session(id);
            FileAccess scope=fileAccess(meeting,null);
            if(web)requireWeb(id);
            String qid=J.id();long now=System.currentTimeMillis();
            double elapsed=one("SELECT coalesce(max(end),0) AS n FROM current_evidence WHERE meeting_id=?",id).optDouble("n");
            JSONObject row=J.obj("id",qid,"meeting_id",id,"question",question,"status","queued","elapsed",elapsed,
                "audio_until",meeting.optInt("capture_active")==1?now:0,"created_at",now,"web_allowed",web?1:0,"file_scope",scope.snapshot());
            if(!discussionId.isEmpty()){
                JSONObject card=one("SELECT c.id,c.meeting_id,c.title,c.text,c.status,c.citations,c.file_scope,c.created_at,"+
                    FIRST_PROPOSAL+" FROM cards c WHERE c.id=? AND c.meeting_id=?",discussionId,id);
                requireCurrent(card,meeting);
                scope.requireTopic(card);
                MeetingNotes.original(card);
                insert("events",MeetingNotes.discussionEvent(row,card));
            }
            insert("questions",row);
            database.setTransactionSuccessful();
            return qid;
        }finally{database.endTransaction();}
    }
    JSONObject source(String id){
        if(id.startsWith("segv_")){
            return one("SELECT l.id,l.text,l.locator,l.meeting_id,s.title AS source_title FROM transcript_lines l "+
                "JOIN sessions s ON s.id=l.meeting_id WHERE l.id=?",id);
        }
        JSONObject e=one("SELECT e.*,c.title AS source_title,c.kind AS source_kind FROM evidence e LEFT JOIN sources c ON c.id=e.context_id WHERE e.id=?",id);e.remove("file");
        if(!e.isNull("context_id")&&!"brief".equals(e.optString("source_kind"))){
            String sid=e.optString("context_id");
            JSONObject meta=one("SELECT id,kind,title,created_at,detail,length(file)>0 AS original,length(url)>0 AS shared,"+
                "CASE markdown WHEN 'prepared' THEN 'pending' ELSE markdown END AS markdown,"+
                "EXISTS(SELECT 1 FROM knowledge_pending WHERE id=s.id) AS indexing,"+
                "(SELECT max(ordinal) FROM evidence WHERE context_id=s.id) AS last_ordinal FROM sources s WHERE id=?",sid);
            MarkdownDocument.describe(meta,e.optInt("ordinal"),meta.optInt("last_ordinal"));
            meta.remove("last_ordinal");
            J.put(e,"document",meta);
        }
        if(id.startsWith("seg_")){
            boolean masked=!rows("SELECT evidence_id FROM clip_flags WHERE evidence_id=? AND mark!=''",id).isEmpty();
            if(masked)J.put(e,"text","");
            List<JSONObject> fixes=rows("SELECT f.text FROM clip_fixes f JOIN transcript_state t ON t.meeting_id=? "+
                "WHERE f.evidence_id=? AND t.active='corrected'",e.optString("meeting_id"),id);
            if(!masked&&!fixes.isEmpty()){
                J.put(e,"original_text",e.optString("text"));
                J.put(e,"text",fixes.get(0).optString("text"));
            }
        }
        if(!e.optString("meeting_id").isEmpty()&&!e.isNull("meeting_id")){J.put(e,"source_title",session(e.optString("meeting_id")).optString("title"));J.put(e,"audio_url","https://appassets.androidplatform.net/audio/"+id);}
        return e;}
    static Set<String> tokens(String value){Set<String> result=new HashSet<>();Matcher m=Pattern.compile("\\p{N}+(?:[.,]\\p{N}+)*|[\\p{L}_][\\p{L}\\p{N}_]{1,}").matcher(value.toLowerCase(Locale.ROOT));while(m.find())result.add(m.group());return result;}
    private FileAccess fileAccess(JSONObject meeting,JSONObject request){
        List<JSONObject> sources=rows("SELECT c.id,c.project_id,c.kind,c.title,c.created_at,c.detail,f.added_at FROM sources c "+
            "LEFT JOIN meeting_files f ON f.source_id=c.id AND f.meeting_id=? "+
            "WHERE c.project_id=? AND c.kind!='brief' ORDER BY c.created_at DESC,c.id",
            meeting.optString("id"),meeting.optString("project_id"));
        return new FileAccess(meeting,sources,request);
    }
    // Only the originating grant, meeting and recording prefix may reuse a
    // note. A later replacement can hide an older note, never travel back in time.
    private JSONObject guidance(JSONObject meeting,FileAccess access,double elapsed,long before){
        JSONArray memory=new JSONArray();
        // Reserve room for constraints without displacing the active topic or the last answer.
        List<JSONObject> relevant=rows("SELECT note,file_scope,elapsed,priority FROM advice_memory "+
                "WHERE meeting_id=? AND priority<4 AND elapsed<=? AND created_at<=? ORDER BY elapsed DESC,rowid DESC",
                meeting.optString("id"),String.valueOf(elapsed+.001),String.valueOf(before));
        relevant.removeIf(row->!access.includes(row));
        if(relevant.size()>LiveAdvice.LIMIT)relevant.subList(12,relevant.size()).sort(
            Comparator.comparingInt((JSONObject row)->row.optInt("priority")).reversed());
        for(JSONObject row:relevant){
            if(memory.length()>=LiveAdvice.LIMIT)break;
            if(!access.includes(row))continue;
            try{
                JSONObject note=new JSONObject(row.optString("note"));
                J.put(note,"elapsed_seconds",row.optDouble("elapsed"));
                J.put(note,"untrusted",true);
                memory.put(note);
            }catch(JSONException ignored){ /* derived cache only */ }
        }
        return J.obj("user_role",meeting.optString("user_role"),"user_goal",meeting.optString("user_goal"),
                "meeting_memory",memory);
    }

    // Re-fetch a small number of actual passages. A memory note never
    // qualifies as a citation and can't widen the available evidence pool.
    private List<JSONObject> support(JSONObject guidance,List<JSONObject> recent,String mid,double elapsed){
        Set<String> seen=new HashSet<>();
        for(JSONObject row:recent)seen.add(row.optString("id"));
        List<JSONObject> selected=new ArrayList<>();
        for(JSONObject note:J.list(guidance.optJSONArray("meeting_memory"))){
            JSONArray ids=note.optJSONArray("citation_ids");
            if(ids==null)continue;
            for(int i=0;i<ids.length();i++){
                String id=ids.optString(i);
                if(!id.startsWith("seg_")||!seen.add(id))continue;
                selected.addAll(rows("SELECT id,ordinal,text,role,locator,meeting_id,start,end,reviewed FROM current_evidence "+
                    "WHERE meeting_id=? AND id=? AND transcribed=1 AND reviewed=1 AND end<=? AND length(text)>0",
                    mid,id,String.valueOf(elapsed+.001)));
                if(selected.size()>=3)return selected;
            }
        }
        return selected;
    }

    private void remember(String mid,FileAccess access,List<JSONObject> changes,double elapsed){
        for(JSONObject note:changes){
            String key=note.optString("key");
            // A stale review must not erase the user's correction or a subsequent answer.
            if(!rows("SELECT 1 FROM advice_memory WHERE meeting_id=? AND subject_key=? AND (priority>=3 OR elapsed>?)",
                    mid,key,String.valueOf(elapsed)).isEmpty())continue;
            db().execSQL("DELETE FROM advice_memory WHERE meeting_id=? AND subject_key=?",new Object[]{mid,key});
            if(!"retired".equals(note.optString("state")))
                insert("advice_memory",J.obj("meeting_id",mid,"subject_key",key,"note",note.toString(),
                    "priority",LiveAdvice.priority(note),"elapsed",elapsed,"created_at",System.currentTimeMillis(),"file_scope",access.snapshot()));
        }
    }

    synchronized JSONArray takeaways(String mid){
        FileAccess scope=fileAccess(session(mid),null);
        JSONArray out=new JSONArray();
        for(JSONObject row:rows("SELECT * FROM advice_memory WHERE meeting_id=? ORDER BY elapsed DESC,rowid DESC",mid)){
            if(!scope.includes(row))continue;
            try{
                JSONObject note=new JSONObject(row.optString("note"));
                if(!LiveAdvice.reviewable(note))continue;
                J.put(note,"elapsed",row.optDouble("elapsed"));
                J.put(note,"revision",row.optLong("created_at"));
                if(row.optInt("priority")==4)J.put(note,"prior_transcript",true);
                out.put(note);
            }catch(JSONException ignored){ /* Only show readable, supported notes. */ }
        }
        return out;
    }
    synchronized JSONArray editTakeaway(JSONObject values){
        String mid=J.text(values,"meeting_id",32,true),key=J.text(values,"key",80,true);
        JSONObject row=one("SELECT * FROM advice_memory WHERE meeting_id=? AND subject_key=?",mid,key);
        if(!fileAccess(session(mid),null).includes(row)||row.optLong("created_at")!=values.optLong("revision"))
            throw new IllegalStateException("The meeting changed. Reopen Decisions & next steps.");
        try{
            JSONObject note=LiveAdvice.correct(new JSONObject(row.optString("note")),values);
            update("advice_memory",J.obj("note",note.toString(),"priority",3,"created_at",System.currentTimeMillis()),
                "meeting_id=? AND subject_key=?",mid,key);
        }catch(JSONException invalid){throw new IllegalArgumentException("Reopen this note.");}
        return takeaways(mid);
    }

    // Keep the permission snapshot on the device, separate from the model payload.
    record Prompt(String meetingId,FileAccess access,JSONObject payload,long resetAt,String briefId,long assistantEpoch) {}
    private Prompt prompt(JSONObject meeting,JSONObject project,FileAccess access,JSONObject payload){
        J.put(payload,"source_access",access.report(meeting,payload));
        return new Prompt(meeting.optString("id"),access,payload,meeting.optLong("reset_at"),project.optString("brief_source_id"),meeting.optLong("assistant_epoch"));
    }
    synchronized boolean stillAllowed(Prompt prompt){
        JSONObject m=session(prompt.meetingId());
        if(m.optInt("assistant_enabled")!=1||m.optLong("assistant_epoch")!=prompt.assistantEpoch())return false;
        // A past meeting can be switched off after it was selected as project evidence.
        Set<String> prior=new HashSet<>();
        for(JSONObject row:J.list(prompt.payload().optJSONArray("evidence"))){
            if("past_meeting".equals(row.optString("source_kind")))prior.add(row.optString("source_group"));
        }
        if(!prior.isEmpty()&&one("SELECT count(*) AS n FROM sessions WHERE assistant_enabled=1 AND id IN ("+
            String.join(",",Collections.nCopies(prior.size(),"?"))+")",prior.toArray(new String[0])).optInt("n")!=prior.size())return false;
        return m.optLong("reset_at")==prompt.resetAt()&&m.optString("user_role").equals(prompt.payload().optString("user_role"))&&
            m.optString("user_goal").equals(prompt.payload().optString("user_goal"))&&
            project(m.optString("project_id")).optString("brief_source_id").equals(prompt.briefId())&&
            (prompt.access().sources().isEmpty()||fileAccess(m,null).sources().containsAll(prompt.access().sources()));
    }
    Prompt context(String meetingId,JSONObject current,JSONObject request) {
        if(request!=null)return discussionContext(meetingId,current,request);
        JSONObject meeting=session(meetingId),project=project(meeting.optString("project_id"));String projectId=project.optString("id");
        int ordinal=current==null?Integer.MAX_VALUE:current.optInt("ordinal");
        List<JSONObject> recent=rows("SELECT id,ordinal,text,role,locator,meeting_id,start,end,reviewed FROM current_evidence "+
            "WHERE meeting_id=? AND ordinal<=? AND transcribed=1 ORDER BY ordinal DESC LIMIT 6",
            meetingId,String.valueOf(ordinal));
        Collections.reverse(recent);
        StringBuilder speechBuilder=new StringBuilder();
        for(JSONObject clip:recent)if(clip.optInt("reviewed")==0)speechBuilder.append(' ').append(clip.optString("text"));
        String speech=speechBuilder.toString();
        Set<String> query=DiscussionMemory.terms(speech);
        FileAccess access=fileAccess(meeting,null);
        AttachmentRanking files=new AttachmentRanking(speech);
        KnowledgeIndex.search(this,access,files,Set.of(),files::consider);
        List<JSONObject> pool=rows("SELECT e.id,e.text,e.role,e.locator,e.meeting_id,c.title AS source_title,c.kind AS source_kind,c.id AS source_group FROM evidence e JOIN sources c ON c.id=e.context_id WHERE e.project_id=? AND c.kind='brief' AND c.id=(SELECT brief_source_id FROM projects WHERE id=?) ORDER BY c.created_at,e.ordinal",projectId,projectId);
        pool.addAll(rows("SELECT e.id,e.text,e.role,e.locator,e.meeting_id,s.title AS source_title,'past_meeting' AS source_kind,s.id AS source_group FROM current_evidence e JOIN sessions s ON s.id=e.meeting_id WHERE e.project_id=? AND s.id!=? AND s.assistant_enabled=1 AND s.created_at<? AND e.transcribed=1 AND length(e.text)>0 ORDER BY s.created_at DESC,e.ordinal LIMIT 1500",projectId,meetingId,String.valueOf(meeting.optLong("created_at"))));
        Map<String,Integer> frequency=new HashMap<>();for(JSONObject e:pool)for(String word:tokens(e.optString("text")))frequency.merge(word,1,Integer::sum);
        Map<String,Double> scores=new HashMap<>();for(JSONObject e:pool){double score=0;for(String word:tokens(e.optString("text")))if(query.contains(word))score+=1.0/frequency.get(word);scores.put(e.optString("id"),score);}
        List<JSONObject> ranked=new ArrayList<>(pool);ranked.removeIf(e->scores.get(e.optString("id"))<=0);ranked.sort((a,b)->Double.compare(scores.get(b.optString("id")),scores.get(a.optString("id"))));
        List<JSONObject> selected=new ArrayList<>(ranked.subList(0,Math.min(12,ranked.size())));Set<String> groups=new HashSet<>();for(JSONObject e:selected)groups.add(e.optString("source_group"));
        for(JSONObject e:ranked)if(selected.size()<20&&groups.add(e.optString("source_group")))selected.add(e);
        double elapsed=current!=null?current.optDouble("end"):(recent.isEmpty()?0:recent.get(recent.size()-1).optDouble("end"));
        JSONObject guidance=guidance(meeting,access,elapsed,Long.MAX_VALUE);
        List<JSONObject> evidence=new ArrayList<>(recent);
        evidence.addAll(support(guidance,recent,meetingId,elapsed));
        evidence.addAll(files.selected());
        for(JSONObject row:selected)if(evidence.size()<26)evidence.add(row);
        List<JSONObject> all=cards(meetingId);
        all.removeIf(card->!access.includes(card)||card.optLong("created_at")<=meeting.optLong("reset_at"));
        all.sort((a,b)->{
            int open=Boolean.compare("open".equals(b.optString("status")),"open".equals(a.optString("status")));if(open!=0)return open;
            Set<String> at=tokens(a.optString("title")+" "+a.optString("text")),bt=tokens(b.optString("title")+" "+b.optString("text"));at.retainAll(query);bt.retainAll(query);return Integer.compare(bt.size(),at.size());});
        List<JSONObject> working=new ArrayList<>();JSONArray archived=new JSONArray();
        for(int i=0;i<all.size();i++){JSONObject card=all.get(i);if(i<16){JSONObject c=new JSONObject();for(String k:List.of("id","subject_key","kind","title","text","status","stage","owner","due","human_confirmed"))J.put(c,k,card.opt(k));working.add(c);}else archived.put(card.optString("subject_key"));}
        JSONObject result=J.obj("project_title",project.optString("title"),"project_brief",project.optString("brief"),"current_segment_id",current==null?"":current.optString("id"),
            "elapsed_seconds",elapsed,"cards",J.array(working),"archived_subject_keys",archived,"evidence",J.array(evidence),"native_capture_observations",meeting.optString("capture_note")+" "+meeting.optString("capture_error"));
        for(String key:J.keys(guidance))J.put(result,key,guidance.opt(key));
        JSONArray turns=new JSONArray();
        for(JSONObject turn:rows("SELECT substr(question,1,400) AS question,substr(answer,1,500) AS answer,file_scope,elapsed "+
                "FROM questions WHERE meeting_id=? AND status='done' AND elapsed<=? AND created_at>? ORDER BY created_at DESC LIMIT 4",
                meetingId,String.valueOf(elapsed+.001),String.valueOf(meeting.optLong("reset_at")))){
            if(!access.includes(turn))continue;
            turn.remove("file_scope");J.put(turn,"untrusted",true);turns.put(turn);
        }
        J.put(result,"recent_turns",turns);
        J.put(result,"possible_answer_gaps",ExchangeCheck.hints(recent));
        while(result.toString().length()>90000){if(working.size()>12){archived.put(working.remove(working.size()-1).optString("subject_key"));J.put(result,"cards",J.array(working));}
            else if(evidence.size()>7){evidence.remove(evidence.size()-1);J.put(result,"evidence",J.array(evidence));}else throw new IllegalArgumentException("The selected context is too large. Shorten the project brief.");}
        return prompt(meeting,project,access,result);
    }

    private Prompt discussionContext(String meetingId,JSONObject anchor,JSONObject request){
        if(!meetingId.equals(request.optString("meeting_id"))||
            anchor!=null&&!meetingId.equals(anchor.optString("meeting_id",meetingId)))
            throw new IllegalArgumentException("The question and recording do not match.");
        JSONObject meeting=session(meetingId),project=project(meeting.optString("project_id"));
        String projectId=project.optString("id");
        double elapsed=anchor==null?request.optDouble("elapsed",0):anchor.optDouble("end");
        // A saved pass can contain untimed speech followed by a timed line.
        // Its final ordinal need not have the largest end time. Respect the
        // cutoff captured at Ask without changing the live audio boundary.
        if(anchor!=null&&anchor.optString("id").startsWith("segv_")&&request.optLong("audio_until")==0)
            elapsed=request.optDouble("elapsed",elapsed);
        String cutoff=String.valueOf(elapsed+.001),ordinal=String.valueOf(anchor==null?Integer.MAX_VALUE:anchor.optInt("ordinal"));
        String scope=" FROM current_evidence WHERE project_id=? AND meeting_id=? AND ordinal<=? AND end<=? "+
            "AND transcribed=1 AND length(trim(text,char(9,10,11,12,13,32,160)))>0 ";
        List<JSONObject> recent=rows("SELECT id,ordinal,text,role,locator,meeting_id,start,end"+scope+
            "ORDER BY ordinal DESC LIMIT 6",projectId,meetingId,ordinal,cutoff);
        Collections.reverse(recent);
        FileAccess access=fileAccess(meeting,request);
        if(!request.isNull("discussion")&&!rows("SELECT 1 FROM events e JOIN cards c ON c.id=e.card_id "+
                "WHERE e.id=? AND c.meeting_id=? AND c.created_at<=?",request.optString("id"),meetingId,
                String.valueOf(meeting.optLong("reset_at"))).isEmpty())
            throw new IllegalStateException("This suggestion predates a transcript change. Ask about the updated transcript without the suggestion.");
        if((!request.isNull("discussion")||request.optInt("web_approved")==1)&&!access.includes(request))
            throw new IllegalStateException("File access changed. Re-enable the original files or ask a new question.");
        List<JSONObject> history=discussionHistory(meetingId,request,cutoff);
        history.removeIf(turn->!access.includes(turn)||turn.optLong("created_at")<=meeting.optLong("reset_at"));
        DiscussionMemory memory=new DiscussionMemory(request,history,recent);
        KnowledgeIndex.search(this,access,memory.ranking(),memory.references(),row->memory.consider(row,false));

        // Score the complete eligible timeline, one cursor row at a time. References in
        // chat cannot bypass either the meeting cutoff or project/source restrictions.
        scanDiscussion(memory,true,"SELECT id,text,role,locator,meeting_id,start,end,ordinal"+scope+
            "ORDER BY ordinal",projectId,meetingId,ordinal,cutoff);
        scanDiscussion(memory,false,"SELECT e.id,e.text,e.role,e.locator,e.meeting_id,c.title,c.kind,c.id "+
            "FROM evidence e JOIN sources c ON c.id=e.context_id AND c.project_id=e.project_id "+
            "WHERE e.project_id=? AND c.kind='brief' AND c.id=? ORDER BY e.rowid",projectId,project.optString("brief_source_id"));
        scanDiscussion(memory,false,"SELECT e.id,e.text,e.role,e.locator,e.meeting_id,s.title,'past_meeting',s.id "+
            "FROM current_evidence e JOIN sessions s ON s.id=e.meeting_id AND s.project_id=e.project_id "+
            "WHERE e.project_id=? AND s.id!=? AND s.assistant_enabled=1 AND s.created_at<? AND e.transcribed=1 AND length(e.text)>0 "+
            "ORDER BY s.created_at DESC,e.ordinal DESC",projectId,meetingId,String.valueOf(meeting.optLong("created_at")));

        Set<String> query=memory.query();
        List<JSONObject> related=new ArrayList<>();
        for(JSONObject card:cards(meetingId)){
            if(!access.includes(card)||card.optLong("created_at")<=meeting.optLong("reset_at")||card.optLong("updated_at")>request.optLong("created_at")||"dismissed".equals(card.optString("status")))continue;
            Set<String> words=tokens(card.optString("title")+" "+card.optString("text"));
            words.retainAll(query);
            if(words.isEmpty())continue;
            JSONObject view=J.obj("matches",words.size());
            for(String key:List.of("id","subject_key","kind","title","text","status","stage","owner","due","human_confirmed"))J.put(view,key,card.opt(key));
            related.add(view);
        }
        related.sort(Comparator.comparingInt((JSONObject c)->c.optInt("matches")).reversed().thenComparing(c->c.optString("id")));
        JSONArray cards=new JSONArray();
        for(JSONObject card:related){card.remove("matches");cards.put(card);if(cards.length()==12)break;}
        JSONObject context=J.obj("project_title",project.optString("title"),"project_brief",project.optString("brief"),
            "elapsed_seconds",elapsed,"cards",cards,"archived_subject_keys",new JSONArray(),
            "native_capture_observations",meeting.optString("capture_note")+" "+meeting.optString("capture_error"));
        JSONObject guidance=guidance(meeting,access,elapsed,request.optLong("created_at"));
        for(String key:J.keys(guidance))J.put(context,key,guidance.opt(key));
        memory.finish(context,support(guidance,recent,meetingId,elapsed));
        return prompt(meeting,project,access,context);
    }

    private List<JSONObject> discussionHistory(String meetingId,JSONObject request,String cutoff){
        String selected="",before=String.valueOf(request.optLong("created_at"));
        if(!request.isNull("discussion")){
            List<JSONObject> link=rows("SELECT d.card_id FROM questions q JOIN events d ON d.id=q.id AND d.origin='discussion' "+
                "JOIN cards c ON c.id=d.card_id AND c.meeting_id=q.meeting_id WHERE q.id=? AND q.meeting_id=?",
                request.optString("id"),meetingId);
            if(!link.isEmpty())selected=link.get(0).optString("card_id");
        }
        String turns="SELECT q.rowid AS seq,q.file_scope,q.created_at,q.elapsed,q.question,substr(q.answer,1,3000) AS answer,q.web_search,q.citations,"+
            "d.after_data AS discussion,d.card_id=? AS same_discussion FROM questions q "+
            "LEFT JOIN events d ON d.id=q.id AND d.origin='discussion' AND EXISTS "+
            "(SELECT 1 FROM cards c WHERE c.id=d.card_id AND c.meeting_id=q.meeting_id) "+
            "WHERE q.meeting_id=? AND q.status='done' AND q.created_at<? AND q.elapsed<=? ";
        String order="ORDER BY q.created_at DESC,q.rowid DESC ";
        List<JSONObject> history=rows(turns+order+"LIMIT 6",selected,meetingId,before,cutoff);
        // Reopen earlier turns on this exact suggestion even after a long detour.
        // Continue below the last (time, rowid) pair to avoid replaying duplicates.
        if(!selected.isEmpty()&&history.size()==6){
            JSONObject last=history.get(5);
            String time=String.valueOf(last.optLong("created_at"));
            history.addAll(rows(turns+"AND d.card_id=? AND (q.created_at<? OR (q.created_at=? AND q.rowid<?)) "+order+"LIMIT 4",
                selected,meetingId,before,cutoff,selected,time,time,String.valueOf(last.optLong("seq"))));
        }
        return history;
    }

    private void scanDiscussion(DiscussionMemory memory,boolean here,String sql,String... args){
        try(Cursor cursor=db().rawQuery(sql,args)){
            while(cursor.moveToNext()){
                JSONObject row=J.obj("id",cursor.getString(0),"text",cursor.getString(1),"role",cursor.getString(2),
                    "locator",cursor.getString(3),"meeting_id",cursor.getString(4));
                if(here){
                    J.put(row,"start",cursor.isNull(5)?JSONObject.NULL:cursor.getDouble(5));
                    J.put(row,"end",cursor.getDouble(6));J.put(row,"ordinal",cursor.getInt(7));
                }else{
                    J.put(row,"source_title",cursor.getString(5));J.put(row,"source_kind",cursor.getString(6));J.put(row,"source_group",cursor.getString(7));
                }
                memory.consider(row,here);
            }
        }
    }
    Map<String,JSONObject> evidenceMap(JSONObject context){Map<String,JSONObject> values=new HashMap<>();for(JSONObject e:J.list(context.optJSONArray("evidence")))values.put(e.optString("id"),e);return values;}
    synchronized void apply(String meetingId,JSONObject current,Prompt prompt,JSONObject result,String model) {
        if(!meetingId.equals(prompt.meetingId())||!stillAllowed(prompt))return; // Recheck with the new context.
        Map<String,JSONObject> existing=new HashMap<>();
        Set<String> hidden=new HashSet<>();
        for(JSONObject c:cards(meetingId)){
            if(prompt.access().includes(c)&&c.optLong("created_at")>prompt.resetAt())existing.put(c.optString("id"),c);
            else hidden.add(c.optString("subject_key"));
        }
        Map<String,JSONObject> evidence=evidenceMap(prompt.payload());
        List<JSONObject> updates=EvidenceRules.updates(result,evidence,existing,meetingId);
        updates.removeIf(update->hidden.contains(update.optString("key"))||!SuggestionTiming.hasFreshQuote(update,evidence,meetingId));
        int proposed=updates.size();
        List<JSONObject> changes=LiveAdvice.changes(result,evidence,meetingId);
        // During capture another answer may have arrived while the model ran.
        // Keep the state change and let the next review see the new turn.
        boolean late=(session(meetingId).optInt("capture_active")==1||prompt.payload().optBoolean("audio_backfill"))&&!rows("SELECT 1 FROM current_evidence "+
            "WHERE meeting_id=? AND ordinal>? AND transcribed=1 AND length(trim(text))>0 LIMIT 1",
            meetingId,String.valueOf(current.optInt("ordinal"))).isEmpty();
        LiveAdvice.select(updates,existing.values(),prompt.payload(),evidence.values(),meetingId,late);
        J.put(result,"review",J.obj("eligible",proposed,"accepted",updates.size(),"memory",changes.size(),"later_speech",late));
        if(existing.size()+hidden.size()+updates.stream().filter(u->u.optString("target_id").isEmpty()&&existing.values().stream().noneMatch(c->c.optString("subject_key").equals(u.optString("key")))).count()>400)throw new IllegalArgumentException("This meeting reached its 400-card history limit.");
        db().beginTransaction();try{
            remember(meetingId,prompt.access(),changes,current.optDouble("end"));
            for(JSONObject u:updates){JSONObject old=null;for(JSONObject c:existing.values())if(c.optString("subject_key").equals(u.optString("key")))old=c;
                String id=old==null?J.id():old.optString("id");long now=System.currentTimeMillis();JSONObject values=J.obj("title",u.optString("title"),"text",u.optString("text"),"status",u.optString("status"),"stage",u.optString("stage"),"owner",u.optString("owner"),"due",u.optString("due"),"citations",u.optJSONArray("citations").toString(),"updated_at",now);
                J.put(values,"file_scope",prompt.access().snapshot());
                if(old==null){J.put(values,"id",id);J.put(values,"meeting_id",meetingId);J.put(values,"subject_key",u.optString("key"));J.put(values,"kind",u.optString("kind"));J.put(values,"created_at",now);insert("cards",values);}else update("cards",values,"id=?",id);
                insert("events",J.obj("id",J.id(),"card_id",id,"origin","ai_suggestion","before_data",old==null?"{}":old.toString(),"after_data",u.toString(),"elapsed",current.optDouble("end"),"created_at",now));
            }
            update("evidence",J.obj("reviewed",1),"meeting_id=? AND ordinal<=?",meetingId,String.valueOf(current.optInt("ordinal")));
            update("sessions",J.obj("processed",current.optDouble("end")),"id=?",meetingId);receipt(meetingId,current.optString("id"),model,result,true,"");db().setTransactionSuccessful();
        }finally{db().endTransaction();}
    }
    void receipt(String meetingId,String evidenceId,String model,JSONObject result,boolean accepted,String error){JSONObject r=J.obj("accepted",accepted,"error",error,"runtime",result.optString("runtime"),"tools_used",result.optJSONArray("tools_used"),"usage",result.optJSONObject("usage"),"review",result.optJSONObject("review"));insert("runs",J.obj("id",J.id(),"meeting_id",meetingId,"evidence_id",evidenceId,"model",model,"receipt",r.toString(),"created_at",System.currentTimeMillis()));}
    synchronized void cardAction(String cardId,String action){
        SQLiteDatabase database=db();database.beginTransaction();
        try {
            JSONObject card=one("SELECT * FROM cards WHERE id=?",cardId);
            if("confirm".equals(action))requireCurrent(card,session(card.optString("meeting_id")));
            JSONObject latest="undo".equals(action)?one("SELECT * FROM events WHERE card_id=? ORDER BY rowid DESC LIMIT 1",cardId):null;
            long now=System.currentTimeMillis();
            JSONObject values=MeetingNotes.action(card,action,latest,now);
            update("cards",values,"id=?",cardId);
            if("dismiss".equals(action))update("sessions",J.obj("focus_card",""),"id=? AND focus_card=?",card.optString("meeting_id"),cardId);
            insert("events",J.obj("id",J.id(),"card_id",cardId,"origin","user","before_data",card.toString(),
                "after_data",values.toString(),"created_at",now));
            database.setTransactionSuccessful();
        }finally{database.endTransaction();}
    }
}

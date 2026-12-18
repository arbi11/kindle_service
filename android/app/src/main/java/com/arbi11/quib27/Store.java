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
    Store(Context context){super(context,"quib27.sqlite3",null,3);app=context.getApplicationContext();setWriteAheadLoggingEnabled(true);}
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
        CodexMemory.create(db);
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){
        if(oldVersion<2)createUsage(db);
        if(oldVersion<3)CodexMemory.create(db);
    }
    private static void createUsage(SQLiteDatabase db){
        db.execSQL("CREATE TABLE api_usage(id TEXT PRIMARY KEY,created_at INTEGER NOT NULL,kind TEXT NOT NULL,model TEXT NOT NULL,status TEXT NOT NULL,input_tokens INTEGER,output_tokens INTEGER,cached_tokens INTEGER,cache_write_tokens INTEGER,audio_seconds REAL,usd REAL,note TEXT DEFAULT '',pricing_date TEXT)");
        db.execSQL("CREATE INDEX api_usage_date ON api_usage(created_at)");
        db.execSQL("INSERT INTO settings(name,value) VALUES('usage_since',?)",new Object[]{String.valueOf(System.currentTimeMillis())});
    }
    void recover(){
        db().execSQL("UPDATE api_usage SET status='unreported',note='The app closed before billing counters were saved.' WHERE status='started'");
        for(JSONObject s:rows("SELECT * FROM sessions WHERE capture_active=1")) {
            try{Wav.recover(this,s.optString("id"));}catch(Exception ignored){}
        }
        db().execSQL("UPDATE sessions SET status='interrupted',capture_active=0,error='Listening or processing stopped when the app closed. Saved audio is available to resume.' WHERE capture_active=1 OR status IN ('processing','starting','importing')");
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
    }db().update(table,cv,where,args);}
    void insert(String table,JSONObject values){ContentValues cv=new ContentValues();for(String key:J.keys(values)){
        Object v=values.opt(key);if(v==null||v==JSONObject.NULL)cv.putNull(key);else if(v instanceof Integer||v instanceof Long)cv.put(key,((Number)v).longValue());else if(v instanceof Number)cv.put(key,((Number)v).doubleValue());else cv.put(key,String.valueOf(v));
    }db().insertOrThrow(table,null,cv);}
    String model(){return one("SELECT value FROM settings WHERE name='model'").optString("value");}
    void model(String value){if(!value.matches("[A-Za-z0-9][A-Za-z0-9._:-]{1,99}"))throw new IllegalArgumentException("Enter a valid OpenAI model ID.");db().execSQL("UPDATE settings SET value=? WHERE name='model'",new Object[]{value});}
    JSONObject project(String id){return one("SELECT * FROM projects WHERE id=?",id);}
    JSONObject session(String id){return one("SELECT * FROM sessions WHERE id=?",id);}
    File folder(String id){if(!id.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Invalid recording.");File file=new File(app.getFilesDir(),"recordings/"+id);if(!file.isDirectory()&&!file.mkdirs())throw new IllegalStateException("Recording storage is unavailable.");return file;}
    JSONObject home(){return J.obj("version",BuildConfig.VERSION_NAME,"model",model(),"key_present",((QuibApp)app).keys.present(),
        "projects",J.array(rows("SELECT p.*,(SELECT count(*) FROM sessions s WHERE s.project_id=p.id) AS meetings FROM projects p ORDER BY p.created_at DESC")),
        "active",J.array(rows("SELECT id,project_id,title,status,duration,processed,error,capture_active FROM sessions WHERE capture_active=1 OR status IN ('processing','importing','starting')")));}
    String startUsage(String kind,String model){String id=J.id();insert("api_usage",J.obj("id",id,"kind",kind,"model",model,"status","started","created_at",System.currentTimeMillis()));return id;}
    void finishUsage(String id,JSONObject report){update("api_usage",report,"id=?",id);}
    void unreportedUsage(String id){if(!id.isEmpty())db().execSQL("UPDATE api_usage SET status='unreported',note='No billing counters received; check OpenAI for the final charge.' WHERE id=? AND status='started'",new Object[]{id});}
    private JSONObject usageTotals(long start,long end){return one("SELECT count(*) AS requests,coalesce(sum(usd),0) AS estimated_usd,"+
        "coalesce(sum(usd IS NOT NULL),0) AS priced_requests,coalesce(sum(status='reported' AND usd IS NULL),0) AS unpriced,"+
        "coalesce(sum(status='unreported'),0) AS unreported,coalesce(sum(status='started'),0) AS pending,"+
        "coalesce(sum(input_tokens),0) AS input_tokens,coalesce(sum(output_tokens),0) AS output_tokens,coalesce(sum(cached_tokens),0) AS cached_tokens,coalesce(sum(audio_seconds),0) AS audio_seconds "+
        "FROM api_usage WHERE created_at>=? AND created_at<?",String.valueOf(start),String.valueOf(end));}
    JSONObject usage(){
        Calendar calendar=Calendar.getInstance();calendar.set(Calendar.DAY_OF_MONTH,1);calendar.set(Calendar.HOUR_OF_DAY,0);calendar.set(Calendar.MINUTE,0);calendar.set(Calendar.SECOND,0);calendar.set(Calendar.MILLISECOND,0);
        long start=calendar.getTimeInMillis();calendar.add(Calendar.MONTH,1);long end=calendar.getTimeInMillis();
        List<JSONObject> groups=rows("SELECT kind,count(*) AS requests,coalesce(sum(usd),0) AS estimated_usd,coalesce(sum(usd IS NOT NULL),0) AS priced_requests,coalesce(sum(input_tokens),0) AS input_tokens,coalesce(sum(output_tokens),0) AS output_tokens,coalesce(sum(audio_seconds),0) AS audio_seconds FROM api_usage WHERE created_at>=? AND created_at<? GROUP BY kind",String.valueOf(start),String.valueOf(end));
        return J.obj("tracking_since",Long.parseLong(one("SELECT value FROM settings WHERE name='usage_since'").optString("value")),"month_start",start,"month_end",end,
            "month",usageTotals(start,end),"total",usageTotals(0,Long.MAX_VALUE),"by_kind",J.array(groups),"pricing_date",Usage.PRICING_DATE,"updated_at",System.currentTimeMillis());
    }
    JSONObject projectView(String id){return J.obj("project",project(id),"contexts",J.array(rows("SELECT s.id,s.kind,s.title,s.url,s.detail,m.enabled FROM sources s LEFT JOIN codex_memory m ON s.id=m.source_id WHERE s.project_id=? AND s.kind!='brief' ORDER BY s.created_at",id)),
        "sessions",J.array(rows("SELECT id,title,mode,status,capture_active,duration,processed,error,created_at FROM sessions WHERE project_id=? ORDER BY created_at DESC LIMIT 100",id)));}
    String saveProject(JSONObject values) {
        String id=values.optString("id","");String title=J.text(values,"title",160,true),brief=J.text(values,"brief",10000,false);
        if(id.isEmpty()){id=J.id();insert("projects",J.obj("id",id,"title",title,"brief",brief,"created_at",System.currentTimeMillis()));}
        else{project(id);update("projects",J.obj("title",title,"brief",brief),"id=?",id);}
        String source=addSource(id,"brief","Your project brief","","",new JSONArray().put(J.obj("role","user","locator","Project brief","text","Project: "+title+"\n"+brief)),J.obj());
        update("projects",J.obj("brief_source_id",source),"id=?",id);
        return id;
    }
    String addSource(String projectId,String kind,String title,String url,String file,JSONArray units,JSONObject detail) {
        project(projectId);
        if(units==null||units.length()<1||units.length()>1000)throw new IllegalArgumentException("Use a source with 1–1,000 readable passages.");
        String digest;
        try{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(units.toString().getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte v:bytes)b.append(String.format(Locale.ROOT,"%02x",v&255));digest=b.toString();}
        catch(Exception e){throw new IllegalStateException(e);}
        List<JSONObject> old=rows("SELECT id,file FROM sources WHERE project_id=? AND kind=? AND digest=?",projectId,kind,digest);if(!old.isEmpty()){if(!file.isEmpty()&&!file.equals(old.get(0).optString("file")))new File(file).delete();return old.get(0).optString("id");}
        if(!"brief".equals(kind)&&one("SELECT count(*) AS n FROM sources WHERE project_id=? AND kind!='brief'",projectId).optInt("n")>=20)throw new IllegalArgumentException("Use up to 20 context sources in a project.");
        String id=J.id();SQLiteDatabase database=db();database.beginTransaction();
        try {
            insert("sources",J.obj("id",id,"project_id",projectId,"kind",kind,"title",title,"url",url,"file",file,"digest",digest,"detail",detail.toString(),"created_at",System.currentTimeMillis()));
            for(int i=0;i<units.length();i++) {
                JSONObject u=units.optJSONObject(i);if(u==null||u.optString("text").isBlank()||u.optString("text").length()>12000)throw new IllegalArgumentException("Invalid source passage.");
                insert("evidence",J.obj("id","ctx_"+id+"_"+(i+1),"project_id",projectId,"context_id",id,"ordinal",i+1,"locator",u.optString("locator"),"role",u.optString("role"),"text",u.optString("text"),"transcribed",1,"reviewed",1));
            }
            database.setTransactionSuccessful();
        }finally{database.endTransaction();}
        return id;
    }
    String newSession(String projectId,String title,String mode) {
        project(projectId);if(!List.of("microphone","import").contains(mode))throw new IllegalArgumentException("Invalid recording mode.");
        if("microphone".equals(mode)&&!rows("SELECT id FROM sessions WHERE capture_active=1").isEmpty())throw new IllegalArgumentException("A meeting is already listening. Stop it first.");
        String id=J.id();insert("sessions",J.obj("id",id,"project_id",projectId,"title",title.isBlank()?"Meeting":title.substring(0,Math.min(200,title.length())),"mode",mode,
            "status","microphone".equals(mode)?"starting":"ready","capture_active","microphone".equals(mode)?1:0,"created_at",System.currentTimeMillis()));return id;
    }
    synchronized JSONObject addSegment(String meetingId,File file,int rate,int channels,long bytes) {
        if(bytes<=0)return null;JSONObject meeting=session(meetingId);
        int ordinal=one("SELECT coalesce(max(ordinal),0)+1 AS n FROM evidence WHERE meeting_id=?",meetingId).optInt("n");
        double start=meeting.optDouble("duration"),end=start+bytes/(double)(rate*channels*2);
        JSONObject row=J.obj("id","seg_"+meetingId+"_"+ordinal,"project_id",meeting.optString("project_id"),"meeting_id",meetingId,"ordinal",ordinal,
            "locator","Recording "+J.clock(start)+"–"+J.clock(end),"role","meeting","start",start,"end",end,"file",file.getAbsolutePath(),"captured_at",System.currentTimeMillis());
        db().beginTransaction();try{insert("evidence",row);update("sessions",J.obj("duration",end),"id=?",meetingId);db().setTransactionSuccessful();}finally{db().endTransaction();}return row;
    }
    JSONObject sessionView(String id){JSONObject s=session(id);s.remove("original_file");List<JSONObject> cards=cards(id);Collections.reverse(cards);
        if(cards.size()>100)cards=new ArrayList<>(cards.subList(0,100));
        return J.obj("meeting",s,"cards",J.array(cards),"card_total",one("SELECT count(*) AS n FROM cards WHERE meeting_id=? AND status!='dismissed'",id).optInt("n"),
            "segments",J.array(rows("SELECT id,ordinal,locator,text,start,end,transcribed,reviewed FROM evidence WHERE meeting_id=? ORDER BY ordinal DESC LIMIT 50",id)),
            "questions",J.array(questionRows(id)),"transcribed_through",one("SELECT coalesce(max(end),0) AS n FROM evidence WHERE meeting_id=? AND transcribed=1",id).optDouble("n"),
            "transcription_pending",one("SELECT count(*) AS n FROM evidence WHERE meeting_id=? AND transcribed=0",id).optInt("n"),"pending",one("SELECT count(*) AS n FROM evidence WHERE meeting_id=? AND reviewed=0",id).optInt("n"));}
    List<JSONObject> cards(String id){List<JSONObject> list=rows("SELECT * FROM cards WHERE meeting_id=? ORDER BY created_at",id);for(JSONObject c:list){try{J.put(c,"citations",new JSONArray(c.optString("citations","[]")));}catch(JSONException e){throw new IllegalStateException(e);}}return list;}
    List<JSONObject> questionRows(String id){List<JSONObject> list=rows("SELECT * FROM questions WHERE meeting_id=? ORDER BY created_at DESC LIMIT 40",id);Collections.reverse(list);for(JSONObject q:list){try{J.put(q,"citations",new JSONArray(q.optString("citations","[]")));}catch(JSONException e){throw new IllegalStateException(e);}}return list;}
    String ask(String id,String question){JSONObject meeting=session(id);if(question.isBlank()||question.length()>2000)throw new IllegalArgumentException("Ask a question up to 2,000 characters.");String qid=J.id();long now=System.currentTimeMillis();double elapsed=one("SELECT coalesce(max(end),0) AS n FROM evidence WHERE meeting_id=? AND transcribed=1",id).optDouble("n");insert("questions",J.obj("id",qid,"meeting_id",id,"question",question,"status","queued","elapsed",elapsed,"audio_until",meeting.optInt("capture_active")==1?now:0,"created_at",now));return qid;}
    JSONObject source(String id){JSONObject e=one("SELECT e.*,c.title AS source_title,c.kind AS source_kind FROM evidence e LEFT JOIN sources c ON c.id=e.context_id WHERE e.id=?",id);e.remove("file");
        if(!e.optString("meeting_id").isEmpty()&&!e.isNull("meeting_id")){J.put(e,"source_title",session(e.optString("meeting_id")).optString("title"));J.put(e,"audio_url","https://appassets.androidplatform.net/audio/"+id);}
        return e;}
    static Set<String> tokens(String value){Set<String> result=new HashSet<>();Matcher m=Pattern.compile("\\p{N}+(?:[.,]\\p{N}+)*|[\\p{L}_][\\p{L}\\p{N}_]{1,}").matcher(value.toLowerCase(Locale.ROOT));while(m.find())result.add(m.group());return result;}
    JSONObject context(String meetingId,JSONObject current,String question) {
        JSONObject meeting=session(meetingId),project=project(meeting.optString("project_id"));String projectId=project.optString("id");
        int ordinal=current==null?Integer.MAX_VALUE:current.optInt("ordinal");
        List<JSONObject> recent=rows("SELECT id,ordinal,text,role,locator,meeting_id,start,end FROM evidence WHERE meeting_id=? AND ordinal<=? AND transcribed=1 ORDER BY ordinal DESC LIMIT 6",meetingId,String.valueOf(ordinal));Collections.reverse(recent);
        String speech=recent.isEmpty()?"":recent.get(recent.size()-1).optString("text");
        Set<String> query=tokens(speech+" "+project.optString("brief")+" "+question);
        List<JSONObject> pool=rows("SELECT e.id,e.text,e.role,e.locator,e.meeting_id,c.title AS source_title,c.kind AS source_kind,c.id AS source_group FROM evidence e JOIN sources c ON c.id=e.context_id WHERE e.project_id=? AND "+CodexMemory.ALLOWED+" AND (c.kind!='brief' OR c.id=(SELECT brief_source_id FROM projects WHERE id=?)) ORDER BY c.created_at,CASE WHEN c.kind='codex' THEN -e.ordinal ELSE e.ordinal END",projectId,projectId);
        pool.addAll(rows("SELECT e.id,e.text,e.role,e.locator,e.meeting_id,s.title AS source_title,'past_meeting' AS source_kind,s.id AS source_group FROM evidence e JOIN sessions s ON s.id=e.meeting_id WHERE e.project_id=? AND s.id!=? AND s.created_at<? AND e.transcribed=1 AND length(e.text)>0 ORDER BY s.created_at DESC,e.ordinal LIMIT 1500",projectId,meetingId,String.valueOf(meeting.optLong("created_at"))));
        if(!question.isEmpty()&&!recent.isEmpty())pool.addAll(rows("SELECT id,text,role,locator,meeting_id,'Earlier in this meeting' AS source_title,'elapsed_meeting' AS source_kind,meeting_id AS source_group FROM evidence WHERE meeting_id=? AND transcribed=1 AND ordinal<? ORDER BY ordinal LIMIT 1500",meetingId,String.valueOf(recent.get(0).optInt("ordinal"))));
        Map<String,Integer> frequency=new HashMap<>();for(JSONObject e:pool)for(String word:tokens(e.optString("text")))frequency.merge(word,1,Integer::sum);
        Map<String,Double> scores=new HashMap<>();for(JSONObject e:pool){double score=0;for(String word:tokens(e.optString("text")))if(query.contains(word))score+=1.0/frequency.get(word);scores.put(e.optString("id"),score);}
        List<JSONObject> ranked=new ArrayList<>(pool);ranked.sort((a,b)->Double.compare(scores.get(b.optString("id")),scores.get(a.optString("id"))));
        List<JSONObject> selected=new ArrayList<>(ranked.subList(0,Math.min(12,ranked.size())));Set<String> groups=new HashSet<>();for(JSONObject e:selected)groups.add(e.optString("source_group"));
        for(JSONObject e:pool)if(selected.size()<20&&groups.add(e.optString("source_group")))selected.add(e);
        List<JSONObject> evidence=new ArrayList<>(recent);evidence.addAll(selected);
        List<JSONObject> all=cards(meetingId);all.sort((a,b)->{
            int open=Boolean.compare("open".equals(b.optString("status")),"open".equals(a.optString("status")));if(open!=0)return open;
            Set<String> at=tokens(a.optString("title")+" "+a.optString("text")),bt=tokens(b.optString("title")+" "+b.optString("text"));at.retainAll(query);bt.retainAll(query);return Integer.compare(bt.size(),at.size());});
        List<JSONObject> working=new ArrayList<>();JSONArray archived=new JSONArray();
        for(int i=0;i<all.size();i++){JSONObject card=all.get(i);if(i<40){JSONObject c=new JSONObject();for(String k:List.of("id","subject_key","kind","title","text","status","stage","owner","due","human_confirmed"))J.put(c,k,card.opt(k));working.add(c);}else archived.put(card.optString("subject_key"));}
        double elapsed=current!=null?current.optDouble("end"):(recent.isEmpty()?0:recent.get(recent.size()-1).optDouble("end"));
        JSONObject result=J.obj("project_title",project.optString("title"),"project_brief",project.optString("brief"),"current_segment_id",current==null?"":current.optString("id"),
            "elapsed_seconds",elapsed,"cards",J.array(working),"archived_subject_keys",archived,"evidence",J.array(evidence),"native_capture_observations",meeting.optString("capture_note")+" "+meeting.optString("capture_error"));
        if(!question.isEmpty()){JSONArray history=new JSONArray();List<JSONObject> historyRows=rows("SELECT question,answer FROM questions WHERE meeting_id=? AND status='done' ORDER BY created_at DESC LIMIT 6",meetingId);Collections.reverse(historyRows);for(JSONObject q:historyRows)history.put(q);J.put(result,"chat_history",history);}
        while(result.toString().length()>90000){if(working.size()>12){archived.put(working.remove(working.size()-1).optString("subject_key"));J.put(result,"cards",J.array(working));}
            else if(evidence.size()>7){evidence.remove(evidence.size()-1);J.put(result,"evidence",J.array(evidence));}else throw new IllegalArgumentException("The selected context is too large. Shorten the project brief.");}
        return result;
    }
    Map<String,JSONObject> evidenceMap(JSONObject context){Map<String,JSONObject> values=new HashMap<>();for(JSONObject e:J.list(context.optJSONArray("evidence")))values.put(e.optString("id"),e);return values;}
    synchronized void apply(String meetingId,JSONObject current,JSONObject context,JSONObject result,String model) {
        Map<String,JSONObject> existing=new HashMap<>();for(JSONObject c:cards(meetingId))existing.put(c.optString("id"),c);
        List<JSONObject> updates=EvidenceRules.updates(result,evidenceMap(context),existing,meetingId);
        if(existing.size()+updates.stream().filter(u->u.optString("target_id").isEmpty()&&existing.values().stream().noneMatch(c->c.optString("subject_key").equals(u.optString("key")))).count()>400)throw new IllegalArgumentException("This meeting reached its 400-card history limit.");
        db().beginTransaction();try{
            for(JSONObject u:updates){JSONObject old=null;for(JSONObject c:existing.values())if(c.optString("subject_key").equals(u.optString("key")))old=c;
                String id=old==null?J.id():old.optString("id");long now=System.currentTimeMillis();JSONObject values=J.obj("title",u.optString("title"),"text",u.optString("text"),"status",u.optString("status"),"stage",u.optString("stage"),"owner",u.optString("owner"),"due",u.optString("due"),"citations",u.optJSONArray("citations").toString(),"updated_at",now);
                if(old==null){J.put(values,"id",id);J.put(values,"meeting_id",meetingId);J.put(values,"subject_key",u.optString("key"));J.put(values,"kind",u.optString("kind"));J.put(values,"created_at",now);insert("cards",values);}else update("cards",values,"id=?",id);
                insert("events",J.obj("id",J.id(),"card_id",id,"origin","ai_suggestion","before_data",old==null?"{}":old.toString(),"after_data",u.toString(),"elapsed",current.optDouble("end"),"created_at",now));
            }
            update("evidence",J.obj("reviewed",1),"meeting_id=? AND ordinal<=?",meetingId,String.valueOf(current.optInt("ordinal")));
            update("sessions",J.obj("processed",current.optDouble("end"),"error",""),"id=?",meetingId);receipt(meetingId,current.optString("id"),model,result,true,"");db().setTransactionSuccessful();
        }finally{db().endTransaction();}
    }
    void receipt(String meetingId,String evidenceId,String model,JSONObject result,boolean accepted,String error){JSONObject r=J.obj("accepted",accepted,"error",error,"runtime",result.optString("runtime"),"tools_used",result.optJSONArray("tools_used"),"usage",result.optJSONObject("usage"));insert("runs",J.obj("id",J.id(),"meeting_id",meetingId,"evidence_id",evidenceId,"model",model,"receipt",r.toString(),"created_at",System.currentTimeMillis()));}
    synchronized void cardAction(String cardId,String action){JSONObject card=one("SELECT * FROM cards WHERE id=?",cardId);JSONObject values;
        if("confirm".equals(action)&&"commitment".equals(card.optString("kind")))values=J.obj("human_confirmed",1,"stage","agreement","updated_at",System.currentTimeMillis());
        else if("dismiss".equals(action))values=J.obj("status","dismissed","updated_at",System.currentTimeMillis());else throw new IllegalArgumentException("Choose confirm or dismiss.");
        db().beginTransaction();try{update("cards",values,"id=?",cardId);insert("events",J.obj("id",J.id(),"card_id",cardId,"origin","user","before_data",card.toString(),"after_data",values.toString(),"created_at",System.currentTimeMillis()));db().setTransactionSuccessful();}finally{db().endTransaction();}}
}

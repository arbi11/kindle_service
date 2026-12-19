package com.arbi11.quib27;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.*;
import android.os.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ListeningService extends Service {
    static final String START="start",IMPORT="import",RESUME="resume",WAKE="wake",STOP="stop";
    static volatile ListeningService instance;
    private static final String CHANNEL="quib27-listening";private static final int NOTICE=27;
    private final ExecutorService processor=Executors.newSingleThreadExecutor();
    private final AtomicBoolean draining=new AtomicBoolean(false),requested=new AtomicBoolean(false);private final Handler main=new Handler(Looper.getMainLooper());
    private Store store;private QuibApp app;private OpenAI api;private AgentRuntime agent;private PowerManager.WakeLock lock;
    private volatile String meetingId="";private volatile boolean paused=false,importing=false,stopCapture=false,destroyed=false,flushCapture=false;
    private volatile AudioRecord recorder;private Thread capture;
    private AudioManager.AudioRecordingCallback recordingCallback;private volatile boolean silenced;private double silencedAt;
    @Override public void onCreate(){super.onCreate();instance=this;app=(QuibApp)getApplication();store=app.store;api=new OpenAI(app.keys,store);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Meeting listening",NotificationManager.IMPORTANCE_LOW));
        lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"quib27:meeting");lock.setReferenceCounted(false);
    }
    @Override public IBinder onBind(Intent intent){return null;}
    static void command(Context context,String action,String meetingId){Intent i=new Intent(context,ListeningService.class).setAction(action).putExtra("meeting_id",meetingId);context.startForegroundService(i);}
    static boolean busy(){return instance!=null&&(instance.importing||instance.recorder!=null||!instance.meetingId.isEmpty()&&!instance.paused);}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        String action=intent.getAction(),id=intent.getStringExtra("meeting_id");
        if(STOP.equals(action)){
            if(recorder!=null||capture!=null&&capture.isAlive()){stopCapture=true;try{recorder.stop();}catch(Exception ignored){}}
            else{paused=true;if(!meetingId.isEmpty())store.update("sessions",J.obj("status","paused"),"id=?",meetingId);if(!draining.get()&&!importing)finishService();}
            return START_NOT_STICKY;
        }
        try {
            JSONObject session=store.session(id);
            if(!meetingId.isEmpty()&&!meetingId.equals(id)&&!WAKE.equals(action)&&!paused)throw new IllegalArgumentException("Finish or pause the current meeting first.");
            // A question about another meeting must not detach an active decoder.
            if(meetingId.isEmpty()||paused&&!importing)meetingId=id;
            paused=false;
            if(WAKE.equals(action)&&recorder!=null)flushCapture=true;
            int type=ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            if(START.equals(action)||recorder!=null)type|=ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            startForeground(NOTICE,notification(START.equals(action)?"Listening through the microphone":"Preparing your assistant"),type);
            lock.acquire(6*60*60*1000L+60000);
            if(START.equals(action))startCapture(id);
            else if(IMPORT.equals(action)||RESUME.equals(action)&&"import".equals(session.optString("mode"))&&session.optInt("prepared")==0&&!session.optString("original_file").isEmpty())prepareImport(id);
            else if(!WAKE.equals(action))store.update("sessions",J.obj("status","processing","error",""),"id=?",id);
            schedule();
        }catch(Exception e){if(id!=null)store.update("sessions",J.obj("capture_active",0,"status","error","error",app.keys.redact(e)),"id=?",id);finishService();}
        return START_NOT_STICKY;
    }
    private Notification notification(String message){
        Intent open=new Intent(this,MainActivity.class).putExtra("meeting_id",meetingId).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content=PendingIntent.getActivity(this,27,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,28,new Intent(this,ListeningService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(com.arbi11.quib27.R.drawable.ic_quib).setContentTitle(getString(R.string.app_name))
            .setContentText(message).setContentIntent(content).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null,recorder!=null?"Stop listening":"Pause processing",stop).build()).build();
    }
    private void note(String message){main.post(()->{if(!destroyed)getSystemService(NotificationManager.class).notify(NOTICE,notification(message));});}
    private void startCapture(String id)throws Exception {
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)throw new SecurityException("Allow microphone access to start listening.");
        if(capture!=null&&capture.isAlive())throw new IllegalStateException("The microphone is already listening.");
        stopCapture=false;int size=Math.max(8192,AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)*2);
        recorder=new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(size).setPrivacySensitive(true).build();
        if(recorder.getState()!=AudioRecord.STATE_INITIALIZED){recorder.release();recorder=null;throw new IOException("The microphone could not be opened.");}
        recorder.startRecording();store.update("sessions",J.obj("status","listening","capture_active",1,"capture_error",""),"id=?",id);
        silenced=false;recordingCallback=new AudioManager.AudioRecordingCallback(){@Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs){
            AudioRecord audio=recorder;if(audio==null)return;boolean muted=configs.stream().anyMatch(c->c.getClientAudioSessionId()==audio.getAudioSessionId()&&c.isClientSilenced());
            if(muted==silenced)return;silenced=muted;
            if(muted){silencedAt=(System.currentTimeMillis()-store.session(id).optLong("created_at"))/1000.0;store.update("sessions",J.obj("capture_error","Android has silenced the microphone. Check the microphone privacy switch or another recording app."),"id=?",id);note("Microphone silenced by Android");}
            else{captureGap(id);store.update("sessions",J.obj("capture_error",""),"id=?",id);note("Microphone listening resumed");}
        }};getSystemService(AudioManager.class).registerAudioRecordingCallback(recordingCallback,main);
        capture=new Thread(()->{
            Wav.Writer writer=null;String error="";
            try {
                int ordinal=store.one("SELECT coalesce(max(ordinal),0)+1 AS n FROM evidence WHERE meeting_id=?",id).optInt("n");byte[] buffer=new byte[8192];
                while(!stopCapture&&store.session(id).optDouble("duration")<21600) {
                    int n=recorder.read(buffer,0,buffer.length,AudioRecord.READ_BLOCKING);
                    if(n<0){if(stopCapture)break;throw new IOException("Microphone capture was interrupted ("+n+").");}
                    if(n==0)continue;int offset=0;
                    while(offset<n){if(writer==null)writer=new Wav.Writer(store.folder(id),ordinal,16000);int count=(int)Math.min(n-offset,16000*2L*15-writer.bytes);writer.write(buffer,offset,count);offset+=count;
                        if(writer.bytes>=16000*2L*15||flushCapture&&writer.bytes>=16000){flushCapture=false;writer.close();store.addSegment(id,writer.complete,16000,1,writer.bytes);writer=null;ordinal++;schedule();note("Listening · "+J.clock(store.session(id).optDouble("duration")));}}
                }
            }catch(Exception e){if(!stopCapture)error=app.keys.redact(e);}
            finally {
                try{if(writer!=null){writer.close();if(writer.bytes>0)store.addSegment(id,writer.complete,16000,1,writer.bytes);}}catch(Exception e){error=app.keys.redact(e);}
                AudioRecord audio=recorder;recorder=null;if(audio!=null){try{audio.stop();}catch(Exception ignored){}audio.release();}
                if(recordingCallback!=null)getSystemService(AudioManager.class).unregisterAudioRecordingCallback(recordingCallback);
                if(silenced){captureGap(id);silenced=false;}
                store.update("sessions",J.obj("capture_active",0,"status","processing","capture_error",error),"id=?",id);
                main.post(()->{if(!destroyed)startForeground(NOTICE,notification("Finishing the saved discussion"),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);});schedule();
            }
        },"quib27-microphone");capture.start();
    }
    private void captureGap(String id){double end=(System.currentTimeMillis()-store.session(id).optLong("created_at"))/1000.0;String text=store.session(id).optString("capture_note")+" Android silenced the microphone around "+J.clock(silencedAt)+"–"+J.clock(end)+"; audio may be missing.";store.update("sessions",J.obj("capture_note",text.substring(Math.max(0,text.length()-2000))),"id=?",id);}
    private void prepareImport(String id) {
        if(importing)return;importing=true;store.update("sessions",J.obj("status","importing","error",""),"id=?",id);
        app.files.submit(()->{
            try{Wav.decode(store,id,new File(store.session(id).optString("original_file")),new Wav.Progress(){public void segment(){schedule();}public void message(String s){note(s);}});
                store.update("sessions",J.obj("status",paused?"paused":"processing","prepared",1),"id=?",id);
            }catch(Exception e){paused=true;store.update("sessions",J.obj("status","error","error",app.keys.redact(e)),"id=?",id);}
            finally{importing=false;schedule();}
        });
    }
    private void schedule(){requested.set(true);if(destroyed||!draining.compareAndSet(false,true))return;processor.submit(()->{
        boolean retry=false;
        try{do{requested.set(false);drain();}while(requested.get()&&!paused&&!destroyed);}
        catch(Exception e){if(!meetingId.isEmpty()){JSONObject m=store.session(meetingId);store.update("sessions",J.obj("error",app.keys.redact(e),"status",m.optInt("capture_active")==1?"listening":"error"),"id=?",meetingId);note("Audio saved locally · AI needs attention");if(m.optInt("capture_active")==0&&!importing)paused=true;}retry=true;}
        finally{draining.set(false);if(retry&&!destroyed&&!paused)main.postDelayed(this::schedule,15000);else if(requested.get()&&!paused&&!destroyed)schedule();else if(paused&&!importing&&recorder==null)main.post(this::finishService);}
    });}
    private void drain()throws Exception {
        while(!paused&&!destroyed) {
            boolean waitingForAudio=false;
            List<JSONObject> questions=store.rows("SELECT * FROM questions WHERE status='queued' ORDER BY created_at LIMIT 1");
            if(!questions.isEmpty()){
                JSONObject q=questions.get(0);long required=q.optLong("audio_until");String qmid=q.optString("meeting_id");
                long heard=store.one("SELECT coalesce(max(captured_at),0) AS n FROM evidence WHERE meeting_id=? AND transcribed=1",qmid).optLong("n");
                boolean waiting=required>heard&&(store.session(qmid).optInt("capture_active")==1||!store.rows("SELECT id FROM evidence WHERE meeting_id=? AND transcribed=0 LIMIT 1",qmid).isEmpty());
                if(!waiting){answer(q);continue;}waitingForAudio=true;
            }
            String id=meetingId;if(id.isEmpty())return;
            JSONObject meeting=store.session(id);
            List<JSONObject> pending=store.rows("SELECT * FROM evidence WHERE meeting_id=? AND reviewed=0 AND transcribed=1 ORDER BY ordinal LIMIT 2",id);
            if(!pending.isEmpty()&&!waitingForAudio){
                JSONObject latest=pending.get(pending.size()-1);
                if(meeting.optInt("capture_active")==0||latest.optDouble("end")-meeting.optDouble("processed")>=28){
                    if(pending.stream().allMatch(s->s.optString("text").isBlank())){
                        store.update("evidence",J.obj("reviewed",1),"meeting_id=? AND ordinal<=?",id,String.valueOf(latest.optInt("ordinal")));store.update("sessions",J.obj("processed",latest.optDouble("end")),"id=?",id);
                    }else review(id,latest);
                    continue;
                }
            }
            List<JSONObject> todo=store.rows("SELECT * FROM evidence WHERE meeting_id=? AND transcribed=0 ORDER BY ordinal LIMIT 1",id);
            if(!todo.isEmpty()){
                JSONObject segment=todo.get(0),project=store.project(store.session(id).optString("project_id"));
                note("Listening · transcribing through "+J.clock(segment.optDouble("end")));
                String prompt="Transcribe only audible speech. Mark unclear speech rather than inventing it. Context and names: "+project.optString("title")+". "+project.optString("brief");
                List<JSONObject> previous=store.rows("SELECT text FROM evidence WHERE meeting_id=? AND ordinal<? AND transcribed=1 ORDER BY ordinal DESC LIMIT 1",id,String.valueOf(segment.optInt("ordinal")));
                if(!previous.isEmpty()){String p=previous.get(0).optString("text");prompt=prompt.substring(0,Math.min(1100,prompt.length()))+" Previous speech: "+p.substring(Math.max(0,p.length()-300));}
                File audio=new File(segment.optString("file"));double seconds=segment.optDouble("end")-segment.optDouble("start");
                // A sub-100ms tail cannot provide intelligible speech on its own. Keep the
                // original clip locally without sending an invalid near-empty ASR request.
                String transcript=seconds>=.1&&Wav.hasSignal(audio)?api.transcribe(audio,prompt,seconds):"";
                store.update("evidence",J.obj("text",transcript,"transcribed",1),"id=?",segment.optString("id"));store.update("sessions",J.obj("error",""),"id=?",id);continue;
            }
            if(meeting.optInt("capture_active")==0&&!importing){store.update("sessions",J.obj("status","done","error",""),"id=?",id);main.post(this::finishService);}
            return;
        }
    }
    private AgentRuntime engine(){if(agent==null)agent=new AgentRuntime(this,store,api);return agent;}
    private void review(String id,JSONObject segment)throws Exception {
        JSONObject context=store.context(id,segment,"");String model=store.model();
        note("Listening · checking what matters to you");
        for(int attempt=0;attempt<2;attempt++){
            JSONObject result=J.obj();
            try{result=engine().invoke("meeting_review",context,"",model);store.apply(id,segment,context,result,model);return;}
            catch(Exception e){String message=app.keys.redact(e);store.receipt(id,segment.optString("id"),model,result,false,message);if(attempt==1||paused||destroyed)throw e;J.put(context,"validation_feedback","The proposal was rejected: "+message+". Use valid fields, existing IDs and exact source quotes.");}
        }
    }
    private void answer(JSONObject question) {
        String qid=question.optString("id"),id=question.optString("meeting_id"),model=store.model();List<JSONObject> anchors;
        if(question.optLong("audio_until")>0)anchors=store.rows("SELECT * FROM evidence WHERE meeting_id=? AND transcribed=1 AND captured_at>=? ORDER BY ordinal LIMIT 1",id,String.valueOf(question.optLong("audio_until")));
        else anchors=store.rows("SELECT * FROM evidence WHERE meeting_id=? AND transcribed=1 AND end<=? ORDER BY ordinal DESC LIMIT 1",id,String.valueOf(question.optDouble("elapsed")+.001));
        if(anchors.isEmpty()&&question.optLong("audio_until")>0)anchors=store.rows("SELECT * FROM evidence WHERE meeting_id=? AND transcribed=1 ORDER BY ordinal DESC LIMIT 1",id);
        JSONObject anchor=anchors.isEmpty()?J.obj("id","","ordinal",0,"end",0):anchors.get(0),context=store.context(id,anchor,question.optString("question"));
        JSONArray cards=new JSONArray();for(JSONObject c:J.list(context.optJSONArray("cards"))){List<JSONObject> saved=store.rows("SELECT updated_at FROM cards WHERE id=?",c.optString("id"));if(!saved.isEmpty()&&saved.get(0).optLong("updated_at")<=question.optLong("created_at"))cards.put(c);}
        List<JSONObject> history=store.rows("SELECT question,answer FROM questions WHERE meeting_id=? AND status='done' AND created_at<? ORDER BY created_at DESC LIMIT 6",id,String.valueOf(question.optLong("created_at")));Collections.reverse(history);
        J.put(context,"cards",cards);J.put(context,"archived_subject_keys",new JSONArray());J.put(context,"chat_history",J.array(history));
        store.update("questions",J.obj("status","thinking","error","","elapsed",context.optDouble("elapsed_seconds")),"id=?",qid);note("Thinking about your question");
        for(int attempt=0;attempt<2;attempt++){
            JSONObject result=J.obj();
            try {
                result=engine().invoke("meeting_question",context,question.optString("question"),model);JSONObject answer=EvidenceRules.answer(result,store.evidenceMap(context));
                store.update("questions",J.obj("status","done","answer",answer.optString("text"),"citations",answer.optJSONArray("citations").toString(),"error",""),"id=?",qid);store.receipt(id,qid,model,result,true,"");return;
            }catch(Exception e){String message=app.keys.redact(e);store.receipt(id,qid,model,result,false,message);
                if(attempt==1||paused||destroyed){store.update("questions",J.obj("status","error","error",message),"id=?",qid);return;}J.put(context,"validation_feedback","The answer was rejected: "+message+". Correct it using supplied evidence.");}
        }
    }
    private void finishService(){if(destroyed||recorder!=null||importing)return;
        if(!paused&&(!store.rows("SELECT id FROM questions WHERE status='queued' LIMIT 1").isEmpty()||!meetingId.isEmpty()&&!store.rows("SELECT id FROM evidence WHERE meeting_id=? AND reviewed=0 LIMIT 1",meetingId).isEmpty())){schedule();return;}
        if(lock.isHeld())lock.release();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    @Override public void onTimeout(int startId,int type){stopCapture=true;paused=true;try{if(recorder!=null)recorder.stop();}catch(Exception ignored){}if(!meetingId.isEmpty())store.update("sessions",J.obj("error","Android stopped this long-running session. Resume saved audio from the app."),"id=?",meetingId);stopSelf();}
    @Override public void onDestroy(){destroyed=true;instance=null;stopCapture=true;try{if(recorder!=null)recorder.stop();}catch(Exception ignored){}processor.shutdownNow();if(agent!=null)agent.close();if(lock.isHeld())lock.release();super.onDestroy();}
}

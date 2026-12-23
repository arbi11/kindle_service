package com.arbi11.quib27;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.*;
import android.os.*;
import org.json.*;
import java.io.*;
import java.util.*;
import com.arbi11.quib27.MeetingLanes.Lane;

public final class ListeningService extends Service {
    static final String START="start",IMPORT="import",RESUME="resume",WAKE="wake",SEARCH="search",STOP="stop";
    static volatile ListeningService instance;
    private static final String CHANNEL="quib27-listening";private static final int NOTICE=27;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final MeetingLanes lanes=new MeetingLanes(new MeetingLanes.Tasks(){
        @Override public boolean step(Lane lane)throws Exception{
            if(destroyed||retries.blocked(lane))return false;
            if(lane==Lane.DISCUSSION)return answerNext();
            if(!processAudio||paused)return false;
            String id=meetingId;
            if(lane==Lane.REVIEW)return reviewNext(id);
            if(lane==Lane.BACKFILL&&retries.blocked(Lane.TRANSCRIBE))return false;
            return transcribeNext(id,lane==Lane.BACKFILL);
        }
        @Override public void failed(Lane lane,Exception problem){
            laneFailed(lane==Lane.BACKFILL?Lane.TRANSCRIBE:lane,problem);
        }
        @Override public void idle(){main.post(ListeningService.this::finishService);}
    });
    private final RetryPolicy retries=new RetryPolicy();
    private final Runnable backfillWake=this::schedule;
    private final java.util.concurrent.atomic.AtomicInteger consecutiveFailures=new java.util.concurrent.atomic.AtomicInteger();
    private Store store;private QuibApp app;private OpenAI api;private AgentRuntime reviewAgent,discussionAgent;private PowerManager.WakeLock lock;
    private volatile boolean processAudio,capturing;
    private volatile String meetingId="";private volatile boolean paused=false,importing=false,stopCapture=false,destroyed=false,flushCapture=false;
    private volatile AudioRecord recorder;private Thread capture;
    private AudioManager.AudioRecordingCallback recordingCallback;private volatile boolean silenced;private double silencedAt;
    private static final String LOW_INPUT="Very low input for 30s. Check your mic or audio source.";
    @Override public void onCreate(){super.onCreate();instance=this;app=(QuibApp)getApplication();store=app.store;api=new OpenAI(app.keys,store);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Meeting listening",NotificationManager.IMPORTANCE_LOW));
        lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"quib27:meeting");lock.setReferenceCounted(false);
    }
    @Override public IBinder onBind(Intent intent){return null;}
    static void command(Context context,String action,String meetingId){Intent i=new Intent(context,ListeningService.class).setAction(action).putExtra("meeting_id",meetingId);context.startForegroundService(i);}
    static Intent stopIntent(Context context,String id,boolean capture){
        // PendingIntent identity ignores extras. A delayed action must stay
        // bound to the recording and operation the user actually saw.
        return new Intent(context,ListeningService.class).setAction(STOP)
            .setIdentifier(STOP+":"+id+":"+capture)
            .putExtra("meeting_id",id).putExtra("capture",capture);
    }
    static boolean busy(){
        ListeningService service=instance;
        return service!=null&&(service.importing||service.capturing||service.lanes.busy()||
            !service.meetingId.isEmpty()&&!service.paused);
    }
    // Called from the native query worker, never from the capture thread. A
    // saved meeting can have an active discussion while a different one records.
    static void assistantChanged(String id){
        ListeningService service=instance;
        if(service==null||service.destroyed||service.api==null)return;
        service.main.post(()->{
            if(service.destroyed)return;
            if(service.processAudio&&id.equals(service.meetingId)){
                service.retries.clearReview();
                service.refreshError(id);
            }
            service.schedule();
        });
        service.api.cancelStaleAssistant(id);
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        String action=intent.getAction(),id=intent.getStringExtra("meeting_id");
        if(STOP.equals(action)){
            if(meetingId.isEmpty()){stopSelf(startId);return START_NOT_STICKY;}
            if(!meetingId.equals(id)||!processAudio)return START_NOT_STICKY;
            if(intent.getBooleanExtra("capture",false)){
                // Repeating Stop while the final clip commits must never pause
                // analysis, or stop a subsequent recording in another project.
                if(capturing&&!stopCapture){
                    stopCapture=true;
                    AudioRecord audio=recorder;
                    if(audio!=null)try{audio.stop();}catch(IllegalStateException ignored){}
                }
            }else if(!capturing&&!paused){
                paused=true;
                store.update("sessions",J.obj("status","paused","error",""),"id=? AND status IN ('processing','importing')",meetingId);
                schedule();
            }
            return START_NOT_STICKY;
        }
        boolean asking=WAKE.equals(action)||SEARCH.equals(action);
        try {
            JSONObject session=store.session(id);
            if(!asking&&!meetingId.isEmpty()&&!meetingId.equals(id)&&busy())
                throw new IllegalArgumentException("Finish or pause the current meeting first.");
            if(!asking){
                meetingId=id;paused=false;processAudio=true;retries.reset();
                consecutiveFailures.set(0);
                ClipQueue.resume(store,id);
                scheduleBackfill();
            }else{
                // Questions about other saved meetings must not hijack a recording
                // or unintentionally mark a pending import as analysed.
                if(meetingId.isEmpty())meetingId=id;
                retries.clearDiscussion();
                if(WAKE.equals(action)&&session.optInt("assistant_enabled")==1&&id.equals(meetingId)&&recorder!=null){
                    flushCapture=true;
                    // A pending speech upload must not block a file question indefinitely.
                    main.postDelayed(()->{if(id.equals(meetingId))schedule();},4500);
                }
            }
            int type=ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            if(START.equals(action)||recorder!=null)type|=ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            startForeground(NOTICE,notification(START.equals(action)?"Listening through the microphone":
                asking?"Preparing your assistant":"Processing the recording",START.equals(action)||capturing),type);
            lock.acquire(6*60*60*1000L+60000);
            if(RESUME.equals(action)&&!capturing&&session.optInt("capture_active")==0){
                try{Wav.recover(store,id);}catch(Exception failure){throw new IOException(Store.UNSAVED_TAIL);}
            }
            if(START.equals(action))startCapture(id);
            else if(IMPORT.equals(action)||RESUME.equals(action)&&"import".equals(session.optString("mode"))&&session.optInt("prepared")==0&&!session.optString("original_file").isEmpty())prepareImport(id);
            else if(!asking)store.update("sessions",J.obj("status","processing","error",""),"id=?",id);
            schedule();
        }catch(Exception e){
            if(START.equals(action)&&!capturing&&recorder!=null){
                recorder.release();recorder=null;
                if(recordingCallback!=null)try{getSystemService(AudioManager.class).unregisterAudioRecordingCallback(recordingCallback);}catch(IllegalArgumentException ignored){}
            }
            if(id!=null){
                if(asking){
                    for(JSONObject pending:store.rows("SELECT id FROM questions WHERE meeting_id=? AND status='queued'",id))
                        store.questionError(pending.optString("id"),app.keys.redact(e));
                }
                else{
                    if(id.equals(meetingId))paused=true;
                    // Preserve attachments and the Start button if the recorder never opened.
                    String status=START.equals(action)&&!capturing&&store.session(id).optDouble("duration")==0?"draft":"error";
                    store.update("sessions",J.obj("capture_active",0,"status",status,"error",app.keys.redact(e)),"id=?",id);
                }
            }
            finishService();
        }
        return START_NOT_STICKY;
    }
    private Notification notification(String message){return notification(message,capturing);}
    private Notification notification(String message,boolean recording){
        Intent open=new Intent(this,MainActivity.class).setIdentifier("meeting:"+meetingId).putExtra("meeting_id",meetingId).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content=PendingIntent.getActivity(this,27,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder=new Notification.Builder(this,CHANNEL).setSmallIcon(com.arbi11.quib27.R.drawable.ic_quib).setContentTitle(getString(R.string.app_name))
            .setContentText(message).setContentIntent(content).setOngoing(true).setOnlyAlertOnce(true);
        if(processAudio){
            PendingIntent stop=PendingIntent.getService(this,28,stopIntent(this,meetingId,recording),PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null,recording?"Stop listening":"Pause processing",stop).build());
        }
        return builder.build();
    }
    private void note(String message){main.post(()->{if(!destroyed)getSystemService(NotificationManager.class).notify(NOTICE,notification(message));});}
    private void startCapture(String id)throws Exception {
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)throw new SecurityException("Allow microphone access to start listening.");
        if(capture!=null&&capture.isAlive())throw new IllegalStateException("The microphone is already listening.");
        stopCapture=false;flushCapture=false;
        int size=Math.max(8192,AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)*2);
        recorder=new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(size).setPrivacySensitive(true).build();
        if(recorder.getState()!=AudioRecord.STATE_INITIALIZED){recorder.release();recorder=null;throw new IOException("The microphone could not be opened.");}
        recorder.startRecording();
        if(recorder.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("The microphone did not start recording.");
        store.update("sessions",J.obj("status","listening","capture_active",1,"capture_error","","error",""),"id=?",id);
        silenced=false;recordingCallback=new AudioManager.AudioRecordingCallback(){@Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs){
            AudioRecord audio=recorder;if(audio==null)return;boolean muted=configs.stream().anyMatch(c->c.getClientAudioSessionId()==audio.getAudioSessionId()&&c.isClientSilenced());
            if(muted==silenced)return;silenced=muted;
            if(muted){silencedAt=(System.currentTimeMillis()-store.session(id).optLong("created_at"))/1000.0;store.update("sessions",J.obj("capture_error","Android has silenced the microphone. Check the microphone privacy switch or another recording app."),"id=?",id);note("Microphone silenced by Android");}
            else{captureGap(id);store.update("sessions",J.obj("capture_error",""),"id=?",id);note("Microphone listening resumed");}
        }};getSystemService(AudioManager.class).registerAudioRecordingCallback(recordingCallback,main);
        capture=new Thread(()->{
            Wav.Writer writer=null;String error="";
            PcmActivity.Meter meter=new PcmActivity.Meter(16000);
            PcmActivity.Watch watch=new PcmActivity.Watch();
            try {
                int ordinal=store.one("SELECT coalesce(max(ordinal),0)+1 AS n FROM evidence WHERE meeting_id=?",id).optInt("n");byte[] buffer=new byte[8192];
                while(!stopCapture&&store.session(id).optDouble("duration")<21600) {
                    int n=recorder.read(buffer,0,buffer.length,AudioRecord.READ_BLOCKING);
                    if(n<0){if(stopCapture)break;throw new IOException("Microphone capture was interrupted ("+n+").");}
                    if(n==0)continue;int offset=0;
                    while(offset<n){
                        if(writer==null)writer=new Wav.Writer(store.folder(id),ordinal,16000);
                        int count=(int)Math.min(n-offset,16000*2L*15-writer.bytes);
                        writer.write(buffer,offset,count);
                        meter.add(buffer,offset,count);
                        offset+=count;
                        if(writer.bytes>=16000*2L*15||flushCapture&&writer.bytes>=16000){
                            flushCapture=false;writer.save(store,id);
                            int saved=(int)writer.bytes;
                            writer=null;ordinal++;
                            if(watch.changed(meter.level(),saved))lowInput(id,watch.warning());
                            meter=new PcmActivity.Meter(16000);
                            schedule();
                            note(watch.warning()?LOW_INPUT:"Listening · "+J.clock(store.session(id).optDouble("duration")));
                        }
                    }
                }
            }catch(Exception e){if(!stopCapture)error=app.keys.redact(e);}
            finally {
                boolean unsaved=false;
                try{
                    if(writer!=null)writer.save(store,id);
                }catch(Exception failure){
                    // The file may already be durable even when SQLite could
                    // not commit the matching evidence row. Retry just the tail.
                    try{Wav.recover(store,id);}catch(Exception retry){unsaved=true;paused=true;}
                }
                AudioRecord audio=recorder;recorder=null;if(audio!=null){try{audio.stop();}catch(Exception ignored){}audio.release();}
                if(recordingCallback!=null)try{getSystemService(AudioManager.class).unregisterAudioRecordingCallback(recordingCallback);}catch(IllegalArgumentException ignored){}
                if(silenced){captureGap(id);silenced=false;}
                if(watch.warning())lowInput(id,false);
                JSONObject state=J.obj("capture_active",0,"status",destroyed||paused?"interrupted":"processing","capture_error",error);
                if(unsaved)J.put(state,"error",Store.UNSAVED_TAIL);
                store.update("sessions",state,"id=?",id);
                main.post(()->{
                    capturing=false;
                    if(destroyed)return;
                    if(!paused){
                        try{startForeground(NOTICE,notification("Finishing the recording"),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);}
                        catch(RuntimeException failure){
                            paused=true;
                            store.update("sessions",J.obj("status","interrupted","error","Android paused processing. Tap Analyse to resume."),"id=?",id);
                        }
                    }
                    schedule();
                });
            }
        },"quib27-microphone");capture.start();capturing=true;
    }
    private void lowInput(String id,boolean low){
        // Do not overwrite Android's stronger microphone privacy alerts.
        main.post(()->{
            if(destroyed||!meetingId.equals(id))return;
            JSONObject meeting=store.session(id);
            String text=meeting.optString("capture_note").replace(LOW_INPUT,"").strip();
            if(low&&!silenced&&meeting.optInt("capture_active")==1)text=(text+" "+LOW_INPUT).strip();
            store.update("sessions",J.obj("capture_note",text),"id=?",id);
        });
    }
    private void captureGap(String id){double end=(System.currentTimeMillis()-store.session(id).optLong("created_at"))/1000.0;String text=store.session(id).optString("capture_note")+" Android silenced the microphone around "+J.clock(silencedAt)+"–"+J.clock(end)+"; audio may be missing.";store.update("sessions",J.obj("capture_note",text.substring(Math.max(0,text.length()-2000))),"id=?",id);}
    private void prepareImport(String id) {
        if(importing)return;importing=true;store.update("sessions",J.obj("status","importing","error",""),"id=?",id);
        app.files.submit(()->{
            try{Wav.decode(store,id,new File(store.session(id).optString("original_file")),new Wav.Progress(){public void segment(){schedule();}public void message(String s){note(s);}});
                store.update("sessions",J.obj("status",paused?"paused":"processing","prepared",1),"id=?",id);
            }catch(Exception e){paused=true;store.update("sessions",J.obj("status","error","error",app.keys.redact(e)),"id=?",id);}
            finally{main.post(()->{importing=false;schedule();});}
        });
    }
    private void schedule(){if(!destroyed)lanes.wake();}

    private void refreshError(String id){
        // Serialize updates on the main thread so retrying one lane does not
        // erase an outstanding failure in the other.
        if(processAudio)store.update("sessions",J.obj("error",retries.status()),"id=? AND status IN ('processing','listening','importing')",id);
    }

    private void laneFailed(Lane lane,Exception problem){
        String id=meetingId;
        RetryPolicy.Failure failure=retries.failed(lane,problem,app.keys.redact(problem),capturing||importing);
        main.post(()->{
            if(destroyed||paused||!id.equals(meetingId)||!retries.current(lane,failure))return;
            refreshError(id);
            note(failure.delaySeconds()>0?(lane==Lane.TRANSCRIBE?"Retrying transcription":"Reconnecting to the assistant"):"Meeting processing needs attention");
            if(failure.delaySeconds()>0)main.postDelayed(()->{
                if(!destroyed&&!paused&&id.equals(meetingId)&&retries.retry(lane,failure,capturing||importing)){
                    refreshError(id);
                    schedule();
                }
            },failure.delaySeconds()*1000L);
            else if(lane==Lane.TRANSCRIBE)schedule(); // release questions waiting for failed audio
        });
    }

    // One timer per meeting. All retry state lives in SQLite, never in timer closures.
    private boolean scheduleBackfill(){
        main.removeCallbacks(backfillWake);
        if(destroyed||paused||!processAudio||retries.blocked(Lane.TRANSCRIBE))return false;
        JSONObject queue=ClipQueue.pending(store,meetingId);
        if(queue.optInt("n")==0)return false;
        long delay=Math.max(1,Math.min(30000,queue.optLong("next")-System.currentTimeMillis()));
        main.postDelayed(backfillWake,delay);
        return true;
    }

    private boolean transcribeNext(String id,boolean backfill)throws Exception{
        JSONObject segment=ClipQueue.next(store,id,backfill);
        if(segment==null){
            if(backfill)main.post(this::scheduleBackfill);
            return false;
        }
        JSONObject project=store.project(store.session(id).optString("project_id"));
        note((backfill?"Retrying saved audio · ":"Listening · transcribing through ")+J.clock(segment.optDouble("end")));
        String prompt=Recognition.prompt(project.optString("brief"));
        File audio=new File(segment.optString("file"));
        double seconds=segment.optDouble("end")-segment.optDouble("start");
        String transcript="",reason;
        int leadMs=0;
        try{
            if(seconds<.09999999)reason="short";
            else{
                PcmActivity.Level level=PcmActivity.measure(audio);
                if(level==PcmActivity.Level.SILENT)reason="signal";
                else{
                    // Never upload marked, unrecognised or corrected material as
                    // context. Only the immediately preceding original may overlap.
                    List<JSONObject> rows=level!=PcmActivity.Level.CLEAR?List.of():store.rows(
                        "SELECT e.file,e.text FROM evidence e LEFT JOIN clip_flags g ON e.id=g.evidence_id "+
                        "WHERE e.meeting_id=? AND e.ordinal=? AND e.transcribed=1 AND length(e.text)>0 "+
                        "AND coalesce(g.mark,'')='' AND NOT EXISTS(SELECT 1 FROM clip_fixes WHERE evidence_id=e.id)",
                        id,String.valueOf(segment.optInt("ordinal")-1));
                    JSONObject previous=rows.isEmpty()?null:rows.get(0);
                    try(ClipBoundary clip=ClipBoundary.prepare(getCacheDir(),audio,seconds,
                        previous==null?null:new File(previous.optString("file")))){
                        leadMs=clip.leadMs;
                        transcript=api.transcribe(id,clip.file,prompt,clip.seconds);
                        reason=Recognition.reason(transcript,prompt,level);
                        if(leadMs>0&&reason.equals("speech")){
                            ClipBoundary.Match overlap=ClipBoundary.match(previous.optString("text"),transcript);
                            if(overlap.echoOnly())reason="echo";
                            else transcript=overlap.text();
                        }
                    }
                    consecutiveFailures.set(0);
                    if(reason.equals("empty"))reason=Recognition.blankReason(PcmActivity.blankActivity(audio));
                }
            }
        }catch(Exception problem){
            if(destroyed||!meetingId.equals(id))return false;
            String safe=app.keys.redact(problem);
            int delay=audio.isFile()&&audio.length()>44?
                RetryPolicy.clipDelay(problem,safe,segment.optInt("failures"),capturing):-1;
            // A sustained outage should not spend the full retry budget on
            // every queued clip. Leave the rest for an explicit Analyse.
            boolean outage=delay>=0&&consecutiveFailures.incrementAndGet()>=8;
            ClipQueue.failure(store,segment,outage?-1:delay,RetryPolicy.category(problem,safe),leadMs);
            if(outage)throw new IOException("Automatic retries paused after repeated connection failures. Saved audio is available.");
            if(delay<0)throw problem;
            if(delay>0){
                main.post(this::scheduleBackfill);
                note("Audio saved locally · Retry scheduled");
            }else note("Audio saved locally · Review transcript gaps");
            return true;
        }
        if(destroyed||!meetingId.equals(id))return false;
        TranscriptStore.record(store,segment.optString("id"),transcript,reason,leadMs);
        retries.transcribed();
        return true;
    }

    private boolean reviewNext(String id)throws Exception{
        long epoch=store.assistantEpoch(id);
        if(epoch<0)return false;
        List<JSONObject> pending=store.rows("SELECT id,ordinal,start,end,text,transcribed FROM current_evidence "+
            "WHERE meeting_id=? AND reviewed=0 ORDER BY ordinal LIMIT "+ReviewWindow.LIMIT,id);
        if(pending.isEmpty()&&!capturing){
            // A full pass may have become primary while initial processing
            // was paused. Finish the original queue without reviewing the
            // superseded wording or inventing a mapping to the new timeline.
            store.db().execSQL("UPDATE evidence SET reviewed=1 WHERE meeting_id=? AND transcribed=1 AND reviewed=0 AND "+
                "EXISTS (SELECT 1 FROM transcript_state s WHERE s.meeting_id=evidence.meeting_id "+
                "AND s.active NOT IN ('original','corrected'))",new Object[]{id});
        }
        ReviewWindow batch=ReviewWindow.next(pending,capturing);
        if(batch==null)return false;
        JSONObject latest=batch.last();
        if(batch.silent()){
            store.update("evidence",J.obj("reviewed",1),"meeting_id=? AND ordinal<=?",id,String.valueOf(latest.optInt("ordinal")));
            store.update("sessions",J.obj("processed",latest.optDouble("end")),"id=?",id);
        }else review(id,latest,epoch);
        return true;
    }

    private boolean answerNext(){
        JSONObject q;
        long epoch;
        synchronized(store){
            List<JSONObject> questions=store.queuedQuestions();
            if(questions.isEmpty())return false;
            q=questions.get(0);
            epoch=store.assistantEpoch(q.optString("meeting_id"));
        }
        String id=q.optString("meeting_id"),qid=q.optString("id");
        long required=q.optLong("audio_until");
        try{
            if(required>0&&id.equals(meetingId)&&processAudio&&!paused&&!retries.transcriptionStopped()){
                // Allow the deliberate capture flush to arrive first. A deferred
                // interval is represented in coverage rather than waiting for it.
                List<JSONObject> first=store.rows("SELECT e.transcribed,r.next_retry_at FROM evidence e "+
                    "LEFT JOIN clip_retries r ON r.evidence_id=e.id WHERE e.meeting_id=? AND e.captured_at>=? "+
                    "ORDER BY e.ordinal LIMIT 1",id,String.valueOf(required));
                boolean waiting=first.isEmpty()?capturing:first.get(0).optInt("transcribed")==0&&first.get(0).isNull("next_retry_at");
                if(waiting&&System.currentTimeMillis()-required<4000)return false;
            }
            // An activity may cancel a queued request before the worker starts.
            // Claim it exactly once before any network call (including search).
            ContentValues claim=new ContentValues();
            claim.put("status","thinking");claim.put("error","");
            synchronized(store){
                if(!store.assistantActive(id,epoch)||
                    store.db().update("questions",claim,"id=? AND status='queued'",new String[]{qid})!=1)return true;
            }
            answer(q,epoch);
        }catch(Exception e){
            synchronized(store){
                if(store.assistantActive(id,epoch))store.questionError(qid,RetryPolicy.discussion(e,app.keys.redact(e)));
            }
        }
        return true;
    }

    private synchronized AgentRuntime engine(boolean review){
        if(destroyed)throw new IllegalStateException("Meeting stopped.");
        if(review){
            if(reviewAgent==null)reviewAgent=new AgentRuntime(this,store,api);
            return reviewAgent;
        }
        if(discussionAgent==null)discussionAgent=new AgentRuntime(this,store,api);
        return discussionAgent;
    }
    private void review(String id,JSONObject segment,long epoch)throws Exception {
        Store.Prompt prompt=store.context(id,segment,null);
        if(prompt.assistantEpoch()!=epoch||!store.assistantActive(id,epoch))return;
        JSONObject context=prompt.payload();
        ClipQueue.attach(store,id,context,"");
        // A review that arrived late because of a queued gap should update
        // memory without surfacing yesterday's question, even just after Stop.
        if(!store.rows("SELECT 1 FROM evidence e JOIN clip_attempts a ON a.evidence_id=e.id "+
                "JOIN sessions m ON e.meeting_id=m.id WHERE m.id=? AND m.mode!='import' AND e.reviewed=0 "+
                "AND e.ordinal<=? AND a.outcome='retrying' LIMIT 1",id,String.valueOf(segment.optInt("ordinal"))).isEmpty())
            J.put(context,"audio_backfill",true);
        AssistantSettings.Choice choice=store.assistant().suggestions();
        String model=choice.model();
        note("Listening · checking what matters to you");
        for(int attempt=0;attempt<2;attempt++){
            JSONObject result=J.obj();
            try{result=engine(true).invoke("meeting_review",prompt,"",choice);store.apply(id,segment,prompt,result,model);return;}
            catch(Exception e){
                if(!store.stillAllowed(prompt))return;
                String message=app.keys.redact(e);
                store.receipt(id,segment.optString("id"),model,result,false,message);
                // Only a rejected proposal needs model feedback. A transport
                // failure goes through the lane’s backoff, never into a prompt.
                if(attempt==1||paused||destroyed||!(e instanceof IllegalArgumentException))throw e;
                J.put(context,"validation_feedback","The proposal was rejected: "+message+". Use valid fields, existing IDs and exact source quotes.");
            }
        }
    }
    private void answer(JSONObject question,long epoch)throws Exception {
        AssistantSettings.Choice choice=store.assistant().discussion();
        // Only retries of pre-0.2.9 standalone searches use the old path.
        if(question.optInt("web_search")==1){retryLegacySearch(question,choice,epoch);return;}
        String qid=question.optString("id"),id=question.optString("meeting_id");List<JSONObject> anchors;
        if(question.optLong("audio_until")>0)anchors=store.rows("SELECT * FROM current_evidence WHERE meeting_id=? AND captured_at>=? ORDER BY ordinal LIMIT 1",id,String.valueOf(question.optLong("audio_until")));
        else anchors=store.rows("SELECT * FROM current_evidence WHERE meeting_id=? AND end<=? ORDER BY ordinal DESC LIMIT 1",id,String.valueOf(question.optDouble("elapsed")+.001));
        if(anchors.isEmpty()&&question.optLong("audio_until")>0)anchors=store.rows("SELECT * FROM current_evidence WHERE meeting_id=? ORDER BY ordinal DESC LIMIT 1",id);
        JSONObject anchor=anchors.isEmpty()?J.obj("id","","ordinal",0,"end",0):anchors.get(0);
        Store.Prompt prompt=store.context(id,anchor,question);
        if(prompt.assistantEpoch()!=epoch||!store.assistantActive(id,epoch))return;
        JSONObject context=prompt.payload();
        ClipQueue.attach(store,id,context,qid);
        JSONArray cards=new JSONArray();for(JSONObject c:J.list(context.optJSONArray("cards"))){List<JSONObject> saved=store.rows("SELECT updated_at FROM cards WHERE id=?",c.optString("id"));if(!saved.isEmpty()&&saved.get(0).optLong("updated_at")<=question.optLong("created_at"))cards.put(c);}
        J.put(context,"cards",cards);J.put(context,"archived_subject_keys",new JSONArray());
        synchronized(store){
            if(!store.assistantActive(id,epoch))return;
            store.update("questions",J.obj("elapsed",context.optDouble("elapsed_seconds")),"id=? AND status='thinking'",qid);
        }
        boolean permission=question.optInt("web_allowed")==1&&store.canResearch(qid,id);
        if(question.optInt("web_approved")==1){
            String query=QuestionWeb.approvedQuery(question,permission);
            note("Checking web sources");
            if(!store.stillAllowed(prompt))throw new IllegalStateException("File access changed. Ask again to search.");
            JSONObject lookup=WebResearch.search(api,id,epoch,choice,query);
            if(!store.assistantActive(id,epoch))return;
            JSONObject combined=null;
            try{
                // Synthesis runs through the ordinary discussion agent, without a
                // search tool. No meeting data enters the public lookup.
                J.put(context,"web_result",QuestionWeb.forDiscussion(lookup,query));
                combined=discuss(question,prompt,choice,false);
            }catch(Exception failure){
                if(destroyed)throw failure;
                // Keep the cited public answer if the synthesis call fails.
            }
            synchronized(store){
                if(store.assistantActive(id,epoch))store.update("questions",QuestionWeb.completed(lookup,combined),
                    "id=? AND status='thinking' AND web_approved=1",qid);
            }
            return;
        }
        note("Thinking about your question");
        if(permission)J.put(context,"web_allowed",true);
        JSONObject answer=discuss(question,prompt,choice,permission);
        synchronized(store){
            if(store.assistantActive(id,epoch))store.proposedAnswer(qid,id,answer);
        }
    }
    private JSONObject discuss(JSONObject question,Store.Prompt prompt,AssistantSettings.Choice choice,boolean permission)throws Exception {
        JSONObject context=prompt.payload();
        String id=question.optString("meeting_id"),qid=question.optString("id");
        for(int attempt=0;;attempt++){
            JSONObject result=J.obj();
            try{
                result=engine(false).invoke("meeting_question",prompt,question.optString("question"),choice);
                if(!store.stillAllowed(prompt))throw new IllegalStateException("Meeting context changed. Ask again with the new settings.");
                JSONObject answer=EvidenceRules.answer(result,store.evidenceMap(context),permission);
                store.receipt(id,qid,choice.model(),result,true,"");
                return answer;
            }catch(Exception e){
                String message=app.keys.redact(e);
                store.receipt(id,qid,choice.model(),result,false,message);
                if(attempt>0||paused||destroyed||context.has("web_result")||!(e instanceof IllegalArgumentException)||!store.stillAllowed(prompt))throw e;
                J.put(context,"validation_feedback","The answer was rejected: "+message+". Correct it using supplied evidence.");
            }
        }
    }
    private void retryLegacySearch(JSONObject question,AssistantSettings.Choice choice,long epoch)throws Exception{
        String mid=question.getString("meeting_id");
        store.requireWeb(mid);
        note("Checking web sources");
        JSONObject answer=WebResearch.search(api,mid,epoch,choice,question.getString("question"));
        synchronized(store){
            if(store.assistantActive(mid,epoch))store.update("questions",J.obj("status","done","answer",answer.getString("text"),
                "citations",answer.getJSONArray("links").toString(),"error",""),
                "id=? AND web_search=1 AND status='thinking'",question.getString("id"));
        }
    }
    // Only the main thread transitions into idle, after the producer has handed
    // over its last clip and every admitted worker has relinquished its lane.
    private void finishService(){
        if(destroyed||capturing||importing||lanes.busy())return;
        if(processAudio&&!paused){
            // A scheduled retry outlives recording and the current worker.
            if(retries.waitingForTranscript()||scheduleBackfill())return;
            if(store.assistantEpoch(meetingId)<0)retries.clearReview();
            boolean pending=!store.rows("SELECT id FROM evidence WHERE meeting_id=? AND (transcribed=0 OR reviewed=0) LIMIT 1",meetingId).isEmpty();
            String message=retries.finish(pending);
            store.update("sessions",J.obj("status",message.isEmpty()?"done":"error","error",message),"id=?",meetingId);
        }
        if(lock.isHeld())lock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onTimeout(int startId,int type){stopCapture=true;paused=true;try{if(recorder!=null)recorder.stop();}catch(Exception ignored){}if(processAudio)store.update("sessions",J.obj("status","interrupted","error","Android stopped this long-running session. Resume saved audio from the app."),"id=?",meetingId);stopSelf();}
    @Override public void onDestroy(){
        destroyed=true;instance=null;stopCapture=true;paused=true;main.removeCallbacks(backfillWake);
        try{if(recorder!=null)recorder.stop();}catch(Exception ignored){}
        lanes.close();
        if(processAudio)store.update("sessions",J.obj("status","interrupted","error","Processing stopped. Tap Analyse to continue."),
            "id=? AND capture_active=0 AND status IN ('processing','importing')",meetingId);
        synchronized(this){if(reviewAgent!=null)reviewAgent.close();if(discussionAgent!=null)discussionAgent.close();}
        if(lock.isHeld())lock.release();
        app.drive.changed();
        super.onDestroy();
    }
}

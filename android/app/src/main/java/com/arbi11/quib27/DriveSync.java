package com.arbi11.quib27;

import android.content.Context;
import android.os.SystemClock;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import org.json.JSONObject;

/** One upload lane, independent of recording, inference, imports and UI queries. */
final class DriveSync {
    private final QuibApp app;
    private final Store store;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean posted=new AtomicBoolean();
    private final AtomicLong epoch=new AtomicLong();
    private volatile String issue="";
    private volatile boolean paused;
    private String labelZone="";
    private int failures;
    private long retryAt;

    DriveSync(QuibApp app){this.app=app;store=app.store;}
    private DriveMirror mirror(){return new DriveMirror(store,DriveAuth.account(app),DriveAuth.root(app));}
    static void connected(Context c){((QuibApp)c.getApplicationContext()).drive.refresh(true);}
    void resume(){
        labelZone=labelSettings();
        refresh(false);
    }
    private String labelSettings(){
        return java.util.Locale.getDefault().toLanguageTag()+"/"+java.time.ZoneId.systemDefault();
    }
    void checkLabels(){
        if(DriveAuth.connected(app)&&!labelSettings().equals(labelZone))resume();
    }

    void refresh(boolean force){
        app.codex.refresh(force);
        if(!DriveAuth.connected(app))return;
        long ticket=epoch.get();
        worker.execute(()->{
            if(ticket!=epoch.get()||!DriveAuth.connected(app))return;
            if(force){paused=false;issue="";retryAt=0;failures=0;}
            try{
                String scan=DriveAuth.scan(app);
                mirror().enroll(force||!scan.isEmpty());
                if(ticket==epoch.get())DriveAuth.enrolled(app,scan);
                changed();
            }catch(RuntimeException unavailable){
                issue="Couldn’t queue the library. Try Sync now.";
            }
        });
    }

    void disconnect(){
        DriveAuth.disconnect(app);
        epoch.incrementAndGet();
        paused=false;issue="";
        app.codex.disconnect();
        DriveJob.cancel(app);
        worker.execute(()->{
            failures=0;retryAt=0;
            store.db().execSQL("DELETE FROM drive_enabled");
            store.db().execSQL("DELETE FROM drive_pending");
            // Keep locally scoped IDs so that the same account can reconnect in place.
        });
    }

    void changed(){
        if(!DriveAuth.connected(app)||paused||!posted.compareAndSet(false,true))return;
        worker.schedule(()->{
            posted.set(false);
            if(!DriveAuth.connected(app)||paused)return;
            try{
                if(next()==null)return;
                DriveJob.schedule(app);
                if(batch(()->true))changed();
            }catch(RuntimeException unavailable){later();}
        },1500,TimeUnit.MILLISECONDS);
    }

    void runJob(AtomicBoolean active,Consumer<Boolean> finish){
        worker.execute(()->{
            if(!active.get())return;
            boolean retry=false;
            try{
                retry=batch(active::get);
                if(retry&&active.get())changed();
                else if(active.get()&&DriveAuth.connected(app)&&!paused&&next()!=null)retry=true;
            }catch(RuntimeException unavailable){later();retry=true;}
            finally{finish.accept(retry);}
        });
    }

    private JSONObject next(){
        List<JSONObject> pending=store.rows(DriveQueue.NEXT);
        return pending.isEmpty()?null:pending.get(0);
    }

    private void later(){
        if(!DriveAuth.connected(app))return;
        issue="Drive sync interrupted. Retrying automatically.";
        long delay=Math.min(900,15L<<Math.min(6,failures++));
        retryAt=SystemClock.elapsedRealtime()+delay*1000;
        worker.schedule(this::changed,delay,TimeUnit.SECONDS);
    }

    static boolean temporary(int code){
        return code==0||code==408||code==429||code>=500;
    }

    /** True means another batch can make progress immediately. Transient errors
     * use both an in-process timer and a persisted, network-constrained job. */
    private boolean batch(BooleanSupplier running){
        if(paused||!DriveAuth.connected(app)||!running.getAsBoolean()||next()==null)return false;
        if(SystemClock.elapsedRealtime()<retryAt)return false;
        long ticket=epoch.get();
        String account=DriveAuth.account(app),root=DriveAuth.root(app);
        BooleanSupplier active=()->running.getAsBoolean()&&epoch.get()==ticket&&
            !account.isEmpty()&&!root.isEmpty()&&account.equals(DriveAuth.account(app))&&root.equals(DriveAuth.root(app));
        DriveMirror mirror=new DriveMirror(store,account,root);
        long until=SystemClock.elapsedRealtime()+90_000L;
        String token=null;
        try{
            token=DriveAuth.token(app);
            if(!active.getAsBoolean())return false;
            DriveApi api=new DriveApi(token,active);
            api.checkRoot(root);
            issue="";
            for(int n=0;n<24&&SystemClock.elapsedRealtime()<until&&active.getAsBoolean();n++){
                JSONObject row=next();
                if(row==null)break;
                String key=row.optString("k"),generation=row.optString("generation");
                try{
                    store.db().execSQL(DriveQueue.TURN,new Object[]{key,generation});
                    mirror.push(api,key);
                    if(key.startsWith("p"))app.codex.refresh(false);
                    if(active.getAsBoolean())store.db().execSQL(DriveQueue.ACK,new Object[]{key,generation});
                }catch(DriveApi.MeetingExcluded ignored){
                    // Opt-out or deletion already cleared its queue. Never pause other meetings
                    // or acknowledge a fresh generation created by a subsequent opt-in.
                    continue;
                }catch(DriveApi.Failure e){
                    if(e.status==401||temporary(e.status))throw e;
                    if(active.getAsBoolean())store.db().execSQL("UPDATE drive_pending SET blocked=? WHERE k=? AND generation=?",
                        new Object[]{itemLabel(key)+" · "+e.getMessage(),key,generation});
                }
                failures=0;retryAt=0;
            }
            return active.getAsBoolean()&&next()!=null;
        }catch(IOException error){
            if(!active.getAsBoolean())return false;
            if(error instanceof DriveAuth.Required){paused=true;issue="Reconnect Google Drive in Settings.";}
            else if(error instanceof DriveApi.Failure failure&&!temporary(failure.status)){
                if(failure.status==401){
                    DriveAuth.invalidate(app,token);
                    if(failures==0){later();return false;}
                }
                paused=true;issue=failure.getMessage();
            }else later();
            return false;
        }
    }

    JSONObject status(){
        if(!DriveAuth.connected(app))return J.obj("connected",false);
        JSONObject counts=store.one("SELECT count(*) AS pending,count(nullif(blocked,'')) AS blocked,"+
            "coalesce(max(blocked),'') AS issue FROM drive_pending");
        J.put(counts,"connected",true);
        J.put(counts,"codex_issue",app.codex.issue());
        J.put(counts,"updated",mirror().lastSync());
        if(!issue.isEmpty())J.put(counts,"issue",issue);
        return counts;
    }

    private static String itemLabel(String key){
        return key.startsWith("p")?"Project":key.startsWith("a")?DriveAssistant.NAME:"Transcript";
    }

    JSONObject setMeeting(String mid,boolean enabled){
        store.update("sessions",J.obj("drive_sync",enabled?1:0),"id=?",mid);
        return status(mid);
    }

    JSONObject status(String mid){
        boolean enabled=store.one("SELECT drive_sync FROM sessions WHERE id=?",mid).optInt("drive_sync")==1;
        boolean connected=DriveAuth.connected(app);
        if(!connected||!enabled)return J.obj("connected",connected,"enabled",enabled);
        DriveMirror mirror=mirror();
        JSONObject doc=mirror.link("t"+mid),assistant=mirror.link(DriveAssistant.linkKey(mid));
        var pending=store.rows("SELECT blocked FROM drive_pending WHERE k IN (?,?, "+
            "(SELECT 'p'||project_id FROM sessions WHERE id=?)) ORDER BY blocked DESC","m"+mid,"a"+mid,mid);
        String why=pending.isEmpty()?"":pending.get(0).optString("blocked");
        return J.obj("connected",true,"enabled",true,"pending",!pending.isEmpty(),"available",doc.has("remote"),
            "assistant_available",assistant.has("remote"),"issue",why.isEmpty()&&!pending.isEmpty()?issue:why,
            "updated",Math.max(doc.optLong("updated",0),assistant.optLong("updated",0)));
    }

    DriveText.Links links(String mid){
        if(!DriveAuth.connected(app))throw new IllegalStateException("Connect Google Drive in Settings.");
        if(!DriveLibrary.enabled(store,mid))throw new IllegalStateException("Drive sync is off for this meeting.");
        DriveMirror mirror=mirror();
        return new DriveText.Links(mirror.link("t"+mid).optString("remote"),mirror.link(DriveAssistant.linkKey(mid)).optString("remote"));
    }
}

package com.arbi11.quib27;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;
import java.util.concurrent.atomic.AtomicBoolean;

/** Wake even with no pending outbound meeting jobs. Network and power policy remain with Android. */
public final class CodexJob extends JobService {
    static final int ID=2721;
    private AtomicBoolean active;
    static void schedule(Context c){
        try{
            JobScheduler jobs=c.getSystemService(JobScheduler.class);
            if(jobs.getPendingJob(ID)==null)jobs.schedule(new JobInfo.Builder(ID,new ComponentName(c,CodexJob.class))
                .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15*60_000L).build());
        }catch(IllegalStateException|SecurityException|IllegalArgumentException ignored){}
    }
    static void cancel(Context c){
        try{c.getSystemService(JobScheduler.class).cancel(ID);}catch(IllegalStateException|SecurityException ignored){}
    }
    @Override public synchronized boolean onStartJob(JobParameters params){
        AtomicBoolean task=new AtomicBoolean(true);
        active=task;
        ((QuibApp)getApplication()).codex.run(task,()->{
            synchronized(this){
                if(task.getAndSet(false)){active=null;jobFinished(params,false);}
            }
        });
        return true;
    }
    @Override public synchronized boolean onStopJob(JobParameters params){
        if(active!=null)active.set(false);
        active=null;
        return DriveAuth.connected(this);
    }
}

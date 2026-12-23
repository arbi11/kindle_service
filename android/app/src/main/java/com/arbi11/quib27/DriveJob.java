package com.arbi11.quib27;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only a wake-up is persisted by Android. All content stays in the local library. */
public final class DriveJob extends JobService {
    private static final int ID=2718;
    private AtomicBoolean active;

    static void schedule(Context c){
        try{
            JobScheduler jobs=c.getSystemService(JobScheduler.class);
            if(jobs.getPendingJob(ID)!=null)return;
            jobs.schedule(new JobInfo.Builder(ID,new ComponentName(c,DriveJob.class))
                .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(30_000L)
                .setBackoffCriteria(30_000L,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build());
        }catch(IllegalStateException|IllegalArgumentException|SecurityException ignored){
            // The in-process worker and next app launch can still drain the SQLite queue.
        }
    }
    static void cancel(Context c){
        try{c.getSystemService(JobScheduler.class).cancel(ID);}
        catch(IllegalStateException|SecurityException ignored){ /* No connected account can run it. */ }
    }
    @Override public synchronized boolean onStartJob(JobParameters params){
        AtomicBoolean running=new AtomicBoolean(true);
        active=running;
        ((QuibApp)getApplication()).drive.runJob(running,retry->{
            synchronized(this){
                if(running.getAndSet(false)){
                    active=null;
                    jobFinished(params,retry);
                }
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

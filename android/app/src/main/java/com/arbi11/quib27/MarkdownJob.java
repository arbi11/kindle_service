package com.arbi11.quib27;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;
import android.os.SystemClock;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;

/** SQLite owns the queue. Android persists only a data-free wakeup, never a path or a document. */
public final class MarkdownJob extends JobService {
    private static final int JOB_ID=2717;
    private static final long RUN_MS=8*60_000L;
    private static final AtomicBoolean posted=new AtomicBoolean();
    private volatile JobParameters active;
    private FutureTask<Void> conversion;

    static void schedule(Context context){
        QuibApp app=(QuibApp)context.getApplicationContext();
        if(!posted.compareAndSet(false,true))return;
        app.files.execute(()->{
            posted.set(false);
            try{
                if(!MarkdownMigration.hasPending(app.store))return;
            }catch(Exception unavailable){ /* Let the persisted job retry a temporary database error. */ }
            JobInfo info=new JobInfo.Builder(JOB_ID,new ComponentName(app,MarkdownJob.class))
                .setPersisted(true).setRequiresStorageNotLow(true).setRequiresBatteryNotLow(true)
                .setBackoffCriteria(30_000L,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build();
            try{
                // Since API 34 an intent-free work item can survive a reboot. Enqueue also
                // handles an import racing the final dequeue without stopping an active job.
                JobScheduler scheduler=app.getSystemService(JobScheduler.class);
                if(scheduler.enqueue(info,new JobWorkItem.Builder().build())==JobScheduler.RESULT_SUCCESS)return;
            }catch(IllegalStateException|IllegalArgumentException|SecurityException denied){ /* System job quota or restriction. */ }
            // Opportunistic progress while the process lives. Durable rows survive another launch.
            try{
                if(!busy(app)&&MarkdownMigration.runNext(app.store))schedule(app);
            }catch(Exception unavailable){ /* Retry at the next launch or explicit requeue. */ }
        });
    }

    private static boolean busy(QuibApp app){
        return ListeningService.busy()||!app.enhancing.get().isEmpty();
    }

    @Override public synchronized boolean onStartJob(JobParameters params){
        QuibApp app=(QuibApp)getApplication();
        active=params;
        long until=SystemClock.elapsedRealtime()+RUN_MS;
        submit(app,params,null,until);
        return true;
    }

    // Share the single file executor with import, restore and export. Returning to its tail
    // between sources lets a foreground operation run before the next conversion.
    private synchronized void submit(QuibApp app,JobParameters params,JobWorkItem current,long until){
        if(active!=params)return;
        conversion=new FutureTask<>(()->step(app,params,current,until),null);
        app.files.execute(conversion);
    }
    private void step(QuibApp app,JobParameters params,JobWorkItem current,long until){
        if(active!=params)return;
        try{
            JobWorkItem item=current!=null?current:params.dequeueWork();
            if(item==null)return; // The last dequeue atomically ends a drained job.
            if(!busy(app)&&SystemClock.elapsedRealtime()<until){
                boolean more=MarkdownMigration.runNext(app.store);
                if(active!=params)return;
                if(!more)params.completeWork(item);
                submit(app,params,more?item:null,until);
                return;
            }
        }catch(Exception failed){ /* Keep the unacknowledged item for redelivery after backoff. */ }
        if(active==params)jobFinished(params,true);
    }

    @Override public synchronized boolean onStopJob(JobParameters params){
        // Interrupt only this conversion. The shared executor may already be handling a user import.
        active=null;
        if(conversion!=null)conversion.cancel(true);
        conversion=null;
        return params.getStopReason()!=JobParameters.STOP_REASON_CANCELLED_BY_APP;
    }
}

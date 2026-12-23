package com.arbi11.quib27;

import java.util.EnumSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Only the database queues work. At most one worker and one wakeup per lane
 * can be outstanding, even during a fast import or a slow model response.
 */
final class MeetingLanes implements AutoCloseable {
    enum Lane { TRANSCRIBE, REVIEW, DISCUSSION, BACKFILL }
    interface Tasks {
        boolean step(Lane lane) throws Exception;
        void failed(Lane lane, Exception problem);
        void idle();
    }
    private final Tasks tasks;
    private final ExecutorService workers=Executors.newFixedThreadPool(Lane.values().length);
    private final EnumSet<Lane> running=EnumSet.noneOf(Lane.class);
    private final EnumSet<Lane> requested=EnumSet.noneOf(Lane.class);
    private boolean closed;

    MeetingLanes(Tasks tasks){this.tasks=tasks;}

    synchronized boolean busy(){return !running.isEmpty();}
    synchronized void wake(){
        for(Lane lane:Lane.values())wake(lane);
    }
    private void wake(Lane lane){
        if(closed)return;
        if(running.add(lane))workers.execute(()->drain(lane));
        else requested.add(lane);
    }

    private void drain(Lane lane){
        for(;;){
            boolean progressed=false;
            try{progressed=tasks.step(lane);}
            catch(Exception problem){tasks.failed(lane,problem);}
            synchronized(this){
                if(closed)return;
                if(progressed&&(lane==Lane.TRANSCRIBE||lane==Lane.BACKFILL)){
                    // As soon as a transcript is durable, both consumers may proceed.
                    if(lane==Lane.BACKFILL)wake(Lane.TRANSCRIBE);
                    wake(Lane.REVIEW);
                    wake(Lane.DISCUSSION);
                }
                boolean again=requested.remove(lane);
                if(progressed||again)continue;
                running.remove(lane);
                if(!running.isEmpty())return;
            }
            tasks.idle();
            return;
        }
    }

    @Override public synchronized void close(){
        closed=true;
        requested.clear();
        workers.shutdownNow();
    }
}

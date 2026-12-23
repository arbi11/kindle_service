package com.arbi11.quib27;

import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.Test;
import static org.junit.Assert.*;
import com.arbi11.quib27.MeetingLanes.Lane;

public class MeetingLanesTest {
    static class Tasks implements MeetingLanes.Tasks{
        final CountDownLatch idle=new CountDownLatch(1);
        final AtomicReference<Exception> failure=new AtomicReference<>();
        @Override public boolean step(Lane lane)throws Exception{return false;}
        @Override public void failed(Lane lane,Exception e){failure.set(e);}
        @Override public void idle(){idle.countDown();}
    }
    @Test public void slowDiscussionCannotBlockTranscriptionOrReview()throws Exception{
        CountDownLatch answerStarted=new CountDownLatch(1),release=new CountDownLatch(1),reviewed=new CountDownLatch(1);
        AtomicInteger audio=new AtomicInteger(),reviews=new AtomicInteger();
        Tasks tasks=new Tasks(){
            @Override public boolean step(Lane lane)throws Exception{
                if(lane==Lane.DISCUSSION){
                    answerStarted.countDown();
                    if(!release.await(5,TimeUnit.SECONDS))throw new TimeoutException("discussion stalled");
                }else if(lane==Lane.TRANSCRIBE){
                    if(!answerStarted.await(5,TimeUnit.SECONDS))throw new TimeoutException("question did not start");
                    if(audio.get()<3){audio.incrementAndGet();return true;}
                }else if(lane==Lane.REVIEW&&audio.get()==3&&reviews.compareAndSet(0,1)){
                    reviewed.countDown();
                }
                return false;
            }
        };
        try(MeetingLanes lanes=new MeetingLanes(tasks)){
            lanes.wake();
            assertTrue(reviewed.await(3,TimeUnit.SECONDS));
            assertTrue(lanes.busy());
            assertEquals(3,audio.get());
            assertEquals(1,reviews.get());
            release.countDown();
            assertTrue(tasks.idle.await(3,TimeUnit.SECONDS));
            assertFalse(lanes.busy());
            assertNull(tasks.failure.get());
        }finally{release.countDown();}
    }
    @Test public void rapidNotificationsBecomeOnePendingWakeupPerLane()throws Exception{
        CountDownLatch started=new CountDownLatch(Lane.values().length),release=new CountDownLatch(1);
        AtomicIntegerArray calls=new AtomicIntegerArray(Lane.values().length);
        Tasks tasks=new Tasks(){
            @Override public boolean step(Lane lane)throws Exception{
                calls.incrementAndGet(lane.ordinal());
                started.countDown();
                if(!release.await(5,TimeUnit.SECONDS))throw new TimeoutException("queue blocked");
                return false;
            }
        };
        try(MeetingLanes lanes=new MeetingLanes(tasks)){
            lanes.wake();
            assertTrue(started.await(3,TimeUnit.SECONDS));
            for(int i=0;i<1000;i++)lanes.wake();
            release.countDown();
            assertTrue(tasks.idle.await(3,TimeUnit.SECONDS));
            for(Lane lane:Lane.values())assertEquals(2,calls.get(lane.ordinal()));
            assertNull(tasks.failure.get());
        }finally{release.countDown();}
    }
    @Test public void reviewFailureDoesNotSpinOrStopOtherTasks()throws Exception{
        AtomicIntegerArray calls=new AtomicIntegerArray(Lane.values().length);
        Tasks tasks=new Tasks(){
            @Override public boolean step(Lane lane){
                calls.incrementAndGet(lane.ordinal());
                if(lane==Lane.REVIEW)throw new IllegalStateException("review failed");
                return false;
            }
        };
        MeetingLanes lanes=new MeetingLanes(tasks);
        try(lanes){
            lanes.wake();
            assertTrue(tasks.idle.await(3,TimeUnit.SECONDS));
            assertEquals("review failed",tasks.failure.get().getMessage());
            assertFalse(lanes.busy());
        }
        lanes.wake();
        for(Lane lane:Lane.values())assertEquals(1,calls.get(lane.ordinal()));
    }
}

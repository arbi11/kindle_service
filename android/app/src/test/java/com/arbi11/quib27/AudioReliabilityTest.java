package com.arbi11.quib27;

import java.io.*;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
import com.arbi11.quib27.MeetingLanes.Lane;

public class AudioReliabilityTest {
    @Test public void retryBudgetIsPerClipAndNeverRetriesTrustOrBilling() {
        SSLException error=new SSLException("read failed");
        assertEquals(15,RetryPolicy.clipDelay(error,"",0,true));
        assertEquals(30,RetryPolicy.clipDelay(error,"",1,true));
        assertEquals(0,RetryPolicy.clipDelay(error,"",2,true));
        assertEquals(0,RetryPolicy.clipDelay(error,"",2,false));
        assertEquals(3,RetryPolicy.clipDelay(new SocketTimeoutException(),"",0,false));
        assertEquals(10,RetryPolicy.clipDelay(error,"",1,false));
        assertEquals(-1,RetryPolicy.clipDelay(new SSLHandshakeException("certificate"),"",0,true));
        assertEquals(-1,RetryPolicy.clipDelay(new IOException(),"OpenAI HTTP 429 quota",0,true));
        assertEquals("connection_interrupted",RetryPolicy.category(error,"private transport details"));
    }

    @Test public void blockedRetryDoesNotBlockTheNextClipOrDiscussion()throws Exception{
        CountDownLatch inRetry=new CountDownLatch(1),release=new CountDownLatch(1);
        CountDownLatch newerClip=new CountDownLatch(1),question=new CountDownLatch(1);
        MeetingLanesTest.Tasks tasks=new MeetingLanesTest.Tasks(){
            @Override public boolean step(Lane lane)throws Exception{
                if(lane==Lane.BACKFILL){
                    inRetry.countDown();
                    if(!release.await(4,TimeUnit.SECONDS))throw new TimeoutException("retry blocked");
                }else if(lane==Lane.TRANSCRIBE){
                    if(inRetry.await(3,TimeUnit.SECONDS))newerClip.countDown();
                }else if(lane==Lane.DISCUSSION&&newerClip.await(3,TimeUnit.SECONDS))question.countDown();
                return false;
            }
        };
        try(MeetingLanes lanes=new MeetingLanes(tasks)){
            lanes.wake();
            assertTrue(question.await(3,TimeUnit.SECONDS));
            assertTrue(lanes.busy());
            release.countDown();
            assertTrue(tasks.idle.await(3,TimeUnit.SECONDS));
            assertNull(tasks.failure.get());
        }finally{release.countDown();}
    }

    @Test public void aRecoveredAnswerIsReviewedInOrderExactlyOnce(){
        JSONObject prompt=J.obj("transcribed",0,"text","","start",0,"end",15);
        JSONObject reply=J.obj("transcribed",1,"text","We already paid.","start",15,"end",30);
        assertNull(ReviewWindow.next(List.of(prompt,reply),true));
        J.put(prompt,"transcribed",1);
        J.put(prompt,"text","Is the invoice paid?");
        assertSame(reply,ReviewWindow.next(List.of(prompt,reply),true).last());
    }

    @Test public void aReplyKeepsItsCutoffAndActualMeetingEvidence()throws Exception{
        List<JSONObject> rows=List.of(J.obj("start",0,"end",15,"reason","retrying"),
            J.obj("start",15,"end",30,"reason","retrying"),J.obj("start",30,"end",45,"reason","possible_speech"),
            J.obj("start",45,"end",60,"reason","no_speech"),J.obj("start",60,"end",70,"reason","failed"));
        JSONObject summary=AudioCoverage.summary(rows,60);
        assertEquals(2,summary.getInt("gap_count"));
        assertEquals(45,summary.getDouble("gap_seconds"),0);
        assertEquals(30,summary.getJSONArray("gaps").getJSONObject(0).getDouble("end"),0);
        J.put(rows.get(0),"reason","speech");
        assertEquals("retrying",summary.getJSONArray("gaps").getJSONObject(0).getString("reason"));
        JSONArray provided=new JSONArray().put(J.obj("meeting_id","m","ordinal",9,"text","example","start",80,"end",90))
            .put(J.obj("meeting_id","other","ordinal",1,"text","different call"))
            .put(J.obj("meeting_id","m","ordinal",3,"text",""))
            .put(J.obj("text","file"));
        JSONArray evidence=AudioCoverage.supplied("m",J.obj("evidence",provided));
        assertEquals(1,evidence.length());
        assertEquals(9,evidence.getJSONObject(0).getInt("ordinal"));
        assertFalse(evidence.toString().contains("example"));
    }

    @Test public void boundedSummaryPreservesFullAudit(){
        List<JSONObject> rows=new ArrayList<>();
        for(int i=0;i<100;i++)rows.add(J.obj("start",i,"end",i+.5,"reason","retrying"));
        JSONObject audit=AudioCoverage.summary(rows,100);
        JSONObject prompt=AudioCoverage.recent(audit);
        assertEquals(100,audit.optJSONArray("gaps").length());
        assertEquals(100,prompt.optInt("gap_count"));
        assertEquals(6,prompt.optJSONArray("gaps").length());
        assertEquals(94,prompt.optJSONArray("gaps").optJSONObject(0).optInt("start"));
    }

    @Test public void manualContextRequiresExplicitAdjacentUntouchedAudio()throws Exception{
        List<JSONObject> rows=TranscriptRecoveryTest.meeting();
        for(int i=0;i<rows.size();i++)J.put(rows.get(i),"ordinal",i+1);
        JSONObject args=J.obj("scope","clips","confirmed",true,"diarize",false,"model","gpt-transcribe",
            "clips",new JSONArray().put("clip8"));
        assertFalse(TranscriptRecovery.select(args,rows).clips().get(0).has("lead"));
        args.put("lead_ids",new JSONArray().put("clip6"));
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(args,rows));
        args.put("lead_ids",new JSONArray().put("clip7"));
        assertEquals("clip7",TranscriptRecovery.select(args,rows).clips().get(0).getJSONObject("lead").getString("id"));
        assertFalse(rows.get(8).has("lead"));
        args.put("model","scribe_v3");
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(args,rows));
        args.put("model","gpt-transcribe");
        rows.get(7).put("mark","unreliable");
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(args,rows));
    }

    @Test public void conservativeReconciliationKeepsNumbersNamesAndLanguageChanges(){
        assertEquals("mañana.",ClipBoundary.reconcile("Check la lista.","La lista, mañana."));
        assertEquals("कल",ClipBoundary.reconcile("We'll meet again","Meet again कल"));
        assertEquals("42 seats today",ClipBoundary.reconcile("42 seats","42 seats today"));
        assertEquals("Ravi left.",ClipBoundary.reconcile("Hello Ravi","Ravi left."));
        assertEquals("no no please",ClipBoundary.reconcile("no no","no no please"));
        assertTrue(ClipBoundary.match("We ship now.","Ship now.").echoOnly());
    }

    @Test public void plainTextExportExplainsGapsAndHidesUntrustedText()throws Exception{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        ExportText output=new ExportText(false,bytes);
        output.transcript(List.of(J.obj("transcribed",1,"reason","possible_speech","start",0,"end",15,"text",""),
            J.obj("transcribed",0,"reason","retrying","start",15,"end",30,"text","hidden"),
            J.obj("transcribed",1,"reason","exhausted","start",30,"end",45,"text","")));
        output.finish();
        String text=bytes.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("0:00–0:15")&&text.contains("Possible speech"));
        assertTrue(text.contains("Retry pending")&&text.contains("Retries exhausted"));
        assertFalse(text.contains("hidden"));
    }
}

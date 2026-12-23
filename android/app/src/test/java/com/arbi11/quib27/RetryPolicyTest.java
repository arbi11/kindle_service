package com.arbi11.quib27;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLProtocolException;
import org.junit.Test;
import static com.arbi11.quib27.MeetingLanes.Lane.*;
import static org.junit.Assert.*;

public class RetryPolicyTest {
    private final RetryPolicy policy = new RetryPolicy();
    private static final String TLS = "Read error: ssl=0x123456 SSLV3_ALERT_BAD_RECORD_MAC";

    private RetryPolicy.Failure interrupted(boolean live) {
        return policy.failed(TRANSCRIBE, new SSLProtocolException(TLS), TLS, live);
    }

    @Test public void disablingAssistantInvalidatesOnlySuggestionTimers(){
        RetryPolicy.Failure speech=interrupted(true);
        RetryPolicy.Failure review=policy.failed(REVIEW,new SSLProtocolException(TLS),TLS,true);
        policy.clearReview();
        assertFalse(policy.retry(REVIEW,review,true));
        assertFalse(policy.blocked(REVIEW));
        assertTrue(policy.waitingForTranscript());
        assertTrue(policy.retry(TRANSCRIBE,speech,true));
        assertEquals("",policy.finish(false));
    }

    @Test public void stopDuringLiveBackoffKeepsOldestClipPendingAndBoundsRequests() {
        RetryPolicy.Failure live = interrupted(true);
        assertEquals(15, live.delaySeconds());
        assertTrue(policy.waitingForTranscript());
        assertFalse(policy.transcriptionStopped());
        assertTrue(policy.status().startsWith("Transcription"));
        assertFalse(policy.status().contains("0x123456"));
        assertTrue(policy.retry(TRANSCRIBE, live, false));
        assertFalse(policy.retry(TRANSCRIBE, live, false));
        assertTrue(policy.retry(TRANSCRIBE, interrupted(false), false));
        RetryPolicy.Failure last = interrupted(false);
        assertEquals(0, last.delaySeconds());
        assertFalse(policy.retry(TRANSCRIBE, last, false));
        assertTrue(policy.transcriptionStopped());
        assertFalse(policy.waitingForTranscript());
        assertTrue(policy.finish(true).contains("Analyse"));
        assertFalse(policy.finish(true).contains("Retrying"));
    }

    @Test public void eachSavedClipGetsTwoRetriesAndCleanCompletionRequiresAnEmptyQueue() {
        assertTrue(policy.retry(TRANSCRIBE, interrupted(true), true));
        for (int clip = 0; clip < 3; clip++) {
            for (int delay : new int[]{3,10}) {
                RetryPolicy.Failure failed = interrupted(false);
                assertEquals(delay, failed.delaySeconds());
                assertTrue(policy.retry(TRANSCRIBE, failed, false));
            }
            policy.transcribed();
            assertFalse(policy.blocked(TRANSCRIBE));
            assertEquals("", policy.status());
            assertFalse(policy.finish(true).isBlank());
        }
        assertEquals("", policy.finish(false));
    }

    @Test public void stopFlushCannotSkipTheFailedClipOrForgetTheShortTail() throws Exception {
        AtomicInteger completedSeconds = new AtomicInteger(), calls = new AtomicInteger();
        AtomicReference<RetryPolicy.Failure> timer = new AtomicReference<>();
        BlockingQueue<Boolean> idle = new LinkedBlockingQueue<>();
        BlockingQueue<Integer> clips = new LinkedBlockingQueue<>();
        clips.add(15);
        clips.add(15);
        try (MeetingLanes lanes = new MeetingLanes(new MeetingLanes.Tasks() {
            @Override public boolean step(MeetingLanes.Lane lane) throws Exception {
                if (lane!=TRANSCRIBE || policy.blocked(lane) || clips.isEmpty()) return false;
                if (calls.incrementAndGet()==1) throw new SSLProtocolException(TLS);
                completedSeconds.addAndGet(clips.remove());
                policy.transcribed();
                return true;
            }
            @Override public void failed(MeetingLanes.Lane lane, Exception error) {
                timer.set(policy.failed(lane,error,error.getMessage(),true));
            }
            @Override public void idle() { idle.add(policy.waitingForTranscript()); }
        })) {
            lanes.wake();
            assertEquals(Boolean.TRUE,idle.poll(3,TimeUnit.SECONDS));
            clips.add(5); // The capture thread flushed its final clip before the timer.
            lanes.wake();
            assertEquals(Boolean.TRUE,idle.poll(3,TimeUnit.SECONDS));
            assertEquals(0,completedSeconds.get());
            assertTrue(policy.retry(TRANSCRIBE,timer.get(),false));
            lanes.wake();
            assertEquals(Boolean.FALSE,idle.poll(3,TimeUnit.SECONDS));
            assertEquals(35,completedSeconds.get());
            assertEquals(4,calls.get());
        }
    }

    @Test public void oldBackoffCannotRetrySameFailureAfterManualResume() {
        RetryPolicy.Failure stale = interrupted(false);
        policy.reset();
        RetryPolicy.Failure next = interrupted(false);
        assertFalse(policy.retry(TRANSCRIBE, stale, false));
        assertTrue(policy.current(TRANSCRIBE, next));
        assertTrue(policy.retry(TRANSCRIBE, next, false));
    }

    @Test public void trustAndConfigurationErrorsNeverTriggerAnAutomaticRequest() {
        for (Exception permanent : new Exception[] {
            new SSLHandshakeException("SSL trust failure"),
            new IOException("SSL certificate expired"),
            new IOException("OpenAI HTTP 403: Access denied"),
            new IOException("OpenAI HTTP 400: Invalid audio"),
            new IOException("OpenAI HTTP 429: Exceeded quota"),
            new IOException("Missing WAV file"),
            new IllegalArgumentException("Save your OpenAI API key first")
        }) {
            for (boolean live : new boolean[]{true,false}) {
                assertEquals(0,policy.failed(TRANSCRIBE,permanent,permanent.getMessage(),live).delaySeconds());
                assertTrue(policy.transcriptionStopped());
            }
        }
    }

    @Test public void temporaryHttpTimeoutAndWrappedTlsGetActionableMessages() {
        for (Exception transientFailure : new Exception[]{
            new SocketTimeoutException("Read failed"),
            new IOException("OpenAI HTTP 503: Service unavailable"),
            new IOException("OpenAI HTTP 429: Rate limit"),
            new IOException(TLS)
        }) {
            assertTrue(policy.failed(TRANSCRIBE,transientFailure,transientFailure.getMessage(),false).delaySeconds()>0);
        }
        String question = RetryPolicy.discussion(new IOException(TLS),TLS);
        assertTrue(question.startsWith("Discussion"));
        assertFalse(question.contains("SSLV3"));
    }

    @Test public void suggestionsRetryIndependentlyAndDoNotBlockSavedTranscription() {
        RetryPolicy.Failure review = policy.failed(REVIEW,new IOException(TLS),TLS,true);
        assertFalse(policy.blocked(TRANSCRIBE));
        assertFalse(policy.waitingForTranscript());
        assertTrue(policy.retry(TRANSCRIBE,interrupted(false),false));
        policy.transcribed();
        assertTrue(policy.blocked(REVIEW));
        assertFalse(policy.retry(REVIEW,review,false));
        assertTrue(policy.finish(false).startsWith("Suggestions"));
        assertFalse(policy.finish(false).contains("Retrying"));
    }
}

package com.arbi11.quib27;

import com.arbi11.quib27.MeetingLanes.Lane;
import java.io.EOFException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import java.util.EnumMap;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

/** Backoff for automatic meeting processing only. Manual enhancements never use this policy. */
final class RetryPolicy {
    private static final int[] SAVED_RETRIES = {3, 10};
    private static final Pattern TEMPORARY_HTTP = Pattern.compile("openai http (408|429|5[0-9]{2})\\b");
    private final EnumMap<Lane,Failure> failures = new EnumMap<>(Lane.class);
    private int savedRetries;

    record Failure(String message, int delaySeconds) {
        String notice() {
            return delaySeconds > 0 ? message+" Retrying in "+delaySeconds+" s." : message;
        }
    }

    synchronized void reset() {
        failures.clear();
        savedRetries = 0;
    }
    synchronized void clearDiscussion() { failures.remove(Lane.DISCUSSION); }
    synchronized void clearReview() { failures.remove(Lane.REVIEW); }
    synchronized boolean blocked(Lane lane) { return failures.containsKey(lane); }
    synchronized boolean waitingForTranscript() {
        Failure failure = failures.get(Lane.TRANSCRIBE);
        return failure != null && failure.delaySeconds > 0;
    }
    synchronized boolean transcriptionStopped() {
        return blocked(Lane.TRANSCRIBE) && !waitingForTranscript();
    }
    synchronized void transcribed() { savedRetries = 0; }

    synchronized Failure failed(Lane lane, Exception error, String redacted, boolean live) {
        Problem problem = explain(error, redacted);
        int delay = 0;
        if (problem.temporary && lane != Lane.DISCUSSION) {
            if (live) delay = 15;
            else if (lane == Lane.TRANSCRIBE && savedRetries < SAVED_RETRIES.length)
                delay = SAVED_RETRIES[savedRetries];
        }
        Failure failure = new Failure(label(lane)+problem.message, delay);
        failures.put(lane, failure);
        return failure;
    }

    // A timer belongs only to the failure that scheduled it. Starting another
    // meeting or pressing Analyse can produce identical errors on a new run.
    synchronized boolean current(Lane lane, Failure failure) { return failures.get(lane) == failure; }
    synchronized boolean retry(Lane lane, Failure failure, boolean live) {
        if (!current(lane, failure) || failure.delaySeconds == 0) return false;
        if (!live) {
            if (lane != Lane.TRANSCRIBE || savedRetries >= SAVED_RETRIES.length) return false;
            // Charge the budget when the retry starts. A timer scheduled while
            // listening may fire after Stop, including during the final flush.
            savedRetries++;
        }
        failures.remove(lane);
        return true;
    }

    synchronized String status() {
        return failures.isEmpty() ? "" : failures.values().iterator().next().notice();
    }
    synchronized String finish(boolean pending) {
        if (!failures.isEmpty()) return failures.values().iterator().next().message+" Tap Analyse to resume.";
        return pending ? "Some audio is still waiting for analysis. Tap Analyse to resume." : "";
    }

    static String discussion(Exception error, String redacted) {
        return label(Lane.DISCUSSION)+explain(error, redacted).message;
    }
    /** Delay per clip, independent of progress on newer clips. A negative value
     * means stop the lane. Zero means this transient clip used its retry budget. */
    static int clipDelay(Exception error,String redacted,int previousFailures,boolean live){
        if(!explain(error,redacted).temporary)return -1;
        if(previousFailures>=SAVED_RETRIES.length)return 0;
        return live?(previousFailures==0?15:30):SAVED_RETRIES[previousFailures];
    }
    static String category(Exception error,String redacted){
        // Do not persist raw HTTP response bodies, credentials or device details.
        String lower=redacted.toLowerCase(Locale.ROOT);
        if(error instanceof SSLHandshakeException||error instanceof SSLPeerUnverifiedException||
            lower.contains("certificate")||lower.contains("trust anchor"))return "certificate";
        if(error instanceof SSLException||lower.contains("ssl")||lower.contains("tls")||lower.contains("bad_record_mac"))return "connection_interrupted";
        if(error instanceof SocketTimeoutException||lower.contains("timed out"))return "timeout";
        if(lower.contains("openai http 429"))return "rate_or_quota";
        if(lower.contains("openai http "))return "service";
        return explain(error,redacted).temporary?"connection":"request_or_storage";
    }
    private static String label(Lane lane) {
        return switch(lane) {
            case TRANSCRIBE, BACKFILL -> "Transcription · ";
            case REVIEW -> "Suggestions · ";
            case DISCUSSION -> "Discussion · ";
        };
    }

    private record Problem(String message, boolean temporary) {}
    private static Problem explain(Exception error, String redacted) {
        // AgentRuntime wraps the network error in an IOException, retaining
        // only its message. Never show a raw TLS dump or retry trust failures.
        String lower = redacted.toLowerCase(Locale.ROOT);
        if (lower.contains("openai http ")) {
            if (TEMPORARY_HTTP.matcher(lower).find() && !lower.contains("quota") && !lower.contains("billing"))
                return new Problem("OpenAI is temporarily unavailable.", true);
            return new Problem(redacted, false);
        }
        if (error instanceof SSLHandshakeException || error instanceof SSLPeerUnverifiedException ||
            error.getCause() instanceof CertificateException || lower.contains("certificate") ||
            lower.contains("trust anchor") || lower.contains("sslhandshake"))
            return new Problem("Couldn’t verify the secure connection. Check the network and device clock.", false);
        if (error instanceof SSLException || lower.contains("ssl") || lower.contains("tls") ||
            lower.contains("bad_record_mac"))
            return new Problem("The secure connection was interrupted.", true);
        if (error instanceof SocketTimeoutException || lower.contains("timed out"))
            return new Problem("The connection timed out.", true);
        if (error instanceof SocketException || error instanceof UnknownHostException || error instanceof EOFException ||
            lower.contains("unable to resolve host") || lower.contains("connection reset") ||
            lower.contains("failed to connect") || lower.contains("unexpected end of stream"))
            return new Problem("Connection lost. Check your internet access.", true);
        return new Problem(redacted, false);
    }
}

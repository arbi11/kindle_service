package com.arbi11.quib27;

import java.util.UUID;
import java.util.List;

/** A single explicit handoff. The source text stays in memory until review. */
final class CodexDraft {
    record Draft(String token, String project, String title, String threadId, String method,
                 String phase, String text, String status, long until) {}
    private static Draft current;
    private static List<String> checkpoint = List.of();
    private static final long SECOND = 1_000_000_000L;
    static final int LIMIT = 240000;

    static synchronized Draft get() {
        if (current != null && current.until() - System.nanoTime() <= 0) {
            if (current.phase().equals("review")) current = null;
            else cancel(current.token(), "Capture expired. Nothing was saved.");
        }
        return current;
    }

    private static Draft draft(String project, String title, String id, String method, String phase,
                               String text, String status, long seconds) {
        if (get() != null) throw new IllegalStateException("Review or discard the pending Codex capture first.");
        if (text.length() > LIMIT) throw new IllegalArgumentException("Select up to 240,000 characters.");
        checkpoint = List.of();
        current = new Draft(UUID.randomUUID().toString(), project, title, id, method, phase, text, status,
                System.nanoTime() + seconds * SECOND);
        return current;
    }

    static synchronized Draft selected(String text) {
        if (text.isBlank()) throw new IllegalArgumentException("Select some text first.");
        return draft("", "", "", "selection", "review", text, "Check the selection and choose its source.", 1800);
    }
    static synchronized Draft arm(String project, String title, String id) {
        return draft(project, title, id, "scroll", "armed", "",
                "Open the matching Codex chat at its latest reply within 90 seconds. Tap Start on the capture bar.", 90);
    }
    static synchronized void checkpoint(String token, List<String> tail) {
        if (!token.isEmpty() && token.equals(token())) checkpoint = List.copyOf(tail);
    }
    static synchronized List<String> checkpoint(String token) {
        return !token.isEmpty() && token.equals(token()) ? checkpoint : List.of();
    }
    static synchronized Draft image(String project, String title, String id) {
        return draft(project, title, id, "ocr", "reading", "", "Reading the screenshot on this phone…", 240);
    }
    static synchronized String token() {
        Draft d = get();
        return d != null && d.method().equals("scroll") && !d.phase().equals("review") ? d.token() : "";
    }
    static synchronized String armedTitle() { return token().isEmpty() ? "" : current.title(); }
    static synchronized boolean started(String token) {
        if (token.isEmpty() || !token.equals(token()) || !current.phase().equals("armed")) return false;
        current = change("running", "", "Reading earlier screens. Return here after capture stops.", 190);
        return true;
    }
    private static Draft change(String phase, String text, String status, int seconds) {
        Draft d = current;
        if (phase.equals("review")) checkpoint = List.of();
        return new Draft(d.token(), d.project(), d.title(), d.threadId(), d.method(), phase, text, status,
                System.nanoTime() + seconds * SECOND);
    }
    static synchronized void progress(String token, String status) {
        Draft d = get();
        if (d == null || !d.token().equals(token) || !d.phase().equals("reading"))
            throw new IllegalStateException("Screenshot import stopped.");
        current = new Draft(d.token(),d.project(),d.title(),d.threadId(),d.method(),d.phase(),"",status,d.until());
    }
    static synchronized void finish(String token, String text, String status) {
        Draft d = get();
        if (d == null || !d.token().equals(token) || d.phase().equals("review")) return;
        if (text.length() > LIMIT) cancel(token, "Capture too large. Try a shorter section.");
        else current = change("review", text, status, 1800);
    }
    static synchronized void cancel(String token, String status) {
        if (current != null && current.token().equals(token) && !current.phase().equals("review"))
            current = change("review", "", status, 1800);
    }
    static synchronized void clear(String token) {
        if (current != null && current.token().equals(token)) { current = null; checkpoint = List.of(); }
    }
}

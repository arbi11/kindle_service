package com.arbi11.quib27;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stream the word array and keep only the spans needed for display and export. */
final class ScribeResponse {
    private static final int MAX_RESPONSE = 32 * 1024 * 1024;
    // Leave room for metadata in the Android SQLite cursor window.
    private static final int MAX_SAVED = 1_500_000;
    private static final String INVALID = "The Scribe transcript was incomplete. Check ElevenLabs before trying again.";

    private static final class TooLarge extends IOException {
        TooLarge() { super("The Scribe transcript is too large to save. Check your ElevenLabs history."); }
    }

    private final boolean diarize;
    private final boolean allowEmpty;
    private final Map<String,String> speakers = new HashMap<>();
    private final List<Span> spans = new ArrayList<>();
    private final StringBuilder spoken = new StringBuilder();
    private record Span(String label, Double start, Double end, int until) {}
    private String label = "";
    private Double start, end;
    private int last;

    private ScribeResponse(boolean diarize, boolean allowEmpty) {
        this.diarize = diarize;
        this.allowEmpty = allowEmpty;
    }

    static JSONObject read(InputStream response, boolean diarize) throws IOException {
        return read(response,diarize,false);
    }

    static JSONObject read(InputStream response, boolean diarize, boolean allowEmpty) throws IOException {
        // Apply the limit to actual response bytes, including decompressed content.
        InputStream limited = new FilterInputStream(response) {
            int remaining = MAX_RESPONSE;
            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                int n = super.read(buffer, offset, Math.min(remaining + 1, length));
                if (n > 0 && (remaining -= n) < 0) throw new TooLarge();
                return n;
            }
            @Override public int read() throws IOException {
                int b = super.read();
                if (b >= 0 && --remaining < 0) throw new TooLarge();
                return b;
            }
        };
        try (JsonReader in = new JsonReader(new InputStreamReader(limited, StandardCharsets.UTF_8.newDecoder()))) {
            in.setStrictness(Strictness.STRICT);
            in.setNestingLimit(32);
            return new ScribeResponse(diarize,allowEmpty).parse(in);
        } catch (TooLarge | SocketTimeoutException e) {
            throw e;
        } catch (IOException | IllegalStateException | NumberFormatException e) {
            // Never relay JSON diagnostics or fragments of a private response.
            throw new IOException(INVALID);
        }
    }

    private JSONObject parse(JsonReader in) throws IOException {
        String text = null;
        boolean wordsSeen = false;
        in.beginObject();
        while (in.hasNext()) {
            switch (in.nextName()) {
                case "text" -> {
                    if (text != null || in.peek() != JsonToken.STRING) throw new IOException(INVALID);
                    text = in.nextString().strip();
                    if (text.length() > MAX_SAVED) throw new TooLarge();
                }
                case "words" -> {
                    if (wordsSeen) throw new IOException(INVALID);
                    wordsSeen = true;
                    if (in.peek() == JsonToken.NULL) { in.nextNull(); break; }
                    in.beginArray();
                    while (in.hasNext()) word(in);
                    in.endArray();
                    flush();
                }
                default -> in.skipValue();
            }
        }
        in.endObject();
        if (in.peek() != JsonToken.END_DOCUMENT || text == null || (text.isEmpty() && !allowEmpty))
            throw new IOException(INVALID);
        JSONArray turns = align(text);
        JSONObject result = J.obj("model", Scribe.MODEL, "diarize", diarize, "text", text, "turns", turns);
        if (result.toString().getBytes(StandardCharsets.UTF_8).length > MAX_SAVED) throw new TooLarge();
        return result;
    }

    private void word(JsonReader in) throws IOException {
        if (in.peek() != JsonToken.BEGIN_OBJECT) { in.skipValue(); return; }
        String type = "", token = "", id = "";
        Double from = null, to = null;
        in.beginObject();
        while (in.hasNext()) {
            String name = in.nextName();
            if (in.peek() == JsonToken.NULL) { in.nextNull(); continue; }
            switch (name) {
                case "type" -> type = in.nextString();
                case "text" -> token = in.nextString();
                case "start" -> from = seconds(in);
                case "end" -> to = seconds(in);
                case "speaker_id" -> id = in.nextString();
                default -> in.skipValue();
            }
        }
        in.endObject();
        if (!"word".equals(type) || token.isBlank()) return;
        String speaker = diarize && !id.isBlank() ? speaker(id) : "";
        if (!speaker.equals(label) || spoken.length() - last >= 350 ||
                (from != null && ((end != null && from - end >= 2) || (start != null && from - start >= 25))))
            flush();
        if (spoken.length() == last) {
            label = speaker;
            start = from;
        }
        end = to != null && start != null && to < start ? null : to;
        if (token.length() > MAX_SAVED - spoken.length()) throw new TooLarge();
        for (int i = 0; i < token.length(); i++) if (!space(token.charAt(i))) spoken.append(token.charAt(i));
    }

    private static Double seconds(JsonReader in) throws IOException {
        if (in.peek() != JsonToken.NUMBER) { in.skipValue(); return null; }
        double n = in.nextDouble();
        return Double.isFinite(n) && n >= 0 ? n : null;
    }

    private String speaker(String id) throws IOException {
        String known = speakers.get(id);
        if (known != null) return known;
        int index = speakers.size();
        if (index >= 32 || id.length() > 256) throw new IOException(INVALID);
        String name = "Speaker " + (index >= 26 ? "A" : "") + (char) ('A' + index % 26);
        speakers.put(id, name);
        return name;
    }

    private void flush() throws IOException {
        if (spoken.length() == last) return;
        if (spans.size() >= MAX_SAVED / 50) throw new TooLarge();
        last = spoken.length();
        spans.add(new Span(label, start, end, last));
        start = end = null;
    }

    private static boolean space(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }

    // Use exact substrings of the final text. Joining words with spaces would corrupt
    // punctuation, currency, and languages without intervening spaces. Never infer
    // speakers for missing or inconsistent word data.
    private JSONArray align(String text) {
        JSONArray turns = new JSONArray();
        int cursor = 0, matched = 0;
        for (Span span : spans) {
            while (cursor < text.length() && space(text.charAt(cursor))) cursor++;
            int first = cursor;
            while (matched < span.until()) {
                if (cursor >= text.length()) return plain(text);
                char c = text.charAt(cursor++);
                if (!space(c) && c != spoken.charAt(matched++)) return plain(text);
            }
            turns.put(J.obj("speaker", span.label(), "start", span.start(), "end", span.end(),
                    "text", text.substring(first, cursor)));
        }
        return cursor == text.length() && turns.length() != 0 ? turns : plain(text);
    }

    private static JSONArray plain(String text) {
        return new JSONArray().put(J.obj("speaker", "", "start", null, "end", null, "text", text));
    }
}

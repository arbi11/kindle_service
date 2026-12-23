package com.arbi11.quib27;

import com.arbi11.quib27.MeetingAudio.Recording;
import org.json.JSONArray;
import org.json.JSONObject;

import javax.net.ssl.SSLException;
import java.io.File;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Manually confirmed passes. Never consult the live signal gate, add prompts,
 * fall back to another provider or automatically repeat a billable request. */
final class TranscriptionPass {
    private static final String GPT = "gpt-transcribe";
    private TranscriptionPass() {}

    private static void check(String model, boolean diarize) {
        if (!Scribe.MODEL.equals(model) && !GPT.equals(model))
            throw new IllegalArgumentException("Choose a transcription model.");
        if (diarize && !Scribe.MODEL.equals(model))
            throw new IllegalArgumentException("Use Scribe v3 to identify speakers.");
    }

    static JSONObject full(QuibApp app, String meetingId, String model, boolean diarize) throws Exception {
        check(model, diarize);
        try {
            if (Scribe.MODEL.equals(model))
                return Scribe.enhance(app.store, app.keys, meetingId, diarize);
            OpenAI api = new OpenAI(app.keys, app.store);
            return transcribe(MeetingAudio.load(app.store, meetingId, false), app.getCacheDir(),
                (file, seconds) -> api.transcribe(meetingId, file, null, seconds));
        } catch (SSLException | SocketTimeoutException | SocketException | UnknownHostException error) {
            throw connectionError(model);
        }
    }

    static String clip(QuibApp app, String meetingId, JSONObject segment, String model) throws Exception {
        check(model, false);
        Recording clip = MeetingAudio.selected(app.store, meetingId, segment);
        clip.validate();
        requireLength(clip);
        try {
            if (Scribe.MODEL.equals(model)) return Scribe.clip(app.store, app.keys, meetingId, clip);
            OpenAI api = new OpenAI(app.keys, app.store);
            JSONObject previous=segment.optJSONObject("lead");
            if(previous!=null){
                Recording lead=MeetingAudio.selected(app.store,meetingId,previous);
                lead.validate();
                try(ClipBoundary joined=ClipBoundary.manual(app.getCacheDir(),new File(segment.getString("file")),
                        clip.duration,new File(previous.getString("file")))){
                    String fresh=api.transcribe(meetingId,joined.file,null,joined.seconds);
                    return ClipBoundary.reconcile(previous.getString("text"),fresh);
                }
            }
            return submit(clip, app.getCacheDir(), (file, seconds) -> api.transcribe(meetingId, file, null, seconds));
        } catch (SSLException | SocketTimeoutException | SocketException | UnknownHostException error) {
            throw connectionError(model);
        }
    }

    private static IOException connectionError(String model) {
        String provider = Scribe.MODEL.equals(model) ? "ElevenLabs" : "OpenAI";
        return new IOException("Connection interrupted. Check " + provider + " usage before retrying.");
    }

    private static void requireLength(Recording part) throws IOException {
        if (part.bytes / 2 * 10 < part.rate)
            throw new IOException("Choose at least 0.1 seconds of saved audio.");
    }

    @FunctionalInterface interface Request { String send(File wav, double seconds) throws Exception; }

    private static String submit(Recording part, File cache, Request request) throws Exception {
        // Send a validated individual WAV as-is, including silence. Combining or
        // resampling larger intervals needs just one temporary file at a time.
        if (part.rows.size() == 1 && part.bytes + 44 <= 24_000_000L)
            return request.send(new File(part.rows.get(0).getString("file")), part.duration);
        File file = File.createTempFile("transcribe-", ".wav", cache);
        try {
            part.writeForOpenAI(file);
            return request.send(file, part.duration);
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    // Cut only between original clips. Balance the tail so a short last clip
    // gets context too. At 48 kHz 240 seconds is ~23 MB before multipart framing.
    static List<Recording> ranges(Recording audio) throws IOException {
        audio.validate();
        double limit = audio.rate <= 39_000 ? 300 : 240;
        List<Recording> result = new ArrayList<>();
        List<JSONObject> rows = audio.rows;
        for (int first = 0; first < rows.size();) {
            double start = rows.get(first).optDouble("start");
            double remaining = audio.end - start;
            double target = remaining / Math.ceil(remaining / limit);
            int until = first + 1;
            while (until < rows.size()) {
                double end = rows.get(until - 1).optDouble("end");
                if (audio.end - end < 0.1) { until = rows.size(); break; }
                if (end - start >= target || rows.get(until).optDouble("end") - start > limit) break;
                until++;
            }
            Recording part = audio.range(first, until);
            requireLength(part);
            if (part.duration > limit + 0.1)
                throw new IOException("A saved clip exceeds the transcription interval.");
            result.add(part);
            first = until;
        }
        return result;
    }

    static JSONObject transcribe(Recording audio, File cache, Request request) throws Exception {
        JSONArray turns = new JSONArray();
        StringBuilder text = new StringBuilder();
        for (Recording part : ranges(audio)) {
            String words = submit(part, cache, request).strip();
            if (words.isEmpty()) continue;
            if (text.length() > 0) text.append('\n');
            text.append(words);
            // OpenAI returns plain text. Store the actual submitted range,
            // never speaker names or estimated word-level timing.
            turns.put(J.obj("start",part.start,"end",part.end,"speaker","","text",words));
        }
        if (text.length() == 0) throw new IOException("OpenAI returned no speech for this recording.");
        return J.obj("model",GPT,"diarize",false,"text",text.toString(),"turns",turns);
    }
}

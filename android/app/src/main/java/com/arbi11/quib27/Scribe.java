package com.arbi11.quib27;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import javax.net.ssl.HttpsURLConnection;

/** One explicit enhancement of a saved meeting. No background retries or automatic uploads. */
final class Scribe {
    static final String MODEL = "scribe_v3";
    static final String ENDPOINT = "https://api.elevenlabs.io/v1/speech-to-text";

    private Scribe() {}

    static JSONObject enhance(Store store, KeyStore keys, String meetingId, boolean diarize) throws Exception {
        String key = keys.eleven();
        KeyStore.validateEleven(key);
        JSONObject meeting = store.session(meetingId);
        if (meeting.optInt("capture_active") != 0)
            throw new IllegalStateException("Finish saving the meeting before enhancing its transcript.");
        if (!(meeting.optDouble("duration", 0) >= 0.1))
            throw new IllegalArgumentException("ElevenLabs requires at least 100 ms of recorded audio.");

        // One request keeps speaker identities scoped to the entire meeting.
        File audio = File.createTempFile("scribe-", ".m4a", store.app.getCacheDir());
        try {
            MeetingAudio.write(store, meetingId, audio, "m4a");
            return request(store,meetingId,key,audio,meeting.optDouble("duration"),diarize,false);
        } finally {
            Files.deleteIfExists(audio.toPath());
        }
    }

    static String clip(Store store,KeyStore keys,String meetingId,MeetingAudio.Recording clip)throws Exception {
        String key=keys.eleven();
        KeyStore.validateEleven(key);
        // The caller has checked the timeline, WAV header, file length and canonical path.
        File audio=new File(clip.rows.get(0).getString("file"));
        return request(store,meetingId,key,audio,clip.duration,false,true).getString("text");
    }

    private static JSONObject request(Store store,String meetingId,String key,File file,double seconds,
                                      boolean diarize,boolean wav)throws Exception {
        String usage=store.startUsage(meetingId,"scribe",MODEL);
        try{
            JSONObject result=upload((HttpsURLConnection)new URL(ENDPOINT).openConnection(),key,file,diarize,wav);
            store.finishUsage(usage,J.obj("status","reported","audio_seconds",seconds,
                "usd",Math.ceil(seconds)*Enhancement.HOURLY_USD/3600.0,
                "pricing_date","2026-12-20","note","ElevenLabs base rate estimate"));
            return result;
        }finally{
            store.db().execSQL("UPDATE api_usage SET status='unreported',note='Check ElevenLabs for any charge.' "+
                "WHERE id=? AND status='started'",new Object[]{usage});
        }
    }

    static JSONObject upload(HttpsURLConnection connection, String key, File audio, boolean diarize)
            throws IOException {
        return upload(connection,key,audio,diarize,false);
    }

    static JSONObject upload(HttpsURLConnection connection,String key,File audio,boolean diarize,boolean wav)
            throws IOException {
        if (!ENDPOINT.equals(connection.getURL().toExternalForm()))
            throw new IOException("The ElevenLabs address is invalid.");
        KeyStore.validateEleven(key);
        long size = audio.length();
        if (size <= 0 || size >= 5_000_000_000L)
            throw new IOException("Choose a nonempty recording smaller than 5 GB for ElevenLabs.");

        String boundary = "quib" + J.id();
        String fields = part(boundary, "model_id", MODEL)
                + part(boundary, "diarize", Boolean.toString(diarize))
                + part(boundary, "timestamps_granularity", "word")
                + part(boundary, "tag_audio_events", "false");
        String format=wav?"recording.wav\"\r\nContent-Type: audio/wav":"recording.m4a\"\r\nContent-Type: audio/mp4";
        byte[] head = (fields + "--" + boundary + "\r\nContent-Disposition: form-data; "
                + "name=\"file\"; filename=\""+format+"\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
        try {
            connection.setConnectTimeout(30_000);
            connection.setReadTimeout(900_000);
            connection.setUseCaches(false);
            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setDoOutput(true);
            connection.setRequestProperty("xi-api-key", key);
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            connection.setFixedLengthStreamingMode(head.length + size + tail.length);
            try (InputStream input = new FileInputStream(audio); OutputStream output = connection.getOutputStream()) {
                output.write(head);
                input.transferTo(output);
                output.write(tail);
            }
            int status = connection.getResponseCode();
            // Avoid echoing API responses, request headers or meeting text into diagnostics.
            if (status != 200) throw failure(status);
            return ScribeResponse.read(connection.getInputStream(), diarize, wav);
        } catch (SocketTimeoutException e) {
            throw new IOException("ElevenLabs timed out. Check usage before trying again.");
        } finally {
            connection.disconnect();
        }
    }

    private static String part(String boundary, String name, String value) {
        return "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name
                + "\"\r\n\r\n" + value + "\r\n";
    }

    private static IOException failure(int status) {
        String message = switch (status) {
            case 401, 403 -> "Check the saved ElevenLabs key and its speech-to-text permission.";
            case 402, 429 -> "Check your ElevenLabs credits or usage limit before trying again.";
            case 413 -> "ElevenLabs rejected the recording size.";
            case 400, 422 -> "ElevenLabs could not transcribe this recording with Scribe v3.";
            default -> "Enhancement failed. Check ElevenLabs usage before trying again.";
        };
        return new IOException("ElevenLabs HTTP " + status + ". " + message);
    }
}

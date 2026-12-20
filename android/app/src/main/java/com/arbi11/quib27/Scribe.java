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
            return upload((HttpsURLConnection) new URL(ENDPOINT).openConnection(), key, audio, diarize);
        } finally {
            Files.deleteIfExists(audio.toPath());
        }
    }

    static JSONObject upload(HttpsURLConnection connection, String key, File audio, boolean diarize)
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
        byte[] head = (fields + "--" + boundary + "\r\nContent-Disposition: form-data; "
                + "name=\"file\"; filename=\"recording.m4a\"\r\nContent-Type: audio/mp4\r\n\r\n")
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
            return ScribeResponse.read(connection.getInputStream(), diarize);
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

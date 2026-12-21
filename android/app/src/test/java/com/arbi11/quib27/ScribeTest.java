package com.arbi11.quib27;

import static org.junit.Assert.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.cert.Certificate;
import javax.net.ssl.HttpsURLConnection;

public final class ScribeTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();

    private static final String SAMPLE = """
        {
          "words": [
            {"type":"word","speaker_id":"speaker_1","start":0.5,"end":0.8,"text":"Seventeen"},
            {"type":"spacing","text":" "},
            {"type":"word","speaker_id":"speaker_1","start":0.9,"end":1.2,"text":"loans?"},
            {"type":"word","speaker_id":"speaker_0","start":1.3,"end":2.1,"text":"Seventy."},
            {"type":"word","speaker_id":"speaker_1","start":2.3,"end":3.1,"text":"Understood."}
          ],
          "text":"Seventeen loans? Seventy. Understood.",
          "transcription_id": "server-only",
          "metadata":{"debug": ["never retain this"]}
        }
        """;

    private static JSONObject read(String json, boolean diarize) throws IOException {
        return ScribeResponse.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), diarize);
    }

    @Test public void groupsConsecutiveWordsAndMapsSpeakerByFirstAppearance() throws Exception {
        JSONObject result = read(SAMPLE, true);
        assertEquals("scribe_v3", result.getString("model"));
        assertTrue(result.getBoolean("diarize"));
        assertFalse(result.has("metadata"));
        assertFalse(result.has("transcription_id"));
        JSONArray turns = result.getJSONArray("turns");
        assertEquals(3, turns.length());
        assertEquals("Seventeen loans?", turns.getJSONObject(0).getString("text"));
        assertEquals("Speaker A", turns.getJSONObject(0).getString("speaker"));
        assertEquals("Speaker B", turns.getJSONObject(1).getString("speaker"));
        assertEquals("Speaker A", turns.getJSONObject(2).getString("speaker"));
        assertEquals(0.5, turns.getJSONObject(0).getDouble("start"), 0.0001);
        assertEquals(1.2, turns.getJSONObject(0).getDouble("end"), 0.0001);
    }

    @Test public void disabledIgnoresIdsAndPreservesExactSourceFormatting() throws Exception {
        JSONObject result = read(SAMPLE, false);
        JSONArray turns = result.getJSONArray("turns");
        assertFalse(result.getBoolean("diarize"));
        assertEquals(1, turns.length());
        assertEquals(result.getString("text"), turns.getJSONObject(0).getString("text"));
        assertEquals("", turns.getJSONObject(0).getString("speaker"));
    }

    @Test public void nullLabelsAndTimingsDoNotCreateIdentitiesOrInventTimestamps() throws Exception {
        JSONArray turns = read("""
            {"text":"合計は$12.04M。 Okay.","words":[
              {"type":"word","text":"合計は","speaker_id":null,"start":null},
              {"type":"word","text":"$12.04M。","speaker_id":null,"end":null},
              {"type":"word","text":"Okay.","speaker_id":"speaker_0","start":2,"end":1}]}
            """,true).getJSONArray("turns");
        assertEquals(2,turns.length());
        assertEquals("合計は$12.04M。",turns.getJSONObject(0).getString("text"));
        assertEquals("",turns.getJSONObject(0).getString("speaker"));
        assertTrue(turns.getJSONObject(0).isNull("start"));
        assertTrue(turns.getJSONObject(0).isNull("end"));
        assertTrue(turns.getJSONObject(1).isNull("end"));
    }

    @Test public void longPausesPreserveTimestampsEvenWithNoDiarization() throws Exception {
        JSONArray turns = read("""
            {"text":"One. Two.","words":[
              {"type":"word","text":"One.","start":1.0,"end":1.6},
              {"type":"word","text":"Two.","start":8,"end":9}]}
            """,false).getJSONArray("turns");
        assertEquals(2,turns.length());
        assertEquals(8,turns.getJSONObject(1).getDouble("start"),0);
    }

    @Test public void missingOrInconsistentWordListUsesAllTextWithoutGuessingSpeaker() throws Exception {
        for (String json : new String[]{
                "{\"text\":\"Corrected amount.\"}",
                "{\"text\":\"Corrected amount.\",\"words\":null}",
                """
                {"text":"Corrected amount.","words":[null,{"type":"word","text":"Corrected","speaker_id":"speaker_0"}]}
                """}) {
            JSONObject turn = read(json,true).getJSONArray("turns").getJSONObject(0);
            assertEquals("Corrected amount.",turn.getString("text"));
            assertEquals("",turn.getString("speaker"));
            assertTrue(turn.isNull("start"));
        }
    }

    @Test public void malformedResponsesCannotReplaceSavedTextOrExposeProviderData() {
        for (String value : new String[]{"", "{}", "{\"text\":\"\"}", "{\"text\":null}",
                "{\"text\":\"private\",\"words\":[", "{\"text\":\"private\"} garbage",
                "{\"text\":\"private\",\"text\":\"changed\"}"}) {
            IOException e = assertThrows(IOException.class, () -> read(value,true));
            assertFalse(e.getMessage().contains("private"));
        }
        String large = "{\"text\":\"" + "a".repeat(760_000) + "\"}";
        assertTrue(assertThrows(IOException.class, () -> read(large,true)).getMessage().contains("too large"));
    }

    @Test public void missingAndUnsafeKeysNeverEnterAnHttpHeader() {
        KeyStore.validateEleven("sk_example-only");
        for (String value : new String[]{"", " ", "key\r\nRequest: bad", "key\u0000", "a".repeat(6001)})
            assertThrows(IllegalArgumentException.class, () -> KeyStore.validateEleven(value));
    }

    static final class LocalConnection extends HttpsURLConnection {
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        final int status;
        String response=SAMPLE;
        boolean disconnected;
        LocalConnection(int status) throws Exception {this(Scribe.ENDPOINT,status);}
        LocalConnection(String address,int status) throws Exception {super(new URL(address));this.status=status;}
        @Override public void connect(){throw new AssertionError("No real connections");}
        @Override public void disconnect(){disconnected=true;}
        @Override public boolean usingProxy(){return false;}
        @Override public String getCipherSuite(){return null;}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
        @Override public int getResponseCode(){return status;}
        @Override public OutputStream getOutputStream(){return body;}
        @Override public InputStream getInputStream(){
            if(status!=200)throw new AssertionError("Do not read private error responses");
            return new ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8));
        }
        long length(){return fixedContentLengthLong;}
    }

    private File audio() throws IOException {
        File audio = files.newFile("private-meeting.m4a");
        Files.write(audio.toPath(),new byte[]{0,1,2,(byte)0xff});
        return audio;
    }

    @Test public void uploadIsSingleFileFixedLengthAndNeverRevealsNamesOrKeysInForm() throws Exception {
        File audio=audio();
        for(boolean diarize:new boolean[]{true,false}){
            LocalConnection c=new LocalConnection(200);
            JSONObject out=Scribe.upload(c,"key-test-only",audio,diarize);
            assertTrue(c.disconnected);
            assertFalse(c.getInstanceFollowRedirects());
            assertFalse(c.getUseCaches());
            assertEquals("POST",c.getRequestMethod());
            assertEquals("key-test-only",c.getRequestProperty("xi-api-key"));
            assertEquals(c.body.size(),c.length());
            String body=c.body.toString(StandardCharsets.ISO_8859_1);
            assertFalse(body.contains(audio.getName()));
            assertFalse(body.contains("key-test-only"));
            assertTrue(body.contains("name=\"model_id\"\r\n\r\nscribe_v3\r\n"));
            assertTrue(body.contains("name=\"diarize\"\r\n\r\n"+diarize+"\r\n"));
            assertTrue(body.contains("name=\"timestamps_granularity\"\r\n\r\nword\r\n"));
            assertTrue(body.contains("name=\"tag_audio_events\"\r\n\r\nfalse\r\n"));
            assertTrue(body.contains("Content-Type: audio/mp4\r\n\r\n\u0000\u0001\u0002\u00ff\r\n--"));
            assertEquals(diarize,out.getBoolean("diarize"));
        }
    }

    @Test public void manualClipAcceptsAnEmptyTextResultAndSendsOnlyAWav() throws Exception {
        LocalConnection c=new LocalConnection(200);
        c.response="{\"text\":\"\",\"words\":[]}";
        JSONObject result=Scribe.upload(c,"test",audio(),false,true);
        assertEquals("",result.getString("text"));
        assertTrue(c.disconnected);
        String body=c.body.toString(StandardCharsets.ISO_8859_1);
        assertTrue(body.contains("filename=\"recording.wav\"\r\nContent-Type: audio/wav"));
        assertTrue(body.contains("name=\"diarize\"\r\n\r\nfalse\r\n"));
        assertFalse(body.contains("prompt"));
        assertFalse(body.contains("private-meeting"));
        assertThrows(IOException.class,()->read(c.response,false));
    }

    @Test public void refusesWrongDestinationOrEmptyRecordingBeforeWritingCredentialsOrAudio() throws Exception {
        LocalConnection wrong = new LocalConnection("https://example.invalid/",200);
        File audio = audio();
        assertThrows(IOException.class, () -> Scribe.upload(wrong,"secret",audio,true));
        assertNull(wrong.getRequestProperty("xi-api-key"));
        assertEquals(0,wrong.body.size());
        LocalConnection right = new LocalConnection(200);
        File empty = files.newFile();
        assertThrows(IOException.class, () -> Scribe.upload(right,"secret",empty,true));
        assertNull(right.getRequestProperty("xi-api-key"));
        assertEquals(0,right.body.size());
    }

    @Test public void longSingleSpeakerTextIsSplitIntoReadableContiguousTurns() throws Exception {
        StringBuilder json = new StringBuilder("{\"words\":[");
        for(int i=0;i<5000;i++){
            if(i>0)json.append(',');
            json.append("{\"type\":\"word\",\"text\":\"Atlas\",\"speaker_id\":\"speaker_1\"}");
        }
        String text = "Atlas ".repeat(5000).trim();
        json.append("],\"text\":\"").append(text).append("\"}");
        JSONArray turns=read(json.toString(),true).getJSONArray("turns");
        assertTrue(turns.length()>1);
        StringBuilder transcript=new StringBuilder();
        for(int i=0;i<turns.length();i++) {
            JSONObject turn = turns.getJSONObject(i);
            assertEquals("Speaker A",turn.getString("speaker"));
            transcript.append(turn.getString("text")).append(' ');
        }
        assertEquals(text,transcript.toString().trim());
    }

    @Test public void redirectsAndHttpErrorsAreTerminalAndNoRawErrorIsDisplayed() throws Exception {
        File audio=audio();
        for(int status:new int[]{302,307,400,401,403,413,422,429,500}){
            LocalConnection c=new LocalConnection(status);
            IOException e=assertThrows(IOException.class,()->Scribe.upload(c,"secret",audio,true));
            assertTrue(c.disconnected);
            assertFalse(c.getInstanceFollowRedirects());
            assertFalse(e.getMessage().contains("secret"));
            assertTrue(e.getMessage().contains(String.valueOf(status)));
        }
    }
}

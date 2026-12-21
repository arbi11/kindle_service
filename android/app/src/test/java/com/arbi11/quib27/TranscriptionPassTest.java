package com.arbi11.quib27;

import com.arbi11.quib27.MeetingAudio.Recording;
import com.arbi11.quib27.ScribeTest.LocalConnection;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import static org.junit.Assert.*;

public class TranscriptionPassTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private final List<JSONObject> rows = new ArrayList<>();
    private double length;

    private File append(int rate, double seconds) throws IOException {
        int ordinal = rows.size()+1;
        Wav.Writer writer = new Wav.Writer(temp.getRoot(),ordinal,rate);
        int size = (int)Math.round(rate*seconds)*2;
        try (writer) {
            // Sparse zeroes represent audio which live mode would have skipped.
            writer.stream.setLength(44L+size);
            writer.bytes=size;
        }
        double start=length;
        length+=size/(2.0*rate);
        rows.add(J.obj("file",writer.complete.getAbsolutePath(),"ordinal",ordinal,"start",start,"end",length));
        return writer.complete;
    }

    private Recording recording() throws IOException {
        return new Recording(temp.getRoot(),length,rows);
    }

    @Test public void wholeMeetingIncludesAllNineBlankClipsAndTail() throws Exception {
        for (int i=0;i<17;i++) append(16000,15);
        append(16000,5);
        File cache=temp.newFolder();
        List<Double> durations=new ArrayList<>();
        JSONObject result=TranscriptionPass.transcribe(recording(),cache,(wav,duration)->{
            durations.add(duration);
            assertEquals(44 + 260*32000,wav.length());
            return "Recovered";
        });
        assertEquals(List.of(260.0),durations);
        assertEquals("gpt-transcribe",result.getString("model"));
        assertEquals("Recovered",result.getString("text"));
        assertFalse(result.getBoolean("diarize"));
        assertEquals(0,Objects.requireNonNull(cache.list()).length);
        JSONObject first=result.getJSONArray("turns").getJSONObject(0);
        assertEquals(0,first.getDouble("start"),0);
        assertEquals(260,first.getDouble("end"),0);
        assertEquals("",first.getString("speaker"));
        // A selected silent clip is submitted on its own, with its original absolute times.
        Recording single=recording().range(8,9);
        JSONObject clip=TranscriptionPass.transcribe(single,cache,(wav,duration)->{
            assertEquals("clip-000009.wav",wav.getName());
            assertEquals(15,duration,0);
            return "One";
        });
        assertEquals(120,clip.getJSONArray("turns").getJSONObject(0).getDouble("start"),0);
        assertEquals(5,recording().range(17,18).duration,0);
    }

    @Test public void failedSecondRequestNeverRetriesOrProducesPartialSuccess() throws Exception {
        for(int i=0;i<5;i++) append(8000,90);
        append(8000,.01);
        File cache=temp.newFolder();
        List<Double> durations=new ArrayList<>();
        assertThrows(IOException.class,()->TranscriptionPass.transcribe(recording(),cache,(wav,duration)->{
            durations.add(duration);
            if(durations.size()>1)throw new IOException("timeout");
            return "First interval";
        }));
        assertEquals(List.of(270.0,180.01),durations);
        assertEquals(0,Objects.requireNonNull(cache.list()).length);
        JSONObject output=TranscriptionPass.transcribe(recording(),cache,(wav,duration)->duration>200 ? "First" : "Second");
        assertEquals("First\nSecond",output.getString("text"));
        JSONArray turns=output.getJSONArray("turns");
        assertEquals(270,turns.getJSONObject(0).getDouble("end"),0);
        assertEquals(270,turns.getJSONObject(1).getDouble("start"),0);
        assertEquals(450.01,turns.getJSONObject(1).getDouble("end"),0);
    }

    @Test public void catchesTruncatedLateClipBeforeAnyBillableCall() throws Exception {
        for(int i=0;i<4;i++) append(8000,90);
        File tail=append(8000,5);
        try(RandomAccessFile file=new RandomAccessFile(tail,"rw")){file.setLength(tail.length()-2);}
        assertThrows(IOException.class,()->TranscriptionPass.transcribe(recording(),temp.getRoot(),
            (wav,duration)->{throw new AssertionError("Attempted upload");}));
        // An unaffected selected clip can still be used independently.
        recording().range(2,3).validate();
    }

    @Test public void highRateImportIsBoundedAndIncludesFractionalTail() throws Exception {
        append(192000,90);
        append(192000,90);
        append(192000,90);
        append(192000,.25);
        File cache=temp.newFolder();
        List<Double> durations=new ArrayList<>();
        TranscriptionPass.transcribe(recording(),cache,(wav,duration)->{
            durations.add(duration);
            assertTrue(wav.length()<25_000_000L);
            try(InputStream in=Files.newInputStream(wav.toPath())){
                ByteBuffer head=ByteBuffer.wrap(in.readNBytes(44)).order(ByteOrder.LITTLE_ENDIAN);
                assertEquals(48000,head.getInt(24));
                assertEquals(Math.round(duration*96000),head.getInt(40));
                assertEquals(44+head.getInt(40),wav.length());
            }
            return "Words";
        });
        assertEquals(List.of(180.0,90.25),durations);
    }

    @Test public void refusesSubMinimumClipUnknownModelAndCrossMeetingRows() throws Exception {
        append(16000,.05);
        assertThrows(IOException.class,()->TranscriptionPass.ranges(recording()));
        assertThrows(IOException.class,()->MeetingAudio.selected(null,"first",
            J.obj("id","seg_second_1","meeting_id","second","ordinal",1)));
        assertThrows(IllegalArgumentException.class,()->TranscriptionPass.full(null,"first","gpt-transcribe",true));
        assertThrows(IllegalArgumentException.class,()->TranscriptionPass.full(null,"first","unlisted",false));
    }

    @Test public void manualOpenAIUploadOmitsContextAndNeverEchoesPrivateDetails() throws Exception {
        String endpoint="https://api.openai.com/v1/audio/transcriptions";
        File file=append(8000,1);
        OpenAI api=new OpenAI(null,null);
        LocalConnection c=new LocalConnection(endpoint,200);
        c.response="{\"text\":\"Recognized\"}";
        assertEquals("Recognized",api.upload(c,"boundary",file,null).getString("text"));
        String body=c.body.toString(StandardCharsets.ISO_8859_1);
        assertFalse(body.contains(file.getName()));
        assertFalse(body.contains("prompt"));
        assertTrue(body.contains("name=\"model\"\r\n\r\ngpt-transcribe\r\n--boundary\r\n"));
        assertTrue(body.contains("filename=\"segment.wav\"\r\nContent-Type: audio/wav\r\n\r\nRIFF"));
        assertEquals(c.body.size(),c.length());
        LocalConnection wrong=new LocalConnection("https://example.invalid",200);
        assertThrows(IOException.class,()->api.upload(wrong,"boundary",file,null));
        assertEquals(0,wrong.body.size());
        LocalConnection bad=new LocalConnection(endpoint,503);
        IOException failure=assertThrows(IOException.class,()->api.upload(bad,"boundary",file,null));
        assertTrue(failure.getMessage().contains("503"));
        assertFalse(failure.getMessage().contains(file.getName()));
    }
}

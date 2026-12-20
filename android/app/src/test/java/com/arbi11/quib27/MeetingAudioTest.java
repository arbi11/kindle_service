package com.arbi11.quib27;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.*;

import static org.junit.Assert.*;

public class MeetingAudioTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private final List<JSONObject> rows=new ArrayList<>();
    private double duration;

    private File append(int rate,byte[] pcm)throws Exception {
        int number=rows.size()+1;
        Wav.Writer writer=new Wav.Writer(temp.getRoot(),number,rate);
        try(writer){writer.write(pcm,0,pcm.length);}
        double start=duration;
        duration+=pcm.length/(2.0*rate);
        rows.add(J.obj("ordinal",number,"start",start,"end",duration,"file",writer.complete.getAbsolutePath()));
        return writer.complete;
    }

    private MeetingAudio.Recording recording()throws IOException {
        return new MeetingAudio.Recording(temp.getRoot(),duration,rows);
    }

    @Test public void joinsUntranscribedSilentAndShortClipsWithoutDroppingASample()throws Exception {
        byte[] speech=new byte[15*16000*2],quiet=new byte[32000],end={42,0,0,-128};
        new Random(7).nextBytes(speech);
        File first=append(16000,speech);
        append(16000,quiet);
        append(16000,end);
        File out=temp.newFile();
        recording().write(out,"wav");
        byte[] file=Files.readAllBytes(out.toPath());
        ByteBuffer buffer=ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(44+speech.length+quiet.length+end.length,file.length);
        assertEquals(file.length-8,buffer.getInt(4));
        assertEquals(16000,buffer.getInt(24));
        assertEquals(file.length-44,buffer.getInt(40));
        buffer.position(44);
        for(byte[] pcm:List.of(speech,quiet,end)){
            byte[] found=new byte[pcm.length];
            buffer.get(found);
            assertArrayEquals(pcm,found);
        }
        assertEquals(speech.length+44,first.length());
    }

    @Test public void preservesTheImportedSampleRateAndFractionalClipLengths()throws Exception {
        for(int n:new int[]{44101,32769,7,24003})append(44100,new byte[2*n]);
        File out=new File(temp.getRoot(),"merged.wav");
        recording().write(out,"wav");
        assertEquals(44+2*(44101+32769+7+24003),out.length());
        assertEquals(44100,ByteBuffer.wrap(Files.readAllBytes(out.toPath())).order(ByteOrder.LITTLE_ENDIAN).getInt(24));
    }

    @Test public void rejectsMissingTruncatedMismatchedAndOutOfScopeAudioAndDiscardsPartials()throws Exception {
        append(16000,new byte[512]);
        File second=append(16000,new byte[256]);
        File out=new File(temp.getRoot(),"invalid.wav");
        JSONObject item=rows.get(1);
        item.put("ordinal",3);
        assertThrows(IOException.class,()->recording().write(out,"wav"));
        item.put("ordinal",2).put("start",0);
        assertThrows(IOException.class,()->recording().write(out,"wav"));
        item.put("start",rows.get(0).getDouble("end")).put("file",rows.get(0).getString("file"));
        assertThrows(IOException.class,()->recording().write(out,"wav"));
        item.put("file",second.getAbsolutePath());
        try(RandomAccessFile edit=new RandomAccessFile(second,"rw")){edit.setLength(second.length()-2);}
        assertThrows(IOException.class,()->recording().write(out,"wav"));
        assertFalse(out.exists());
        Files.delete(second.toPath());
        assertThrows(IOException.class,()->recording().write(out,"wav"));
        rows.remove(1);
        assertThrows(IOException.class,()->recording().write(out,"wav")); // Missing tail still in session.duration.
        assertFalse(out.exists());
    }

    @Test public void refusesDamagedHeadersMixedRatesAndExistingFiles()throws Exception {
        File first=append(16000,new byte[512]);
        append(48000,new byte[512]);
        long original=first.length();
        assertThrows(IOException.class,()->recording().write(first,"wav"));
        assertEquals(original,first.length());
        File out=temp.newFile();
        assertThrows(IOException.class,()->recording().write(out,"wav"));
        assertFalse(out.exists());
        try(RandomAccessFile edit=new RandomAccessFile(first,"rw")){edit.seek(22);edit.write(2);}
        assertThrows(IOException.class,this::recording);
    }

    @Test public void rejectsOversizedRiffBeforeWriting()throws Exception {
        append(192000,new byte[32]);
        duration=21600;
        File out=temp.newFile();
        IOException error=assertThrows(IOException.class,()->recording().write(out,"wav"));
        assertTrue(error.getMessage().contains("M4A"));
        assertFalse(out.exists());
    }

    @Test public void keepsNormalRatesAndAvoidsResamplingLossAtChunkBoundaries()throws Exception {
        for(int rate:new int[]{8000,16000,44100,48000})assertEquals(rate,MeetingAac.sampleRate(rate));
        assertEquals(48000,MeetingAac.sampleRate(192000));
        assertEquals(32000,MeetingAac.bitRate(8000));
        byte[] data=new byte[96001*2];
        new Random(3).nextBytes(data);
        byte[] one=convert(data,96001,48000,data.length),split=convert(data,96001,48000,114);
        assertArrayEquals(one,split);
        assertEquals(48000*2,one.length);
        // Preserve signed values and the last unpaired sample across a buffer split.
        byte[] signed={0,-128,0,-128,-1,127,-1,127,9,0};
        assertArrayEquals(new byte[]{0,-128,-1,127,9,0},convert(signed,96000,48000,6));
    }

    private static byte[] convert(byte[] bytes,int source,int target,int stride)throws Exception {
        ByteArrayOutputStream result=new ByteArrayOutputStream();
        MeetingAac.Downsample filter=new MeetingAac.Downsample(source,target,(b,n)->result.write(b,0,n));
        for(int i=0;i<bytes.length;i+=stride){
            byte[] chunk=Arrays.copyOfRange(bytes,i,Math.min(bytes.length,i+stride));
            filter.write(chunk,chunk.length);
        }
        filter.finish();
        return result.toByteArray();
    }
}

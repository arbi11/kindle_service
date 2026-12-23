package com.arbi11.quib27;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.function.IntUnaryOperator;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class PcmActivityTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();

    private File clip(int rate,int samples,IntUnaryOperator amplitude)throws IOException{
        File file=temp.newFile();
        ByteBuffer b=ByteBuffer.allocate(44+samples*2).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(36+samples*2).putInt(0x45564157).putInt(0x20746d66);
        b.putInt(16).putShort((short)1).putShort((short)1).putInt(rate).putInt(rate*2);
        b.putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(samples*2);
        for(int i=0;i<samples;i++)b.putShort((short)amplitude.applyAsInt(i));
        Files.write(file.toPath(),b.array());
        return file;
    }

    @Test public void shortTailOverlapChangesOnlyTheTemporaryUpload()throws Exception{
        File previous=clip(16000,16000,i->(int)(800*Math.sin(2*Math.PI*i/16)));
        File tail=clip(16000,4800,i->(int)(2000*Math.sin(2*Math.PI*i/16)));
        byte[] original=Files.readAllBytes(tail.toPath());
        File temporary;
        try(ClipBoundary joined=ClipBoundary.prepare(temp.getRoot(),tail,.3,previous)){
            temporary=joined.file;
            assertEquals(150,joined.leadMs);
            assertEquals(.45,joined.seconds,.0001);
            assertEquals(44+2*7200,temporary.length());
            byte[] upload=Files.readAllBytes(temporary.toPath());
            assertArrayEquals(java.util.Arrays.copyOfRange(original,44,original.length),
                java.util.Arrays.copyOfRange(upload,44+2*2400,upload.length));
        }
        assertFalse(temporary.exists());
        assertArrayEquals(original,Files.readAllBytes(tail.toPath()));
        assertEquals("possible_speech",Recognition.blankReason(PcmActivity.blankActivity(tail)));
        File quiet=clip(16000,16000,i->i%2==0?9:-9);
        assertEquals("quiet",Recognition.blankReason(PcmActivity.blankActivity(quiet)));
        try(ClipBoundary joined=ClipBoundary.prepare(temp.getRoot(),tail,.3,quiet)){
            assertEquals(tail,joined.file);
            assertEquals(0,joined.leadMs);
        }
        try(ClipBoundary manual=ClipBoundary.manual(temp.getRoot(),previous,1,quiet)){
            assertEquals(500,manual.leadMs);
        }
    }

    @Test public void ignoresDigitalSilenceAndNearZeroNoiseWithOffset()throws Exception{
        assertFalse(PcmActivity.hasSignal(clip(16000,16000,i->0)));
        assertFalse(PcmActivity.hasSignal(clip(16000,16000,i->-32000)));
        assertFalse(PcmActivity.hasSignal(clip(44100,44101,i->i%5-2)));
        assertFalse(PcmActivity.hasSignal(clip(48000,48000,i->i%5+500)));
    }

    @Test public void ignoresAnIsolatedClickEvenAcrossFrameBoundary()throws Exception{
        assertFalse(PcmActivity.hasSignal(clip(16000,16000,i->i==1599?-32768:i==1600?32767:0)));
        assertFalse(PcmActivity.hasSignal(clip(48000,48000,i->i<70?-26000:0)));
    }

    @Test public void distinguishesLowNoiseAndClicksFromSpeechLevelBursts()throws Exception{
        for(int rate:new int[]{8000,16000,44100,48000,192000}){
            java.util.Random random=new java.util.Random(88);
            File floor=clip(rate,rate,i->random.nextBoolean()?12:-12);
            assertTrue(PcmActivity.hasSignal(floor));
            assertEquals(PcmActivity.Level.LOW,PcmActivity.measure(floor));
            File clicks=clip(rate,rate,i->i==5||i==rate/2?3000:0);
            assertEquals(PcmActivity.Level.LOW,PcmActivity.measure(clicks));
            File word=clip(rate,rate,i->i<rate*9/10?8:(int)(500*Math.sin(2*Math.PI*500*i/rate)));
            assertEquals(PcmActivity.Level.CLEAR,PcmActivity.measure(word));
        }
    }

    @Test public void liveWatchAccumulatesTimeAcrossFlushedClipsAndResetsOnSpeech(){
        PcmActivity.Watch watch=new PcmActivity.Watch();
        assertFalse(watch.changed(PcmActivity.Level.LOW,15*32000));
        assertFalse(watch.changed(PcmActivity.Level.SILENT,4*32000));
        assertTrue(watch.changed(PcmActivity.Level.LOW,11*32000));
        assertTrue(watch.warning());
        assertFalse(watch.changed(PcmActivity.Level.LOW,15*32000));
        assertTrue(watch.changed(PcmActivity.Level.CLEAR,2*32000));
        assertFalse(watch.warning());
        assertFalse(watch.changed(PcmActivity.Level.LOW,15*32000));
    }

    @Test public void keepsQuietModulationAtMicrophoneAndImportRates()throws Exception{
        for(int rate:new int[]{8000,16000,44100,48000,192000}){
            File audio=clip(rate,rate+3,i->i<rate*9/10?0:
                (int)Math.round(4*Math.sin(2*Math.PI*260*i/rate)));
            assertTrue("quiet ending at "+rate,PcmActivity.hasSignal(audio));
            assertEquals(PcmActivity.Level.CLEAR,PcmActivity.measure(audio));
        }
    }

    @Test public void preservesSoftTailAfterLongSilenceWithoutModifyingRecording()throws Exception{
        File audio=clip(16000,90*16000,i->i<90*16000-650?0:
            (int)(-19000+24*Math.sin(2*Math.PI*180*i/16000)));
        byte[] before=Files.readAllBytes(audio.toPath());
        assertTrue(PcmActivity.hasSignal(audio));
        assertArrayEquals(before,Files.readAllBytes(audio.toPath()));
    }

    @Test public void uncertainLayoutOrTruncatedContentPassesThrough()throws Exception{
        assertTrue(PcmActivity.hasSignal(temp.newFile()));
        assertEquals(PcmActivity.Level.UNKNOWN,PcmActivity.measure(temp.newFile()));
        assertTrue(PcmActivity.hasSignal(clip(4000,4000,i->0)));
        for(int field:new int[]{0,4,8,12,16,20,22,24,28,32,34,36,40}){
            File audio=clip(16000,1600,i->0);
            try(RandomAccessFile f=new RandomAccessFile(audio,"rw")){
                f.seek(field);
                f.write(9);
            }
            assertTrue("unexpected header at "+field,PcmActivity.hasSignal(audio));
        }
    }
}

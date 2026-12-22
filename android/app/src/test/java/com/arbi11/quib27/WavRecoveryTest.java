package com.arbi11.quib27;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.*;

public class WavRecoveryTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();

    private Wav.Writer interrupted(int ordinal,int rate,byte[] samples)throws IOException {
        Wav.Writer writer=new Wav.Writer(temp.getRoot(),ordinal,rate);
        writer.write(samples,0,samples.length);
        writer.stream.close(); // Process died before publishing a complete header.
        return writer;
    }

    @Test public void longRecordingKeepsPartialTailAndItsCaptureTime()throws Exception {
        File folder=temp.getRoot();
        byte[] pcm={1,2,3,4,5}; // Incomplete final sample.
        Wav.Writer writer=interrupted(1440,16000,pcm);
        assertTrue(writer.partial.setLastModified(1700000000000L));
        Wav.Tail tail=Wav.recoverNext(folder,1440,true);
        assertEquals(1700000000000L,tail.capturedAt());
        assertEquals(16000,tail.rate());
        assertEquals(4,tail.bytes());
        assertFalse(writer.partial.exists());
        byte[] saved=Files.readAllBytes(tail.file().toPath());
        assertEquals(48,saved.length);
        assertEquals(4,ByteBuffer.wrap(saved).order(ByteOrder.LITTLE_ENDIAN).getInt(40));
        assertArrayEquals(new byte[]{1,2,3,4},Arrays.copyOfRange(saved,44,48));
        assertNull(Wav.recoverNext(folder,1441,true));
    }

    @Test public void durableClipWinsOverStalePartialAndCannotBeOverwritten()throws Exception {
        File folder=temp.getRoot();
        Wav.Writer writer=new Wav.Writer(folder,12,16000);
        try(writer){writer.write(new byte[]{42,0},0,2);}
        writer.close();
        byte[] original=Files.readAllBytes(writer.complete.toPath());
        assertThrows(IOException.class,()->new Wav.Writer(folder,12,16000));
        Files.write(writer.partial.toPath(),new byte[110]);
        assertNull(Wav.recoverNext(folder,11,true)); // Don't invent a missing interval.
        Wav.Tail tail=Wav.recoverNext(folder,12,true);
        assertEquals(2,tail.bytes());
        assertArrayEquals(original,Files.readAllBytes(tail.file().toPath()));
        assertTrue(writer.partial.isFile());
    }

    @Test public void malformedClipIsPreservedForRecovery()throws Exception {
        File folder=temp.getRoot();
        Wav.Writer writer=interrupted(1,16000,new byte[]{1,2,3,4});
        try(RandomAccessFile f=new RandomAccessFile(writer.partial,"rw")){f.seek(22);f.write(2);}
        byte[] original=Files.readAllBytes(writer.partial.toPath());
        assertThrows(IOException.class,()->Wav.recoverNext(folder,1,true));
        assertThrows(IOException.class,()->new Wav.Writer(folder,1,16000));
        assertArrayEquals(original,Files.readAllBytes(writer.partial.toPath()));
    }

    @Test public void emptyPartialIsNotSpeechAndImportedAudioRetainsItsRate()throws Exception {
        File folder=temp.getRoot();
        interrupted(1,16000,new byte[0]);
        assertNull(Wav.recoverNext(folder,1,true));
        interrupted(1,48000,new byte[]{1,2,3,4});
        assertThrows(IOException.class,()->Wav.recoverNext(folder,1,true));
        assertEquals(48000,Wav.recoverNext(folder,1,false).rate());
    }
}

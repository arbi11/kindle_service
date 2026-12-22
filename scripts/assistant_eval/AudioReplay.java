package com.arbi11.quib27;

import java.io.*;
import java.util.*;

/** Offline PCM input only. Each frame has a length and a transcript-present bit. */
public final class AudioReplay {
    public static void main(String[] args)throws IOException {
        DataInputStream input=new DataInputStream(new BufferedInputStream(System.in));
        PcmActivity.Watch watch=new PcmActivity.Watch();
        byte[] pcm=new byte[15*32000];
        int text=0,clear=0,held=0,skipped=0,unlabelled=0,alerts=0;
        // A prefix replay can omit held windows before selecting passages.
        BitSet excluded=new BitSet();
        int index=0;
        for(int size;(size=input.readInt())!=0;){
            if(size<0||size>pcm.length||size%2!=0)throw new IOException("Invalid PCM window.");
            boolean transcript=input.readBoolean();
            input.readFully(pcm,0,size);
            PcmActivity.Meter meter=new PcmActivity.Meter(16000);
            meter.add(pcm,0,size);
            PcmActivity.Level level=meter.level();
            if(watch.changed(level,size)&&watch.warning())alerts++;
            if(transcript&&(size<3200||level==PcmActivity.Level.SILENT||level==PcmActivity.Level.LOW))
                excluded.set(index);
            index++;
            if(!transcript){unlabelled++;continue;}
            text++;
            if(size<3200||level==PcmActivity.Level.SILENT)skipped++;
            else if(level==PcmActivity.Level.LOW)held++;
            else clear++;
        }
        System.out.printf(Locale.ROOT,
            "{\"text_windows\":%d,\"passed_input_check\":%d,\"held_for_low_input\":%d,"+
            "\"skipped_short_or_silent\":%d,\"windows_without_text\":%d,\"low_input_alerts\":%d,\"excluded\":\"%s\"}%n",
            text,clear,held,skipped,unlabelled,alerts,Base64.getEncoder().encodeToString(excluded.toByteArray()));
    }
}

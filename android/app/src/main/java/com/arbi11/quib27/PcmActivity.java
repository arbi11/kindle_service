package com.arbi11.quib27;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;

/** Skip only near-silence and isolated clicks. This does not classify speech. */
final class PcmActivity {
    private PcmActivity() {}
    // About -82 dBFS. Prefer sending uncertain or quiet clips to transcription.
    private static final double RMS_FLOOR=2.5;

    static boolean hasSignal(File file)throws IOException {
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(file),32768))){
            // Only filter the canonical little-endian, mono PCM16 clips written
            // by Wav.Writer. Leave other layouts to the transcription service.
            byte[] header=new byte[44];
            in.readFully(header);
            ByteBuffer h=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            int rate=h.getInt(24),bytes=h.getInt(40);
            if(!"RIFF".equals(new String(header,0,4,StandardCharsets.US_ASCII))||
               !"WAVEfmt ".equals(new String(header,8,8,StandardCharsets.US_ASCII))||
               !"data".equals(new String(header,36,4,StandardCharsets.US_ASCII))||
               h.getInt(16)!=16||h.getShort(20)!=1||h.getShort(22)!=1||
               rate<8000||rate>192000||h.getInt(28)!=rate*2||
               h.getShort(32)!=2||h.getShort(34)!=16||bytes<0||(bytes&1)!=0||
               file.length()!=44L+bytes||h.getInt(4)!=36L+bytes)return true;

            // Local windows retain short, quiet words after long stretches of
            // silence. One click can straddle two adjacent 10 ms windows.
            byte[] frame=new byte[2*(rate/100)];
            int firstActive=-1;
            for(int index=0;bytes>0;index++){
                int size=Math.min(bytes,frame.length);
                in.readFully(frame,0,size);
                bytes-=size;
                if(active(frame,size)){
                    if(firstActive<0)firstActive=index;
                    else if(index-firstActive>=2)return true;
                }
            }
            return false;
        }catch(EOFException truncated){return true;}
    }

    private static boolean active(byte[] frame,int bytes){
        long sum=0,squares=0;
        for(int i=0;i<bytes;i+=2){
            int sample=(frame[i]&255)|(frame[i+1]<<8);
            sum+=sample;
            squares+=(long)sample*sample;
        }
        // Subtract the DC offset before comparing power, even for a clipped mic.
        int samples=bytes/2;
        double mean=(double)sum/samples;
        return (double)squares/samples-mean*mean>RMS_FLOOR*RMS_FLOOR;
    }
}

package com.arbi11.quib27;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;

/** Local input-quality check, not speaker detection. Only SILENT skips ASR. */
final class PcmActivity {
    private PcmActivity() {}
    enum Level { SILENT, LOW, CLEAR, UNKNOWN }
    // About -82 dBFS. Prefer sending uncertain or quiet clips to transcription.
    private static final double RMS_FLOOR=2.5;

    static boolean hasSignal(File file)throws IOException {
        return measure(file)!=Level.SILENT;
    }

    static Level measure(File file)throws IOException {return measure(file,false);}
    // Recheck a blank recognition result with a stricter, longer activity
    // threshold. Treat this only as a review hint, never evidence of speech.
    static Level blankActivity(File file)throws IOException {return measure(file,true);}
    private static Level measure(File file,boolean blank)throws IOException {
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
               file.length()!=44L+bytes||h.getInt(4)!=36L+bytes)return Level.UNKNOWN;

            // Local windows retain short, quiet words after long stretches of
            // silence. One click can straddle two adjacent 10 ms windows.
            byte[] frame=new byte[2*(rate/100)];
            Meter meter=new Meter(rate);
            while(bytes>0){
                int size=Math.min(bytes,frame.length);
                in.readFully(frame,0,size);
                bytes-=size;
                meter.add(frame,0,size);
                if(!blank&&meter.clear())return Level.CLEAR;
            }
            return blank?meter.blankActivity():meter.level();
        }catch(EOFException truncated){return Level.UNKNOWN;}
    }

    // A low constant noise floor can pass the near-silence check. Look for
    // multiple frames of energy in the voice band before trusting ASR text.
    // Use frame counts instead of clip RMS so a soft word after a pause counts.
    static final class Meter {
        private final int size;
        private final double bass,treble;
        private int frames,samples,first=-1,voiced,strong,active;
        private long sum,squares;
        private double baseline,filtered,power;
        private boolean signal;

        Meter(int rate){
            size=rate/100;
            bass=1-Math.exp(-2*Math.PI*280/rate);
            treble=1-Math.exp(-2*Math.PI*3400/rate);
        }
        void add(byte[] pcm,int offset,int bytes){
            for(int i=offset;i+1<offset+bytes;i+=2){
                int sample=(pcm[i]&255)|(pcm[i+1]<<8);
                sum+=sample;
                squares+=(long)sample*sample;
                if(frames==0&&samples==0)baseline=sample;
                baseline+=bass*(sample-baseline);
                filtered+=treble*(sample-baseline-filtered);
                power+=filtered*filtered;
                if(++samples==size)finishFrame();
            }
        }
        private void finishFrame(){
            double mean=(double)sum/samples;
            if((double)squares/samples-mean*mean>RMS_FLOOR*RMS_FLOOR){
                if(first<0)first=frames;
                if(frames-first>=2)signal=true;
                active++;
                if(power>samples*18.0*18)voiced++;  // approximately -65 dBFS
                if(power>samples*160.0*160)strong++; // approximately -46 dBFS
            }
            frames++;
            samples=0;sum=squares=0;power=0;
        }
        boolean clear(){return signal&&(voiced>=12||strong>=4);}
        Level blankActivity(){
            Level signal=level();
            if(signal!=Level.CLEAR)return signal;
            // Short clicks and a constant low noise floor are common on laptop feeds.
            return strong>=8||voiced>=20&&voiced*10<frames*9 ? Level.CLEAR : Level.LOW;
        }
        Level level(){
            if(samples>0)finishFrame();
            if(!signal)return Level.SILENT;
            // Give short tails and quiet words against a digital silence
            // baseline the benefit of the doubt, even below the band floor.
            if(clear()||voiced>=Math.max(3,frames/4)||active>=6&&active*2<frames)return Level.CLEAR;
            return Level.LOW;
        }
    }

    // Run independently of ASR. A network timeout must not delay a warning.
    static final class Watch {
        private int quietBytes;
        private boolean warning;
        boolean changed(Level level,int bytes){
            if(level==Level.SILENT||level==Level.LOW)quietBytes+=bytes;
            else quietBytes=0;
            boolean was=warning;
            warning=quietBytes>=30*16000*2;
            return was!=warning;
        }
        boolean warning(){return warning;}
    }
}

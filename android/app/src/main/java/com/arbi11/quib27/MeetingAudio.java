package com.arbi11.quib27;

import org.json.JSONObject;
import java.io.*;
import java.nio.*;
import java.util.*;

/** The saved recording is a timeline of mono PCM16 clips, including silent and untranscribed ones. */
final class MeetingAudio {
    private MeetingAudio() {}
    private static final long RIFF_LIMIT=0xffffffffL-36;

    static boolean available(Store store,String id){
        return estimate(store,id,"wav")>0;
    }

    static long estimate(Store store,String id,String format){
        try{
            Recording audio=load(store,id,true);
            if("wav".equals(format))return 44+audio.bytes;
            if("m4a".equals(format))return 4096+Math.round(audio.duration*MeetingAac.bitRate(audio.rate)/8);
            return 0;
        }catch(IOException|IllegalArgumentException e){return 0;}
    }

    static void write(Store store,String id,File output,String format)throws IOException {
        load(store,id,false).write(output,format);
    }

    private static Recording load(Store store,String id,boolean preview)throws IOException {
        JSONObject session=store.session(id);
        if(session.optInt("capture_active")!=0 ||
           ("import".equals(session.optString("mode"))&&session.optInt("prepared")==0))
            throw new IOException("Finish recording or importing the meeting first.");
        // A library-wide preview only needs one header per recording. Actual export checks
        // all indexed clips and the final duration before releasing a file for sharing.
        List<JSONObject> rows=store.rows("SELECT ordinal,start,end,file FROM evidence WHERE meeting_id=? ORDER BY ordinal"+
            (preview?" LIMIT 1":""),id);
        if(!id.matches("[0-9a-f]{32}"))throw new IOException("Unknown meeting recording.");
        File folder=new File(store.app.getFilesDir(),"recordings/"+id);
        return new Recording(folder,session.optDouble("duration"),rows);
    }

    @FunctionalInterface interface Sink {void write(byte[] bytes,int length)throws IOException;}

    static final class Recording {
        final File folder;
        final double duration;
        final List<JSONObject> rows;
        final int rate;
        final long bytes;

        Recording(File folder,double duration,List<JSONObject> rows)throws IOException {
            this.folder=folder.getCanonicalFile();
            this.duration=duration;
            this.rows=rows;
            if(rows.isEmpty()||!Double.isFinite(duration)||duration<=0||duration>6*3600+90)
                throw new IOException("There is no complete audio recording for this meeting.");
            try(DataInputStream in=open(rows.get(0),1)){
                rate=header(in).getInt(24);
            }
            bytes=2*Math.round(duration*rate);
        }

        private DataInputStream open(JSONObject row,int ordinal)throws IOException {
            File clip=new File(row.optString("file"));
            File expected=new File(folder,String.format(Locale.ROOT,"clip-%06d.wav",ordinal));
            // Migrated file paths may use Android's alternate /data/user/0 alias.
            if(row.optInt("ordinal")!=ordinal||!clip.isFile()||!clip.getCanonicalFile().equals(expected))
                throw new IOException("Part of the saved recording is missing. Audio could not be combined.");
            return new DataInputStream(new FileInputStream(clip));
        }

        private static ByteBuffer header(DataInputStream in)throws IOException {
            byte[] buf=new byte[44];
            in.readFully(buf);
            ByteBuffer h=ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
            int rate=h.getInt(24),size=h.getInt(40);
            if(h.getInt(0)!=0x46464952||h.getInt(8)!=0x45564157||h.getInt(12)!=0x20746d66||
               h.getInt(36)!=0x61746164||h.getInt(16)!=16||h.getShort(20)!=1||h.getShort(22)!=1||
               rate<8000||rate>192000||h.getInt(28)!=rate*2||h.getShort(32)!=2||h.getShort(34)!=16||
               size<=0||(size&1)!=0||h.getInt(4)!=36L+size)
                throw new IOException("A saved audio clip has an invalid WAV header.");
            return h;
        }

        void stream(Sink sink)throws IOException {
            byte[] buffer=new byte[65536];
            long frames=0;
            int ordinal=0;
            for(JSONObject row:rows){
                try(DataInputStream in=open(row,++ordinal)){
                    ByteBuffer h=header(in);
                    int left=h.getInt(40);
                    double start=row.optDouble("start"),end=row.optDouble("end");
                    if(h.getInt(24)!=rate||!Double.isFinite(start)||!Double.isFinite(end)||
                       Math.round(start*rate)!=frames||Math.round(end*rate)!=frames+left/2)
                        throw new IOException("The saved clips do not match the meeting timeline.");
                    frames+=left/2;
                    while(left>0){
                        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Audio export cancelled.");
                        int n=Math.min(left,buffer.length);
                        in.readFully(buffer,0,n);
                        sink.write(buffer,n);
                        left-=n;
                    }
                    if(in.read()!=-1)throw new IOException("A recording clip is longer than expected.");
                }catch(EOFException e){throw new IOException("A saved recording clip is incomplete.",e);}
            }
            if(2*frames!=bytes)throw new IOException("The saved recording is incomplete.");
        }

        void write(File output,String format)throws IOException {
            if(!"wav".equals(format)&&!"m4a".equals(format))throw new IllegalArgumentException("Choose WAV or M4A.");
            if(!output.createNewFile()&&(!output.isFile()||output.length()!=0))
                throw new IOException("Choose a new file for the audio.");
            boolean done=false;
            try{
                if("wav".equals(format)){
                    if(bytes>RIFF_LIMIT)throw new IOException("This recording is too large for WAV. Choose M4A.");
                    try(RandomAccessFile out=new RandomAccessFile(output,"rw")){
                        // Write the RIFF header last so the shared writer never seeks past unsaved audio.
                        out.seek(44);
                        stream((b,n)->out.write(b,0,n));
                        Wav.header(out,rate,bytes);
                    }
                }else MeetingAac.encode(this,output);
                done=true;
            }finally{if(!done)output.delete();}
        }
    }
}

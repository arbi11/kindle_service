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

    private static File folder(Store store,String id)throws IOException {
        if(!id.matches("[0-9a-f]{32}"))throw new IOException("Unknown meeting recording.");
        File folder=new File(store.app.getFilesDir().getCanonicalFile(),"recordings/"+id);
        if(!folder.equals(folder.getCanonicalFile()))throw new IOException("Invalid recording folder.");
        return folder;
    }

    /** Validate only the selected row. A damaged unrelated clip must not block recovery. */
    static Recording selected(Store store,String id,JSONObject row)throws IOException {
        int ordinal=row.optInt("ordinal");
        if(!id.equals(row.optString("meeting_id"))||ordinal<1||
           !("seg_"+id+"_"+ordinal).equals(row.optString("id")))
            throw new IOException("Choose a clip from this meeting.");
        return new Recording(folder(store,id),List.of(row),ordinal,row.optDouble("start"),row.optDouble("end"));
    }

    static Recording load(Store store,String id,boolean preview)throws IOException {
        JSONObject session=store.session(id);
        if(session.optInt("capture_active")!=0 ||
           ("import".equals(session.optString("mode"))&&session.optInt("prepared")==0))
            throw new IOException("Finish recording or importing the meeting first.");
        // A library-wide preview only needs one header per recording. Actual export checks
        // all indexed clips and the final duration before releasing a file for sharing.
        List<JSONObject> rows=store.rows("SELECT ordinal,start,end,file FROM evidence WHERE meeting_id=? ORDER BY ordinal"+
            (preview?" LIMIT 1":""),id);
        return new Recording(folder(store,id),session.optDouble("duration"),rows);
    }

    @FunctionalInterface interface Sink {void write(byte[] bytes,int length)throws IOException;}

    static final class Recording {
        final File folder;
        final double duration,start,end;
        private final int firstOrdinal;
        final List<JSONObject> rows;
        final int rate;
        final long bytes;

        Recording(File folder,double duration,List<JSONObject> rows)throws IOException {
            this(folder,rows,1,0,duration);
        }

        private Recording(File folder,List<JSONObject> rows,int ordinal,double start,double end)throws IOException {
            this.folder=folder.getCanonicalFile();
            this.firstOrdinal=ordinal;
            this.start=start;
            this.end=end;
            duration=end-start;
            this.rows=rows;
            if(rows.isEmpty()||!Double.isFinite(duration)||start<0||duration<=0||end>6*3600+90)
                throw new IOException("There is no complete audio recording for this meeting.");
            try(DataInputStream in=open(rows.get(0),firstOrdinal)){
                rate=header(in).getInt(24);
            }
            bytes=2*(Math.round(end*rate)-Math.round(start*rate));
        }

        Recording range(int from,int until)throws IOException {
            return new Recording(folder,rows.subList(from,until),firstOrdinal+from,
                rows.get(from).optDouble("start"),rows.get(until-1).optDouble("end"));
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

        // Preflight the entire timeline before the first paid part. stream rechecks
        // it on use. Preflight only needs the headers and lengths, not the PCM.
        void validate()throws IOException {walk(null);}
        void stream(Sink sink)throws IOException {walk(Objects.requireNonNull(sink));}
        private void walk(Sink sink)throws IOException {
            byte[] buffer=sink==null?null:new byte[65536];
            long frames=Math.round(start*rate);
            int ordinal=firstOrdinal-1;
            for(JSONObject row:rows){
                try(DataInputStream in=open(row,++ordinal)){
                    ByteBuffer h=header(in);
                    int left=h.getInt(40);
                    double start=row.optDouble("start"),end=row.optDouble("end");
                    if(h.getInt(24)!=rate||!Double.isFinite(start)||!Double.isFinite(end)||
                       Math.round(start*rate)!=frames||Math.round(end*rate)!=frames+left/2)
                        throw new IOException("The saved clips do not match the meeting timeline.");
                    frames+=left/2;
                    if(sink==null){
                        if(new File(row.optString("file")).length()!=44L+left)
                            throw new IOException("A saved recording clip is incomplete.");
                        continue;
                    }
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
            if(frames!=Math.round(end*rate))throw new IOException("The saved recording is incomplete.");
        }

        /** Preserve the original PCM on normal recordings. Only exceptionally
         * high sample rates need resampling to meet the transcription file limit. */
        void writeForOpenAI(File file)throws IOException {
            if(bytes+44<=24_000_000L){write(file,"wav");return;}
            if(rate<=48000||duration>245)throw new IOException("The selected interval exceeds the audio upload limit.");
            if(!file.isFile()||file.length()!=0)throw new IOException("Choose a new file for the audio.");
            try(RandomAccessFile out=new RandomAccessFile(file,"rw")){
                out.seek(44);
                MeetingAac.Downsample down=new MeetingAac.Downsample(rate,48000,(b,n)->out.write(b,0,n));
                stream(down);
                down.finish();
                Wav.header(out,48000,out.length()-44);
            }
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

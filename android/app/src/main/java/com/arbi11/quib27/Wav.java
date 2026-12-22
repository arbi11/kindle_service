package com.arbi11.quib27;

import android.media.*;
import org.json.*;
import java.io.*;
import java.nio.*;
import java.util.*;

final class Wav {
    interface Progress { void segment(); void message(String value); }
    private static File clip(File folder,int ordinal){
        return new File(folder,String.format(Locale.ROOT,"clip-%06d.wav",ordinal));
    }
    static final class Writer implements Closeable {
        final File partial,complete;final RandomAccessFile stream;final int rate;long bytes;
        private boolean saved;
        Writer(File folder,int ordinal,int rate) throws IOException {
            this.rate=rate;complete=clip(folder,ordinal);partial=new File(folder,complete.getName()+".partial");
            if(complete.exists()||!partial.createNewFile())throw new IOException("A saved clip needs recovery first.");
            stream=new RandomAccessFile(partial,"rw");
            try{header(stream,rate,0);}catch(IOException e){stream.close();throw e;}
        }
        void write(byte[] data,int offset,int length)throws IOException {stream.write(data,offset,length);bytes+=length;}
        @Override public void close() throws IOException {
            if(saved)return;
            try{
                // write() can fail after writing some frames. The file length is
                // authoritative for the PCM that made it to local storage.
                bytes=Math.max(0,stream.length()-44)&~1L;
                stream.setLength(bytes+44);
                header(stream,rate,bytes);
                stream.getFD().sync();
            }finally{stream.close();}
            if(bytes>0){
                if(complete.exists()||!partial.renameTo(complete))throw new IOException("Audio could not be saved.");
            }else partial.delete();
            saved=true;
        }
        void save(Store store,String meetingId)throws IOException {
            // A retry from finally may follow a database error after rename.
            // Consult the last committed ordinal instead of inserting twice.
            if(saved){recover(store,meetingId);return;}
            close();
            if(bytes>0)store.addSegment(meetingId,complete,rate,1,bytes);
        }
    }
    static void header(RandomAccessFile f,int rate,long bytes)throws IOException {
        ByteBuffer b=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt((int)(36+bytes));b.put("WAVEfmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        b.putInt(16).putShort((short)1).putShort((short)1).putInt(rate).putInt(rate*2).putShort((short)2).putShort((short)16);b.put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt((int)bytes);
        f.seek(0);f.write(b.array());f.seek(44+bytes);
    }
    record Tail(File file,int rate,long bytes,long capturedAt) {}

    // A producer commits its row and duration together before opening the next
    // clip. Only the next ordinal can be uncommitted. Never rewrite indexed
    // files, reassemble a gap out of order, or replace a WAV with a stale partial.
    static Tail recoverNext(File folder,int ordinal,boolean microphone)throws IOException {
        File complete=clip(folder,ordinal),partial=new File(folder,complete.getName()+".partial");
        boolean unfinished=!complete.exists();
        File file=unfinished?partial:complete;
        if(!file.exists())return null;
        if(!file.isFile()||!file.getCanonicalFile().equals(new File(folder.getCanonicalFile(),file.getName())))
            throw new IOException("Invalid saved clip path.");
        long capturedAt=file.lastModified();
        long bytes=(file.length()-44)&~1L;
        if(unfinished&&file.length()<=44){
            if(!file.delete())throw new IOException("An empty recording could not be cleared.");
            return null;
        }
        byte[] buf=new byte[44];
        try(DataInputStream in=new DataInputStream(new FileInputStream(file))){in.readFully(buf);}
        ByteBuffer h=ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        int rate=h.getInt(24);
        if(h.getInt(0)!=0x46464952||h.getInt(8)!=0x45564157||h.getInt(12)!=0x20746d66||
           h.getInt(36)!=0x61746164||h.getInt(16)!=16||h.getShort(20)!=1||h.getShort(22)!=1||
           rate<8000||rate>192000||h.getInt(28)!=rate*2||h.getShort(32)!=2||h.getShort(34)!=16||
           bytes<=0||bytes>rate*2L*(microphone?15:90)||microphone&&rate!=16000||
           !unfinished&&(h.getInt(4)!=bytes+36||h.getInt(40)!=bytes||file.length()!=bytes+44))
            throw new IOException("The final clip has an invalid WAV header or length.");
        if(unfinished){
            // A killed writer leaves the header at zero length. Keep each whole
            // PCM sample, even when the last storage write ended halfway through one.
            try(RandomAccessFile f=new RandomAccessFile(partial,"rw")){
                f.setLength(bytes+44);header(f,rate,bytes);f.getFD().sync();
            }
            if(complete.exists()||!partial.renameTo(complete))throw new IOException("Could not finish saving the last clip.");
        }
        return new Tail(complete,rate,bytes,capturedAt);
    }
    static boolean recover(Store store,String meetingId)throws IOException {
        synchronized(store){
            JSONObject meeting=store.session(meetingId);
            int next=store.one("SELECT coalesce(max(ordinal),0)+1 AS n FROM evidence WHERE meeting_id=?",meetingId).optInt("n");
            Tail tail=recoverNext(store.folder(meetingId),next,"microphone".equals(meeting.optString("mode")));
            if(tail==null)return false;
            store.addSegment(meetingId,tail.file,tail.rate,1,tail.bytes,tail.capturedAt);
            return true;
        }
    }
    static boolean hasSignal(File file)throws IOException {return PcmActivity.hasSignal(file);}
    static void decode(Store store,String meetingId,File source,Progress progress)throws Exception {
        MediaExtractor extractor=new MediaExtractor();MediaCodec codec=null;Writer writer=null;
        try {
            extractor.setDataSource(source.getAbsolutePath());int track=-1;MediaFormat format=null;
            for(int i=0;i<extractor.getTrackCount();i++){MediaFormat f=extractor.getTrackFormat(i);if(f.getString(MediaFormat.KEY_MIME).startsWith("audio/")){track=i;format=f;break;}}
            if(track<0)throw new IllegalArgumentException("The file has no supported audio track.");
            long duration=format.containsKey(MediaFormat.KEY_DURATION)?format.getLong(MediaFormat.KEY_DURATION):0;
            if(duration>21600_000000L)throw new IllegalArgumentException("Use a recording up to six hours long.");
            int rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE),channels=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),encoding=format.containsKey(MediaFormat.KEY_PCM_ENCODING)?format.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
            if(encoding!=AudioFormat.ENCODING_PCM_16BIT&&encoding!=AudioFormat.ENCODING_PCM_FLOAT)throw new IllegalArgumentException("Use 16-bit PCM WAV, M4A, MP3 or another supported compressed recording.");
            if(rate<8000||rate>192000||channels<1||channels>8)throw new IllegalArgumentException("Unsupported recording format.");
            double saved=store.session(meetingId).optDouble("duration");long skip=Math.round(saved*rate),frames=0;int ordinal=store.one("SELECT coalesce(max(ordinal),0)+1 AS n FROM evidence WHERE meeting_id=?",meetingId).optInt("n");
            extractor.selectTrack(track);String mime=format.getString(MediaFormat.KEY_MIME);boolean raw="audio/raw".equals(mime);
            if(!raw){format.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);codec=MediaCodec.createDecoderByType(mime);codec.configure(format,null,null,0);codec.start();}
            boolean inputDone=false,outputDone=false;MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();ByteBuffer rawBuffer=ByteBuffer.allocate(1024*1024);
            progress.message("Preparing audio on this device…");
            while(!outputDone) {
                ByteBuffer pcm=null;int outputIndex=-1;
                if(raw){rawBuffer.clear();int n=extractor.readSampleData(rawBuffer,0);if(n<0)break;rawBuffer.limit(n);rawBuffer.position(0);pcm=rawBuffer;extractor.advance();}
                else {
                    if(!inputDone){int index=codec.dequeueInputBuffer(10000);if(index>=0){ByteBuffer input=codec.getInputBuffer(index);input.clear();int count=extractor.readSampleData(input,0);
                        if(count<0){codec.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputDone=true;}
                        else{codec.queueInputBuffer(index,0,count,extractor.getSampleTime(),0);extractor.advance();}}}
                    outputIndex=codec.dequeueOutputBuffer(info,10000);
                    if(outputIndex==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){MediaFormat output=codec.getOutputFormat();rate=output.getInteger(MediaFormat.KEY_SAMPLE_RATE);channels=output.getInteger(MediaFormat.KEY_CHANNEL_COUNT);encoding=output.containsKey(MediaFormat.KEY_PCM_ENCODING)?output.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;skip=Math.round(saved*rate);continue;}
                    if(outputIndex<0)continue;
                    if(info.size>0){pcm=codec.getOutputBuffer(outputIndex).duplicate();pcm.position(info.offset);pcm.limit(info.offset+info.size);pcm=pcm.slice();}
                    outputDone=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                }
                if(pcm!=null){pcm.order(ByteOrder.LITTLE_ENDIAN);int size=encoding==AudioFormat.ENCODING_PCM_FLOAT?4:2;int count=pcm.remaining()/(channels*size);byte[] mono=new byte[count*2];int used=0;
                    for(int i=0;i<count;i++){double sample=0;for(int ch=0;ch<channels;ch++)sample+=size==4?Math.max(-1,Math.min(1,pcm.getFloat()))*32767:pcm.getShort();sample/=channels;
                        if(frames++<skip)continue;int value=(int)sample;mono[used++]=(byte)value;mono[used++]=(byte)(value>>8);}
                    int offset=0;while(offset<used){if(writer==null)writer=new Writer(store.folder(meetingId),ordinal,rate);int amount=(int)Math.min(used-offset,rate*2L*90-writer.bytes);writer.write(mono,offset,amount);offset+=amount;
                        if(writer.bytes>=rate*2L*90){writer.save(store,meetingId);writer=null;ordinal++;progress.segment();}}
                }
                if(!raw&&outputIndex>=0)codec.releaseOutputBuffer(outputIndex,false);
            }
            if(writer!=null){writer.save(store,meetingId);writer=null;progress.segment();}
            if(store.session(meetingId).optDouble("duration")<1)throw new IllegalArgumentException("The file contains no readable audio.");
        } finally {
            if(writer!=null){try{writer.save(store,meetingId);}catch(Exception ignored){}}
            if(codec!=null){try{codec.stop();}catch(Exception ignored){}codec.release();}extractor.release();
        }
    }
}

package com.arbi11.quib27;

import android.media.*;
import org.json.*;
import java.io.*;
import java.nio.*;
import java.util.*;

final class Wav {
    interface Progress { void segment(); void message(String value); }
    static final class Writer implements Closeable {
        final File partial,complete;final RandomAccessFile stream;final int rate;long bytes;
        Writer(File folder,int ordinal,int rate) throws IOException {
            this.rate=rate;String name=String.format(Locale.ROOT,"clip-%06d.wav",ordinal);complete=new File(folder,name);partial=new File(folder,name+".partial");
            stream=new RandomAccessFile(partial,"rw");stream.setLength(0);header(stream,rate,0);
        }
        void write(byte[] data,int offset,int length)throws IOException {stream.write(data,offset,length);bytes+=length;}
        @Override public void close() throws IOException {header(stream,rate,bytes);stream.getFD().sync();stream.close();if(bytes>0){if(!partial.renameTo(complete))throw new IOException("Audio could not be saved.");}else partial.delete();}
    }
    static void header(RandomAccessFile f,int rate,long bytes)throws IOException {
        ByteBuffer b=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt((int)(36+bytes));b.put("WAVEfmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        b.putInt(16).putShort((short)1).putShort((short)1).putInt(rate).putInt(rate*2).putShort((short)2).putShort((short)16);b.put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt((int)bytes);
        f.seek(0);f.write(b.array());f.seek(44+bytes);
    }
    static void recover(Store store,String meetingId)throws IOException {
        File[] files=store.folder(meetingId).listFiles((dir,name)->name.matches("clip-\\d+\\.wav(?:\\.partial)?"));if(files==null)return;Arrays.sort(files);
        for(File file:files) {
            if(!store.rows("SELECT id FROM evidence WHERE meeting_id=? AND file=?",meetingId,file.getAbsolutePath()).isEmpty())continue;
            long bytes=(file.length()-44)&~1L;if(bytes<=0){file.delete();continue;}
            int rate;try(RandomAccessFile f=new RandomAccessFile(file,"rw")){f.seek(24);rate=Integer.reverseBytes(f.readInt());if(rate<8000||rate>192000){file.delete();continue;}f.setLength(bytes+44);header(f,rate,bytes);}
            File complete=new File(file.getParentFile(),file.getName().replace(".partial",""));
            if((file.equals(complete)||file.renameTo(complete))&&store.rows("SELECT id FROM evidence WHERE meeting_id=? AND file=?",meetingId,complete.getAbsolutePath()).isEmpty())store.addSegment(meetingId,complete,rate,1,bytes);
        }
    }
    static boolean hasSignal(File file)throws IOException {try(InputStream in=new FileInputStream(file)){in.skipNBytes(44);byte[] b=new byte[32768];int n;while((n=in.read(b))!=-1)for(int i=0;i<n;i++)if(b[i]!=0)return true;return false;}}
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
                        if(writer.bytes>=rate*2L*90){writer.close();store.addSegment(meetingId,writer.complete,rate,1,writer.bytes);writer=null;ordinal++;progress.segment();}}
                }
                if(!raw&&outputIndex>=0)codec.releaseOutputBuffer(outputIndex,false);
            }
            if(writer!=null){writer.close();store.addSegment(meetingId,writer.complete,writer.rate,1,writer.bytes);writer=null;progress.segment();}
            if(store.session(meetingId).optDouble("duration")<1)throw new IllegalArgumentException("The file contains no readable audio.");
        } finally {
            if(writer!=null){try{writer.close();if(writer.bytes>0)store.addSegment(meetingId,writer.complete,writer.rate,1,writer.bytes);}catch(Exception ignored){}}
            if(codec!=null){try{codec.stop();}catch(Exception ignored){}codec.release();}extractor.release();
        }
    }
}

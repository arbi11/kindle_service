package com.arbi11.quib27;

import android.media.*;
import java.io.*;
import java.nio.ByteBuffer;

/** One AAC session for the entire timeline, so encoder delay occurs only once. */
final class MeetingAac implements MeetingAudio.Sink {
    private static final int[] RATES={48000,44100,32000,24000,22050,16000,12000,11025,8000};
    static int sampleRate(int rate){
        for(int supported:RATES)if(rate>=supported)return supported;
        throw new IllegalArgumentException("Unsupported audio sample rate.");
    }
    static int bitRate(int rate){return Math.min(64000,4*sampleRate(rate));}

    static void encode(MeetingAudio.Recording recording,File output)throws IOException {
        int rate=sampleRate(recording.rate);
        MediaFormat format=MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,rate,1);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE,bitRate(recording.rate));
        MediaCodec codec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        try{
            codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            MediaMuxer muxer=new MediaMuxer(output.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try{
                MeetingAac writer=new MeetingAac(codec,muxer,rate);
                if(rate==recording.rate)recording.stream(writer);
                else{
                    Downsample conversion=new Downsample(recording.rate,rate,writer);
                    recording.stream(conversion);
                    conversion.finish();
                }
                writer.finish();
                muxer.stop();
            }finally{muxer.release();}
        }catch(RuntimeException e){
            throw new IOException("M4A encoding failed. Check free storage or try WAV.",e);
        }finally{codec.release();}
    }

    private final MediaCodec codec;
    private final MediaMuxer muxer;
    private final int rate;
    private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    private long frames,firstTime=Long.MIN_VALUE;
    private int track=-1,inputIndex;
    private ByteBuffer input;
    private boolean ended;

    private MeetingAac(MediaCodec codec,MediaMuxer muxer,int rate){
        this.codec=codec;
        this.muxer=muxer;
        this.rate=rate;
    }

    @Override public void write(byte[] bytes,int length)throws IOException {
        int offset=0;
        while(offset<length){
            if(input==null)acquire();
            int count=Math.min(input.remaining(),length-offset);
            input.put(bytes,offset,count);
            offset+=count;
            if(!input.hasRemaining())submit(false);
        }
    }

    private void acquire()throws IOException {
        long start=System.nanoTime();
        while((inputIndex=codec.dequeueInputBuffer(5000))<0){
            drain(false);
            checkWait(start);
        }
        input=codec.getInputBuffer(inputIndex);
        if(input==null||input.capacity()<2)throw new IOException("The AAC encoder has no input buffer.");
        input.clear();
        input.limit(Math.min(2048,input.capacity()&~1)); // At most one 1024-frame AAC-LC packet.
    }

    private void submit(boolean end)throws IOException {
        int size=input.position();
        codec.queueInputBuffer(inputIndex,0,size,frames*1_000_000L/rate,end?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
        input=null;
        frames+=size/2;
        drain(end);
    }

    private void finish()throws IOException {
        if(input!=null)submit(false);
        acquire();
        submit(true);
        if(firstTime==Long.MIN_VALUE)throw new IOException("The AAC encoder produced no audio.");
    }

    private static void checkWait(long since)throws IOException {
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Audio export cancelled.");
        if(System.nanoTime()-since>30_000_000_000L)throw new IOException("The AAC encoder stopped responding.");
    }

    private void drain(boolean end)throws IOException {
        long last=System.nanoTime();
        while(!ended){
            int index=codec.dequeueOutputBuffer(info,end?10000:0);
            if(index==MediaCodec.INFO_TRY_AGAIN_LATER){
                if(!end)return;
                checkWait(last);
                continue;
            }
            if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                if(track>=0)throw new IOException("The AAC encoder changed format during export.");
                track=muxer.addTrack(codec.getOutputFormat());
                muxer.start();
            }
            if(index<0){checkWait(last);continue;}
            try{
                if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                    ByteBuffer data=codec.getOutputBuffer(index);
                    if(track<0||data==null)throw new IOException("The AAC encoder returned invalid audio.");
                    // Some encoders return a negative first timestamp for priming samples.
                    if(firstTime==Long.MIN_VALUE)firstTime=info.presentationTimeUs;
                    info.presentationTimeUs-=firstTime;
                    data.position(info.offset);
                    data.limit(info.offset+info.size);
                    muxer.writeSampleData(track,data,info);
                }
                ended=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                if(ended&&!end)throw new IOException("The AAC encoder ended before the recording did.");
            }finally{codec.releaseOutputBuffer(index,false);}
            last=System.nanoTime();
        }
    }

    /** For non-AAC sample rates only. Integrate PCM over each output interval.
     * Keep fractional intervals across clip boundaries, including the final partial frame. */
    static final class Downsample implements MeetingAudio.Sink {
        private final int from,to;
        private final MeetingAudio.Sink destination;
        private final byte[] block=new byte[8192];
        private int used,weight;
        private long sum;

        Downsample(int from,int to,MeetingAudio.Sink destination){
            this.from=from;
            this.to=to;
            this.destination=destination;
        }
        @Override public void write(byte[] bytes,int length)throws IOException {
            for(int i=0;i<length;i+=2){
                int sample=(bytes[i]&255)|(bytes[i+1]<<8);
                for(int remaining=to;remaining>0;){
                    int amount=Math.min(remaining,from-weight);
                    sum+=(long)sample*amount;
                    weight+=amount;
                    remaining-=amount;
                    if(weight==from)emit();
                }
            }
        }
        private void emit()throws IOException {
            int value=(int)((sum+(sum<0?-weight/2:weight/2))/weight);
            block[used++]=(byte)value;
            block[used++]=(byte)(value>>8);
            sum=0;
            weight=0;
            if(used==block.length){destination.write(block,used);used=0;}
        }
        void finish()throws IOException {
            if(weight>0)emit();
            if(used>0)destination.write(block,used);
        }
    }
}

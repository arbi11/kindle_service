package com.arbi11.quib27;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.*;

/**
 * A short PCM lead-in for the recognizer only. The stored clips, transcript
 * timestamps, playback and exports never overlap. Manual uploads require
 * explicit, separately validated consent for the adjacent audio.
 */
final class ClipBoundary implements AutoCloseable {
    private static final int HEADER=44;
    private static final Pattern WORD=Pattern.compile("[\\p{L}\\p{M}\\p{N}]+(?:['’.-][\\p{L}\\p{M}\\p{N}]+)*");
    final File file;
    final double seconds;
    final int leadMs;

    private ClipBoundary(File file,double seconds,int leadMs){
        this.file=file;
        this.seconds=seconds;
        this.leadMs=leadMs;
    }

    private static int rate(RandomAccessFile wav)throws IOException{
        byte[] h=new byte[HEADER];
        wav.readFully(h);
        ByteBuffer p=ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        int rate=p.getInt(24);
        if(p.getInt(0)!=0x46464952||p.getInt(8)!=0x45564157||p.getInt(36)!=0x61746164||
            p.getShort(20)!=1||p.getShort(22)!=1||p.getShort(34)!=16||
            rate<8000||rate>192000||wav.length()!=HEADER+(long)p.getInt(40))return 0;
        return rate;
    }

    static ClipBoundary prepare(File cache,File audio,double duration,File previous){
        return prepare(cache,audio,duration,previous,false);
    }
    static ClipBoundary manual(File cache,File audio,double duration,File previous)throws IOException{
        ClipBoundary joined=prepare(cache,audio,duration,previous,true);
        if(joined.leadMs==0)throw new IOException("Adjacent audio unavailable. Retry without preceding audio.");
        return joined;
    }
    private static ClipBoundary prepare(File cache,File audio,double duration,File previous,boolean manual){
        ClipBoundary plain=new ClipBoundary(audio,duration,0);
        if(previous==null||!previous.isFile()||audio.length()>23_500_000)return plain;
        File part=null;
        try(RandomAccessFile a=new RandomAccessFile(previous,"r");RandomAccessFile b=new RandomAccessFile(audio,"r")){
            int rate=rate(a);
            if(rate==0||rate(b)!=rate)return plain;
            // 400 ms is ~2.7% overhead for a 15 s clip. Cap it for question
            // flushes to avoid the old words dominating very short speech.
            int frames=(int)Math.min(Math.min((a.length()-HEADER)/2,(b.length()-HEADER)/4),manual?rate:rate*2/5);
            if(frames<rate/10)return plain;
            int bytes=2*frames;
            byte[] prefix=new byte[bytes];
            a.seek(a.length()-bytes);
            a.readFully(prefix);
            PcmActivity.Meter voice=new PcmActivity.Meter(rate);
            voice.add(prefix,0,bytes);
            if(!manual&&voice.level()!=PcmActivity.Level.CLEAR)return plain;
            part=File.createTempFile("quib-lead-", ".wav",cache);
            try(RandomAccessFile joined=new RandomAccessFile(part,"rw")){
                Wav.header(joined,rate,bytes+b.length()-HEADER);
                joined.seek(HEADER);
                joined.write(prefix);
                byte[] data=new byte[16384];
                int n;
                while((n=b.read(data))!=-1)joined.write(data,0,n);
            }
            return new ClipBoundary(part,duration+frames/(double)rate,(int)Math.round(frames*1000.0/rate));
        }catch(IOException e){
            if(part!=null)part.delete();
            return plain; // A cache or predecessor error never blocks the new clip.
        }
    }

    // Match only a suffix immediately preceding this clip. Keep repeated
    // single words and numbers. Hold an ambiguous complete repeat for review.
    record Match(String text,boolean echoOnly){}
    static String reconcile(String previous,String fresh){return match(previous,fresh).text();}
    static Match match(String previous,String fresh){
        if(previous.isBlank()||fresh.isBlank())return new Match(fresh,false);
        ArrayDeque<String> tail=new ArrayDeque<>();
        Matcher words=WORD.matcher(previous);
        while(words.find()){
            if(tail.size()==4)tail.removeFirst();
            tail.addLast(words.group().toLowerCase(Locale.ROOT));
        }
        List<String> old=new ArrayList<>(tail),head=new ArrayList<>();
        List<Integer> positions=new ArrayList<>();
        words=WORD.matcher(fresh);
        while(head.size()<5&&words.find()){
            head.add(words.group().toLowerCase(Locale.ROOT));
            positions.add(words.start());
        }
        for(int n=Math.min(old.size(),head.size());n>=2;n--){
            List<String> prefix=head.subList(0,n);
            if(prefix.equals(old.subList(old.size()-n,old.size()))&&new HashSet<>(prefix).size()>1&&
                prefix.stream().noneMatch(v->v.chars().anyMatch(Character::isDigit)))
                return head.size()==n?new Match(fresh,true):new Match(fresh.substring(positions.get(n)),false);
        }
        return new Match(fresh,false);
    }
    @Override public void close(){
        if(leadMs>0)try{Files.deleteIfExists(file.toPath());}catch(IOException ignored){/* Private cache only. */}
    }
}

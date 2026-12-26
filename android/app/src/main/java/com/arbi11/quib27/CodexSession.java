package com.arbi11.quib27;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** One desktop v1 export. Only the caller's verified folder binding can supply the project. */
record CodexSession(String key,long updatedAt,ChatInput.Parsed chat) {
    static final int MAX_BYTES=8*1024*1024;
    private static final int MAX_TEXT=1_000_000;
    private static final Pattern NAME=Pattern.compile("Session-([0-9a-f]{16})\\.json");
    private static final Pattern BAD_TITLE=Pattern.compile("[\\p{Cc}\\u202a-\\u202e\\u2066-\\u2069]");
    private static final DateTimeFormatter MILLIS=new DateTimeFormatterBuilder().appendInstant(3).toFormatter(Locale.ROOT);

    static String fileKey(String fileName){
        Matcher match=NAME.matcher(fileName==null?"":fileName);
        return match.matches()?match.group(1):"";
    }

    JSONObject details(){
        JSONObject info=ChatInput.details(chat,"codex_drive");
        J.put(info,"codex_session",key);
        J.put(info,"codex_updated_at",updatedAt);
        J.put(info,"warning","Codex sync includes text prompts and final replies only. Referenced files are excluded.");
        return info;
    }

    static CodexSession parse(String fileName,byte[] bytes){
        String expected=fileKey(fileName);
        require(!expected.isEmpty()&&bytes!=null&&bytes.length>0&&bytes.length<=MAX_BYTES);
        try(JsonReader in=new JsonReader(new InputStreamReader(new ByteArrayInputStream(bytes),
                StandardCharsets.UTF_8.newDecoder()))){
            in.setStrictness(Strictness.STRICT);
            in.setNestingLimit(4);
            CodexSession entry=read(in,expected);
            require(in.peek()==JsonToken.END_DOCUMENT);
            return entry;
        }catch(IOException|RuntimeException e){throw invalid();}
    }
    static CodexSession read(JsonReader in,String expected)throws IOException{
        try{
            String schema=null,session=null,title=null,stamp=null;
            Transcript transcript=null;
            in.beginObject();
            while(in.hasNext()){
                switch(in.nextName()){
                    case "schema" -> {require(schema==null);schema=string(in);}
                    case "session" -> {require(session==null);session=string(in);}
                    case "title" -> {require(title==null);title=string(in);}
                    case "updatedAt" -> {require(stamp==null);stamp=string(in);}
                    case "messages" -> {require(transcript==null);transcript=messages(in);}
                    default -> throw invalid();
                }
            }
            in.endObject();
            require("quib.codex.conversation.v1".equals(schema)
                &&session!=null&&session.matches("[a-f0-9]{16}")&&(expected==null||expected.equals(session))&&transcript!=null&&stamp!=null&&stamp.length()<=24
                &&title!=null&&title.length()<=88&&!BAD_TITLE.matcher(title).find());
            Instant at=Instant.parse(stamp);
            // Desktop emits UTC with exactly three fractional digits, including .000.
            // Allow the equivalent whole-second Instant spelling, without normalizing invalid dates.
            require(at.getEpochSecond()>0&&at.getNano()%1_000_000==0
                &&(MILLIS.format(at).equals(stamp)||at.toString().equals(stamp)));
            return new CodexSession(session,at.toEpochMilli(),
                new ChatInput.Parsed(title,transcript.units,transcript.count,"codex-json"));
        }catch(IOException|RuntimeException e){
            // Reader errors can include field names and snippets of private session data.
            throw invalid();
        }
    }

    private record Transcript(JSONArray units,int count){}
    private static Transcript messages(JsonReader in)throws IOException{
        JSONArray units=new JSONArray();
        int count=0,total=0;
        boolean user=false,assistant=false;
        in.beginArray();
        while(in.hasNext()){
            String role=null,content=null;
            in.beginObject();
            while(in.hasNext()){
                switch(in.nextName()){
                    case "role" -> {require(role==null);role=string(in);}
                    case "content" -> {require(content==null);content=string(in);}
                    default -> throw invalid();
                }
            }
            in.endObject();
            require(content!=null&&("user".equals(role)||"assistant".equals(role)));
            user|="user".equals(role);
            assistant|="assistant".equals(role);
            total+=content.length();
            require(total<=MAX_TEXT);
            // Match ChatInput.file exactly so a prior manual import has the same evidence digest.
            String locator="Message "+(++count)+" · "+role;
            for(JSONObject unit:J.list(ChatInput.chunks(content,role,locator)))units.put(unit);
            require(units.length()<=ChatInput.MAX_UNITS);
        }
        in.endArray();
        require(user&&assistant);
        return new Transcript(units,count);
    }

    private static String string(JsonReader in)throws IOException{
        require(in.peek()==JsonToken.STRING);
        String value=in.nextString();
        require(!value.isBlank()&&value.indexOf('\0')<0);
        // Escaped unpaired UTF-16 surrogates bypass the UTF-8 decoder.
        require(value.codePoints().noneMatch(c->c>=Character.MIN_SURROGATE&&c<=Character.MAX_SURROGATE));
        return value;
    }

    private static void require(boolean valid){if(!valid)throw invalid();}
    private static IllegalArgumentException invalid(){
        return new IllegalArgumentException("Invalid or unsupported Codex session.");
    }
}

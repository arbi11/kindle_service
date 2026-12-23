package com.arbi11.quib27;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.json.*;
import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;

/** Read the export in two passes. The first exposes only titles and dates to the chooser.
 * The second keeps only message fields from the selected conversation. Never unzip to disk. */
final class ClaudeArchive {
    private static final int LIMIT=64*1024*1024;
    private static final String INVALID="Couldn’t read the Claude export. Choose an intact ZIP or conversations.json.";

    static JSONArray choices(File file,String name,String mime)throws IOException {
        String path=name.toLowerCase(Locale.ROOT);
        boolean zip=path.endsWith(".zip")||(!path.endsWith(".json")&&mime!=null&&mime.contains("zip"));
        if(!zip&&!path.endsWith(".json")&&!(mime!=null&&mime.startsWith("application/json")))return null;
        return scan(file,zip,-1,null);
    }
    static ChatInput.Parsed read(File file,int selected)throws IOException {
        if(selected<0)throw new IllegalArgumentException("Choose a conversation.");
        boolean zip;
        try(InputStream in=new FileInputStream(file)){zip=in.read()=='P'&&in.read()=='K';}
        JSONObject chat=new JSONObject();
        scan(file,zip,selected,chat);
        return ClaudeChat.parse(chat,"Claude conversation","claude-json");
    }
    private static JSONArray scan(File file,boolean zip,int selected,JSONObject chat)throws IOException {
        try{
            if(!zip){
                try(InputStream in=new FileInputStream(file)){return parse(in,false,selected,chat);}
            }
            try(ZipFile archive=new ZipFile(file)){
                ZipEntry found=null;
                for(Enumeration<? extends ZipEntry> entries=archive.entries();entries.hasMoreElements();){
                    ZipEntry e=entries.nextElement();
                    if(!e.getName().matches("(?:[^./\\\\][^/\\\\]*/)?conversations\\.json")||e.isDirectory())continue;
                    if(found!=null)throw new IOException("The ZIP contains several conversation exports. Choose one conversations.json.");
                    found=e;
                }
                if(found==null)throw new IOException("No conversations.json found in this ZIP. Choose your Claude export.");
                long size=found.getSize();
                if(size<1||size>LIMIT)throw new IOException("Use a conversations.json file of at most 64 MB in the ZIP.");
                try(CheckedInputStream in=new CheckedInputStream(archive.getInputStream(found),new CRC32()){
                    private long remaining=size;
                    @Override public int read(byte[] b,int off,int len)throws IOException {
                        int count=super.read(b,off,len);
                        if(count>0&&(remaining-=count)<0)throw new IOException(INVALID);
                        if(count<0&&remaining!=0)throw new IOException(INVALID);
                        return count;
                    }
                }){
                    JSONArray result=parse(in,true,selected,chat);
                    if(in.getChecksum().getValue()!=found.getCrc())throw new IOException(INVALID);
                    return result;
                }
            }
        }catch(ZipException|CharacterCodingException|com.google.gson.stream.MalformedJsonException|EOFException|IllegalStateException e){
            throw new IOException(INVALID,e);
        }
    }
    private static JSONArray parse(InputStream stream,boolean zip,int selected,JSONObject chat)throws IOException {
        BufferedInputStream in=new BufferedInputStream(stream);
        in.mark(4);int a=in.read(),b=in.read();in.reset();
        Charset charset=(a==255&&b==254||a==254&&b==255)?StandardCharsets.UTF_16:StandardCharsets.UTF_8;
        Reader reader=new InputStreamReader(in,charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT));
        JsonReader json=new JsonReader(reader);
        json.setStrictness(Strictness.STRICT);json.setNestingLimit(96);
        if(json.peek()!=JsonToken.BEGIN_ARRAY){
            if(zip||selected>=0)throw new IOException(INVALID);
            return null; // Single JSON objects go through the regular file reader.
        }
        json.beginArray();
        JSONArray choices=new JSONArray();
        int index=0;
        while(json.hasNext()){
            if(index>=10000)throw new IOException("Choose an export with at most 10,000 conversations.");
            if(json.peek()!=JsonToken.BEGIN_OBJECT){
                if(!zip&&index==0&&selected<0)return null;
                throw new IOException(INVALID);
            }
            if(selected>=0&&index!=selected){json.skipValue();index++;continue;}
            JSONObject value=index==selected?chat:new JSONObject();
            boolean messages=false;
            json.beginObject();
            while(json.hasNext()){
                String key=json.nextName();
                if(key.equals("chat_messages")&&json.peek()==JsonToken.BEGIN_ARRAY){
                    if(messages)throw new IOException(INVALID);
                    messages=true;
                    if(selected<0)json.skipValue();
                    else J.put(value,key,readMessages(json));
                }else if(List.of("name","title","snapshot_name","updated_at","created_at","current_leaf_message_uuid").contains(key)&&json.peek()==JsonToken.STRING)
                    J.put(value,key,json.nextString());
                else json.skipValue();
            }
            json.endObject();
            if(!messages){
                if(!zip&&index==0&&selected<0)return null;
                throw new IOException(INVALID);
            }
            if(selected<0){
                String name=J.normal(value.optString("name",value.optString("snapshot_name",value.optString("title",""))));
                String date=value.optString("updated_at",value.optString("created_at",""));
                choices.put(J.obj("name",name.isEmpty()?"Untitled chat":name.substring(0,Math.min(name.length(),160)),
                    "date",date.matches("\\d{4}-\\d{2}-\\d{2}.*")?date.substring(0,10):""));
            }
            index++;
        }
        json.endArray();
        if(json.peek()!=JsonToken.END_DOCUMENT||index==0||selected>=index)throw new IOException(INVALID);
        return choices;
    }

    private static JSONArray readMessages(JsonReader json)throws IOException {
        JSONArray rows=new JSONArray();
        int total=0;
        json.beginArray();
        while(json.hasNext()){
            if(rows.length()>=10000)throw new IOException("This Claude chat contains too many messages.");
            json.beginObject();
            JSONObject row=new JSONObject();
            while(json.hasNext()){
                String key=json.nextName();
                if(key.equals("content")&&json.peek()==JsonToken.BEGIN_ARRAY){
                    JSONArray blocks=new JSONArray();
                    json.beginArray();
                    while(json.hasNext()){
                        if(blocks.length()>=10000)throw new IOException(INVALID);
                        JSONObject block=new JSONObject();
                        json.beginObject();
                        while(json.hasNext()){
                            String field=json.nextName();
                            if((field.equals("text")||field.equals("type"))&&json.peek()==JsonToken.STRING){
                                String value=json.nextString();total+=value.length();J.put(block,field,value);
                            }else if(field.equals("hidden")&&json.peek()==JsonToken.BOOLEAN)J.put(block,field,json.nextBoolean());
                            else json.skipValue();
                        }
                        json.endObject();
                        if(total>4000000)throw new IOException("Choose a shorter conversation.");
                        blocks.put(block);
                    }
                    json.endArray();
                    J.put(row,key,blocks);
                }else if("index".equals(key)&&json.peek()==JsonToken.NUMBER){
                    J.put(row,"index",json.nextInt());
                }else if(List.of("uuid","parent_message_uuid","sender","text","content","created_at").contains(key)&&json.peek()==JsonToken.STRING){
                    String value=json.nextString();total+=value.length();J.put(row,key,value);
                }else if(List.of("hidden","is_hidden","is_deleted","truncated").contains(key)&&json.peek()==JsonToken.BOOLEAN)
                    J.put(row,key,json.nextBoolean());
                else json.skipValue();
            }
            json.endObject();
            if(total>4000000)throw new IOException("Choose a shorter conversation.");
            rows.put(row);
        }
        json.endArray();
        return rows;
    }
}

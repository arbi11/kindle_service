package com.arbi11.quib27;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.*;
import java.util.*;
import org.json.JSONArray;
import static java.nio.charset.StandardCharsets.UTF_8;

/** A snapshot of receipt-verified session exports in one project's Codex subfolder. */
final class CodexFeed {
    static final String NAME="Quib-Codex.json", SCHEMA="quib.codex.feed.v1";
    static final int MAX_BYTES=24*1024*1024;
    static final String INDEX="Quib-Codex-projects.json", INDEX_SCHEMA="quib.codex.projects.v1";
    static final int INDEX_LIMIT=64*1024;

    static String projectTemplate(String root,String nonce){
        return J.obj("schema",INDEX_SCHEMA,"root",root,"nonce",nonce,"projects",new JSONArray()).toString();
    }

    /** The private desktop mapping contains only unique exact project names and their Drive IDs. */
    static Map<String,String> projects(byte[] data,String root,String nonce){
        check(data!=null&&data.length>0&&data.length<=INDEX_LIMIT&&root.matches("[A-Za-z0-9_-]{1,256}")&&nonce.matches("[a-f0-9]{32}"));
        Set<String> fields=new HashSet<>(),ids=new HashSet<>();
        Map<String,String> expected=Map.of("root",root,"schema",INDEX_SCHEMA,"nonce",nonce);
        Map<String,String> items=new LinkedHashMap<>();
        try(JsonReader in=new JsonReader(new InputStreamReader(new ByteArrayInputStream(data),UTF_8.newDecoder()))){
            in.setStrictness(Strictness.STRICT);
            in.setNestingLimit(3);
            in.beginObject();
            while(in.hasNext()){
                String name=in.nextName();
                check(fields.add(name));
                if(!name.equals("projects")){
                    check(expected.containsKey(name)&&in.peek()==JsonToken.STRING&&expected.get(name).equals(in.nextString()));
                    continue;
                }
                in.beginArray();
                while(in.hasNext()){
                    check(items.size()<150);
                    String project=null,folder=null;
                    in.beginObject();
                    while(in.hasNext()){
                        String k=in.nextName();
                        check(in.peek()==JsonToken.STRING);
                        if(k.equals("project")&&project==null)project=in.nextString();
                        else if(k.equals("folder")&&folder==null)folder=in.nextString();
                        else throw invalid();
                    }
                    in.endObject();
                    check(project!=null&&!project.isBlank()&&project.equals(project.trim())&&project.length()<=160&&
                        !project.contains("/")&&!project.contains("\\")&&project.chars().noneMatch(Character::isISOControl));
                    check(folder!=null&&folder.matches("[A-Za-z0-9_-]{1,256}")&&!folder.equals(root)&&ids.add(folder));
                    check(items.put(project,folder)==null);
                }
                in.endArray();
            }
            in.endObject();
            check(fields.size()==4&&in.peek()==JsonToken.END_DOCUMENT);
            return items;
        }catch(IOException|RuntimeException problem){throw invalid();}
    }
    private CodexFeed(){}

    static String template(String title,String project,String nonce){
        return J.obj("schema",SCHEMA,"project",title,"folder",project,"nonce",nonce,
                "sessions",new JSONArray()).toString();
    }

    static List<CodexSession> parse(byte[] body,String title,String project,String nonce){
        check(body!=null&&body.length>0&&body.length<=MAX_BYTES&&title!=null&&!title.isBlank());
        check(project.matches("[A-Za-z0-9_-]{1,256}")&&nonce.matches("[a-f0-9]{32}"));
        Map<String,String> expected=Map.of("schema",SCHEMA,"project",title,"folder",project,"nonce",nonce);
        Set<String> fields=new HashSet<>(),keys=new HashSet<>();
        List<CodexSession> result=new ArrayList<>();
        try(JsonReader in=new JsonReader(new InputStreamReader(new ByteArrayInputStream(body), UTF_8.newDecoder()))){
            in.setStrictness(Strictness.STRICT);
            in.setNestingLimit(6);
            in.beginObject();
            while(in.hasNext()){
                String name=in.nextName();
                check(fields.add(name));
                if(name.equals("sessions")){
                    in.beginArray();
                    while(in.hasNext()){
                        check(result.size()<150);
                        CodexSession session=CodexSession.read(in,null);
                        check(keys.add(session.key()));
                        result.add(session);
                    }
                    in.endArray();
                }else check(expected.containsKey(name)&&in.peek()==JsonToken.STRING&&expected.get(name).equals(in.nextString()));
            }
            in.endObject();
            check(fields.size()==5&&in.peek()==JsonToken.END_DOCUMENT);
            return result;
        }catch(RuntimeException|IOException e){throw invalid();}
    }
    private static void check(boolean b){if(!b)throw invalid();}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid Codex project snapshot.");}
}

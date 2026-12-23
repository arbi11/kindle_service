package com.arbi11.quib27;

import org.json.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.Instant;
import java.util.*;

/** Reads data from a shared page or exported conversation; never runs page scripts. */
final class ChatInput {
    record Parsed(String title,JSONArray units,int messages,String format) {}
    static final int MAX_UNITS=10_000;

    /** Preserve line breaks, tables, headings and indentation. Prefer passage boundaries at a line. */
    static JSONArray chunks(String text,String role,String locator) {
        text=text.replace("\r\n","\n").replace('\r','\n').stripTrailing();
        JSONArray result=new JSONArray();
        for(int start=0;start<text.length();){
            int end=Math.min(text.length(),start+1800);
            if(end<text.length()){
                int cut=text.lastIndexOf('\n',end);
                if(cut<start+900)cut=text.lastIndexOf(' ',end);
                if(cut>=start+900)end=cut;
            }
            if(end<text.length()&&Character.isHighSurrogate(text.charAt(end-1)))end--;
            String part=text.substring(start,end).stripTrailing();
            int number=result.length()+1;
            if(!part.isBlank())result.put(J.obj("text",part,"role",role,
                "locator",locator+(number>1?" · passage "+number:"")));
            start=end;
            if(start<text.length()&&Character.isWhitespace(text.charAt(start)))start++;
        }
        return result;
    }
    // Keep turn time separate from import time. Never infer a date from the conversation text.
    static String turnTime(JSONObject message){
        try {
            Object value=message.opt("create_time");
            Instant at=value instanceof Number number?Instant.ofEpochSecond(number.longValue()):
                Instant.parse(message.optString("created_at",""));
            if(at.getEpochSecond()>=1_000_000_000L&&at.getEpochSecond()<4_102_444_800L)
                return " · "+at.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        }catch(java.time.DateTimeException ignored){}
        return "";
    }
    static JSONObject details(Parsed chat,String method){
        JSONObject last=chat.units().optJSONObject(chat.units().length()-1);
        JSONObject info=J.obj("messages",chat.messages(),"format",chat.format(),"passages",chat.units().length(),
            "import_method",method,"last_locator",last==null?"":last.optString("locator"),
            "method",chat.messages()==0?"Text":"Visible conversation text",
            "coverage",chat.messages()==0?chat.units().length()+" text passages":chat.messages()+" messages · "+chat.units().length()+" passages");
        if(chat.messages()>0)J.put(info,"warning","This is a text snapshot. Referenced files and later replies require a separate import.");
        return info;
    }
    private static Parsed plain(String title,String text,String role,String locator){
        text=text.replaceFirst("^\\uFEFF","");
        if(text.isBlank())throw new IllegalArgumentException("There is no text to add.");
        if(text.length()>1000000)throw new IllegalArgumentException("Use up to 1,000,000 characters of text.");
        if(text.indexOf('\0')>=0)throw new IllegalArgumentException("This file is not readable text. Save it as UTF-8 or UTF-16 text.");
        return new Parsed(title.substring(0,Math.min(200,title.length())),chunks(text,role,locator),0,"text");
    }
    static Parsed pasted(String title,String text){return plain(title,text,"pasted","Pasted text");}
    static Parsed file(byte[] bytes,String title,String mime)throws Exception {
        if(bytes.length>32*1024*1024)throw new IllegalArgumentException("Choose a text or chat file smaller than 32 MB.");
        String name=title.trim().toLowerCase(Locale.ROOT),type=mime==null?"":mime.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        String format;
        if(name.endsWith(".json"))format="json";
        else if(name.endsWith(".html")||name.endsWith(".htm"))format="html";
        else if(name.endsWith(".txt")||name.endsWith(".md")||name.endsWith(".markdown"))format="text";
        else if("application/json".equals(type))format="json";
        else if("text/html".equals(type)||"application/xhtml+xml".equals(type))format="html";
        else if("text/plain".equals(type)||"text/markdown".equals(type))format="text";
        else throw new IllegalArgumentException("Choose a .txt, .md, .json or .html file.");
        Charset encoding=StandardCharsets.UTF_8;int offset=0;
        if(bytes.length>=2&&(bytes[0]&255)==255&&(bytes[1]&255)==254){encoding=StandardCharsets.UTF_16LE;offset=2;}
        else if(bytes.length>=2&&(bytes[0]&255)==254&&(bytes[1]&255)==255){encoding=StandardCharsets.UTF_16BE;offset=2;}
        else if(bytes.length>=3&&(bytes[0]&255)==239&&(bytes[1]&255)==187&&(bytes[2]&255)==191)offset=3;
        String text;
        try{text=encoding.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes,offset,bytes.length-offset)).toString();}
        catch(CharacterCodingException e){throw new IllegalArgumentException("Couldn’t read this text encoding. Save the file as UTF-8 or UTF-16.",e);}
        if("text".equals(format))return plain(title,text,"document","Text file");
        try{return parse(text,"json".equals(format),title);}
        catch(JSONException e){throw new IllegalArgumentException("Couldn’t read this conversation JSON. Use a single-chat export or attach a .txt file.",e);}
    }
    static String linkError(int status){
        String reason=switch(status){
            case 401,403 -> "ChatGPT isn’t allowing access to this shared conversation";
            case 404,410 -> "This shared conversation is unavailable";
            case 429 -> "ChatGPT is limiting requests. Try again later";
            default -> status>=500?"ChatGPT couldn’t load this shared conversation. Try again later":"ChatGPT couldn’t open this shared conversation";
        };
        return reason+" (HTTP "+status+"). You can attach a .txt file or paste the text below.";
    }
    static Parsed parse(String content,boolean json,String fallback)throws Exception {
        if(content.length()>32*1024*1024)throw new IllegalArgumentException("Use a conversation smaller than 32 MB.");
        String title=fallback;List<JSONObject> messages=new ArrayList<>();
        if(json){Object value=new JSONTokener(content.replaceFirst("^\\uFEFF","")).nextValue();
            if(value instanceof JSONArray array){if(array.length()!=1)throw new IllegalArgumentException("Import one conversation, rather than an account archive.");value=array.get(0);}
            if(!(value instanceof JSONObject object))throw new IllegalArgumentException("Choose a single conversation JSON object.");
            JSONObject claude=ClaudeChat.conversation(object);
            if(claude!=null)return ClaudeChat.parse(claude,fallback,"claude-json");
            title=object.optString("title",fallback);JSONArray list=object.optJSONArray("messages");
            if(list!=null&&list.length()>0&&list.optJSONObject(0)!=null&&list.optJSONObject(0).has("role"))messages=mobileMessages(list);else messages=find(object,identitySet(),0);
        }else {
            Document doc=Jsoup.parse(content);String pageTitle=doc.title().replaceFirst("^ChatGPT\\s*[-–—:]\\s*","").trim();if(!pageTitle.isEmpty()&&!"ChatGPT".equals(pageTitle))title=pageTitle;
            Parsed claude=ClaudeChat.page(doc,fallback);
            if(claude!=null)return claude;
            List<Element> scripts=new ArrayList<>(doc.select("script"));scripts.sort(Comparator.comparing(s->!"__WEB_MOBILE_DATA__".equals(s.id())));
            for(Element script:scripts){String raw=script.data();List<String> candidates=new ArrayList<>();
                if("application/json".equals(script.attr("type"))||"__NEXT_DATA__".equals(script.id())||"__WEB_MOBILE_DATA__".equals(script.id()))candidates.add(raw);
                String marker=".enqueue(";int offset=0;
                while((offset=raw.indexOf(marker,offset))>=0){int start=offset+marker.length();offset=start;
                    while(start<raw.length()&&Character.isWhitespace(raw.charAt(start)))start++;
                    if(start>=raw.length()||raw.charAt(start)!='"')continue;
                    boolean escaped=false;for(int end=start+1;end<raw.length();end++){
                        char c=raw.charAt(end);if(!escaped&&c=='"'){try{Object v=new JSONTokener(raw.substring(start,end+1)).nextValue();if(v instanceof String) candidates.add((String)v);}catch(JSONException ignored){}offset=end+1;break;}
                        if(!escaped&&c=='\\')escaped=true;else escaped=false;
                    }
                }
                for(String candidate:candidates){try{
                    Object value=new JSONTokener(candidate).nextValue();
                    if("__WEB_MOBILE_DATA__".equals(script.id())&&value instanceof JSONObject o){JSONObject conversation=o.optJSONObject("conversation");if(conversation==null)conversation=o.optJSONObject("conversationState");if(conversation!=null)messages=mobileMessages(conversation.optJSONArray("messages"));}
                    else messages=find(value,identitySet(),0);
                    if(messages.isEmpty()&&value instanceof JSONArray a&&a.length()<=300000)messages=find(unflatten(a),identitySet(),0);
                    if(!messages.isEmpty())break;
                }catch(JSONException|IllegalArgumentException ignored){}}
                if(!messages.isEmpty())break;
            }
            if(messages.isEmpty())for(Element node:doc.select("[data-message-author-role=user], [data-message-author-role=assistant]")){
                node.select("script,style,button").remove();messages.add(J.obj("author",J.obj("role",node.attr("data-message-author-role")),"content",J.obj("parts",new JSONArray().put(node.wholeText()))));
            }
        }
        JSONArray units=new JSONArray();boolean user=false,assistant=false;int number=0,total=0;
        for(JSONObject message:messages){JSONObject author=message.optJSONObject("author"),body=message.optJSONObject("content"),metadata=message.optJSONObject("metadata");if(author==null||body==null)continue;
            String role=author.optString("role"),channel=optional(message,"channel"),recipient=optional(message,"recipient");
            if(!List.of("user","assistant").contains(role)||!List.of("","all").contains(recipient)||!List.of("","final","commentary").contains(channel)||
                !List.of("","text","multimodal_text").contains(optional(body,"content_type"))||message.has("metadata")&&!message.isNull("metadata")&&metadata==null||metadata!=null&&(metadata.optBoolean("is_visually_hidden_from_conversation")||metadata.optBoolean("is_user_system_message")))continue;
            JSONArray parts=body.optJSONArray("parts");if(parts==null)continue;StringBuilder text=new StringBuilder();for(int i=0;i<parts.length();i++)if(parts.opt(i) instanceof String s){if(text.length()>0)text.append('\n');text.append(s);}
            if(text.toString().isBlank())continue;total+=text.length();if(total>1000000)throw new IllegalArgumentException("The conversation is too long. Import the relevant part.");number++;user|="user".equals(role);assistant|="assistant".equals(role);
            for(JSONObject part:J.list(chunks(text.toString(),role,"Message "+number+" · "+role+turnTime(message))))units.put(part);
            if(units.length()>MAX_UNITS)throw new IllegalArgumentException("The conversation has too many passages. Import the relevant part.");
        }
        if(!user||!assistant)throw new IllegalArgumentException(json?"This JSON does not contain a complete conversation. Attach a .txt file or paste the text.":"The page did not include the conversation text. Attach a .txt file or paste the text below.");
        return new Parsed(title.substring(0,Math.min(200,title.length())),units,number,json?"json":"html");
    }
    private static Set<Object> identitySet(){return Collections.newSetFromMap(new IdentityHashMap<>());}
    private static String optional(JSONObject value,String key){return value.isNull(key)?"":value.optString(key,"");}
    private static List<JSONObject> mobileMessages(JSONArray array){List<JSONObject> out=new ArrayList<>();if(array==null)return out;for(JSONObject m:J.list(array)){
        Object body=m.opt("content");if(body instanceof String s)body=J.obj("parts",new JSONArray().put(s),"content_type","text");
        if(!(body instanceof JSONObject))body=J.obj("parts",new JSONArray().put(m.optString("text","")));
        JSONObject value=J.obj("author",J.obj("role",m.optString("role")),"content",body);
        for(String key:List.of("channel","recipient","metadata","create_time","created_at"))if(m.has(key))J.put(value,key,m.opt(key));out.add(value);
    }return out;}
    private static List<JSONObject> find(Object value,Set<Object> seen,int depth){List<JSONObject> out=new ArrayList<>();if(depth>70||seen.size()>300000||value==null||value==JSONObject.NULL)return out;
        if(value instanceof JSONObject o){if(!seen.add(o))return out;JSONObject mapping=o.optJSONObject("mapping");
            if(mapping!=null&&mapping.length()>0){String current=o.optString("current_node","");if(!mapping.has(current)){Set<String> parents=new HashSet<>();for(String k:J.keys(mapping)){JSONObject n=mapping.optJSONObject(k);if(n!=null)parents.add(n.optString("parent"));}for(String k:J.keys(mapping))if(!parents.contains(k))current=k;}
                Set<String> branch=new HashSet<>();while(mapping.has(current)&&branch.add(current)){JSONObject n=mapping.optJSONObject(current);if(n==null)break;if(n.optJSONObject("message")!=null)out.add(n.optJSONObject("message"));current=n.optString("parent","");}if(!out.isEmpty()){Collections.reverse(out);return out;}}
            JSONObject author=o.optJSONObject("author");if(author!=null&&List.of("user","assistant").contains(author.optString("role"))){out.add(o);return out;}
            if(o.optJSONObject("message")!=null&&o.optJSONObject("message").optJSONObject("author")!=null){out.add(o.optJSONObject("message"));return out;}
            for(String key:List.of("linear_conversation","messages","data","serverResponse","props","pageProps","loaderData")){List<JSONObject> found=find(o.opt(key),seen,depth+1);if(!found.isEmpty())return found;}
            for(String key:J.keys(o)){Object child=o.opt(key);if(child instanceof JSONObject||child instanceof JSONArray){List<JSONObject> found=find(child,seen,depth+1);if(!found.isEmpty())return found;}}
        }else if(value instanceof JSONArray a){if(!seen.add(a))return out;for(int i=0;i<a.length();i++)out.addAll(find(a.opt(i),seen,depth+1));}
        return out;
    }
    private static Object unflatten(JSONArray values){if(values.length()>300000)throw new IllegalArgumentException("The shared page has too much embedded data.");return expand(0,values,new HashMap<>(),new HashSet<>(),0);}
    private static Object expand(Object value,JSONArray values,Map<Integer,Object> cache,Set<Integer> active,int depth){if(depth>70)return JSONObject.NULL;
        if(value instanceof Integer||value instanceof Long){int index=((Number)value).intValue();if(index>=0&&index<values.length()){
            if(cache.containsKey(index))return cache.get(index);if(!active.add(index))return JSONObject.NULL;Object result=expand(values.opt(index),values,cache,active,depth+1);active.remove(index);cache.put(index,result);return result;}}
        if(value instanceof JSONObject o){JSONObject out=new JSONObject();for(String key:J.keys(o)){String name=key;
            if(key.matches("_\\d+")){try{int index=Integer.parseInt(key.substring(1));if(values.opt(index) instanceof String s)name=s;}catch(NumberFormatException ignored){}}
            J.put(out,name,expand(o.opt(key),values,cache,active,depth+1));}return out;}
        if(value instanceof JSONArray a){JSONArray out=new JSONArray();for(int i=0;i<a.length();i++)out.put(expand(a.opt(i),values,cache,active,depth+1));return out;}
        return value==null?JSONObject.NULL:value;
    }
}

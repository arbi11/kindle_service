package com.arbi11.quib27;

import org.json.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import java.util.*;

/** Only visible turns from one Claude conversation. Never traverse arbitrary nested tool data. */
final class ClaudeChat {
    // Exports and public snapshots use different sentinels for the first turn.
    private static final Set<String> ROOTS=Set.of("00000000-0000-0000-0000-000000000000",
        "00000000-0000-4000-8000-000000000000");
    private static final String INCOMPLETE="Claude did not provide a complete conversation. Use an export or paste the text.";

    static JSONObject conversation(JSONObject root) {
        return conversation(root,0);
    }
    private static JSONObject conversation(JSONObject root,int depth) {
        if(root==null||depth>6)return null;
        if(root.optJSONArray("chat_messages")!=null)return root;
        for(String key:List.of("snapshot","chat_snapshot","conversation","chat_conversation","data","props","pageProps")){
            JSONObject value=conversation(root.optJSONObject(key),depth+1);
            if(value!=null)return value;
        }
        return null;
    }

    private static String string(JSONObject obj,String key){
        return obj.opt(key) instanceof String s?s:"";
    }
    private static String visible(JSONObject message) {
        Object content=message.opt("content");
        if(content instanceof String text&&!text.isBlank())return text;
        if(content instanceof JSONArray blocks&&blocks.length()>0){
            StringJoiner visible=new StringJoiner("\n");
            for(JSONObject block:J.list(blocks)){
                if("text".equals(string(block,"type"))&&!block.optBoolean("hidden"))
                    visible.add(string(block,"text"));
            }
            // A flattened copy can contain reasoning or tool output absent from visible blocks.
            return visible.toString();
        }
        return content==null||content==JSONObject.NULL||content instanceof JSONArray||content instanceof String
                ?string(message,"text"):"";
    }

    /** Follow explicit parents when present. Do not combine alternate responses on a fork. */
    private static List<JSONObject> turns(JSONObject chat) {
        JSONArray raw=chat.optJSONArray("chat_messages");
        if(raw==null||raw.length()>10000)throw new IllegalArgumentException(INCOMPLETE);
        List<JSONObject> rows=J.list(raw);
        if(rows.size()!=raw.length())throw new IllegalArgumentException(INCOMPLETE);
        Map<String,JSONObject> byId=new LinkedHashMap<>();
        Set<String> parents=new HashSet<>();
        for(JSONObject row:rows){
            String id=string(row,"uuid"),parent=string(row,"parent_message_uuid");
            if(!id.isEmpty()&&byId.put(id,row)!=null)throw new IllegalArgumentException(INCOMPLETE);
            if(!parent.isEmpty()&&!ROOTS.contains(parent))parents.add(parent);
        }
        if(parents.isEmpty()){
            if(rows.size()>1&&rows.stream().allMatch(r->ROOTS.contains(string(r,"parent_message_uuid"))))
                throw new IllegalArgumentException(INCOMPLETE);
            if(rows.stream().allMatch(r->r.opt("index") instanceof Number))
                rows.sort(Comparator.comparingInt(r->r.optInt("index")));
            return rows;
        }
        if(byId.size()!=rows.size()||!byId.keySet().containsAll(parents))
            throw new IllegalArgumentException(INCOMPLETE);
        String leaf=string(chat,"current_leaf_message_uuid");
        boolean explicit=!leaf.isEmpty();
        if(!explicit){
            Set<String> leaves=new HashSet<>(byId.keySet());
            leaves.removeAll(parents);
            if(leaves.size()!=1)throw new IllegalArgumentException("This Claude export contains alternate replies. Share the selected conversation or paste it.");
            leaf=leaves.iterator().next();
        }
        List<JSONObject> path=new ArrayList<>();
        while(!leaf.isEmpty()&&!ROOTS.contains(leaf)){
            JSONObject row=byId.remove(leaf);
            if(row==null)throw new IllegalArgumentException(INCOMPLETE);
            path.add(row);
            leaf=string(row,"parent_message_uuid");
        }
        if(!explicit&&!byId.isEmpty())throw new IllegalArgumentException(INCOMPLETE);
        Collections.reverse(path);
        return path;
    }

    static ChatInput.Parsed parse(JSONObject chat,String fallback,String format) {
        String name=J.normal(string(chat,"name"));
        if(name.isBlank())name=J.normal(string(chat,"snapshot_name"));
        if(name.isBlank())name=J.normal(string(chat,"title"));
        if(name.isBlank())name=fallback;
        JSONArray units=new JSONArray();
        int count=0,total=0;
        boolean human=false,assistant=false;
        for(JSONObject row:turns(chat)){
            String sender=string(row,"sender");
            if(row.optBoolean("hidden")||row.optBoolean("is_hidden")||row.optBoolean("is_deleted"))continue;
            if(!List.of("human","user","assistant").contains(sender))continue;
            if(row.optBoolean("truncated"))throw new IllegalArgumentException(INCOMPLETE);
            String text=visible(row);
            if(text.isBlank())continue;
            total+=text.length();
            if(total>1000000)throw new IllegalArgumentException("This Claude chat exceeds 1,000,000 characters. Paste a shorter excerpt.");
            String role="human".equals(sender)?"user":sender;
            human|=role.equals("user");assistant|=role.equals("assistant");
            String locator="Claude · Message "+(++count)+" · "+role+ChatInput.turnTime(row);
            for(JSONObject part:J.list(ChatInput.chunks(text,role,locator)))units.put(part);
            if(units.length()>ChatInput.MAX_UNITS)throw new IllegalArgumentException("This Claude chat exceeds 10,000 passages. Paste a shorter excerpt.");
        }
        if(!human||!assistant)throw new IllegalArgumentException(INCOMPLETE);
        return new ChatInput.Parsed(name.substring(0,Math.min(200,name.length())),units,count,format);
    }

    static ChatInput.Parsed snapshot(String text,boolean json)throws JSONException {
        ChatInput.Parsed value;
        if(json){
            JSONObject chat=conversation(new JSONObject(text));
            value=chat==null?null:parse(chat,"Claude conversation","claude-json");
        }else value=page(Jsoup.parse(text),"Claude conversation");
        if(value==null)throw new IllegalArgumentException(INCOMPLETE);
        return value;
    }
    static ChatInput.Parsed page(Document doc,String fallback) {
        String title=doc.title().replaceFirst("(?i)\\s*[-–—|]\\s*Claude\\s*$","").trim();
        if(title.isBlank()||title.equalsIgnoreCase("Claude"))title=fallback;
        for(Element script:doc.select("script#__NEXT_DATA__, script[type=application/json]")){
            String data=script.data().trim();
            if(!data.startsWith("{")||!data.contains("\"chat_messages\""))continue;
            try{
                JSONObject chat=conversation(new JSONObject(data));
                if(chat!=null)return parse(chat,title,"claude-html");
            }catch(JSONException ignored){ /* The saved page may still have rendered turns. */ }
        }
        if(doc.selectFirst("[data-testid=user-message]")==null)return null;
        JSONArray rows=new JSONArray();
        String selectors="[data-testid=user-message], [data-testid=assistant-message], .font-claude-message";
        for(Element node:doc.select(selectors)){
            if(node.parents().is(selectors))continue;
            Element cleaned=node.clone();
            cleaned.select("script,style,button,noscript,template,[hidden],[aria-hidden=true],[data-testid*=thinking],[data-testid*=tool-use]").remove();
            String sender="user-message".equals(node.attr("data-testid"))?"human":"assistant";
            rows.put(J.obj("sender",sender,"text",cleaned.wholeText()));
        }
        return parse(J.obj("chat_messages",rows),title,"claude-html");
    }
}

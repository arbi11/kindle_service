package com.arbi11.quib27;

import org.json.*;
import java.util.*;

/** The model proposes; these rules decide what can be persisted. No Android dependency. */
final class EvidenceRules {
    static final Set<String> KINDS=Set.of("understand","relate","ask","check","commitment","clarify","say","observe","challenge");
    static void citations(JSONArray citations,Map<String,JSONObject> evidence,int minimum,int maximum) {
        if(citations==null||citations.length()<minimum||citations.length()>maximum)throw new IllegalArgumentException("Supply supporting evidence passages.");
        for(int i=0;i<citations.length();i++) {
            JSONObject c=citations.optJSONObject(i);
            if(c==null||c.length()!=2)throw new IllegalArgumentException("Invalid citation fields.");
            String id=J.text(c,"id",120,true),quote=J.text(c,"quote",500,true);
            JSONObject source=evidence.get(id);
            if(source==null||quote.length()<8||!J.normal(source.optString("text")).contains(J.normal(quote)))
                throw new IllegalArgumentException("A citation does not match the supplied source. Use exact quotes.");
        }
    }
    static List<JSONObject> updates(JSONObject result,Map<String,JSONObject> evidence,Map<String,JSONObject> existing,String sessionId) {
        if(!"pi-agent-core".equals(result.optString("runtime"))||!"meeting_review".equals(result.optString("phase"))||
            !"[\"propose_meeting_updates\"]".equals(String.valueOf(result.optJSONArray("tools_used")))||result.optInt("model_turns")<1||result.optInt("model_turns")>3)
            throw new IllegalArgumentException("The assistant did not follow the proposal protocol.");
        JSONArray proposed=result.optJSONArray("updates");
        if(proposed==null||proposed.length()>6)throw new IllegalArgumentException("Too many proposed updates.");
        Set<String> fields=Set.of("target_id","key","kind","title","text","status","stage","owner","due","citations"),touched=new HashSet<>();
        List<JSONObject> accepted=new ArrayList<>();
        for(JSONObject update:J.list(proposed)) {
            if(update.length()!=fields.size()||!J.keys(update).equals(fields))throw new IllegalArgumentException("Invalid proposal fields.");
            String key=J.text(update,"key",80,true),kind=J.text(update,"kind",20,true),target=J.text(update,"target_id",32,false);
            J.text(update,"title",160,true);J.text(update,"text",900,true);J.text(update,"owner",100,false);J.text(update,"due",120,false);
            if(!key.matches("[a-z0-9][a-z0-9_-]{1,79}")||!touched.add(key)||!KINDS.contains(kind)||!Set.of("open","resolved").contains(update.optString("status")))
                throw new IllegalArgumentException("Invalid proposal identity or state.");
            if(!("commitment".equals(kind)?Set.of("request","agreement"):Set.of("none")).contains(update.optString("stage")))throw new IllegalArgumentException("A request is not an agreement.");
            citations(update.optJSONArray("citations"),evidence,1,4);
            boolean discussion=false,context=false;
            for(JSONObject c:J.list(update.optJSONArray("citations"))) {
                JSONObject source=evidence.get(c.optString("id"));
                if(sessionId.equals(source.optString("meeting_id")))discussion=true;else context=true;
            }
            if(!discussion||Set.of("relate","check").contains(kind)&&!context)throw new IllegalArgumentException("Cite the current discussion and relevant project context.");
            JSONObject old=null;
            if(!target.isEmpty())old=existing.get(target);else for(JSONObject c:existing.values())if(key.equals(c.optString("subject_key")))old=c;
            if(!target.isEmpty()&&old==null)throw new IllegalArgumentException("Unknown target card.");
            if(old!=null&&(!key.equals(old.optString("subject_key"))||!kind.equals(old.optString("kind"))))throw new IllegalArgumentException("Keep the same card identity when updating it.");
            if(old==null&&"resolved".equals(update.optString("status")))throw new IllegalArgumentException("Resolve only an existing question.");
            if(old!=null&&(old.optInt("human_confirmed")!=0||"dismissed".equals(old.optString("status"))))continue;
            accepted.add(update);
        }
        if(accepted.size()!=proposed.length()) {
            // Protected cards are intentionally ignored, but malformed array entries never are.
            for(int i=0;i<proposed.length();i++)if(proposed.optJSONObject(i)==null)throw new IllegalArgumentException("Invalid proposal.");
        }
        return accepted;
    }
    static JSONObject answer(JSONObject result,Map<String,JSONObject> evidence) {
        return answer(result,evidence,false);
    }
    static JSONObject answer(JSONObject result,Map<String,JSONObject> evidence,boolean mayPropose) {
        if(!"pi-agent-core".equals(result.optString("runtime"))||!"meeting_question".equals(result.optString("phase"))||
            !"[\"answer_meeting_question\"]".equals(String.valueOf(result.optJSONArray("tools_used"))))throw new IllegalArgumentException("Invalid answer protocol.");
        JSONObject answer=result.optJSONObject("answer");
        if(answer==null||answer.length()!=(mayPropose?3:2)||!answer.has("text")||!answer.has("citations"))throw new IllegalArgumentException("Invalid answer.");
        if(mayPropose)J.text(answer,"web_query",300,false);
        J.text(answer,"text",3000,true);citations(answer.optJSONArray("citations"),evidence,0,6);return answer;
    }
}

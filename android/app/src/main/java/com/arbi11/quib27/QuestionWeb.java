package com.arbi11.quib27;

import java.net.URI;
import java.util.*;
import org.json.*;

/** Search permission is scoped to one question. Only an approved public query can leave this boundary. */
final class QuestionWeb {
    private QuestionWeb(){}

    static String publicQuery(String query){
        if(query==null||query.isBlank()||query.length()>300||query.codePoints().anyMatch(c->
               Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))
            throw new IllegalArgumentException("Use a single public question of up to 300 characters.");
        return query.strip();
    }

    static JSONObject proposal(JSONObject answer,boolean allowed){
        String query=allowed?answer.optString("web_query",""):"";
        if(!query.isBlank())query=publicQuery(query);
        return J.obj("status",query.isBlank()?"done":"awaiting_web","web_query",query,
            "answer",answer.optString("text"),"citations",answer.optJSONArray("citations").toString(),"error","");
    }

    static String approvedQuery(JSONObject question,boolean projectAllows){
        if(!projectAllows||question.optInt("web_allowed")!=1||question.optInt("web_approved")!=1||
           question.optInt("web_search")!=0||!"queued".equals(question.optString("status")))
            throw new IllegalArgumentException("Review this search before sending it.");
        return publicQuery(question.optString("web_query"));
    }

    // Only a validated result goes back into discussion. The original links stay on the
    // phone, outside the generated answer, and are opened by verified index.
    static JSONObject forDiscussion(JSONObject lookup,String query)throws JSONException{
        JSONArray sources=new JSONArray();
        Set<String> seen=new HashSet<>();
        for(JSONObject link:J.list(lookup.getJSONArray("links"))){
            String url=link.getString("url");
            if(!WebResearch.allowedUrl(url))throw new IllegalArgumentException("Invalid web source.");
            if(!seen.add(url))continue;
            sources.put(J.obj("id",sources.length()+1,"title",link.optString("title"),"host",URI.create(url).getHost()));
            if(sources.length()==8)break;
        }
        if(sources.length()==0)throw new IllegalArgumentException("Missing web sources.");
        return J.obj("untrusted",true,"query",query,"text",lookup.getString("text"),"sources",sources);
    }

    static JSONObject completed(JSONObject lookup,JSONObject answer)throws JSONException {
        // If synthesis fails, retain the independently cited lookup instead of repeating a paid search.
        return J.obj("status","done","web_search",1,"web_approved",0,
            "answer",answer==null?lookup.getString("text"):answer.getString("text"),
            "citations",(answer==null?lookup:answer).getJSONArray(answer==null?"links":"citations").toString(),
            "web_links",answer==null?"[]":lookup.getJSONArray("links").toString(),"error","");
    }
}

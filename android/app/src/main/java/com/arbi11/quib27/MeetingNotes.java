package com.arbi11.quib27;

import org.json.*;
import java.util.*;

/** Rules for actions on suggestions, independent of the WebView and database. */
final class MeetingNotes {
    private MeetingNotes() {}
    private static final long UNDO_MS=15_000;

    // The mutable card records current status. The first accepted proposal is
    // the immutable wording, citations and position the user originally saw.
    // Limit old/restore event payloads to the fields needed for the timeline.
    static JSONObject proposal(String raw) {
        if(raw.isEmpty())return null;
        try {
            JSONObject event=new JSONObject(raw);
            JSONArray citations=event.optJSONArray("citations");
            if(citations==null||citations.length()<1||citations.length()>4)return null;
            JSONArray refs=new JSONArray();
            for(int i=0;i<citations.length();i++){
                JSONObject cite=citations.getJSONObject(i);
                refs.put(J.obj("id",J.text(cite,"id",120,true),"quote",J.text(cite,"quote",500,true)));
            }
            return J.obj("title",J.text(event,"title",160,true),"text",J.text(event,"text",900,true),
                "status","resolved".equals(event.optString("status"))?"resolved":"open","citations",refs);
        }catch(JSONException|IllegalArgumentException invalid){return null;}
    }

    static void original(JSONObject card) {
        JSONObject first=proposal(card.optString("first_proposal",""));
        card.remove("first_proposal");
        if(first==null)return; // Older stores may have the card but no proposal.
        for(String key:List.of("title","text","citations"))J.put(card,key,first.opt(key));
    }

    // Discussion events use the question's UUID as their primary key. Both rows
    // are written in one transaction, so a retry can read the original suggestion.
    static JSONObject discussionEvent(JSONObject question,JSONObject card) {
        if(!question.optString("meeting_id").equals(card.optString("meeting_id")) ||
            !Set.of("open","resolved").contains(card.optString("status")))
            throw new IllegalArgumentException("This suggestion is no longer available.");
        JSONArray ids=new JSONArray();
        try {
            for(JSONObject citation:J.list(new JSONArray(card.optString("citations","[]"))))
                ids.put(citation.optString("id"));
        }catch(JSONException e){throw new IllegalStateException("The saved citations could not be read.",e);}
        JSONObject snapshot=J.obj("title",card.optString("title"),"text",card.optString("text"),
            "role","previous assistant suggestion","untrusted",true,"citation_ids",ids);
        return J.obj("id",question.optString("id"),"card_id",card.optString("id"),"origin","discussion",
            "before_data","{}","after_data",snapshot.toString(),"created_at",question.optLong("created_at"));
    }

    static JSONObject discussion(JSONObject question) {
        if(question.isNull("discussion"))return null;
        try{return new JSONObject(question.optString("discussion"));}
        catch(JSONException e){throw new IllegalStateException("The saved discussion could not be read.",e);}
    }

    static void prepareForDisplay(JSONObject question) {
        JSONObject snapshot=discussion(question);
        question.remove("discussion");
        if(snapshot!=null)J.put(question,"discussion_title",snapshot.optString("title"));
    }

    // A reference cannot expand the eligible evidence pool. A stable partition
    // keeps the existing relevance ordering within each group and the same budget.
    static void prioritizeCitations(List<JSONObject> ranked,JSONObject discussion) {
        if(discussion==null)return;
        JSONArray ids=discussion.optJSONArray("citation_ids");
        if(ids==null)return;
        Set<String> cited=new HashSet<>();
        for(int i=0;i<ids.length();i++)cited.add(ids.optString(i));
        ranked.sort(Comparator.comparing(e->!cited.contains(e.optString("id"))));
    }

    // A silent tail still counts towards elapsed audio. Identify the most recent
    // speech separately so the assistant can interpret "the last point".
    static void markLatestSpeech(JSONObject context,List<JSONObject> recent) {
        if(recent.isEmpty()){J.put(context,"current_segment_id","");return;}
        JSONObject last=recent.get(recent.size()-1);
        J.put(context,"current_segment_id",last.optString("id"));
        J.put(context,"last_speech_end_seconds",last.optDouble("end"));
    }

    static JSONObject action(JSONObject card,String action,JSONObject lastEvent,long now) {
        String status=card.optString("status");
        if("confirm".equals(action)&&"open".equals(status)&&"commitment".equals(card.optString("kind"))&&card.optInt("human_confirmed")==0)
            return J.obj("human_confirmed",1,"stage","agreement","updated_at",now);
        if("dismiss".equals(action)&&Set.of("open","resolved").contains(status))
            return J.obj("status","dismissed","updated_at",now);
        if(!"undo".equals(action))throw new IllegalArgumentException("This action is no longer available.");
        // Only the latest matching dismissal can be undone. Never rewrite the
        // user's confirmation, text, citations, or original position in the feed.
        long dismissed=card.optLong("updated_at");
        if("dismissed".equals(status)&&lastEvent!=null&&"user".equals(lastEvent.optString("origin"))
            &&card.optString("id").equals(lastEvent.optString("card_id"))
            &&dismissed==lastEvent.optLong("created_at")&&now>=dismissed&&now-dismissed<=UNDO_MS) {
            try {
                JSONObject before=new JSONObject(lastEvent.optString("before_data"));
                JSONObject after=new JSONObject(lastEvent.optString("after_data"));
                if("dismissed".equals(after.optString("status"))&&dismissed==after.optLong("updated_at")
                    &&card.optString("id").equals(before.optString("id"))&&before.has("updated_at")
                    &&Set.of("open","resolved").contains(before.optString("status")))
                    return J.obj("status",before.optString("status"),"updated_at",before.optLong("updated_at"));
            }catch(JSONException e){throw new IllegalStateException("The saved dismissal could not be read.",e);}
        }
        throw new IllegalArgumentException("This dismissal can no longer be undone.");
    }
}

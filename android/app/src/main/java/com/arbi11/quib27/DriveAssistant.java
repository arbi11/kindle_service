package com.arbi11.quib27;

import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Visible Assistant history only. Never serialize a database row or a discussion snapshot. */
final class DriveAssistant {
    private DriveAssistant() {}
    static final String NAME="Assistant.json";
    // The earlier development Doc and this JSON blob are different Drive formats.
    static String linkKey(String meetingId){return "json:"+meetingId;}

    // The first proposal is the original card. Later proposals are accessible in
    // View history. Exclude dismissed cards before looking up any of their events.
    static final String CARDS="SELECT c.id,c.kind,c.title,c.text,c.status,c.stage,c.owner,c.due,c.human_confirmed,"+
        "c.created_at,c.created_at<=coalesce(g.reset_at,0) AS prior_transcript,"+
        "e.id AS update_id,e.created_at AS update_time,e.elapsed,e.after_data AS proposal "+
        "FROM cards c LEFT JOIN meeting_guidance g ON g.meeting_id=c.meeting_id "+
        "LEFT JOIN events e ON e.card_id=c.id AND e.origin='ai_suggestion' "+
        "WHERE c.meeting_id=? AND c.status IN ('open','resolved') ORDER BY c.created_at,c.rowid,e.rowid";
    // Awaiting web approval can have a provisional answer in storage. Keep it private.
    // Legacy standalone searches put the approved query in the question field.
    static final String QUESTIONS="SELECT q.id,q.created_at,q.question,q.elapsed,q.status,CASE WHEN q.status='done' THEN q.answer END AS answer,"+
        "q.created_at<=coalesce(g.reset_at,0) AS prior_transcript,d.card_id AS discussion_id "+
        "FROM questions q LEFT JOIN meeting_guidance g ON g.meeting_id=q.meeting_id "+
        "LEFT JOIN events d ON d.id=q.id AND d.origin='discussion' "+
        "WHERE q.meeting_id=? AND NOT (q.web_search=1 AND q.web_allowed=0) ORDER BY q.created_at,q.rowid";

    static String render(Store store,String meetingId){
        SQLiteDatabase db=store.db();
        if(Build.VERSION.SDK_INT>=35)db.beginTransactionReadOnly();
        else db.beginTransactionNonExclusive();
        List<JSONObject> cards,questions;
        try{
            // Read every page from the same snapshot. A dismissal during a long
            // upload must never leave a question linked to another suggestion.
            store.one("SELECT id FROM sessions WHERE id=?",meetingId);
            cards=store.rows(CARDS,meetingId);
            questions=store.rows(QUESTIONS,meetingId);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        return render(cards,questions);
    }

    private static final Map<String,String> LABELS=Map.of("ask","Ask this","say","Say this","observe","Observe",
        "challenge","Challenge","clarify","Clarify","understand","Explain","relate","Connect","commitment","Remember","check","Check");
    private static final Set<String> TITLE_ONLY=Set.of("ask","say","observe","challenge","clarify","relate");
    private static final Set<String> QUESTION_STATES=Set.of("done","queued","thinking","awaiting_web","error");
    private static final Pattern FIRST_SENTENCE=Pattern.compile("^.{1,150}?[.!?。！？](?=\\s|$)");
    private static final Pattern CREDENTIAL=Pattern.compile("(?i)\\b(?:(?:sk-|hf_|ghp_|ya29\\.)[a-z0-9_.-]{16,}|bearer\\s+[a-z0-9._~+/=-]{12,})");

    private static String field(JSONObject row,String key){
        if(!(row.opt(key) instanceof String value))return "";
        return CREDENTIAL.matcher(value.strip()).replaceAll("[credential hidden]");
    }

    // The source IDs survive backup/restore. Expose opaque typed IDs, never local
    // database keys, positions, titles or mutable timestamps as record identity.
    private static String key(String type,String id){
        return type+"_"+DriveApi.digest(type+"\n"+id).substring(0,16);
    }

    private static JsonObject record(String type,String id,JSONObject row,String dateKey){
        JsonObject item=new JsonObject();
        item.addProperty("id",key(type,id));
        long millis=row.optLong(dateKey,0);
        if(millis>0)item.addProperty("created_at",Instant.ofEpochMilli(millis).toString());
        // elapsed marks the audio available to the assistant, not when it replied.
        double elapsed=row.optDouble("elapsed",-1);
        if(elapsed>=0&&Double.isFinite(elapsed))item.addProperty("audio_through_seconds",elapsed);
        if(row.optInt("prior_transcript")==1)item.addProperty("earlier_transcript",true);
        return item;
    }

    private static void optional(JsonObject item,String key,String text){
        if(!text.isBlank())item.addProperty(key,text);
    }

    private static void version(JsonObject item){
        // Hash only the published fields, in a fixed insertion order. A retry
        // with identical content must produce the same file, even after reboot.
        item.addProperty("revision",DriveApi.digest(item.toString()).substring(0,16));
    }

    // Match the card's compact detail in app.js. An expanded proposal is shown
    // in full only when the user can also open it in Suggestion history.
    private static String detail(JSONObject note,String kind,boolean expanded){
        String title=field(note,"title"),text=field(note,"text");
        if(text.equals(title))return "";
        if(!expanded){
            if(TITLE_ONLY.contains(kind))return "";
            if(kind.equals("understand")){
                Matcher match=FIRST_SENTENCE.matcher(text);
                if(match.find())return match.group().equals(title)?"":match.group();
                if(text.length()>150)return "";
            }
        }
        return text;
    }

    private static void content(JsonObject item,JSONObject note,String kind,boolean expanded){
        item.addProperty("title",field(note,"title"));
        optional(item,"detail",detail(note,kind,expanded));
    }

    private static JSONObject proposal(JSONObject row){
        return MeetingNotes.proposal(row.optString("proposal",""));
    }

    static String render(List<JSONObject> cards,List<JSONObject> questions){
        JsonObject file=new JsonObject();
        file.addProperty("schema","quib.assistant.v1");
        file.addProperty("source","assistant_history");
        JsonArray suggestions=new JsonArray(),interactions=new JsonArray();
        Map<String,String> topics=new HashMap<>();
        for(int i=0,end;i<cards.size();i=end){
            JSONObject card=cards.get(i);
            String id=card.optString("id"),kind=card.optString("kind");
            end=i+1;
            while(end<cards.size()&&id.equals(cards.get(end).optString("id")))end++;
            boolean resolved="resolved".equals(card.optString("status"));
            if(id.isBlank()||(!resolved&&!"open".equals(card.optString("status"))))continue;
            JSONObject first=proposal(card);
            JSONObject original=first==null?card:first;
            if(field(original,"title").isBlank())continue;
            JsonObject item=record("s",id,card,"created_at");
            topics.put(id,item.get("id").getAsString());
            item.addProperty("category",LABELS.getOrDefault(kind,"Suggestion"));
            item.addProperty("status",resolved?"resolved":"open");
            if(card.optInt("human_confirmed")==1)item.addProperty("confirmed_by_user",true);
            else if("commitment".equals(kind))item.addProperty("agreement",
                "agreement".equals(card.optString("stage"))?"needs_review":"pending");
            content(item,original,kind,end>i+1?first!=null:resolved);
            optional(item,"owner",field(card,"owner"));
            optional(item,"due",field(card,"due"));
            JsonArray updates=new JsonArray();
            for(int p=i+1;p<end;p++){
                JSONObject event=cards.get(p),change=proposal(event);
                String updateId=event.optString("update_id","");
                if(change==null||updateId.isBlank())continue;
                JsonObject update=record("u",updateId,event,"update_time");
                update.addProperty("status","resolved".equals(change.optString("status"))?"resolved":"open");
                content(update,change,kind,true);
                version(update);
                updates.add(update);
            }
            item.add("updates",updates);
            version(item);
            suggestions.add(item);
        }
        for(JSONObject q:questions){
            String question=field(q,"question"),status=q.optString("status"),id=q.optString("id","");
            if(id.isBlank()||question.isBlank()||!QUESTION_STATES.contains(status))continue;
            JsonObject turn=record("q",id,q,"created_at");
            // Never recreate a dismissed card from a discussion snapshot.
            String topic=topics.get(q.optString("discussion_id"));
            if(topic!=null)turn.addProperty("suggestion_id",topic);
            turn.addProperty("question",question);
            String answer=status.equals("done")?field(q,"answer"):"";
            turn.addProperty("status",switch(status){
                case "queued","thinking" -> "pending";
                case "awaiting_web" -> "awaiting_search_decision";
                default -> answer.isBlank()?"unanswered":"answered";
            });
            optional(turn,"answer",answer);
            version(turn);
            interactions.add(turn);
        }
        file.add("suggestions",suggestions);
        file.add("interactions",interactions);
        version(file);
        return file.toString();
    }
}

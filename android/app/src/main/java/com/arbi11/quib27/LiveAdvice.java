package com.arbi11.quib27;

import org.json.*;
import java.util.*;
import java.util.regex.Pattern;

/** Android-only checks after the normal tool and evidence validation. */
final class LiveAdvice {
    private LiveAdvice() {}
    static final int LIMIT=24;
    private static final Set<String> KINDS=Set.of("topic","stage","role","objective","constraint",
            "question","decision","disagreement","commitment");
    private static final Set<String> STATES=Set.of("tentative","open","partial","confirmed","resolved","retired");

    // Memory is a disposable aid to retrieval. An unsupported note must neither
    // become evidence nor cause a second paid request for a valid review.
    static List<JSONObject> changes(JSONObject result,Map<String,JSONObject> evidence,String mid){
        JSONArray memory=result.optJSONArray("memory");
        List<JSONObject> valid=new ArrayList<>();
        if(memory==null||memory.length()>4)return valid;
        Set<String> seen=new HashSet<>();
        for(JSONObject note:J.list(memory)){
            try{
                String key=J.text(note,"key",80,true),kind=J.text(note,"kind",20,true);
                String state=J.text(note,"state",16,true),text=J.text(note,"text",240,true);
                if(!key.matches("[a-z0-9][a-z0-9_-]{1,79}")||!KINDS.contains(kind)||!STATES.contains(state))continue;
                if(kind.equals("topic")||kind.equals("stage"))key=kind;
                JSONArray quotes=note.optJSONArray("citations");
                EvidenceRules.citations(quotes,evidence,1,2);
                if(!SuggestionTiming.hasFreshQuote(note,evidence,mid)||!seen.add(key))continue;
                JSONArray ids=new JSONArray();
                for(JSONObject quote:J.list(quotes))ids.put(quote.optString("id"));
                valid.add(J.obj("key",key,"kind",kind,"state",state,"text",text,"citation_ids",ids));
            }catch(IllegalArgumentException ignored){ /* Discard unsupported notes individually. */ }
        }
        return valid;
    }

    static boolean reviewable(JSONObject note){
        return Set.of("constraint","question","decision","disagreement","commitment").contains(note.optString("kind"))
                &&note.optJSONArray("citation_ids")!=null&&note.optJSONArray("citation_ids").length()>0;
    }
    static int priority(JSONObject note){
        if("resolved".equals(note.optString("state")))return 0;
        return switch(note.optString("kind")){
            case "constraint","decision","disagreement","commitment" -> 2;
            case "question" -> 1;
            default -> 0;
        };
    }
    static JSONObject correct(JSONObject note,JSONObject values){
        String state=J.text(values,"state",16,true);
        if(!reviewable(note)||!STATES.contains(state)||state.equals("retired"))
            throw new IllegalArgumentException("Choose a valid status.");
        J.put(note,"text",J.text(values,"text",240,true));
        J.put(note,"state",state);
        J.put(note,"user_reviewed",true);
        // Keep the original references. The user's edited summary is never a new citation.
        return note;
    }

    private static final Pattern WORD=Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Set<String> FILLER=Set.of("a","the","to","of","is","are","do","does",
            "can","could","would","you","we","please","us","just","our","that","this");
    private static Set<String> words(String text){
        Set<String> result=new HashSet<>();
        var matcher=WORD.matcher(text.toLowerCase(Locale.ROOT));
        while(matcher.find())if(!FILLER.contains(matcher.group()))result.add(matcher.group());
        return result;
    }
    static boolean repeated(String a,String b){
        Set<String> left=words(a),right=words(b);
        if(left.isEmpty()||right.isEmpty())return false;
        if(left.equals(right))return true;
        if(Math.min(left.size(),right.size())<5)return false;
        // Protect small but material differences such as a changed amount,
        // negation, or different question word.
        Set<String> delta=new HashSet<>(left);
        delta.addAll(right);
        left.retainAll(right);
        if(left.size()<.80*delta.size())return false;
        delta.removeAll(left);
        return Collections.disjoint(delta,Set.of("no","not","never","without","when","who","why","where","how","what","which"))
                &&delta.stream().noneMatch(t->t.chars().anyMatch(Character::isDigit));
    }

    private static boolean echoes(String title,Collection<JSONObject> evidence,String mid){
        for(JSONObject row:evidence){
            if(!mid.equals(row.optString("meeting_id")))continue;
            String text=row.optString("text");
            for(String sentence:text.split("[.!?。？！؟\\n]"))if(repeated(title,sentence))return true;
        }
        return false;
    }

    private static int usefulness(JSONObject candidate){
        return switch(candidate.optString("kind")){
            case "clarify","challenge" -> 3;
            case "commitment","say","observe","relate" -> 2;
            default -> 1;
        };
    }

    // Resolutions never compete for the sole visible slot. Suppress a late
    // suggestion while keeping its supported state change for the next review.
    static void select(List<JSONObject> updates,Collection<JSONObject> existing,JSONObject context,
                       Collection<JSONObject> evidence,String mid,boolean superseded){
        // Stable ordering preserves the model's ranking within each class.
        updates.sort(Comparator.comparingInt(LiveAdvice::usefulness).reversed());
        boolean published=false;
        for(Iterator<JSONObject> it=updates.iterator();it.hasNext();){
            JSONObject u=it.next();
            if("resolved".equals(u.optString("status")))continue;
            String title=u.optString("title"),kind=u.optString("kind");
            boolean commitment="commitment".equals(kind);
            if(published||superseded&&!commitment||!commitment&&echoes(title,evidence,mid)){
                it.remove();
                continue;
            }
            boolean duplicate=false;
            for(JSONObject c:existing){
                if(c.optString("subject_key").equals(u.optString("key"))){
                    // A genuine transition, e.g. request to agreement, is valuable.
                    if("resolved".equals(c.optString("status"))||
                            c.optString("stage").equals(u.optString("stage"))&&repeated(title,c.optString("title"))
                            &&(!commitment||c.optString("owner").equals(u.optString("owner"))
                            &&c.optString("due").equals(u.optString("due"))))duplicate=true;
                }else if(repeated(title,c.optString("title")))duplicate=true;
                if(duplicate)break;
            }
            for(JSONObject turn:J.list(context.optJSONArray("recent_turns"))){
                if(repeated(title,turn.optString("answer"))||repeated(title,turn.optString("question")))duplicate=true;
            }
            if(duplicate){it.remove();continue;}
            if(!commitment&&!"understand".equals(kind))J.put(u,"text",title);
            published=true;
        }
    }
}

package com.arbi11.quib27;

import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;

/** Derive placement from the recording. Updating a card never refreshes its source time. */
final class SuggestionTiming {
    private SuggestionTiming() {}

    // The model sees overlapping windows. An old quote alone cannot justify a
    // new hint or move an older one forward, even if the wording has changed.
    static boolean hasFreshQuote(JSONObject update,Map<String,JSONObject> evidence,String meetingId){
        for(JSONObject citation:J.list(update.optJSONArray("citations"))){
            JSONObject source=evidence.get(citation.optString("id"));
            if(source!=null&&meetingId.equals(source.optString("meeting_id"))
                &&source.optInt("reviewed",1)==0)return true;
        }
        return false;
    }
    private static final double GRACE_SECONDS=45, MAX_AGE_SECONDS=180;
    private static final Pattern WORD=Pattern.compile("\\p{L}[\\p{L}\\p{M}\\p{Nd}]{2,}");
    private static final Set<String> FILLER=Set.of(
        "the","and","for","but","with","not","from","this","that","there","they","their",
        "our","you","your","are","was","were","have","has","had","can","could","would",
        "will","should","what","which","when","who","how","why","where","about","just",
        "like","really","think","know","need","going","right","okay","yes","yeah","then");

    private static Set<String> terms(String text){
        Set<String> terms=new HashSet<>();
        Matcher matches=WORD.matcher(text.toLowerCase(Locale.ROOT));
        while(matches.find())if(!FILLER.contains(matches.group()))terms.add(matches.group());
        return terms;
    }

    // Only move a suggestion early when substantial later speech has no topic
    // words in common with either the suggestion or its cited meeting quotes.
    private static boolean drifted(JSONObject card,StringBuilder quotes,double end,
            NavigableMap<Double,Set<String>> recent){
        if(recent.isEmpty()||recent.lastKey()-end<GRACE_SECONDS)return false;
        Set<String> later=new HashSet<>();
        for(Set<String> words:recent.tailMap(end,false).values())later.addAll(words);
        if(later.size()<4)return false;
        Set<String> topic=terms(card.optString("title")+" "+card.optString("text")+" "+quotes);
        return topic.size()>=2&&Collections.disjoint(topic,later);
    }

    /** Clips belong to one meeting. Empty text is fine for older clips. No stored state changes. */
    static void enrich(List<JSONObject> cards,List<JSONObject> clips,Map<String,Double> elapsedByCard){
        if(cards.isEmpty())return;
        Map<String,JSONObject> byId=new HashMap<>();
        NavigableMap<Double,JSONObject> byEnd=new TreeMap<>();
        for(JSONObject clip:clips){
            double end=clip.optDouble("end",0);
            if(!Double.isFinite(end)||end<=0||clip.optInt("transcribed",1)!=1)continue;
            byEnd.put(end,clip);
            String id=clip.optString("id");
            if(!id.isEmpty())byId.put(id,clip);
        }
        double through=byEnd.isEmpty()?0:byEnd.lastKey();
        NavigableMap<Double,Set<String>> recent=new TreeMap<>();
        for(JSONObject clip:byEnd.descendingMap().values()){
            String text=clip.optString("text","");
            if(!text.isBlank())recent.put(clip.optDouble("end"),terms(text));
            if(recent.size()==2)break;
        }
        for(JSONObject card:cards){
            JSONObject source=null;
            StringBuilder quotes=new StringBuilder();
            for(JSONObject citation:J.list(card.optJSONArray("citations"))){
                JSONObject clip=byId.get(citation.optString("id"));
                if(clip==null)continue; // Project sources and other recordings have independent clocks.
                if(source==null||clip.optDouble("end")>source.optDouble("end"))source=clip;
                quotes.append(' ').append(citation.optString("quote",""));
            }
            if(source==null){
                Double elapsed=elapsedByCard.get(card.optString("id"));
                // AI review events store the exact end offset of their final clip.
                if(elapsed!=null)source=byEnd.get(elapsed);
            }
            double end=source==null?0:source.optDouble("end");
            long captured=source==null?0:source.optLong("captured_at");
            if(captured<=0)captured=card.optLong("created_at",card.optLong("updated_at"));
            boolean earlier=!"open".equals(card.optString("status","open"));
            if(!earlier&&!"commitment".equals(card.optString("kind"))){
                earlier=source==null||through-end>=MAX_AGE_SECONDS||drifted(card,quotes,end,recent);
            }
            J.put(card,"earlier",earlier);
            J.put(card,"source_end",end);
            J.put(card,"timeline_at",captured);
        }
    }
}

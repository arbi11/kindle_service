package com.arbi11.quib27;

import java.util.*;
import java.util.regex.Pattern;
import org.json.*;

/** Conservative hints for the model to verify. No generated text or new evidence. */
final class ExchangeCheck {
    private ExchangeCheck(){}
    private record Dimension(String name,Pattern ask,Pattern answered,Pattern alternative) {
        Dimension(String name,String ask,String answered,String other){
            this(name,words(ask),words(answered),words(other));
        }
        private static Pattern words(String pattern){
            return Pattern.compile("\\b(?:"+pattern+")\\b",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
        }
    }
    private static final String PERIOD="every|once|twice|per|hourly|daily|weekly|monthly|annually|quarterly";
    private static final String DURATION="(?:takes?|lasts?|about|around|for|within) (?:\\w+ ){1,2}(?:seconds?|minutes?|hours?|days?|weeks?|months?|years?)";
    private static final List<Dimension> DIMENSIONS=List.of(
        new Dimension("frequency","how often|how frequently|what frequency",PERIOD,DURATION),
        new Dimension("duration","how long|what duration",DURATION+"|(?:a|an|[0-9]+) (?:seconds?|minutes?|hours?|days?|weeks?)",PERIOD),
        new Dimension("authorization","who approves|who authorizes|who signs off|do we have permission",
            "approve[ds]?|authori[sz]e[ds]?|consent|sign(?:s|ed)? off|permission|allowed","log(?:ged|ging|s)?|audit trail|record(?:ed|ing|s)?"),
        new Dimension("limit","what is the (?:cap|limit|ceiling|maximum)|how much can we spend",
            "limit|ceiling|up to|maximum|no more than|capped","expected|expect|estimate[ds]?|typically|on average"));
    static JSONArray hints(List<JSONObject> recent){
        JSONArray hints=new JSONArray();
        for(int i=recent.size()-1;i>=0&&hints.length()<2;i--){
            JSONObject row=recent.get(i);
            String text=row.optString("text");
            for(Dimension d:DIMENSIONS){
                var question=d.ask.matcher(text);
                if(!question.find())continue;
                int stop=text.indexOf('?',question.end());
                if(stop<0)continue;
                StringBuilder reply=new StringBuilder(text.substring(stop+1));
                JSONArray ids=new JSONArray().put(row.optString("id"));
                for(int j=i+1;j<recent.size();j++){
                    JSONObject later=recent.get(j);
                    if(later.optString("text").isBlank())continue;
                    reply.append(' ').append(later.optString("text"));
                    ids.put(later.optString("id"));
                }
                if(d.alternative.matcher(reply).find()&&!d.answered.matcher(reply).find())
                    hints.put(J.obj("verify",d.name,"evidence_ids",ids,"untrusted",true));
                break;
            }
        }
        return hints;
    }
}

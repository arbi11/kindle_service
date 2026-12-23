package com.arbi11.quib27;

import java.util.*;
import org.json.*;

/** Compact intervals for audit and a bounded, recent subset for inference. */
final class AudioCoverage {
    private AudioCoverage(){}

    static JSONObject summary(List<JSONObject> missing,double through){
        JSONArray gaps=new JSONArray();
        JSONObject tail=null;
        double seconds=0;
        for(JSONObject row:missing){
            double start=row.optDouble("start"),end=row.optDouble("end");
            if(!Double.isFinite(start)||!Double.isFinite(end)||end<=start||end>through+.001)continue;
            String reason=row.isNull("reason")?"":row.optString("reason");
            if(reason.isBlank())reason="pending";
            if(reason.equals("no_speech"))continue;
            seconds+=end-start;
            if(tail!=null&&Math.abs(tail.optDouble("end")-start)<.001&&reason.equals(tail.optString("reason"))){
                J.put(tail,"end",end);
            }else{
                tail=J.obj("start",start,"end",end,"reason",reason);
                gaps.put(tail);
            }
        }
        return J.obj("through_seconds",through,"gap_count",gaps.length(),"gap_seconds",seconds,"gaps",gaps);
    }

    // Record exactly which spoken spans made the context cut. A successful
    // clip elsewhere in the timeline need not be among the retrieved passages.
    static JSONArray supplied(String meeting,JSONObject context){
        JSONArray spans=new JSONArray();
        for(JSONObject row:J.list(context.optJSONArray("evidence"))){
            if(!meeting.equals(row.optString("meeting_id"))||row.optString("text","").isBlank())continue;
            JSONObject span=J.obj("ordinal",row.optInt("ordinal"),"start",row.opt("start"),"end",row.opt("end"));
            spans.put(span);
        }
        return spans;
    }

    static JSONObject recent(JSONObject snapshot){
        JSONArray gaps=snapshot.optJSONArray("gaps"),recent=new JSONArray();
        for(int i=Math.max(0,gaps.length()-6);i<gaps.length();i++)recent.put(gaps.opt(i));
        return J.obj("through_seconds",snapshot.optDouble("through_seconds"),"gap_count",gaps.length(),
            "gap_seconds",snapshot.optDouble("gap_seconds"),"gaps",recent);
    }
}

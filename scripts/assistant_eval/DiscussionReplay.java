package com.arbi11.quib27;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Exercise the production selector. Emit counts and relative times only. */
public final class DiscussionReplay {
    private static JSONArray times(JSONArray ids,Map<String,Integer> starts){
        JSONArray result=new JSONArray();
        for(int i=0;i<ids.length();i++){
            Integer stamp=starts.get(ids.getString(i));
            if(stamp==null)throw new IllegalStateException();
            result.put(stamp);
        }
        return result;
    }

    public static void main(String[] args)throws Exception{
        JSONObject data=new JSONObject(new String(System.in.readAllBytes(),StandardCharsets.UTF_8));
        List<JSONObject> clips=J.list(data.getJSONArray("clips")),history=new ArrayList<>();
        JSONArray report=new JSONArray();
        for(JSONObject request:J.list(data.getJSONArray("turns"))){
            int elapsed=request.getInt("elapsed");
            List<JSONObject> eligible=clips.stream().filter(c->c.getDouble("end")<=elapsed).toList();
            List<JSONObject> recent=eligible.subList(Math.max(0,eligible.size()-6),eligible.size());
            List<JSONObject> prior=history.stream().filter(t->t.getInt("elapsed")<=elapsed).limit(6).toList();
            DiscussionMemory selector=new DiscussionMemory(request,prior,recent);
            for(JSONObject clip:eligible)selector.consider(clip,true);
            JSONObject context=J.obj("elapsed_seconds",elapsed);
            selector.finish(context);
            JSONObject focus=context.getJSONObject("primary_focus");
            Map<String,Integer> starts=new HashMap<>();
            for(JSONObject clip:J.list(context.getJSONArray("evidence"))){
                if(clip.getDouble("end")>elapsed||starts.put(clip.getString("id"),clip.getInt("start"))!=null)
                    throw new IllegalStateException();
            }
            if(context.toString().length()>78_000||starts.size()>26)throw new IllegalStateException();
            JSONArray window=times(focus.getJSONArray("recent_speech_ids"),starts);
            if(window.length()!=recent.size())throw new IllegalStateException();
            for(int i=0;i<recent.size();i++)if(recent.get(i).getInt("start")!=window.getInt(i))
                throw new IllegalStateException();
            JSONObject pin=MeetingNotes.discussion(request);
            int count=pin==null?0:times(pin.getJSONArray("citation_ids"),starts).length();
            report.put(J.obj("turn",report.length()+1,"at_s",elapsed,"kind",focus.getString("kind"),
                "action",focus.getString("action"),"terms",focus.getJSONArray("request_terms").length(),
                "repeated",focus.getBoolean("repeated_request"),"pins",count,"selected",starts.size(),
                "focus_s",times(focus.getJSONArray("evidence_ids"),starts),"recent_s",window,
                "before_reply_s",times(focus.getJSONArray("before_reply_ids"),starts),
                "since_reply_s",times(focus.getJSONArray("since_reply_ids"),starts)));
            history.add(0,request);
        }
        System.out.println(J.obj("clips",clips.size(),"suggestions",data.getInt("suggestions"),"turns",report));
    }
}

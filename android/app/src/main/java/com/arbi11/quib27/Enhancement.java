package com.arbi11.quib27;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** A separate, versioned reading copy. Never rewrites evidence or original citations. */
final class Enhancement {
    private Enhancement(){}
    static final double HOURLY_USD=0.20;
    static JSONObject read(Store store,String id)throws JSONException{
        JSONObject row=store.one("SELECT created_at,payload FROM enhanced WHERE meeting_id=?",id);
        JSONObject out=new JSONObject(row.getString("payload"));
        J.put(out,"revision",row.getLong("created_at"));
        return out;
    }

    static JSONObject run(QuibApp app,JSONObject args)throws Exception{
        Store store=app.store;
        String id=args.getString("id");
        JSONObject meeting=store.session(id);
        if(!args.optBoolean("confirmed")||!(args.opt("diarize") instanceof Boolean diarize))
            throw new IllegalArgumentException("Confirm this recording and speaker setting first.");
        if(!app.keys.elevenPresent())throw new IllegalArgumentException("Save your ElevenLabs API key first.");
        double seconds=meeting.optDouble("duration",0);
        if(!Double.isFinite(seconds)||seconds<=0||!MeetingAudio.available(store,id)||meeting.optInt("capture_active")!=0||
           Set.of("starting","processing","importing","draft").contains(meeting.optString("status")))
            throw new IllegalStateException("Finish recording or importing this meeting first.");
        // A stale confirmation must never replace a newer successful pass.
        long known=args.getLong("revision");
        if(revision(store,id)!=known)throw new IllegalStateException("The transcript changed. Reopen the menu.");
        String usage=store.startUsage("scribe","scribe_v3");
        try{
            JSONObject result=Scribe.enhance(store,app.keys,id,diarize);
            store.finishUsage(usage,J.obj("status","reported","audio_seconds",seconds,
                "usd",Math.ceil(seconds)*HOURLY_USD/3600.0,"pricing_date","2026-12-20","note","ElevenLabs base rate estimate"));
            synchronized(store){
                if(revision(store,id)!=known)throw new IllegalStateException("A newer transcript was kept.");
                return save(store,id,result,known);
            }
        }finally{
            store.db().execSQL("UPDATE api_usage SET status='unreported',note='Check ElevenLabs for any charge.' WHERE id=? AND status='started'",new Object[]{usage});
        }
    }
    private static long revision(Store store,String id){
        return store.one("SELECT coalesce(max(created_at),0) AS n FROM enhanced WHERE meeting_id=?",id).optLong("n");
    }
    private static JSONObject save(Store store,String id,JSONObject data,long known){
        data.remove("revision");
        String json=data.toString();
        if(json.getBytes(StandardCharsets.UTF_8).length>1500000)
            throw new IllegalArgumentException("This transcript is too large to save. Your previous version is unchanged.");
        long stamp=Math.max(System.currentTimeMillis(),known+1);
        store.db().execSQL("INSERT OR REPLACE INTO enhanced(meeting_id,payload,created_at) VALUES(?,?,?)",new Object[]{id,json,stamp});
        return J.obj("revision",stamp);
    }

    static JSONObject rename(Store store,JSONObject args)throws Exception{
        synchronized(store){
            String id=args.getString("id");
            JSONObject data=read(store,id);
            long known=args.getLong("revision");
            if(data.getLong("revision")!=known)throw new IllegalArgumentException("Reload the enhanced transcript before renaming speakers.");
            relabel(data.getJSONArray("turns"),args.getJSONObject("names"));
            return save(store,id,data,known);
        }
    }
    static void relabel(JSONArray turns,JSONObject names)throws JSONException{
        Map<String,String> labels=new HashMap<>();
        Set<String> unique=new HashSet<>();
        for(JSONObject turn:J.list(turns)){
            String old=turn.optString("speaker","");
            if(old.isBlank()||labels.containsKey(old))continue;
            Object raw=names.opt(old);
            if(!(raw instanceof String name)||name.isBlank()||name.length()>60||name.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Give each speaker a name of up to 60 characters.");
            String clean=J.normal(name);
            if(clean.isBlank()||!unique.add(clean.toLowerCase(Locale.ROOT)))throw new IllegalArgumentException("Use a different name for each speaker.");
            labels.put(old,clean);
        }
        if(labels.size()!=names.length()||labels.isEmpty())throw new IllegalArgumentException("The speaker list changed. Reopen the transcript.");
        for(JSONObject turn:J.list(turns)){
            String name=labels.get(turn.optString("speaker",""));
            if(name!=null)J.put(turn,"speaker",name);
        }
    }
}

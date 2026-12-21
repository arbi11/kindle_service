package com.arbi11.quib27;

import java.util.*;
import org.json.*;

/** A separate, versioned reading copy. Never rewrites evidence or original citations. */
final class Enhancement {
    private Enhancement(){}
    static final double HOURLY_USD=0.20;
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

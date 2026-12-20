package com.arbi11.quib27;

import org.json.JSONObject;
import java.util.*;

/** File grants for one meeting. A project listing is never a second route to a meeting file. */
final class FileAccess {
    private final Map<String,JSONObject> allowed=new LinkedHashMap<>();
    private final String projectId;
    FileAccess(JSONObject meeting,List<JSONObject> sources,JSONObject question){
        projectId=meeting.optString("project_id");
        boolean local=meeting.optInt("meeting_context",1)==1;
        boolean project=meeting.optInt("project_context",0)==1;
        Set<String> queued=question==null?null:ids(question);
        for(JSONObject source:sources){
            String id=source.optString("id");
            if(id.isEmpty()||projectId.isEmpty()||!projectId.equals(source.optString("project_id"))
                    ||"brief".equals(source.optString("kind"))||queued!=null&&!queued.contains(id))continue;
            if(source.isNull("added_at")?project:local)allowed.put(id,source);
        }
    }
    private static Set<String> ids(JSONObject saved){
        String raw=saved.optString("file_scope","");
        return raw.isEmpty()?Collections.emptySet():new HashSet<>(Arrays.asList(raw.split(",")));
    }
    String snapshot(){return String.join(",",allowed.keySet());}
    boolean includes(JSONObject saved){return allowed.keySet().containsAll(ids(saved));}
    void requireTopic(JSONObject card){
        if(!includes(card))throw new IllegalArgumentException("Enable the files for this suggestion in Quick prompts before using Discuss.");
    }
    Set<String> sources(){return Collections.unmodifiableSet(allowed.keySet());}
    String projectId(){return projectId;}
    JSONObject passage(String sourceId,String id,String text,String role,String locator){
        JSONObject source=allowed.get(sourceId);
        if(source==null)throw new IllegalArgumentException("This file is outside the selected context.");
        boolean here=!source.isNull("added_at");
        return J.obj("id",id,"text",text,"role",role,"locator",locator,
            "source_title",source.optString("title"),"source_kind",source.optString("kind"),
            "source_group",sourceId,"source_scope",here?"meeting":"project",
            "attached_at",source.optLong(here?"added_at":"created_at"),"source_created_at",source.optLong("created_at"));
    }
}

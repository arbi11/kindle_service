package com.arbi11.quib27;

import java.util.*;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class QuestionWebTest {
    private static JSONObject result(){
        return J.obj("phase","meeting_question","runtime","pi-agent-core",
            "tools_used",new JSONArray().put("answer_meeting_question"),
            "answer",J.obj("text","Use the internal build.","citations",new JSONArray()));
    }
    private static JSONObject question(){
        return J.obj("question","What about that app from the private meeting?",
            "meeting_id","meeting-secret","discussion","Private Team","status","queued",
            "web_allowed",1,"web_approved",1,"web_query","Public device requirements","web_search",0);
    }
    private static JSONObject search(){
        return J.obj("text","A verified answer.","links",new JSONArray().put(
            J.obj("title","Support","url","https://example.org/docs","start_index",0,"end_index",18)));
    }

    @Test public void proposalCanOnlyBeProducedByAnEnabledDiscussion()throws Exception{
        JSONObject model=result();
        JSONObject answer=EvidenceRules.answer(model,Map.of());
        assertEquals("done",QuestionWeb.proposal(answer,false).getString("status"));
        J.put(answer,"web_query","  Public device requirements  ");
        assertThrows(IllegalArgumentException.class,()->EvidenceRules.answer(model,Map.of()));
        assertEquals("done",QuestionWeb.proposal(answer,false).getString("status"));
        JSONObject review=QuestionWeb.proposal(EvidenceRules.answer(model,Map.of(),true),true);
        assertEquals("awaiting_web",review.getString("status"));
        assertEquals("Public device requirements",review.getString("web_query"));
        assertEquals("Use the internal build.",review.getString("answer"));
        assertFalse(review.has("web_approved"));
        J.put(answer,"web_query","");
        assertEquals("done",QuestionWeb.proposal(answer,true).getString("status"));
    }

    @Test public void confirmedLookupSendsOnlyTheReviewedQuery(){
        JSONObject q=question();
        String query=QuestionWeb.approvedQuery(q,true);
        assertEquals("Public device requirements",query);
        JSONObject request=WebResearch.request(new AssistantSettings.Choice("gpt-6.2-sol","instant"),query);
        assertEquals(query,request.optString("input"));
        for(String key:List.of("meeting_id","discussion","question"))
            assertFalse(request.toString().contains(q.optString(key)));
        assertThrows(IllegalArgumentException.class,()->QuestionWeb.approvedQuery(q,false));
        for(String key:List.of("web_approved","web_allowed","web_search","status")){
            JSONObject other=question();
            J.put(other,key,key.equals("web_search")?1:0);
            assertThrows(IllegalArgumentException.class,()->QuestionWeb.approvedQuery(other,true));
        }
    }

    @Test public void rejectUnreviewableQueries(){
        for(String query:List.of(" ","a".repeat(301),"line\nbreak","hidden\u202econtrol"))
            assertThrows(IllegalArgumentException.class,()->QuestionWeb.publicQuery(query));
    }

    @Test public void synthesisSeparatesMeetingEvidenceFromWebSources()throws Exception{
        JSONObject lookup=search();
        JSONObject material=QuestionWeb.forDiscussion(lookup,"Approved words");
        assertTrue(material.getBoolean("untrusted"));
        assertEquals("example.org",material.getJSONArray("sources").getJSONObject(0).getString("host"));
        assertFalse(material.toString().contains("example.org/docs"));
        JSONObject spoken=J.obj("id","seg_55","quote","Use the existing build");
        JSONObject answer=J.obj("text","Test the existing build.","citations",new JSONArray().put(spoken));
        JSONObject done=QuestionWeb.completed(lookup,answer);
        assertEquals(1,done.getInt("web_search"));
        assertEquals(0,done.getInt("web_approved"));
        assertEquals(lookup.getJSONArray("links").toString(),done.getString("web_links"));
        assertEquals(answer.getJSONArray("citations").toString(),done.getString("citations"));
        assertEquals("Test the existing build.",done.getString("answer"));
        JSONObject fallback=QuestionWeb.completed(lookup,null);
        assertEquals(lookup.getString("text"),fallback.getString("answer"));
        assertEquals(lookup.getJSONArray("links").toString(),fallback.getString("citations"));
        assertEquals("[]",fallback.getString("web_links"));
        J.put(lookup.getJSONArray("links").getJSONObject(0),"url","javascript:bad()");
        assertThrows(IllegalArgumentException.class,()->QuestionWeb.forDiscussion(lookup,"Approved words"));
    }
}

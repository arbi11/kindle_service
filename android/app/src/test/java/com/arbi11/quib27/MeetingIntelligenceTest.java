package com.arbi11.quib27;

import org.json.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class MeetingIntelligenceTest {
    private JSONObject segment(String id,String text){return J.obj("id",id,"text",text);}
    @Test public void considerReplyAndSubsequentCorrectionTogether(){
        var q=segment("first","How often does the crew inspect the pumps?");
        var a=segment("second","It takes two hours.");
        JSONArray hints=ExchangeCheck.hints(List.of(q,a));
        assertEquals("frequency",hints.optJSONObject(0).optString("verify"));
        assertEquals("second",hints.optJSONObject(0).optJSONArray("evidence_ids").optString(1));
        assertEquals(0,ExchangeCheck.hints(List.of(q,a,segment("third","We inspect them monthly."))).length());
        assertEquals(0,ExchangeCheck.hints(List.of(q)).length());
        assertEquals(1,ExchangeCheck.hints(List.of(segment("a","How long does it take? We run this weekly."))).length());
        assertEquals(1,ExchangeCheck.hints(List.of(segment("b","Who approves the release? We keep an audit trail."))).length());
        assertEquals(1,ExchangeCheck.hints(List.of(segment("c","What is the cap? We expect three million."))).length());
    }
    @Test public void aCorrectionKeepsTheEvidenceAndRejectsUnknownStatus(){
        JSONObject note=J.obj("kind","commitment","state","tentative","citation_ids",new JSONArray().put("seg_a"));
        assertEquals(2,LiveAdvice.priority(note));
        JSONObject updated=LiveAdvice.correct(note,J.obj("state","open","text","Proposed date only."));
        assertTrue(updated.optBoolean("user_reviewed"));
        assertEquals("seg_a",updated.optJSONArray("citation_ids").optString(0));
        assertEquals("open",updated.optString("state"));
        assertThrows(IllegalArgumentException.class,()->LiveAdvice.correct(note,J.obj("state","yes","text","OK")));
        assertThrows(IllegalArgumentException.class,()->LiveAdvice.correct(J.obj("kind","constraint"),J.obj("state","open","text","OK")));
    }
    @Test public void clarificationOutranksMerelyRelevantQuestion(){
        JSONObject ask=J.obj("title","What is the schedule?","kind","ask","status","open");
        JSONObject mismatch=J.obj("title","Does logging also require approval?","kind","clarify","status","open");
        List<JSONObject> options=new ArrayList<>(List.of(ask,mismatch));
        LiveAdvice.select(options,List.of(),J.obj(),List.of(),"meeting",false);
        assertEquals(List.of(mismatch),options);
    }
    private JSONObject file(String group,String title,String kind,String locator,String text){
        return J.obj("source_group",group,"source_scope","project","source_title",title,"source_kind",kind,
            "locator",locator,"text",text,"id","ctx_"+group,"role","user");
    }
    @Test public void newSubjectAndTwoSourceCorrectionsKeepTheRightEntity(){
        String discussion=J.obj("title","What about delivery costs?","text","Cost","citation_ids",new JSONArray()).toString();
        List<JSONObject> history=new ArrayList<>(List.of(J.obj("same_discussion",1,"question","Who is the K9 partner?",
            "answer","The K9 partner is unclear.","discussion",discussion)));
        for(String text:List.of("It's in the slides.","Look in the project files.")){
            DiscussionMemory m=new DiscussionMemory(J.obj("discussion",discussion,"question",text),history,List.of());
            for(int i=0;i<20;i++)m.consider(file("price"+i,"Price "+i,"pptx","Slide 1","Delivery costs"),false);
            m.consider(file("right","Rollout","pptx","Slide 9","K9 partner is Ridgeline."),false);
            JSONObject out=J.obj("elapsed_seconds",120);m.finish(out);
            assertTrue(out.toString(),out.optBoolean("requested_source_correction"));
            assertTrue(out.optBoolean("new_subject_in_thread"));
            assertEquals("ctx_right",out.optJSONArray("evidence").optJSONObject(0).optString("id"));
            assertEquals("Who is the K9 partner?",out.optJSONObject("primary_focus").optString("topic"));
            history.add(0,J.obj("same_discussion",1,"question",text,"discussion",discussion));
        }
    }
    @Test public void messageNumberAndAuthorDistinguishChatTurns(){
        AttachmentRanking rank=new AttachmentRanking("Find my message 42 in the Atlas chat");
        var assistant=file("other","Atlas","chat","Message 42","Launch");
        J.put(assistant,"role","assistant");
        var user=file("right","Atlas","chat","Message 42","Launch");
        rank.consider(assistant);rank.consider(user);
        assertSame(user,rank.selected().get(0));
        assertTrue(rank.matchesLocation("Message 42 · User"));
        assertFalse(rank.matchesLocation("Page 42"));
    }
    @Test public void statusSeparatesAvailableFromRetrievedAndDoesNotLeakOtherGroups(){
        var meeting=J.obj("project_id","p","meeting_context",1,"project_context",0);
        var grant=new FileAccess(meeting,List.of(J.obj("project_id","p","id","chatA","kind","chat","added_at",1),
             J.obj("project_id","p","id","deck","kind","pptx")),null);
        var report=grant.report(meeting,J.obj("evidence",new JSONArray()));
        assertEquals(1,report.optInt("chats"));
        assertEquals(0,report.optInt("slide_decks"));
        assertEquals(0,report.optInt("sources_in_evidence"));
        assertFalse(report.optBoolean("project_enabled"));
    }
}

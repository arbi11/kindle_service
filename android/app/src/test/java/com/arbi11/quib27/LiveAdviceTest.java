package com.arbi11.quib27;

import java.util.*;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class LiveAdviceTest {
    private static final String MID="our-call";
    private final JSONObject clip=J.obj("meeting_id",MID,"id","fresh","text","Who owns the release? The site works offline.","reviewed",0);
    private final Map<String,JSONObject> sources=Map.of("fresh",clip,
        "older",J.obj("meeting_id",MID,"reviewed",1,"text","Earlier observation."),
        "another",J.obj("meeting_id","different","reviewed",0,"text","Other meeting."));
    private JSONObject note(String id,String quote){
        return J.obj("key","offline","kind","constraint","state","confirmed","text","Offline operation.",
            "citations",new JSONArray().put(J.obj("id",id,"quote",quote)));
    }
    private JSONObject card(String title){
        return J.obj("title",title,"text","Extra detail","key","first","kind","ask","stage","none","status","open");
    }
    private List<JSONObject> changes(JSONObject... notes){
        return LiveAdvice.changes(J.obj("memory",J.array(List.of(notes))),sources,MID);
    }
    @Test public void unverifiedMemoryCannotBlockAReviewOrBecomeEvidence(){
        assertTrue(changes(note("missing","The site works offline.")).isEmpty());
        assertTrue(changes(note("fresh","An invented quote")).isEmpty());
        assertTrue(changes(note("older","Earlier observation.")).isEmpty());
        assertTrue(changes(note("another","Other meeting.")).isEmpty());
        JSONObject good=note("fresh","works offline");
        List<JSONObject> changes=changes(note("fresh","forged evidence"),good,good);
        assertEquals(1,changes.size());
        assertEquals("fresh",changes.get(0).optJSONArray("citation_ids").optString(0));
        assertFalse(changes.get(0).has("citations"));
        J.put(good,"key","BAD KEY");assertTrue(changes(good).isEmpty());
        J.put(good,"key","offline");J.put(good,"state","accepted");assertTrue(changes(good).isEmpty());
    }
    @Test public void allowASilentStateChangeAndAtMostOneNewIntervention(){
        JSONObject echoed=card("Who owns the release?");
        JSONObject question=card("How will the operator receive alerts without network access?");
        JSONObject resolved=card("Earlier issue");J.put(resolved,"status","resolved");
        var updates=new ArrayList<>(List.of(echoed,question,card("Who can test this?"),resolved));
        LiveAdvice.select(updates,List.of(),J.obj(),sources.values(),MID,false);
        assertEquals(List.of(question,resolved),updates);
        assertEquals(question.optString("title"),question.optString("text"));
        assertEquals(1,changes(note("fresh","works offline")).size());
        LiveAdvice.select(updates,List.of(),J.obj(),sources.values(),MID,true);
        assertEquals(List.of(resolved),updates);
    }
    @Test public void protectTheMeaningOfSmallChanges(){
        assertTrue(LiveAdvice.repeated("Could you test the private backup before launch?",
                "Can we please test a private backup before launch?"));
        assertFalse(LiveAdvice.repeated("Should we commit to the revised target of 25 units by Tuesday?",
                "Should we commit to the revised target of 50 units by Tuesday?"));
        assertFalse(LiveAdvice.repeated("Can I release the export without manager approval today?",
                "Can I release the export with manager approval today?"));
        assertTrue(LiveAdvice.repeated("谁能确认？","谁能确认?"));
    }
    @Test public void rejectRepeatsAcrossKeysAndTurns(){
        String title="What blocks release during a failed deployment?";
        JSONObject previous=J.obj("subject_key","other","title",title,"status","dismissed");
        var list=new ArrayList<>(List.of(card(title),card("Who tests the rollback?")));
        JSONObject context=J.obj("recent_turns",new JSONArray().put(J.obj("answer","Who tests the rollback?")));
        LiveAdvice.select(list,List.of(previous),context,sources.values(),MID,false);
        assertTrue(list.isEmpty());
    }
    @Test public void requestCanTurnIntoAgreementWithoutDiscardingTerms(){
        JSONObject request=J.obj("subject_key","first","title","Report due","stage","request");
        JSONObject update=card("Report due");J.put(update,"kind","commitment");J.put(update,"stage","agreement");
        var list=new ArrayList<>(List.of(update));
        LiveAdvice.select(list,List.of(request),J.obj(),sources.values(),MID,false);
        assertEquals(1,list.size());
        assertEquals("Extra detail",update.optString("text"));
    }
}

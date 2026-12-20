package com.arbi11.quib27;

import java.util.*;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class SuggestionTimingTest {
    @Test public void anOldQuoteCannotBeReissuedAsANewSuggestion(){
        Map<String,JSONObject> evidence=Map.of(
            "android",J.obj("meeting_id","one","reviewed",1),
            "other",J.obj("meeting_id","two","reviewed",0),
            "store",J.obj("meeting_id","one","reviewed",0));
        assertFalse(SuggestionTiming.hasFreshQuote(card("android","other"),evidence,"one"));
        assertTrue(SuggestionTiming.hasFreshQuote(card("android","store"),evidence,"one"));
    }
    private static JSONObject clip(int n,double end,long captured,String words){
        return J.obj("id","seg_m_"+n,"ordinal",n,"start",Math.max(0,end-15),"end",end,
            "captured_at",captured,"text",words,"transcribed",1);
    }
    private static JSONObject card(String... ids){
        JSONArray citations=new JSONArray();
        for(String id:ids)citations.put(J.obj("id",id,"quote","Android testing"));
        return J.obj("id","suggestion","status","open","kind","ask","title","Which Android tests?",
            "text","Check device coverage.","citations",citations,"created_at",11000L,"updated_at",99999999L);
    }
    @Test public void delayedRevisionStaysAtItsLatestMeetingCitation(){
        JSONObject note=card("seg_m_2","ctx_1","seg_m_1","seg_other_3");
        List<JSONObject> clips=List.of(clip(3,2624,60000,"The wool beanie at REI"),
            clip(1,15,1500,""),clip(2,30,3000,""));
        SuggestionTiming.enrich(List.of(note),clips,Map.of("suggestion",2624.0));
        assertTrue(note.optBoolean("earlier"));
        assertEquals(30,note.optDouble("source_end"),0);
        assertEquals(3000,note.optLong("timeline_at"));
        assertEquals(99999999L,note.optLong("updated_at"));
        assertEquals("open",note.optString("status"));
    }
    @Test public void clearTopicChangeWaitsUntilGraceHasElapsed(){
        JSONObject note=card("seg_m_1"),first=clip(1,15,1,"Android testing");
        JSONObject shopping=clip(2,45,2,"Yeah, I like the wool beanie at REI.");
        SuggestionTiming.enrich(List.of(note),List.of(first,shopping),Map.of());
        assertFalse(note.optBoolean("earlier",true));
        SuggestionTiming.enrich(List.of(note),List.of(first,shopping,clip(3,60,3,"A warm hat for hiking.")),Map.of());
        assertTrue(note.optBoolean("earlier"));
    }
    @Test public void briefAcknowledgmentsAndPendingSpeechDoNotSignalDrift(){
        JSONObject note=card("seg_m_1"),pending=clip(4,900,9000,"Winter clothing boots jackets");
        J.put(pending,"transcribed",0);
        SuggestionTiming.enrich(List.of(note),List.of(clip(1,15,1,"Android testing"),
            clip(2,60,2,"Okay, yeah, right."),clip(3,75,3,"  "),pending),Map.of());
        assertFalse(note.optBoolean("earlier",true));
    }
    @Test public void quotedTopicKeepsSuggestionUsefulButNotIndefinitely(){
        JSONObject note=card("seg_m_1");
        J.put(note,"title","Who checks coverage?");
        JSONObject first=clip(1,15,1,"Android testing");
        JSONObject related=clip(2,90,2,"Android emulators require several image downloads.");
        SuggestionTiming.enrich(List.of(note),List.of(first,related),Map.of());
        assertFalse(note.optBoolean("earlier",true));
        SuggestionTiming.enrich(List.of(note),List.of(first,related,clip(3,195,3,"Android testing continues.")),Map.of());
        assertTrue(note.optBoolean("earlier"));
    }
    @Test public void importedRecordingUsesItsPositionEvenWithAlmostIdenticalCaptureTimes(){
        JSONObject note=card("seg_m_1");
        SuggestionTiming.enrich(List.of(note),List.of(clip(1,90,1000,""),clip(4,360,1010,"Android testing")),Map.of());
        assertTrue(note.optBoolean("earlier"));
        assertEquals(1000,note.optLong("timeline_at"));
    }
    @Test public void unmatchedCitationsUseRecordedReviewEndOnly(){
        JSONObject note=card("missing","ctx_1");
        List<JSONObject> clips=List.of(clip(1,15.25,5000,"Android testing"));
        SuggestionTiming.enrich(List.of(note),clips,Map.of("suggestion",15.25));
        assertEquals(15.25,note.optDouble("source_end"),0);
        assertEquals(5000,note.optLong("timeline_at"));
        assertFalse(note.optBoolean("earlier",true));
        SuggestionTiming.enrich(List.of(note),clips,Map.of("suggestion",999.0));
        assertTrue(note.optBoolean("earlier"));
        assertEquals(0,note.optDouble("source_end"),0);
        assertEquals(11000,note.optLong("timeline_at"));
    }
    @Test public void openCommitmentsSurviveTopicChangesAndMissingSources(){
        JSONObject active=card("seg_m_1"),resolved=card("seg_m_2"),missing=card();
        for(JSONObject item:List.of(active,resolved,missing))J.put(item,"kind","commitment");
        J.put(active,"human_confirmed",1);
        J.put(resolved,"status","resolved");
        SuggestionTiming.enrich(List.of(active,resolved,missing),
            List.of(clip(1,15,1,""),clip(2,300,2,"Shopping for winter hiking gear.")),Map.of());
        assertFalse(active.optBoolean("earlier",true));
        assertFalse(missing.optBoolean("earlier",true));
        assertTrue(resolved.optBoolean("earlier"));
    }
    @Test public void legacyCardWithoutUsableTimingIsPreservedInHistory(){
        JSONObject legacy=card();
        legacy.remove("citations");
        SuggestionTiming.enrich(List.of(legacy),List.of(),Map.of());
        assertTrue(legacy.optBoolean("earlier"));
        assertEquals("open",legacy.optString("status"));
        assertEquals(11000,legacy.optLong("timeline_at"));
    }
}

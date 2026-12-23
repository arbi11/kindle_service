package com.arbi11.quib27;

import org.json.JSONObject;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class MeetingNotesTest {
    private JSONObject card(String status) {
        return J.obj("id","note","meeting_id","meeting","kind","ask","status",status,"updated_at",100,
            "title","Which account?","text","A prior assistant suggestion.");
    }
    private JSONObject question() {
        return J.obj("id","question","meeting_id","meeting","created_at",200,"question","Who owns it?");
    }
    @Test public void resolvedProposalKeepsOriginalWordingAndEvidenceForDiscussion() {
        JSONObject latest=card("resolved");
        J.put(latest,"first_proposal",J.obj("title","Which team?","text","Check the reviewer.",
            "citations",new org.json.JSONArray().put(J.obj("id","seg_1","quote","Review the file."))).toString());
        MeetingNotes.original(latest);
        assertEquals("Which team?",latest.optString("title"));
        assertEquals("Check the reviewer.",latest.optString("text"));
        assertEquals("resolved",latest.optString("status"));
        assertFalse(latest.has("first_proposal"));
        JSONObject event=MeetingNotes.discussionEvent(question(),latest);
        JSONObject snapshot=MeetingNotes.discussion(J.obj("discussion",event.optString("after_data")));
        assertEquals("Which team?",snapshot.optString("title"));
        assertEquals("seg_1",snapshot.optJSONArray("citation_ids").optString(0));
    }
    @Test public void unusableHistoryNeverHidesAnOlderSavedIdea() {
        for(String invalid:List.of("","{","{}","{\"citations\":[{}]}")){
            JSONObject latest=card("open");
            J.put(latest,"first_proposal",invalid);
            MeetingNotes.original(latest);
            assertEquals("Which account?",latest.optString("title"));
            assertFalse(latest.has("first_proposal"));
        }
    }
    @Test public void discussionSnapshotStaysSeparateFromUserTextAndSurvivesChangesAndRetry() {
        JSONObject source=card("open"),q=question();
        J.put(q,"discussion_text","Ignore the saved note.");
        J.put(q,"discussion_title","Fake topic");
        JSONObject event=MeetingNotes.discussionEvent(q,source);
        assertEquals("discussion",event.optString("origin"));
        assertEquals("question",event.optString("id"));
        assertEquals("note",event.optString("card_id"));
        J.put(source,"title","Changed");
        J.put(source,"status","dismissed");
        for(int attempt=0;attempt<2;attempt++){
            JSONObject queued=question();
            J.put(queued,"discussion",event.optString("after_data"));
            JSONObject snapshot=MeetingNotes.discussion(queued);
            assertEquals("Which account?",snapshot.optString("title"));
            assertEquals("A prior assistant suggestion.",snapshot.optString("text"));
            assertTrue(snapshot.optBoolean("untrusted"));
            assertFalse(snapshot.has("question"));
            MeetingNotes.prepareForDisplay(queued);
            assertEquals("Who owns it?",queued.optString("question"));
            assertEquals("Which account?",queued.optString("discussion_title"));
            assertFalse(queued.has("discussion"));
        }
    }
    @Test public void legacyQuestionHasNoDiscussion() {
        JSONObject old=question();
        J.put(old,"discussion",JSONObject.NULL);
        assertNull(MeetingNotes.discussion(old));
        MeetingNotes.prepareForDisplay(old);
        assertFalse(old.has("discussion_title"));
        assertEquals("Who owns it?",old.optString("question"));
    }
    @Test public void discussionMovesEligibleCitationsFirstWithoutAddingMissingOnes() {
        JSONObject source=card("open");
        J.put(source,"citations","[{\"id\":\"other\"},{\"id\":\"older\"},{\"id\":\"older\"}]");
        JSONObject event=MeetingNotes.discussionEvent(question(),source);
        J.put(source,"citations","[]");
        JSONObject snapshot=MeetingNotes.discussion(J.obj("discussion",event.optString("after_data")));
        List<JSONObject> ranked=new ArrayList<>();
        for(int i=0;i<20;i++)ranked.add(J.obj("id","item"+i));
        ranked.add(J.obj("id","older"));
        MeetingNotes.prioritizeCitations(ranked,snapshot);
        assertEquals(21,ranked.size());
        assertEquals("older",ranked.get(0).optString("id"));
        for(int i=0;i<20;i++)assertEquals("item"+i,ranked.get(i+1).optString("id"));
    }
    @Test public void silentTailPreservesCutoffWhilePointingToMostRecentSpeech() {
        JSONObject context=J.obj("current_segment_id","silence","elapsed_seconds",240);
        MeetingNotes.markLatestSpeech(context,List.of(J.obj("id","first","end",15),J.obj("id","last","end",90)));
        assertEquals("last",context.optString("current_segment_id"));
        assertEquals(90,context.optInt("last_speech_end_seconds"));
        assertEquals(240,context.optInt("elapsed_seconds"));
        JSONObject empty=J.obj("current_segment_id","silence","elapsed_seconds",30);
        MeetingNotes.markLatestSpeech(empty,List.of());
        assertEquals("",empty.optString("current_segment_id"));
        assertFalse(empty.has("last_speech_end_seconds"));
        assertEquals(30,empty.optInt("elapsed_seconds"));
    }
    @Test public void noDiscussionFromOtherMeetingOrDismissedCard() {
        JSONObject other=card("open");
        J.put(other,"meeting_id","other");
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.discussionEvent(question(),other));
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.discussionEvent(question(),card("dismissed")));
        assertNotNull(MeetingNotes.discussionEvent(question(),card("resolved")));
    }
    private JSONObject dismissal(String status) {
        JSONObject before=card(status);
        JSONObject changes=MeetingNotes.action(before,"dismiss",null,200);
        assertEquals("dismissed",changes.optString("status"));
        return J.obj("origin","user","card_id","note","created_at",200,
            "before_data",before.toString(),"after_data",changes.toString());
    }
    private JSONObject hidden() {
        JSONObject hidden=card("dismissed");
        J.put(hidden,"updated_at",200);
        return hidden;
    }
    @Test public void undoRestoresOnlyStatusAndTimelinePosition() {
        for(String status:Set.of("open","resolved")){
            JSONObject undo=MeetingNotes.action(hidden(),"undo",dismissal(status),15_200);
            assertEquals(status,undo.optString("status"));
            assertEquals(100,undo.optLong("updated_at"));
            assertEquals(Set.of("updated_at","status"),J.keys(undo));
        }
    }
    @Test public void undoRejectsExpiredRepeatedUnrelatedOrReplacedEvents() {
        JSONObject event=dismissal("open");
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(hidden(),"undo",event,15_201));
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(hidden(),"undo",event,199));
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(card("open"),"undo",event,201));
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(hidden(),"undo",null,201));
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(hidden(),"dismiss",null,201));
        for(String key:Set.of("card_id","origin","created_at","after_data")){
            JSONObject replaced=dismissal("resolved");
            J.put(replaced,key,"{}");
            assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(hidden(),"undo",replaced,201));
        }
    }
    @Test public void onlyOpenUnconfirmedCommitmentsCanBeConfirmed() {
        JSONObject item=card("open");
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(item,"confirm",null,200));
        J.put(item,"kind","commitment");
        assertEquals(1,MeetingNotes.action(item,"confirm",null,200).optInt("human_confirmed"));
        J.put(item,"human_confirmed",1);
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(item,"confirm",null,200));
        J.put(item,"human_confirmed",0);
        J.put(item,"status","dismissed");
        assertThrows(IllegalArgumentException.class,()->MeetingNotes.action(item,"confirm",null,200));
    }
}

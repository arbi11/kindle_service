package com.arbi11.quib27;

import org.json.*;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class DiscussionMemoryTest {
    private static final String ANDROID="Can we test the app on Android now?";
    private static JSONObject question(String text,String title,String id){
        JSONObject row=J.obj("question",text);
        if(title!=null)J.put(row,"discussion",J.obj("title",title,"text",title,"role","previous assistant suggestion",
            "untrusted",true,"citation_ids",new JSONArray().put(id)).toString());
        return row;
    }
    private static JSONObject clip(int i,String text){
        return J.obj("id","seg_"+i,"meeting_id","call","ordinal",i,"text",text,"start",(i-1)*15,"end",i*15);
    }
    private static List<JSONObject> recording(){
        List<JSONObject> rows=new ArrayList<>();
        // 43 minutes. The development discussion is at the start; the last
        // several minutes are entirely unrelated to it.
        for(int i=1;i<=172;i++)rows.add(clip(i,switch(i){
            case 2 -> "The prototype is ready.";
            case 3 -> "Use Android for the first test.";
            case 4 -> "We can distribute that build directly.";
            case 7 -> "For iPhone development we need a Mac and Xcode.";
            case 8 -> "Registration with Apple is another step.";
            default -> i>=150?"REI's dividend policy and member rewards.":"Lunch.";
        }));
        return rows;
    }
    private static JSONObject assemble(JSONObject q,List<JSONObject> turns,List<JSONObject> rows){
        DiscussionMemory memory=new DiscussionMemory(q,turns,rows.subList(Math.max(0,rows.size()-6),rows.size()));
        for(JSONObject row:rows)memory.consider(row,true);
        JSONObject context=J.obj("elapsed_seconds",rows.size()*15);
        memory.finish(context);
        return context;
    }
    private static List<String> evidence(JSONObject context){
        return J.list(context.optJSONArray("evidence")).stream().map(e->e.optString("id")).toList();
    }
    private static List<String> ids(JSONObject view,String field){
        JSONArray items=view.optJSONArray(field);
        List<String> ids=new ArrayList<>();
        for(int i=0;i<items.length();i++)ids.add(items.optString(i));
        return ids;
    }
    private static JSONObject prior(String question,String answer,String id,String title){
        JSONObject row=question(question,title,id);
        J.put(row,"answer",answer);
        J.put(row,"citations",new JSONArray().put(J.obj("id",id,"quote","A saved quote")).toString());
        return row;
    }

    @Test public void vagueQuestionMeansSelectedAndroidSuggestionEvenAfterShoppingDiscussion(){
        List<JSONObject> clips=recording();
        clips.set(170,clip(171,"Is that hat in stock at the REI store nearby?"));
        clips.set(171,clip(172,"In that area."));
        JSONObject context=assemble(question("What does this mean?",ANDROID,"seg_3"),List.of(),clips);
        JSONObject focus=context.optJSONObject("primary_focus");
        assertEquals("discussion",focus.optString("kind"));
        assertEquals(ANDROID,focus.optString("topic"));
        assertEquals("seg_3",ids(focus,"evidence_ids").get(0));
        assertFalse(ids(focus,"evidence_ids").contains("seg_172"));
        assertEquals("seg_172",context.optString("current_segment_id"));
    }

    @Test public void discussReopensTheSelectedPassageAndAdjacentSpeechWhileRetainingTheTrueClock(){
        JSONObject request=question("What requirement for iPhone dev?",ANDROID,"seg_3");
        JSONObject context=assemble(request,List.of(prior("What is REI?","REI member rewards","seg_170","Test the REI app?")),recording());
        JSONObject focus=context.optJSONObject("primary_focus");
        assertEquals("discussion",focus.optString("kind"));
        assertEquals(ANDROID,focus.optString("topic"));
        assertEquals(ANDROID,context.optJSONObject("discussion").optString("title"));
        assertEquals("seg_3",evidence(context).get(0));
        assertTrue(evidence(context).containsAll(List.of("seg_2","seg_4","seg_7","seg_8","seg_172")));
        assertFalse(ids(focus,"evidence_ids").contains("seg_172"));
        assertEquals("seg_172",context.optString("current_segment_id"));
        assertEquals(2580,context.optInt("elapsed_seconds"));
        assertFalse(context.optJSONArray("chat_history").optJSONObject(0).optBoolean("related"));
    }

    @Test public void explicitSubjectRevisitsEarlySpeechWithoutASelectionOrRecentMatchingClip(){
        for(String subject:List.of("Android","iPhone")){
            JSONObject context=assemble(question("What did they say about "+subject+"?",null,null),List.of(),recording());
            JSONObject focus=context.optJSONObject("primary_focus");
            assertEquals("question",focus.optString("kind"));
            String id=subject.equals("Android")?"seg_3":"seg_7";
            assertEquals(id,ids(focus,"evidence_ids").get(0));
            assertTrue(evidence(context).contains(subject.equals("Android")?"seg_4":"seg_8"));
            assertFalse(focus.toString().contains("REI"));
        }
    }

    @Test public void genericFollowUpUsesPreviousAnswerAndPinnedSourceWithoutTreatingChatAsEvidence(){
        JSONObject first=prior("What is REI?","Member rewards.","seg_170",null);
        JSONObject second=prior("What requirement for iPhone dev?","A Mac and Xcode.","seg_7",ANDROID);
        J.put(second,"discussion",question("",ANDROID,"seg_3").optString("discussion"));
        J.put(second,"web_search",1);
        JSONObject context=assemble(question("Check online buddy",null,null),List.of(second,first),recording());
        JSONArray history=context.optJSONArray("chat_history");
        assertFalse(history.optJSONObject(0).optBoolean("related"));
        JSONObject saved=history.optJSONObject(1);
        assertTrue(saved.optBoolean("related"));
        assertTrue(saved.optBoolean("untrusted"));
        assertEquals(ANDROID,saved.optString("discussion_title"));
        assertEquals("A Mac and Xcode.",saved.optString("answer"));
        assertEquals(List.of("seg_3","seg_7"),ids(saved,"citation_ids"));
        JSONObject focus=context.optJSONObject("primary_focus");
        assertEquals("follow_up",focus.optString("kind"));
        assertTrue(ids(focus,"evidence_ids").containsAll(List.of("seg_3","seg_7")));
        assertTrue(evidence(context).containsAll(List.of("seg_2","seg_4","seg_8")));
        assertFalse(context.has("discussion"));
    }

    @Test public void explicitLatestPointKeepsRecentSpeechPrimary(){
        JSONObject context=assemble(question("Explain the last point",null,null),
            List.of(prior("Android testing?","Use Android.","seg_3",ANDROID)),recording());
        JSONObject focus=context.optJSONObject("primary_focus");
        assertEquals("latest_speech",focus.optString("kind"));
        assertEquals(List.of("seg_172"),ids(focus,"evidence_ids"));
        assertFalse(evidence(context).contains("seg_3"));
    }

    @Test public void returningToTheSameCardReopensOlderCitationsEvenIfItsTitleAndSourcesChanged(){
        List<JSONObject> turns=new ArrayList<>();
        for(int i=0;i<6;i++)turns.add(prior("Membership?","REI rewards.","seg_170","Store dividends"));
        JSONObject early=prior("Who distributes the build?","The team can distribute directly.","seg_4","Distribution options");
        J.put(early,"same_discussion",1);
        turns.add(early);
        JSONObject context=assemble(question("Why?",ANDROID,"seg_3"),turns,recording());
        JSONArray history=context.optJSONArray("chat_history");
        assertEquals(7,history.length());
        assertTrue(history.optJSONObject(0).optBoolean("same_discussion"));
        assertTrue(history.optJSONObject(0).optBoolean("related"));
        assertFalse(history.optJSONObject(1).optBoolean("related"));
        assertTrue(ids(context.optJSONObject("primary_focus"),"evidence_ids").contains("seg_4"));
    }

    @Test public void briefFollowUpsFindTheLastSubstantiveTurnAndAnExplicitSwitchTakesPriority(){
        JSONObject why=J.obj("question","Why?","answer","It is required.","citations","[]");
        JSONObject original=prior("Is an iPhone supported?","Only after registration.","seg_7",null);
        JSONObject context=assemble(question("Verify this online",null,null),List.of(why,original),recording());
        JSONObject focus=context.optJSONObject("primary_focus");
        assertEquals("Is an iPhone supported?",focus.optString("topic"));
        assertTrue(ids(focus,"evidence_ids").contains("seg_7"));
        JSONObject switched=assemble(question("What are the latest REI rewards?",null,null),List.of(why,original),recording());
        assertEquals("question",switched.optJSONObject("primary_focus").optString("kind"));
        assertFalse(evidence(switched).contains("seg_7"));
    }

    @Test public void legacyWebUrlsAndIneligibleIdsCannotBecomeEvidenceOrHistoryReferences(){
        JSONObject row=prior("Android?","Try the test suite.","seg_999",null);
        J.put(row,"web_search",1);
        J.put(row,"citations","[{\"url\":\"https://example.org/private\",\"title\":\"Search result\"},"+
            "{\"id\":\"another_project\",\"quote\":\"other\"},{\"id\":\"seg_999\",\"quote\":\"future\"}]");
        JSONObject context=assemble(question("Why?",null,null),List.of(row),List.of());
        assertTrue(evidence(context).isEmpty());
        assertTrue(ids(context.optJSONArray("chat_history").optJSONObject(0),"citation_ids").isEmpty());
        assertFalse(context.toString().contains("example.org"));
        assertEquals("",context.optString("current_segment_id"));
    }

    @Test public void searchContinuesBeyond1500ClipsAndRespectsPayloadAndEvidenceLimits(){
        List<JSONObject> rows=new ArrayList<>();
        for(int i=1;i<=2200;i++)rows.add(clip(i,i==1801?"iPhone requires Xcode.":"Planning session."));
        DiscussionMemory memory=new DiscussionMemory(question("What about iPhone?",ANDROID,"seg_30"),
            List.of(),rows.subList(rows.size()-6,rows.size()));
        for(JSONObject row:rows)memory.consider(row,true);
        for(int i=1;i<=40;i++)memory.consider(J.obj("id","ctx_"+i,"text","iPhone "+"x".repeat(11990)),false);
        JSONObject context=J.obj("project_brief","y".repeat(10000),"elapsed_seconds",33000);
        memory.finish(context);
        assertTrue(context.toString().length()<=78000);
        List<String> selected=evidence(context);
        assertTrue(selected.size()<=26);
        assertEquals(new HashSet<>(selected).size(),selected.size());
        assertTrue(selected.containsAll(List.of("seg_30","seg_1801","seg_1800","seg_1802","seg_2200")));
        assertTrue(selected.containsAll(ids(context.optJSONObject("primary_focus"),"evidence_ids")));
    }
}

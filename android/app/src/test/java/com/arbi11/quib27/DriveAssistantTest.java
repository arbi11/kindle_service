package com.arbi11.quib27;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class DriveAssistantTest {
    private static JSONObject card(String id,String kind,String title,String detail){
        return J.obj("id",id,"status","open","title",title,"kind",kind,"text",detail,"elapsed",45);
    }

    private static JSONObject question(String link,String status){
        return J.obj("id","local-question-"+link,"question","What next?","answer","Try again.","elapsed",75,"status",status,"discussion_id",link,
            "discussion","private snapshot","error","private error","web_query","private query",
            "citations","private citation","file_scope","private scope","web_links","private link","api_key","private key");
    }

    private static String proposal(String title,String detail,String status){
        return J.obj("title",title,"text",detail,"status",status,"internal","private context",
            "citations",new JSONArray().put(J.obj("id","private ID","quote","private source quote"))).toString();
    }

    private static JSONObject render(List<JSONObject> cards,List<JSONObject> questions)throws Exception{
        return new JSONObject(DriveAssistant.render(cards,questions));
    }

    @Test public void emptyFileIsValidAndVersioned()throws Exception{
        JSONObject file=render(List.of(),List.of());
        assertEquals("quib.assistant.v1",file.getString("schema"));
        assertEquals(0,file.getJSONArray("suggestions").length());
        assertEquals(0,file.getJSONArray("interactions").length());
        assertFalse(file.getString("revision").isBlank());
        assertNotEquals("a123",DriveAssistant.linkKey("123"));
    }

    @Test public void originalHistoryAndActualUserTurnsAreDistinct()throws Exception{
        JSONObject first=card("c","ask","Replacement","private mutable text");
        J.put(first,"proposal",proposal("What changed?","Check the new limit.","open"));
        J.put(first,"status","resolved");
        J.put(first,"prior_transcript",1);
        JSONObject last=card("c","ask","Replacement","private mutable text");
        J.put(last,"elapsed",65);
        J.put(last,"update_id","local-update-id");
        J.put(last,"proposal",proposal("Agreed","Limit stays fixed.","resolved"));
        JSONObject q=question("c","done");
        J.put(q,"prior_transcript",1);
        JSONObject file=render(List.of(first,last),List.of(q));
        JSONObject item=file.getJSONArray("suggestions").getJSONObject(0);
        assertEquals("What changed?",item.getString("title"));
        assertEquals("Check the new limit.",item.getString("detail"));
        assertEquals("resolved",item.getString("status"));
        assertTrue(item.getBoolean("earlier_transcript"));
        assertEquals(45,item.getInt("audio_through_seconds"));
        JSONObject update=item.getJSONArray("updates").getJSONObject(0);
        assertEquals(65,update.getInt("audio_through_seconds"));
        assertEquals("Agreed",update.getString("title"));
        assertEquals("Limit stays fixed.",update.getString("detail"));
        JSONObject turn=file.getJSONArray("interactions").getJSONObject(0);
        assertEquals(75,turn.getInt("audio_through_seconds"));
        assertEquals(item.getString("id"),turn.getString("suggestion_id"));
        assertTrue(turn.getBoolean("earlier_transcript"));
        assertEquals("What next?",turn.getString("question"));
        assertEquals("Try again.",turn.getString("answer"));
        for(String text:List.of("private","local-update-id","local-question","Replacement"))
            assertFalse(file.toString().contains(text));
    }

    @Test public void stableIdsAcrossNewSpeechResolutionAndPendingReply()throws Exception{
        JSONObject card=card("c","ask","Ready?",""),q=question("c","queued");
        J.put(q,"created_at",1000L);
        JSONObject initial=render(List.of(card),List.of(q));
        JSONObject item=initial.getJSONArray("suggestions").getJSONObject(0);
        JSONObject pending=initial.getJSONArray("interactions").getJSONObject(0);
        assertEquals("1970-01-01T00:00:01Z",pending.getString("created_at"));
        assertEquals("pending",pending.getString("status"));
        assertFalse(pending.has("answer"));
        J.put(q,"status","thinking");
        assertEquals(initial.getString("revision"),render(List.of(card),List.of(q)).getString("revision"));
        J.put(q,"elapsed",89);
        J.put(q,"status","done");
        JSONObject next=render(List.of(card),List.of(q));
        assertNotEquals(initial.getString("revision"),next.getString("revision"));
        assertEquals(1,next.getJSONArray("interactions").length());
        JSONObject answered=next.getJSONArray("interactions").getJSONObject(0);
        assertEquals("answered",answered.getString("status"));
        assertEquals(pending.getString("id"),answered.getString("id"));
        assertNotEquals(pending.getString("revision"),answered.getString("revision"));
        assertEquals(item.getString("revision"),next.getJSONArray("suggestions").getJSONObject(0).getString("revision"));
        J.put(card,"status","resolved");
        JSONObject resolved=render(List.of(card("other","ask","Ready?",""),card),List.of(q));
        JSONObject revised=resolved.getJSONArray("suggestions").getJSONObject(1);
        assertNotEquals(resolved.getJSONArray("suggestions").getJSONObject(0).getString("id"),revised.getString("id"));
        assertEquals(item.getString("id"),revised.getString("id"));
        assertNotEquals(item.getString("revision"),revised.getString("revision"));
        assertEquals(revised.getString("id"),resolved.getJSONArray("interactions").getJSONObject(0).getString("suggestion_id"));
        assertEquals(answered.getString("revision"),resolved.getJSONArray("interactions").getJSONObject(0).getString("revision"));
    }

    @Test public void escapedUserContentStaysInsideTheRecord()throws Exception{
        JSONObject q=question("","done");
        String answer="Quoted \"answer\"\n} ], \"id\": \"attack\" 你好 🔊";
        J.put(q,"answer",answer);
        JSONObject file=render(List.of(),List.of(q));
        assertEquals(answer,file.getJSONArray("interactions").getJSONObject(0).getString("answer"));
        assertFalse(file.has("id"));
    }

    @Test public void dismissedOrMissingTopicsDoNotReappearViaSnapshots()throws Exception{
        JSONObject dismissed=card("hidden","say","private suggestion","private wording");
        J.put(dismissed,"status","dismissed");
        J.put(dismissed,"proposal",proposal("private original","private explanation","open"));
        String body=DriveAssistant.render(List.of(dismissed),List.of(question("hidden","done"),question("missing","done")));
        assertEquals(0,new JSONObject(body).getJSONArray("suggestions").length());
        assertFalse(body.contains("private"));
        assertFalse(body.contains("suggestion_id"));
        assertTrue(body.contains("Try again."));
    }

    @Test public void noStagedAnswersErrorsOrQueries()throws Exception{
        for(String state:List.of("queued","thinking","awaiting_web","error")){
            String body=DriveAssistant.render(List.of(),List.of(question("",state)));
            assertTrue(body.contains("What next?"));
            assertFalse(body.contains("Try again."));
            assertFalse(body.contains("private"));
        }
        JSONObject q=question("","done");
        J.put(q,"answer","Credential sk-proj-abcdefghijklmnop1234");
        assertEquals("Credential [credential hidden]",render(List.of(),List.of(q)).getJSONArray("interactions").getJSONObject(0).getString("answer"));
    }

    @Test public void retainOnlyDetailsShownInTheMeeting()throws Exception{
        JSONObject ask=card("1","ask","Which limit?","private context");
        JSONObject explain=card("2","understand","Pricing","A tiered rate. private context");
        JSONObject commitment=card("3","commitment","Review","Sign off on a new rate.");
        J.put(commitment,"human_confirmed",1);
        J.put(commitment,"owner","Sales");
        J.put(commitment,"due","Friday");
        J.put(commitment,"elapsed",null);
        String body=DriveAssistant.render(List.of(ask,explain,commitment),List.of());
        JSONArray items=new JSONObject(body).getJSONArray("suggestions");
        assertEquals("A tiered rate.",items.getJSONObject(1).getString("detail"));
        assertTrue(items.getJSONObject(2).getBoolean("confirmed_by_user"));
        assertFalse(items.getJSONObject(2).has("audio_through_seconds"));
        assertEquals("Sales",items.getJSONObject(2).getString("owner"));
        assertEquals("Friday",items.getJSONObject(2).getString("due"));
        assertFalse(body.contains("private"));
    }

    @Test public void allPagesAndMultiParagraphRepliesSurvive()throws Exception{
        List<JSONObject> cards=new ArrayList<>(),questions=new ArrayList<>();
        for(int i=1;i<=230;i++){
            cards.add(card("card"+i,"say","Idea "+i,""));
            JSONObject q=question("card"+i,"done");
            J.put(q,"answer","Reply "+i+"\n\nFurther detail");
            questions.add(q);
        }
        String body=DriveAssistant.render(cards,questions);
        JSONObject file=new JSONObject(body);
        JSONArray suggestions=file.getJSONArray("suggestions"),turns=file.getJSONArray("interactions");
        assertEquals(230,suggestions.length());
        assertEquals(230,turns.length());
        for(int i=0;i<230;i++)assertEquals(suggestions.getJSONObject(i).getString("id"),turns.getJSONObject(i).getString("suggestion_id"));
        assertEquals("Reply 230\n\nFurther detail",turns.getJSONObject(229).getString("answer"));
        assertEquals(body,DriveAssistant.render(cards,questions));
    }
}

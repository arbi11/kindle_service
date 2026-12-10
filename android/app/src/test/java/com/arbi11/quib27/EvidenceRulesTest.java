package com.arbi11.quib27;

import org.json.*;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class EvidenceRulesTest {
    final String mid="11111111111111111111111111111111",sid="seg_11111111111111111111111111111111_1",cid="ctx_22222222222222222222222222222222_1";
    Map<String,JSONObject> evidence(){return Map.of(sid,J.obj("text","Please compare the eligible customers before calculating a renewal rate.","meeting_id",mid),cid,J.obj("text","The project measures renewal conversion among eligible subscribers."));}
    JSONObject update(){return J.obj("target_id","","key","renewal-denominator","kind","ask","title","What is the eligible renewal cohort?","text","Ask for the eligible customer denominator.","status","open","stage","none","owner","","due","","citations",new JSONArray().put(J.obj("id",sid,"quote","compare the eligible customers")));}
    JSONObject result(JSONObject u){return J.obj("runtime","pi-agent-core","phase","meeting_review","tools_used",new JSONArray().put("propose_meeting_updates"),"model_turns",1,"updates",new JSONArray().put(u));}
    void rejects(JSONObject u){assertThrows(IllegalArgumentException.class,()->EvidenceRules.updates(result(u),evidence(),Map.of(),mid));}
    @Test public void validQuoteIsAccepted(){assertEquals(1,EvidenceRules.updates(result(update()),evidence(),Map.of(),mid).size());}
    @Test public void paraphraseIsRejected()throws Exception{JSONObject u=update();u.getJSONArray("citations").getJSONObject(0).put("quote","compare all eligible customers");rejects(u);}
    @Test public void unseenFuturePassageIsRejected()throws Exception{JSONObject u=update();u.getJSONArray("citations").getJSONObject(0).put("id","seg_11111111111111111111111111111111_99");rejects(u);}
    @Test public void sourceQuoteCannotBeCaseAltered()throws Exception{JSONObject u=update();u.getJSONArray("citations").getJSONObject(0).put("quote","COMPARE THE ELIGIBLE CUSTOMERS");rejects(u);}
    @Test public void contextAloneDoesNotSupportCurrentMeetingUpdate()throws Exception{JSONObject u=update();u.put("citations",new JSONArray().put(J.obj("id",cid,"quote","eligible subscribers")));rejects(u);}
    @Test public void connectionNeedsBothSources()throws Exception{JSONObject u=update();u.put("kind","relate");rejects(u);u.getJSONArray("citations").put(J.obj("id",cid,"quote","eligible subscribers"));assertEquals(1,EvidenceRules.updates(result(u),evidence(),Map.of(),mid).size());}
    @Test public void newQuestionCannotAlreadyBeResolved()throws Exception{JSONObject u=update();u.put("status","resolved");rejects(u);}
    @Test public void requestCannotUseUnrelatedStage()throws Exception{JSONObject u=update();u.put("kind","commitment");rejects(u);}
    @Test public void unknownTargetIsRejected()throws Exception{JSONObject u=update();u.put("target_id","33333333333333333333333333333333");rejects(u);}
    @Test public void toolCannotGainCapabilities()throws Exception{JSONObject r=result(update());r.getJSONArray("tools_used").put("send_email");assertThrows(IllegalArgumentException.class,()->EvidenceRules.updates(r,evidence(),Map.of(),mid));}
    @Test public void malformedArrayMemberIsRejected()throws Exception{JSONObject r=result(update());r.getJSONArray("updates").put("not a card");assertThrows(IllegalArgumentException.class,()->EvidenceRules.updates(r,evidence(),Map.of(),mid));}
    @Test public void userConfirmedCommitmentIsProtected()throws Exception{JSONObject u=update();u.put("kind","commitment").put("stage","agreement").put("target_id","33333333333333333333333333333333");JSONObject old=J.obj("id",u.getString("target_id"),"subject_key",u.getString("key"),"kind","commitment","human_confirmed",1,"status","open");assertTrue(EvidenceRules.updates(result(u),evidence(),Map.of(old.getString("id"),old),mid).isEmpty());}
    @Test public void existingCardIdentityCannotDrift()throws Exception{JSONObject u=update();u.put("target_id","33333333333333333333333333333333");JSONObject old=J.obj("id",u.getString("target_id"),"subject_key","different-topic","kind","ask","status","open");assertThrows(IllegalArgumentException.class,()->EvidenceRules.updates(result(u),evidence(),Map.of(old.getString("id"),old),mid));}
    @Test public void questionAnswerNeedsVerbatimEvidence()throws Exception{JSONObject r=J.obj("runtime","pi-agent-core","phase","meeting_question","tools_used",new JSONArray().put("answer_meeting_question"),"answer",J.obj("text","The denominator was not provided.","citations",new JSONArray().put(J.obj("id",sid,"quote","compare the eligible customers"))));assertEquals("The denominator was not provided.",EvidenceRules.answer(r,evidence()).getString("text"));r.getJSONObject("answer").getJSONArray("citations").getJSONObject(0).put("quote","something they never said");assertThrows(IllegalArgumentException.class,()->EvidenceRules.answer(r,evidence()));}
}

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
    private static JSONObject file(String group,String title,String locator,String text,long time,boolean meeting){
        return J.obj("id",group+"_"+locator,"source_group",group,"source_title",title,
            "source_kind",title.substring(title.lastIndexOf('.')+1),"locator",locator,"text",text,
            "source_scope",meeting?"meeting":"project","attached_at",time);
    }
    private static JSONObject withFiles(String question,List<JSONObject> files){
        DiscussionMemory memory=new DiscussionMemory(question(question,null,null),List.of(),List.of());
        for(JSONObject file:files)memory.consider(file,false);
        JSONObject context=J.obj();
        memory.finish(context);
        return context;
    }

    @Test public void genericFileQuestionPrefersTheNewestMeetingUploadRegardlessOfScanOrder(){
        JSONObject project=file("project","other.pdf","Page 2","Travel",50,false);
        JSONObject latest=file("new","budget.pdf","Page 1","Costs",40,true);
        JSONObject first=file("old","budget.pdf","Page 1","Estimates",30,true);
        for(String question:List.of("Summarize the attached report","What does the file say?")){
            for(List<JSONObject> rows:List.of(List.of(first,latest,project),List.of(project,latest,first))){
                JSONObject context=withFiles(question,rows);
                assertEquals(List.of("new_Page 1"),evidence(context));
                assertEquals(evidence(context),ids(context.optJSONObject("primary_focus"),"evidence_ids"));
                assertEquals("",context.optString("current_segment_id"));
            }
        }
        assertTrue(evidence(withFiles("Summarize the attached file",List.of())).isEmpty());
        assertTrue(evidence(withFiles("When do we ship?",List.of(first,latest,project))).isEmpty());
    }

    @Test public void locatorsAndFilenamesFindPassagesEvenWhenTheWordsNeverAppearInTheBody(){
        List<JSONObject> files=new ArrayList<>();
        for(int i=1;i<=80;i++)files.add(file("deck","May_forecast.pptx","Slide "+i,"Profit and loss",10,false));
        files.add(file("newer","Other.pptx","Slide 14","A different deck",30,true));
        files.add(file("pdf","Manual.pdf","Page 14 · OCR","Installation",40,true));
        files.add(file("sheet","Numbers.xlsx","Sheet Sales · row 36–52","B42: 35",60,true));
        files.add(file("sheet","Numbers.xlsx","Sheet Forecast · row 36–52","B42: 80",60,true));
        files.add(file("csv","Numbers.csv","CSV rows 120–150","Revenue",70,true));
        for(String[] test:List.of(
            new String[]{"Show slide 14 of May_forecast.pptx","deck_Slide 14"},
            new String[]{"slide 14","newer_Slide 14"},
            new String[]{"What about page 14?","pdf_Page 14 · OCR"},
            new String[]{"Sales!B42","sheet_Sheet Sales · row 36–52"},
            new String[]{"Row 42 of Forecast sheet","sheet_Sheet Forecast · row 36–52"},
            new String[]{"What is on row 137?","csv_CSV rows 120–150"})){
            JSONObject context=withFiles(test[0],files);
            assertEquals(test[0],test[1],evidence(context).get(0));
        }
    }

    @Test public void comparisonsCoverDifferentUploadsBeforeMorePagesAndStayBounded(){
        List<JSONObject> rows=new ArrayList<>();
        for(int version=1;version<=2;version++)for(int page=1;page<=150;page++)
            rows.add(file("v"+version,"Budget.pdf","Page "+page,"Expenses",version,true));
        JSONObject context=withFiles("Compare both versions of Budget.pdf",rows);
        assertEquals(List.of("v2_Page 1","v1_Page 1"),ids(context.optJSONObject("primary_focus"),"evidence_ids"));
        assertEquals(12,evidence(context).size());
        assertEquals(12,new HashSet<>(evidence(context)).size());
        JSONObject summary=withFiles("Summarize the attached file",rows);
        assertTrue(evidence(summary).containsAll(List.of("v2_Page 1","v2_Page 150")));
        assertEquals(12,evidence(summary).size());
        assertTrue(evidence(summary).stream().anyMatch(id->id.matches("v2_Page [6-9][0-9]")));
    }

    @Test public void proactiveSelectionCanFindRelevantFileWithoutMentioningItByName(){
        AttachmentRanking ranking=new AttachmentRanking("We need to approve the housing allowance");
        ranking.consider(file("pdf","Policy.pdf","Page 2","Housing allowance",5,true));
        ranking.consider(file("csv","Budget.csv","CSV row 1","Housing",10,true));
        ranking.consider(file("past","Earlier.docx","Paragraph 4","Housing allowance",20,false));
        ranking.consider(file("unused","Plan.pdf","Page 5","Coffee break",12,true));
        assertEquals(List.of("pdf_Page 2","past_Paragraph 4","csv_CSV row 1"),
            ranking.selected().stream().map(row->row.optString("id")).toList());
    }

    @Test public void relevantBodyWinsAndDiscussKeepsItsOwnEvidenceFirst(){
        JSONObject request=question("What are the filing deadlines in the attached files?",ANDROID,"seg_3");
        List<JSONObject> clips=recording();
        DiscussionMemory memory=new DiscussionMemory(request,List.of(),clips.subList(166,172));
        for(JSONObject row:clips)memory.consider(row,true);
        for(int i=1;i<=30;i++)memory.consider(file("other"+i,"Notes.pdf","Page 1","Android",i,true),false);
        memory.consider(file("key","Manual.pdf","Page 8","Filing deadlines: June",1,false),false);
        JSONObject context=J.obj();
        memory.finish(context);
        List<String> focus=ids(context.optJSONObject("primary_focus"),"evidence_ids");
        assertEquals(List.of("seg_3","key_Page 8"),focus.subList(0,2));
        assertEquals("seg_172",context.optString("current_segment_id"));
    }

    @Test public void citationsOnlyReopenDocumentsStillInTheAuthorizedPool(){
        JSONObject doc=file("private","Notes.pdf","Page 3","Dates",50,true);
        JSONObject turn=prior("Which deadline?","June.",doc.optString("id"),null);
        for(boolean enabled:List.of(true,false)){
            DiscussionMemory memory=new DiscussionMemory(question("Why?",null,null),List.of(turn),List.of());
            if(enabled)memory.consider(doc,false);
            JSONObject context=J.obj();
            memory.finish(context);
            assertEquals(enabled?List.of("private_Page 3"):List.of(),evidence(context));
            assertEquals(evidence(context),ids(context.optJSONArray("chat_history").optJSONObject(0),"citation_ids"));
        }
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

    @Test public void guidancePromptsDescribeActionsNotTopics(){
        List<JSONObject> rows=recording();
        rows.set(50,clip(51,"One good question. Ask questions and follow up after lunch."));
        for(String[] expected:List.of(
            new String[]{"Ask good questions","ask"},
            new String[]{"What good follow-up can I ask?","ask"},
            new String[]{"What should I ask next about this topic?","ask"},
            new String[]{"What can I say here?","say"},
            new String[]{"Which assumption should I challenge about this topic?","challenge"},
            new String[]{"What should I clarify?","clarify"},
            new String[]{"How does this suggestion affect our project?","impact"},
            new String[]{"Explain this suggestion in plain language.","explain"},
            new String[]{"What observation can I make here?","observe"})){
            JSONObject context=assemble(question(expected[0],ANDROID,"seg_3"),List.of(),rows);
            JSONObject focus=context.optJSONObject("primary_focus");
            assertEquals(expected[0],expected[1],focus.optString("action"));
            assertTrue(expected[0],ids(focus,"request_terms").isEmpty());
            assertEquals("seg_3",ids(focus,"evidence_ids").get(0));
            assertFalse(evidence(context).contains("seg_51"));
        }
        JSONObject notes=file("old","Tips.txt","Page 1","Ask good questions.",9,false);
        assertTrue(evidence(withFiles("What good follow-up question can I ask?",List.of(notes))).isEmpty());
    }

    @Test public void repeatedFollowUpPresentsTheNewConstraintEvenWithoutSharedKeywords(){
        String title="Can we install the software at every clinic?";
        List<JSONObject> rows=List.of(clip(1,"A good question."),clip(2,"Let's install the software at every clinic."),
            clip(3,"We tried it last year."),clip(4,"Only two of them allow internet access."),clip(5,"Thanks."));
        JSONObject past=prior("What good follow-up?","When could we start?","seg_2",title);
        J.put(past,"elapsed",45);
        JSONObject context=assemble(question("Ask good questions",title,"seg_2"),List.of(past),rows);
        JSONObject focus=context.optJSONObject("primary_focus");
        assertTrue(focus.optBoolean("repeated_request"));
        assertEquals(45,context.optJSONArray("chat_history").optJSONObject(0).optInt("elapsed_seconds"));
        assertEquals(List.of("seg_4","seg_5"),ids(focus,"since_reply_ids"));
        assertFalse(ids(focus,"evidence_ids").contains("seg_5"));
        assertTrue(evidence(context).containsAll(ids(focus,"recent_speech_ids")));
    }

    @Test public void aRepeatedExplanationSeesDevelopmentsAndARequestForDepthStaysOnTopic(){
        String subject="What is the Atlas service?";
        List<JSONObject> rows=List.of(clip(1,"Atlas is the search service."),clip(2,"Meridian does the ranking."));
        JSONObject prior=prior("What's that?","It searches the catalog.","seg_1",subject);
        J.put(prior,"elapsed",15);
        JSONObject focus=assemble(question("What’s this?",subject,"seg_1"),List.of(prior),rows).optJSONObject("primary_focus");
        assertTrue(focus.optBoolean("repeated_request"));
        assertEquals(List.of("seg_2"),ids(focus,"since_reply_ids"));
        for(String[] item:List.of(new String[]{"Go deeper.","go_deeper"},new String[]{"Give me another angle.","another_angle"},
                new String[]{"Rephrase that.","rephrase"})){
            JSONObject next=assemble(question(item[0],null,null),List.of(prior),rows).optJSONObject("primary_focus");
            assertEquals(item[1],next.optString("action"));
            assertEquals(subject,next.optString("topic"));
            assertEquals("follow_up",next.optString("kind"));
            assertFalse(next.optBoolean("repeated_request"));
        }
    }

    @Test public void anotherAngleRecoversAnUncitedRestrictionThatJustLeftTheLatestWindow(){
        List<JSONObject> rows=recording();
        rows.set(165,clip(166,"Only with a temporary permit."));
        JSONObject prior=prior("What can I ask?","When can we test?","seg_3",ANDROID);
        J.put(prior,"elapsed",15*168);
        JSONObject context=assemble(question("Give me another angle.",null,null),List.of(prior),rows);
        JSONObject focus=context.optJSONObject("primary_focus");
        assertTrue(ids(focus,"before_reply_ids").contains("seg_166"));
        assertFalse(ids(focus,"recent_speech_ids").contains("seg_166"));
        assertTrue(evidence(context).containsAll(ids(focus,"before_reply_ids")));
        assertTrue(Collections.disjoint(ids(focus,"before_reply_ids"),ids(focus,"recent_speech_ids")));
    }

    @Test public void explicitNewSubjectSurvivesMixedRequestsAndPrefersTheLatestCorrection(){
        List<JSONObject> rows=recording();
        rows.set(15,clip(16,"Travel budget was approved."));
        rows.set(80,clip(81,"Correction. Travel budget is pending."));
        JSONObject earlier=prior("Ask good questions","Ask about the timetable.","seg_3",ANDROID);
        JSONObject context=assemble(question("What good question or observation can I make on travel budget?",null,null),
            List.of(earlier),rows);
        JSONObject focus=context.optJSONObject("primary_focus");
        assertEquals("question",focus.optString("kind"));
        assertEquals("ask_or_observe",focus.optString("action"));
        assertEquals(List.of("travel","budget"),ids(focus,"request_terms"));
        assertEquals("seg_81",ids(focus,"evidence_ids").get(0));
        assertFalse(context.optJSONArray("chat_history").optJSONObject(0).optBoolean("related"));
    }

    @Test public void unpinnedAdviceTracksCurrentSpeechWithOnlyRecentRepeats(){
        JSONObject old=prior("Ask good questions","Use the emulator.","seg_3",ANDROID);
        J.put(old,"elapsed",90);
        JSONObject fresh=prior("What should I ask next?","How do we apply for rewards?","seg_171",null);
        J.put(fresh,"elapsed",2565);
        JSONObject context=assemble(question("Ask good questions",null,null),List.of(fresh,old),recording());
        JSONObject focus=context.optJSONObject("primary_focus");
        assertEquals("latest_speech",focus.optString("kind"));
        assertEquals(List.of("seg_172"),ids(focus,"since_reply_ids"));
        assertTrue(focus.optBoolean("repeated_request"));
        assertFalse(context.optJSONArray("chat_history").optJSONObject(0).optBoolean("related"));
        assertFalse(evidence(context).contains("seg_3"));
    }

    @Test public void savedConversationContinuesPreviousTurnUntilUserAsksForLatestPoint(){
        JSONObject past=prior("Which test device?","Android.","seg_3",ANDROID);
        J.put(past,"elapsed",2580);
        JSONObject follow=assemble(question("What good follow-up?",null,null),List.of(past),recording());
        assertEquals("follow_up",follow.optJSONObject("primary_focus").optString("kind"));
        assertTrue(evidence(follow).contains("seg_3"));
        JSONObject latest=assemble(question("Explain the last point.",null,null),List.of(past),recording());
        assertEquals("latest_speech",latest.optJSONObject("primary_focus").optString("kind"));
        assertFalse(evidence(latest).contains("seg_3"));
    }

    @Test public void memoryCanOnlyPointToAvailableEvidenceAndCannotWidenAccess(){
        JSONObject note=J.obj("text","Earlier delivery date","untrusted",true,
            "citation_ids",new JSONArray(List.of("seg_1","private_file","seg_future")));
        JSONObject last=clip(9,"Break.");
        DiscussionMemory memory=new DiscussionMemory(question("What now?",null,null),List.of(),List.of(last));
        memory.consider(last,true);
        JSONObject context=J.obj("meeting_memory",new JSONArray(List.of(note)));
        memory.finish(context,List.of(clip(1,"We ship on Thursday.")));
        assertEquals(List.of("seg_1"),ids(note,"citation_ids"));
        assertEquals(List.of("seg_9","seg_1"),evidence(context));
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

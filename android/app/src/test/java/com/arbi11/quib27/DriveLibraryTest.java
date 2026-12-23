package com.arbi11.quib27;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class DriveLibraryTest {
    @Test public void chatGptPromptTargetsOnlyTheSelectedDocumentAndRequestsFreshEvidence(){
        String url="https://docs.google.com/document/d/aBc-_123/edit";
        String prompt=DriveText.chatGptPrompt(url);
        assertEquals(url,prompt.split("\n\n")[1]);
        assertEquals(prompt.indexOf("https://"),prompt.lastIndexOf("https://"));
        assertTrue(prompt.contains("Google Drive"));
        assertTrue(prompt.contains("Reopen it for each question"));
        assertTrue(prompt.contains("latest speech timestamp"));
        assertTrue(prompt.contains("flag gaps"));
        assertTrue(prompt.contains("If you can’t read it"));
        assertFalse(DriveText.chatGptPrompt(url.replace("123","222")).contains(url));
    }

    @Test public void previewLabelsBothSourcesAndOnlyCopiesReviewedLinks(){
        DriveText.Links one=new DriveText.Links("speech123","");
        DriveText.Links both=new DriveText.Links("speech123","quib456");
        String speech=one.url(false),notes=both.url(true);
        assertEquals("https://docs.google.com/document/d/speech123/edit",speech);
        assertEquals("https://drive.google.com/file/d/quib456/view",notes);
        assertEquals(speech,one.copyLinks(false));
        assertFalse(one.hasAssistant());
        assertTrue(both.hasAssistant());
        assertEquals(speech,both.copyLinks(false));
        assertEquals(one.prompt(),both.checkedPrompt(one.prompt()));
        assertEquals(both.prompt(),both.checkedPrompt(both.prompt()));
        assertTrue(both.prompt().contains(both.copyLinks(true)));
        assertTrue(both.prompt().contains("meeting speech\n"+speech));
        assertTrue(both.prompt().contains("Assistant.json · private suggestions and Q&A\n"+notes));
        assertTrue(both.prompt().contains("latest speech timestamp"));
        assertTrue(both.prompt().contains("separate from what was said"));
        assertThrows(IllegalStateException.class,()->one.checkedPrompt(both.prompt()));
        assertThrows(IllegalStateException.class,()->both.checkedPrompt(both.prompt()+" extra"));
        assertThrows(IllegalStateException.class,()->one.copyLinks(true));
        assertThrows(IllegalStateException.class,()->new DriveText.Links("","quib456").prompt());
        assertThrows(IllegalStateException.class,()->new DriveText.Links("speech123","../other").url(true));
    }

    @Test public void everyFolderSurvivesDuplicateNamesAndMoreThanOnePage(){
        List<JSONObject> rows=new ArrayList<>();
        rows.add(J.obj("project_id","empty","project_title","Clients","id",null));
        for(int i=0;i<103;i++)rows.add(J.obj("project_id","main","project_title","Clients","id","m"+i,"title","Check-in"));
        List<DriveLibrary.Entry> entries=DriveLibrary.entries(rows);
        assertEquals(105,entries.size());
        assertEquals(new DriveLibrary.Entry("empty","Clients","",""),entries.get(0));
        assertEquals(new DriveLibrary.Entry("main","Clients","",""),entries.get(1));
        for(int i=0;i<103;i++)assertEquals(new DriveLibrary.Entry("main","Clients","m"+i,"Check-in"),entries.get(i+2));
    }

    @Test public void folderMatchesLiveHeaderThenTopicAndManualNameWithoutChangingIdentity(){
        long start=1797843600000L;
        JSONObject session=J.obj("project_id","p","project_title","Client","id","m","title",MeetingNames.stamp(start),
            "timed_title",true,"timed_label",MeetingNames.timedLabel(start));
        assertEquals(new DriveLibrary.Entry("p","Client","m",MeetingNames.timedLabel(start)),
            DriveLibrary.entries(List.of(session)).get(1));
        J.put(session,"timed_title",false);
        for(String title:List.of(MeetingNames.topic("Let's review launch plans."),"Meeting · 2026-12-21","Audio (1).m4a")){
            J.put(session,"title",title);
            J.put(session,"project_title","Renamed");
            assertEquals(new DriveLibrary.Entry("p","Renamed","m",title),DriveLibrary.entries(List.of(session)).get(1));
        }
    }

    private static JSONObject clip(int start,String reason,String text){
        return J.obj("start",start,"end",start+15,"reason",reason,"text",text,"transcribed",1);
    }

    @Test public void gapsStayVisibleWithSpeechOnBothSidesAndAPendingTail(){
        JSONObject pending=clip(45,"","not approved");
        J.put(pending,"transcribed",0);
        List<JSONObject> rows=List.of(clip(0,"","Legacy speech"),clip(15,"retrying","not approved"),
            clip(30,"speech","Ångström 🚀"),pending);
        String text=DriveText.render(60,rows);
        assertTrue(text.contains("Audio through 1:00 · Latest text at 0:30–0:45 · 2 intervals without text"));
        assertTrue(text.endsWith("[0:00–0:15] Legacy speech\n[0:15–0:30] [Retry pending]\n"+
            "[0:30–0:45] Ångström 🚀\n[0:45–1:00] [Transcription pending]"));
        assertFalse(text.contains("not approved"));
        assertEquals(text,DriveText.render(60,rows));
        J.put(rows.get(1),"reason","speech");
        J.put(rows.get(1),"text","Recovered");
        String recovered=DriveText.render(60,rows);
        assertTrue(recovered.contains("[0:15–0:30] Recovered"));
        assertNotEquals(text.lines().findFirst(),recovered.lines().findFirst());
        J.put(rows.get(1),"text","Corrected");
        String corrected=DriveText.render(60,rows);
        assertFalse(corrected.contains("Recovered"));
        assertNotEquals(recovered.lines().findFirst(),corrected.lines().findFirst());
    }

    @Test public void withheldTextAndNonTranscriptFieldsNeverInfluenceTheDocument(){
        for(String reason:List.of("echo","low_input","unreliable","no_speech","failed","unknown private error")){
            JSONObject row=clip(0,reason,"private");
            for(String key:List.of("raw_text","role","profile","file","question","answer","discussion","tags"))
                J.put(row,key,"private");
            String text=DriveText.render(15,List.of(row));
            assertFalse(text.contains("private"));
            assertEquals(text,DriveText.render(15,List.of(clip(0,reason,""))));
        }
    }

    @Test public void startAndFullPassNeverInventSpeechOrTimes(){
        String draft=DriveText.render(0,List.of());
        assertTrue(draft.endsWith("Audio through 0:00 · No text available yet"));
        JSONObject untimed=J.obj("start",null,"end",3600,"text","Speech","transcribed",1,"reason","speech","model","scribe_v3");
        String full=DriveText.render(3600,List.of(untimed));
        assertTrue(full.contains("Text without timestamps"));
        assertTrue(full.endsWith("[Full recording] Speech"));
        J.put(untimed,"start",1.25);
        J.put(untimed,"text","Speaker 1 · Speech");
        assertTrue(DriveText.render(3600,List.of(untimed)).endsWith("[0:01] Speaker 1 · Speech"));
    }
}

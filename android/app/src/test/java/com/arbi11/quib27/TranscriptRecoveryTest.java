package com.arbi11.quib27;

import org.json.*;
import org.junit.Test;
import java.io.IOException;
import java.util.*;
import static org.junit.Assert.*;

public class TranscriptRecoveryTest {
    static List<JSONObject> meeting() {
        List<JSONObject> clips=new ArrayList<>();
        for(int i=0;i<18;i++){
            boolean blank=(i>=8&&i<=13)||i>=15;
            clips.add(J.obj("id","clip"+i,"start",i*15,"end",Math.min(260,i*15+15),
                "text",blank?"":"spoken","fix",null,"transcribed",1,
                "reason",!blank?"speech":i>=15?"empty":"signal"));
        }
        return clips;
    }
    private static JSONObject request(String scope,JSONArray ids) {
        return J.obj("scope",scope,"confirmed",true,"diarize",false,"model","gpt-transcribe","clips",ids);
    }

    @Test public void includesSkippedAndEmptyClipsThroughTheFiveSecondTail() throws Exception {
        List<JSONObject> saved=meeting();
        JSONArray keys=new JSONArray();
        for(JSONObject clip:saved)if(clip.getString("text").isEmpty())keys.put(clip.getString("id"));
        var gaps=TranscriptRecovery.select(request("gaps",keys),saved);
        assertEquals(9,gaps.clips().size());
        assertEquals(125,gaps.clips().stream().mapToInt(c->c.optInt("end")-c.optInt("start")).sum());
        assertEquals(260,gaps.clips().get(8).getInt("end"));
        J.put(saved.get(8),"fix","recovered");
        assertThrows(IllegalStateException.class,()->TranscriptRecovery.select(request("gaps",keys),saved));
    }

    @Test public void canPickSpokenAndSilentClipsInAnyOrder() throws Exception {
        var saved=meeting();
        var selected=TranscriptRecovery.select(request("clips",new JSONArray().put("clip17").put("clip0")),saved);
        assertFalse(selected.full());
        assertEquals(List.of(saved.get(0),saved.get(17)),selected.clips());
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(request("clips",
            new JSONArray().put("clip0").put("other-meeting")),saved));
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(request("clips",
            new JSONArray().put("clip0").put("clip0")),saved));
    }

    @Test public void confirmedSilenceIsOptInWhileUntrustedWordsStayInGapRecovery()throws Exception{
        List<JSONObject> clips=List.of(
            J.obj("id","noise","start",0,"end",15,"text","","mark","no_speech"),
            J.obj("id","held","start",15,"end",30,"text","","raw_text","It doubled."),
            J.obj("id","hidden","start",30,"end",45,"text","It doubled.","fix","It tripled.","mark","unreliable"));
        JSONArray gaps=new JSONArray().put("held").put("hidden");
        assertEquals(2,TranscriptRecovery.select(request("gaps",gaps),clips).clips().size());
        assertThrows(IllegalStateException.class,()->TranscriptRecovery.select(request("gaps",gaps.put("noise")),clips));
        assertEquals(3,TranscriptRecovery.select(request("clips",gaps),clips).clips().size());
    }

    @Test public void noImplicitUploadsOrUnapprovedProviderChoices() throws Exception {
        var saved=meeting();
        var full=request("full",new JSONArray());
        assertTrue(TranscriptRecovery.select(full,saved).full());
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(full.put("confirmed","true"),saved));
        full.put("confirmed",true).put("diarize",true);
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(full,saved));
        full.put("model","scribe_v3");
        assertTrue(TranscriptRecovery.select(full,saved).speakers());
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(full.put("clips",new JSONArray().put("clip0")),saved));
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(request("full",new JSONArray()).put("model","unknown"),saved));
        assertThrows(IllegalArgumentException.class,()->TranscriptRecovery.select(request("clips",new JSONArray()),saved));
    }

    @Test public void stopAfterFailureAndKeepEarlierResultsForReview() throws Exception {
        List<String> sent=new ArrayList<>();
        JSONArray results=TranscriptRecovery.batch(meeting(),clip->{
            String id=clip.getString("id");
            sent.add(id);
            if(sent.size()==3)throw new IOException("synthetic timeout");
            return sent.size()==1?" partially recovered ":"";
        },e->"connection interrupted");
        assertEquals(List.of("clip0","clip1","clip2"),sent);
        assertEquals(18,results.length());
        assertEquals("partially recovered",results.getJSONObject(0).getString("text"));
        assertEquals("",results.getJSONObject(1).getString("text"));
        assertEquals("connection interrupted",results.getJSONObject(2).getString("error"));
        assertTrue(results.getJSONObject(3).getString("error").startsWith("Not sent"));
    }

    @Test public void savedOnlyAndExactLengthBoundary() throws Exception {
        var m=J.obj("duration",260,"status","done","capture_active",0);
        assertTrue(TranscriptStore.editable(m));
        assertFalse(TranscriptStore.editable(m.put("capture_active",1)));
        assertFalse(TranscriptStore.editable(m.put("capture_active",0).put("status","processing")));
        assertFalse(TranscriptStore.editable(m.put("status","paused").put("mode","import").put("prepared",0)));
        var clip=J.obj("id","tail","start",0.6,"end",0.7,"text","");
        var req=request("clips",new JSONArray().put("tail"));
        assertEquals(1,TranscriptRecovery.select(req,List.of(clip)).clips().size());
        assertThrows(IllegalStateException.class,()->TranscriptRecovery.select(req,List.of(clip.put("end",.6999))));
    }
}

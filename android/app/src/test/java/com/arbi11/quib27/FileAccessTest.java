package com.arbi11.quib27;

import org.json.JSONObject;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class FileAccessTest {
    private static final List<JSONObject> FILES=List.of(
        J.obj("id","a","project_id","p","kind","pdf","title","Agenda","added_at",60,"created_at",40,"file","private"),
        J.obj("id","b","project_id","p","kind","text","created_at",80,"added_at",null),
        J.obj("id","c","project_id","p","kind","brief"),
        J.obj("id","d","project_id","other","kind","pdf","added_at",80),
        J.obj("id","e","project_id","other","kind","text"));
    private static FileAccess access(int meeting,int project,JSONObject question){
        return new FileAccess(J.obj("project_id","p","meeting_context",meeting,"project_context",project),FILES,question);
    }
    @Test public void defaultsAndAllFourCombinations(){
        assertEquals("a",new FileAccess(J.obj("project_id","p"),FILES,null).snapshot());
        assertEquals("",access(0,0,null).snapshot());
        assertEquals("a",access(1,0,null).snapshot());
        assertEquals("b",access(0,1,null).snapshot());
        assertEquals("a,b",access(1,1,null).snapshot());
    }
    @Test public void grantsCanOnlyNarrowAfterQueueing(){
        JSONObject question=J.obj("file_scope",access(1,0,null).snapshot());
        assertEquals("a",access(1,1,question).snapshot());
        assertEquals("",access(0,1,question).snapshot());
        assertEquals("",access(1,1,J.obj("file_scope","")).snapshot());
        assertEquals("a",access(1,0,J.obj("file_scope","a,b,d")).snapshot());
    }
    @Test public void protectFollowUpsThatParaphraseDisabledSources(){
        FileAccess scope=access(1,0,null);
        JSONObject card=J.obj("file_scope","b,a");
        assertTrue(scope.includes(J.obj("file_scope","")));
        assertTrue(scope.includes(J.obj("file_scope","a")));
        assertFalse(scope.includes(card));
        assertThrows(IllegalArgumentException.class,()->scope.requireTopic(card));
        access(1,1,null).requireTopic(card);
    }
    @Test public void passOnlyApprovedMetadataAndLocations(){
        FileAccess scope=access(1,0,null);
        JSONObject row=scope.passage("a","ctx_a_2","123","document","Page 2");
        assertEquals("meeting",row.optString("source_scope"));
        assertEquals("Page 2",row.optString("locator"));
        assertEquals("Agenda",row.optString("source_title"));
        assertEquals(60,row.optLong("attached_at"));
        assertEquals(40,row.optLong("source_created_at"));
        assertFalse(row.has("file"));
        assertFalse(row.has("meeting_id"));
        assertThrows(IllegalArgumentException.class,()->scope.passage("b","id","x","document","Row 2"));
        JSONObject project=access(0,1,null).passage("b","id","x","document","Row 2");
        assertEquals("project",project.optString("source_scope"));
        assertEquals(80,project.optLong("attached_at"));
    }
}

package com.arbi11.quib27;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class EnhancementTest {
    private static JSONArray turns(){
        return new JSONArray().put(J.obj("speaker","Speaker A","start",4.5,"text","Ready")).put(J.obj("speaker","Speaker B"))
            .put(J.obj("speaker","")).put(J.obj("speaker","Speaker A"));
    }
    @Test public void changesAreSimultaneousAcrossTurns()throws Exception{
        JSONArray list=turns();
        Enhancement.relabel(list,J.obj("Speaker A","Speaker B","Speaker B","  Alex   Patel "));
        assertEquals("Speaker B",list.getJSONObject(0).getString("speaker"));
        assertEquals("Alex Patel",list.getJSONObject(1).getString("speaker"));
        assertEquals("",list.getJSONObject(2).getString("speaker"));
        assertEquals("Speaker B",list.getJSONObject(3).getString("speaker"));
        assertEquals(4.5,list.getJSONObject(0).getDouble("start"),0.0);
        assertEquals("Ready",list.getJSONObject(0).getString("text"));
    }
    @Test public void rejectAmbiguousOrStaleNamesBeforeEditing(){
        JSONArray list=turns();
        String before=list.toString();
        for(JSONObject names:new JSONObject[]{J.obj("Speaker A","Ali"),J.obj("Speaker A","Ali","Speaker B","ali"),
            J.obj("Speaker A","Ali","Speaker B","   "),J.obj("Speaker A","Ali","Speaker B","Jane","Speaker C","Kim")}){
            assertThrows(IllegalArgumentException.class,()->Enhancement.relabel(list,names));
            assertEquals(before,list.toString());
        }
    }
}

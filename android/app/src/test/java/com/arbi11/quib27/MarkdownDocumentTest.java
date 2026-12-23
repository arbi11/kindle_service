package com.arbi11.quib27;

import java.util.*;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class MarkdownDocumentTest {
    private static JSONObject source(){
        return J.obj("id","same","title","Quarterly report","created_at",0,
            "detail",J.obj("format","html","markdown_revisions",new JSONArray().put(1).put(4)).toString());
    }
    @Test public void materializedMarkdownKeepsTextStructureAndQuotesStayRaw(){
        String raw="| Account | Total |\n| --- | --- |\n| A & B | 3 |\n\n[link](javascript:zero) <img src=x>";
        JSONObject original=J.obj("locator","Sheet 1 · A1:B2","role","document","text",raw);
        String markdown=MarkdownDocument.header(source())+MarkdownDocument.section(original.optString("locator"),
                original.optString("role"),original.optString("text"));
        assertTrue(markdown.startsWith("# Quarterly report\n\nImported 1970-01-01T00:00:00Z"));
        assertTrue(markdown.contains("## Sheet 1 · A1:B2\n\n| Account | Total |"));
        assertTrue(markdown.contains("| A &amp; B | 3 |"));
        assertFalse(markdown.contains("<img"));
        assertFalse(markdown.contains("[link]"));
        assertEquals(raw,original.optString("text"));
    }
    @Test public void selectedChatSnapshotPreservesRolesAndOrder(){
        String md=MarkdownDocument.section("Message 1","user","What was approved?")+
            MarkdownDocument.section("Message 2","assistant","Budget only.")+
            MarkdownDocument.section("Message 3","user","Show me the text.");
        assertTrue(md.contains("## Message 1\n\n*User*"));
        assertTrue(md.indexOf("What was approved?")<md.indexOf("Earlier assistant answer · unverified"));
        assertTrue(md.indexOf("Budget only.")<md.indexOf("Show me the text."));
    }
    @Test public void originalAndNewCitationsPageWithinTheirOwnRevision(){
        for(int i=1;i<=5;i++){
            JSONObject row=source();
            MarkdownDocument.describe(row,i,5);
            assertEquals(i<=3?1:4,row.optInt("first_ordinal"));
            assertEquals(i<=3?3:2,row.optInt("passages"));
            assertEquals(i<=3?1:0,row.optInt("historical"));
            assertEquals("ctx_same_4",row.optString("current_id"));
        }
    }
    @Test public void replayDoesNotAppendWhenOnlyExtractionMetadataChanges(){
        JSONObject unit=J.obj("locator","Page 1","role","document","text","Stable");
        JSONArray reread=new JSONArray().put(J.obj("role","document","text","Stable","locator","Page 1","ocr",true));
        assertTrue(MarkdownMigration.same(List.of(unit),reread));
        assertFalse(MarkdownMigration.same(List.of(unit,unit),reread));
        for(String key:List.of("role","locator","text")){
            var changed=J.obj("role","document","text","Stable","locator","Page 1");
            J.put(changed,key,"Changed");
            assertFalse(MarkdownMigration.same(List.of(unit),new JSONArray().put(changed)));
        }
        assertEquals("[1,4]",MarkdownDocument.metadata(source(),J.obj(),5,false).optJSONArray("markdown_revisions").toString());
        assertEquals("[1,4,6]",MarkdownDocument.metadata(source(),J.obj(),5,true).optJSONArray("markdown_revisions").toString());
    }
    @Test public void malformedAndEmptyExtractionsCannotReplaceSavedText(){
        for(JSONArray raw:List.of(new JSONArray(),new JSONArray().put(4),new JSONArray().put(J.obj("text",null)),
            new JSONArray().put(J.obj("text"," \t ")),new JSONArray().put(J.obj("text","a".repeat(12001))))) {
            assertFalse(MarkdownMigration.usable(raw));
        }
        assertTrue(MarkdownMigration.usable(new JSONArray().put(J.obj("text","a".repeat(12000)))));
        assertEquals("[1]",MarkdownDocument.revisions(J.obj("detail","invalid"),3).toString());
        assertEquals("[1]",MarkdownDocument.revisions(source(),3).toString());
    }
}

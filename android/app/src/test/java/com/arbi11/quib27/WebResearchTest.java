package com.arbi11.quib27;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class WebResearchTest {
    private static final String SOURCE="https://developer.apple.com/support/compare-memberships/";

    @Test public void onlyPublicQueryAndSearchToolAreSentWithDiscussionSettings() {
        String query="Can I test on my iPhone? \"quoted\"\nSecond line.";
        for(String model:List.of("gpt-6.3-astra","gpt-6.2-sol","gpt-6.1-terra","gpt-6-luna")){
            for(String preset:List.of("instant","medium","high","max")){
                JSONObject r=WebResearch.request(new AssistantSettings.Choice(model,preset),query);
                assertEquals(Set.of("model","input","store","reasoning","instructions","tools",
                    "tool_choice","max_tool_calls","max_output_tokens"),J.keys(r));
                assertEquals(query,r.optString("input"));
                assertEquals(model,r.optString("model"));
                String instant=model.endsWith("sol")||model.endsWith("astra")?"low":"none";
                assertEquals("instant".equals(preset)?instant:preset,r.optJSONObject("reasoning").optString("effort"));
                assertFalse(r.optBoolean("store",true));
                assertEquals("required",r.optString("tool_choice"));
                assertEquals(1,r.optJSONArray("tools").length());
                JSONObject tool=r.optJSONArray("tools").optJSONObject(0);
                assertEquals("web_search",tool.optString("type"));
                assertTrue(tool.optBoolean("external_web_access"));
                assertFalse(tool.has("user_location"));
            }
        }
    }
    @Test public void emptyOrOversizePublicQueryFailsBeforeNetworking() {
        var choice=new AssistantSettings.Choice("gpt-6.2-sol","instant");
        assertThrows(IllegalArgumentException.class,()->WebResearch.request(choice,"  "));
        assertThrows(IllegalArgumentException.class,()->WebResearch.request(choice,"x".repeat(2001)));
    }

    private JSONObject call(String action) {
        return J.obj("type","web_search_call","status","completed","action",J.obj("type",action));
    }
    private JSONObject cite(String url,int start,int end) {
        return J.obj("type","url_citation","url",url,"title","Apple   Support","start_index",start,"end_index",end);
    }
    private JSONObject part(String body,JSONObject... notes) {
        return J.obj("type","output_text","text",body,"annotations",J.array(List.of(notes)));
    }
    private JSONObject message(JSONObject... content) {
        return J.obj("type","message","role","assistant","status","completed","content",J.array(List.of(content)));
    }
    private JSONObject response(JSONObject... output) {
        return J.obj("status","completed","output",J.array(List.of(output)));
    }

    @Test public void combinesCitedBlocksWithOffsetsForJavascript()throws IOException {
        JSONObject a=part("📱 See [1].",cite(SOURCE,6,9));
        JSONObject b=part("See [2].",cite("https://developer.apple.com/",4,7));
        JSONObject r=WebResearch.result(response(call("search"),call("open_page"),message(a,b)));
        assertEquals("📱 See [1].\n\nSee [2].",r.optString("text"));
        JSONArray links=r.optJSONArray("links");assertEquals(2,links.length());
        for(int i=0;i<2;i++){
            JSONObject link=links.optJSONObject(i);
            assertEquals("Apple Support",link.optString("title"));
            assertEquals("["+(i+1)+"]",r.optString("text").substring(link.optInt("start_index"),link.optInt("end_index")));
        }
        assertEquals(SOURCE,links.optJSONObject(0).optString("url"));
    }
    @Test public void rejectsIncompleteLookupsAndUncitedAnswers() {
        JSONObject m=message(part("[1]",cite(SOURCE,0,3))),call=call("search");
        assertThrows(IOException.class,()->WebResearch.result(response(m)));
        assertThrows(IOException.class,()->WebResearch.result(response(call("open_page"),m)));
        assertThrows(IOException.class,()->WebResearch.result(response(m,call)));
        assertThrows(IOException.class,()->WebResearch.result(response(call,message(part("[source]("+SOURCE+")")))));
        JSONObject failed=response(call,m);J.put(failed,"status","incomplete");
        assertThrows(IOException.class,()->WebResearch.result(failed));
        J.put(call,"status","failed");
        assertThrows(IOException.class,()->WebResearch.result(response(call,m)));
    }
    @Test public void rejectsBadAnnotationTypesRangesAndDestinations() {
        JSONObject wrong=cite(SOURCE,0,3);J.put(wrong,"type","file_citation");
        JSONObject fraction=cite(SOURCE,0,3);J.put(fraction,"start_index",.5);
        JSONObject m=message(part("[1]",wrong,fraction,cite(SOURCE,-1,3),cite(SOURCE,1,1),
            cite(SOURCE,0,50),cite("javascript:alert(1)",0,3)));
        assertThrows(IOException.class,()->WebResearch.result(response(call("search"),m)));
    }
    @Test public void onlyPublicHttpsHostnamesCanOpen() {
        assertTrue(WebResearch.allowedUrl(SOURCE));
        assertTrue(WebResearch.allowedUrl("https://developer.android.com:443/guide?a=1&b=two#ref"));
        assertFalse(WebResearch.allowedUrl(null));
        for(String u:List.of("http://example.org/","javascript:void(0)","intent://example.org","file:///etc/hosts",
            "https://127.0.0.1","https://[::1]","https://192.168.0.8","https://0x7f000001","https://localhost",
            "https://printer.local","https://host.internal","https://appassets.androidplatform.net/assets/",
            "https://@example.org/","https://example.org@evil.org","https://one.org\\@two.org/",
            "https://foo.org:444/","https://example.org%2f.evil.com/","https://example.org/\r\nhi"))
            assertFalse(u,WebResearch.allowedUrl(u));
    }
}

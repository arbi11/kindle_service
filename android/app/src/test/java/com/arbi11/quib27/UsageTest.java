package com.arbi11.quib27;

import org.json.*;
import org.junit.Test;
import java.nio.file.*;
import java.util.List;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class UsageTest {
    private JSONObject response(JSONObject usage){return J.obj("model","gpt-6.2-sol","service_tier","default","usage",usage);}
    private JSONObject tokens(long input,long output){return J.obj("input_tokens",input,"output_tokens",output);}
    @Test public void olderMeetingsWithNoLinkedRequestsHaveNoEstimate(){
        JSONObject usage=Usage.meeting("old",100,200,List.of());
        assertTrue(usage.optBoolean("older"));
        assertEquals("old",usage.optString("meeting_id"));
        assertEquals(200,usage.optLong("tracking_since"));
        JSONObject total=usage.optJSONObject("total");
        assertEquals(0,total.optLong("requests"));
        assertTrue(total.isNull("estimated_usd"));
    }
    @Test public void meetingSubtotalsKeepUnpricedAndPendingSeparate(){
        var rows=List.of(
            J.obj("kind","transcription","requests",3,"priced_requests",2,"audio_seconds",29.5,"estimated_usd",.0022,"unreported",1),
            J.obj("kind","scribe","requests",1,"priced_requests",1,"audio_seconds",90.2,"estimated_usd",.01),
            J.obj("kind","discussion","requests",2,"priced_requests",1,"input_tokens",1000,"cached_tokens",300,"output_tokens",200,"estimated_usd",.00343,"pending",1),
            J.obj("kind","web_search","requests",1,"priced_requests",0,"input_tokens",150,"output_tokens",50,"estimated_usd",0,"unpriced",1));
        JSONObject usage=Usage.meeting("id",200,100,rows);
        assertFalse(usage.optBoolean("older"));
        JSONObject total=usage.optJSONObject("total");
        assertEquals(7,total.optLong("requests"));
        assertEquals(4,total.optLong("priced_requests"));
        assertEquals(1,total.optLong("pending"));
        assertEquals(1,total.optLong("unpriced"));
        assertEquals(1,total.optLong("unreported"));
        assertEquals(1150,total.optLong("input_tokens"));
        assertEquals(300,total.optLong("cached_tokens"));
        assertEquals(250,total.optLong("output_tokens"));
        assertEquals(119.7,total.optDouble("audio_seconds"),1e-10);
        assertEquals(.01563,total.optDouble("estimated_usd"),1e-10);
        assertTrue(usage.optJSONArray("by_kind").optJSONObject(3).isNull("estimated_usd"));
    }
    @Test public void meetingWithoutPricesDistinguishesZeroFromUnknown(){
        JSONObject usage=Usage.meeting("id",200,100,List.of(
            J.obj("kind","web_search","requests",1,"priced_requests",0,"pending",1,"estimated_usd",0)));
        assertTrue(usage.optJSONObject("total").isNull("estimated_usd"));
        usage=Usage.meeting("id",200,100,List.of(
            J.obj("kind","discussion","requests",1,"priced_requests",1,"estimated_usd",0)));
        assertEquals(0,usage.optJSONObject("total").optDouble("estimated_usd"),0);
    }
    @Test public void standardTokensIncludeReasoningOnlyOnce(){
        JSONObject u=tokens(1000,200);J.put(u,"output_tokens_details",J.obj("reasoning_tokens",150));
        JSONObject row=Usage.text(response(u),"gpt-6.2-sol");
        assertEquals(.004,row.optDouble("usd"),1e-10);
        assertEquals(200,row.optLong("output_tokens"));
    }
    @Test public void readsAndBothWriteLifetimesAreDisjoint(){
        JSONObject u=tokens(12000,100);J.put(u,"input_tokens_details",J.obj("cached_tokens",4000,"cache_write_tokens",7000,
            "cache_write_tokens_details",J.obj("ttl_30m_tokens",3000,"ttl_12h_tokens",4000)));
        assertEquals(.0309,Usage.text(response(u),"gpt-6.2-sol").optDouble("usd"),1e-10);
    }
    @Test public void standardModelRatesCoverReadsWritesAndDatedSnapshots(){
        JSONObject u=tokens(12000,100);
        J.put(u,"input_tokens_details",J.obj("cached_tokens",4000,"cache_write_tokens",7000,
            "cache_write_tokens_details",J.obj("ttl_30m_tokens",3000,"ttl_12h_tokens",4000)));
        JSONObject r=J.obj("service_tier","standard","usage",u);
        assertEquals(.1236,Usage.text(r,"gpt-6.3-astra").optDouble("usd"),1e-10);
        assertEquals(.01545,Usage.text(r,"gpt-6.1-terra").optDouble("usd"),1e-10);
        assertEquals(.001565,Usage.text(r,"gpt-6-luna").optDouble("usd"),1e-10);
        J.put(r,"model","gpt-6-luna-2026-12-01");
        J.put(u,"input_tokens",273000);
        assertEquals(.055305,Usage.text(r,"gpt-6.2-sol").optDouble("usd"),1e-10);
    }
    @Test public void similarNamesAndOtherTiersAreUnpriced(){
        JSONObject r=J.obj("usage",tokens(1000,100));
        assertTrue(Usage.text(r,"gpt-6-luna-preview").isNull("usd"));
        assertTrue(Usage.text(r,"gpt-6.2-astra").isNull("usd"));
        J.put(r,"service_tier","flex");
        assertTrue(Usage.text(r,"gpt-6.1-terra").isNull("usd"));
    }
    @Test public void incompleteWriteDetailsAreUnpriced(){
        JSONObject u=tokens(12000,100);J.put(u,"input_tokens_details",J.obj("cached_tokens",4000,"cache_write_tokens",7000));
        JSONObject row=Usage.text(response(u),"gpt-6.2-sol");assertTrue(row.isNull("usd"));assertEquals("reported",row.optString("status"));assertEquals(12000,row.optLong("input_tokens"));
    }
    @Test public void invalidCacheCountersCannotCreateNegativeSpend(){
        JSONObject u=tokens(10,0);J.put(u,"input_tokens_details",J.obj("cached_tokens",11));assertTrue(Usage.text(response(u),"gpt-6.2-sol").isNull("usd"));
        J.put(u,"input_tokens_details",J.obj("cached_tokens",-1));assertTrue(Usage.text(response(u),"gpt-6.2-sol").isNull("usd"));
    }
    @Test public void unsupportedModelIsUnpricedEvenWhenRequestedModelIsKnown(){
        JSONObject r=response(tokens(100,10));J.put(r,"model","custom-unknown");JSONObject row=Usage.text(r,"gpt-6.2-sol");assertTrue(row.isNull("usd"));assertEquals("custom-unknown",row.optString("model"));
    }
    @Test public void unsupportedServiceTierIsUnpriced(){
        JSONObject r=response(tokens(100,10));J.put(r,"service_tier","priority");assertTrue(Usage.text(r,"gpt-6.2-sol").isNull("usd"));
    }
    @Test public void longContextMultiplierAppliesToWholeRequest(){
        assertEquals(1.092,Usage.text(response(tokens(273000,0)),"gpt-6.2-sol").optDouble("usd"),1e-10);
        assertEquals(.544,Usage.text(response(tokens(272000,0)),"gpt-6.2-sol").optDouble("usd"),1e-10);
    }
    @Test public void chatCompletionCountersAreRecorded(){
        JSONObject u=J.obj("prompt_tokens",1000,"completion_tokens",100,"prompt_tokens_details",J.obj("cached_tokens",500));
        assertEquals(.00205,Usage.text(response(u),"gpt-6.2-sol").optDouble("usd"),1e-10);
    }
    @Test public void missingOrInvalidCountersAreUnknownRatherThanZero(){
        assertEquals("unreported",Usage.text(J.obj(),"gpt-6.2-sol").optString("status"));
        assertEquals("unreported",Usage.text(response(tokens(-1,1)),"gpt-6.2-sol").optString("status"));
        assertEquals("unreported",Usage.text(response(J.obj("input_tokens",1.5,"output_tokens",3)),"gpt-6.2-sol").optString("status"));
        assertEquals("unreported",Usage.text(response(J.obj("input_tokens",12)),"gpt-6.2-sol").optString("status"));
        assertEquals(0,Usage.text(response(tokens(0,0)),"gpt-6.2-sol").optDouble("usd"),0);
    }
    @Test public void transcriptionUsesReportedDurationWhenAvailable(){
        JSONObject row=Usage.transcription(J.obj("usage",J.obj("type","duration","seconds",60)),15);
        assertEquals(60,row.optDouble("audio_seconds"),0);assertEquals(.0045,row.optDouble("usd"),1e-10);
    }
    @Test public void webFeesUseOnlyReportedBillableSearches() {
        JSONObject r=response(tokens(1000,200)),counts=J.obj("num_requests",2);
        J.put(r,"tool_usage",J.obj("web_search",counts));
        J.put(r,"output",new JSONArray().put(J.obj("type","web_search_call","action",J.obj("type","open_page"))));
        assertEquals(.024,Usage.webSearch(r,"gpt-6.2-sol").optDouble("usd"),1e-10);
        J.put(counts,"num_requests",0);
        assertEquals(.004,Usage.webSearch(r,"gpt-6.2-sol").optDouble("usd"),1e-10);
        J.put(r,"model","unknown");
        assertTrue(Usage.webSearch(r,"gpt-6.2-sol").isNull("usd"));
    }
    @Test public void missingOrInvalidSearchCountersLeaveTheCostUnpriced() {
        JSONObject r=response(tokens(1000,200));
        assertTrue(Usage.webSearch(r,"gpt-6.2-sol").isNull("usd"));
        JSONObject counts=J.obj("num_requests",-1);
        J.put(r,"tool_usage",J.obj("web_search",counts));
        assertTrue(Usage.webSearch(r,"gpt-6.2-sol").isNull("usd"));
        J.put(counts,"num_requests",.5);
        JSONObject row=Usage.webSearch(r,"gpt-6.2-sol");
        assertTrue(row.isNull("usd"));assertEquals(1000,row.optLong("input_tokens"));
    }
    @Test public void transcriptionFallbackIsExplicitlyEstimatedFromSubmittedAudio(){
        JSONObject row=Usage.transcription(J.obj(),90);assertEquals(.00675,row.optDouble("usd"),1e-10);assertEquals("Submitted audio duration",row.optString("note"));
        assertTrue(Usage.transcription(J.obj(),Double.NaN).isNull("usd"));
    }
    @Test public void terminalStreamUsageIsCountedOnceEvenWhenResponseIsIncomplete()throws Exception {
        JSONObject r=response(tokens(1000,200));J.put(r,"status","incomplete");J.put(r,"output","private answer never stored");
        String event="data: "+J.obj("type","response.incomplete","response",r)+"\n\n";
        Path file=Files.createTempFile("quib-usage-",".sse");
        try{Files.write(file,("event: response.created\ndata: {}\n\n"+event+event+"data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8));
            JSONObject row=Usage.stream(file.toFile(),"gpt-6.2-sol");assertEquals(.004,row.optDouble("usd"),1e-10);assertFalse(row.toString().contains("private answer"));
        }finally{Files.deleteIfExists(file);}
    }
    @Test public void truncatedStreamStaysUnknown()throws Exception {
        Path file=Files.createTempFile("quib-usage-",".sse");
        try{Files.write(file,"data: {\"type\":\"response.output_text.delta\",\"delta\":\"hello\"}\n\n".getBytes(StandardCharsets.UTF_8));
            JSONObject row=Usage.stream(file.toFile(),"gpt-6.2-sol");assertEquals("unreported",row.optString("status"));assertTrue(row.isNull("usd"));
        }finally{Files.deleteIfExists(file);}
    }
}

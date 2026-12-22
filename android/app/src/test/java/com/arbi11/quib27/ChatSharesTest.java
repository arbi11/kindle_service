package com.arbi11.quib27;

import org.junit.Test;
import java.io.IOException;
import java.util.*;
import static org.junit.Assert.*;

public class ChatSharesTest {
    private final String link="https://chatgpt.com/share/01234567-89ab-cdef-0123-456789abcdef";
    private final String json="{\"title\":\"Synthetic chat\",\"messages\":[{\"role\":\"user\",\"text\":\"What needs checking?\"},{\"role\":\"assistant\",\"text\":\"Check the denominator.\"}]}";
    @Test public void acceptsNativeShareCaptionAndDropsPreviewQuery()throws Exception {
        assertEquals(link,ChatShares.sharedUrlInText("Project discussion\n"+link+"?ogimg=plain"));
        assertEquals(link,ChatShares.sourceUrl(link+"/?ogimg=plain#preview"));
    }
    @Test public void neverFetchesOtherHostsOrPrivateThreadPaths(){
        for(String url:List.of("http://chatgpt.com/share/01234567-89ab-cdef-0123-456789abcdef",link.replace("chatgpt.com","chatgpt.com.evil.test"),link.replace("chatgpt.com","user@chatgpt.com"),link.replace("/share/","/c/"),"https://localhost/share/01234567-89ab-cdef-0123-456789abcdef"))
            assertThrows(Exception.class,()->ChatShares.sourceUrl(url));
    }
    @Test public void notesContainingALinkStayTextWhenTheyAreLong()throws Exception {
        assertEquals("",ChatShares.sharedUrlInText("Relevant project notes. ".repeat(40)+link));
        assertThrows(IllegalArgumentException.class,()->ChatShares.sharedUrlInText(link+"\n"+link));
    }
    @Test public void privateChatAddressesAreNotReportedAsImportedConversations(){
        Exception e=assertThrows(IllegalArgumentException.class,()->ChatShares.sharedUrlInText("Project chat\nhttps://chatgpt.com/c/01234567-89ab-cdef-0123-456789abcdef"));
        assertTrue(e.getMessage().contains("Use Share in ChatGPT"));
    }
    @Test public void privateLinksExplainTheFallbackWithoutStartingADownload(){
        for(String prefix:List.of("/c/","/g/g-abc/c/")){
            String url=link.replace("/share/",prefix);
            Exception e=assertThrows(IllegalArgumentException.class,()->ChatShares.fetch(url,(address,json,p)->{
                throw new AssertionError("Attempted a request for a private chat");
            },s->{}));
            assertTrue(e.getMessage().contains("Use Share in ChatGPT"));
            assertTrue(e.getMessage().contains("paste"));
        }
    }
    @Test public void jsonRetrievalDoesNotDependOnTheWebpage()throws Exception {
        List<String> calls=new ArrayList<>();ChatShares.Result result=ChatShares.fetch(link,(url,isJson,p)->{calls.add(url);assertTrue(isJson);return new ChatShares.Response(200,json);},s->{});
        assertEquals(2,result.chat().messages());assertEquals("json",result.format());assertEquals(link,result.url());assertEquals(1,calls.size());assertTrue(calls.get(0).contains("backend-anon/share/"));
    }
    @Test public void secondJsonEndpointCanRecoverFromAnError()throws Exception {
        List<String> calls=new ArrayList<>();ChatShares.Result result=ChatShares.fetch(link,(url,isJson,p)->{calls.add(url);return new ChatShares.Response(calls.size()==1?503:200,calls.size()==1?"":json);},s->{});
        assertEquals(2,result.chat().messages());assertEquals(2,calls.size());assertTrue(calls.get(1).contains("backend-api/share/"));
    }
    @Test public void renderedSnapshotIsStillAvailableAsALastReader()throws Exception {
        String html="<div data-message-author-role='user'>What needs checking?</div><div data-message-author-role='assistant'>Check the denominator.</div>";
        ChatShares.Result result=ChatShares.fetch(link,(url,isJson,p)->new ChatShares.Response(isJson?403:200,isJson?"":html),s->{});
        assertEquals(2,result.chat().messages());assertEquals("html",result.format());
    }
    @Test public void previewAndErrorBodiesNeverBecomeSuccessfulImports(){
        assertThrows(IOException.class,()->ChatShares.fetch(link,(url,isJson,p)->new ChatShares.Response(200,isJson?"{\"detail\":\"Unavailable\"}":"<h1>Sign in</h1>"),s->{}));
    }
    @Test public void respectsRateLimitsInsteadOfTryingEveryEndpoint(){
        List<String> calls=new ArrayList<>();IOException e=assertThrows(IOException.class,()->ChatShares.fetch(link,(url,isJson,p)->{calls.add(url);return new ChatShares.Response(429,"");},s->{}));
        assertEquals(1,calls.size());assertTrue(e.getMessage().contains("429"));
    }
}
